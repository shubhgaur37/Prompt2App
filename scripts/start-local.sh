#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"

skip_build=false
observability=false
local_backend=false
for arg in "$@"; do
    case "$arg" in
        --skip-build) skip_build=true ;;
        --observability) observability=true ;;
        --local-backend) local_backend=true ;;
        --help|-h)
            echo "Usage: $0 [--skip-build] [--observability] [--local-backend]"
            echo "Add --observability to start Grafana, Prometheus, Alloy, Loki and Tempo."
            echo "Add --local-backend to run Spring Boot yourself from IntelliJ or Maven."
            exit 0
            ;;
        *) echo "Unknown option: $arg" >&2; exit 1 ;;
    esac
done

# Read the local namespace default unless an environment variable was supplied.
if [[ ! -f compose/local.env ]]; then
    cp compose/local.env.example compose/local.env
fi
# shellcheck source=/dev/null
if [[ -z "${PROMPT2APP_NAMESPACE:-}" ]]; then source compose/local.env; fi
export PROMPT2APP_NAMESPACE="${PROMPT2APP_NAMESPACE:-prompt2app-dev-namespace}"
cluster_name="${KIND_CLUSTER_NAME:-prompt2app-execution}"
export KIND_CLUSTER_NAME="$cluster_name"
frontend_dir="${PROMPT2APP_FRONTEND_DIR:-$repo_dir/../Prompt2AppFrontend}"
export PROMPT2APP_FRONTEND_DIR="$frontend_dir"
namespace="$PROMPT2APP_NAMESPACE"
kube=(kubectl --context "kind-$cluster_name" -n "$namespace")
compose=(docker compose -f compose/compose.yaml)

# Initialise local credentials once. Subsequent starts reuse the same keys
# so stored data and existing login tokens continue to work.
llm_settings=(LLM_BASE_URL LLM_API_MODE LLM_MODEL LLM_TIMEOUT LLM_TEMPERATURE
    LLM_REASONING_EFFORT LLM_RESPONSES_TEMPERATURE)
scripts/setup-preview-access.sh --credentials-only
if [[ ! -f compose/backend.env ]]; then
    umask 077
    cat > compose/backend.env <<EOF
OPENAI_API_KEY=${OPENAI_API_KEY:-}
JWT_SECRET_KEY=$(openssl rand -hex 32)
STRIPE_API_SECRET=${STRIPE_API_SECRET:-}
STRIPE_WEBHOOK_SECRET=${STRIPE_WEBHOOK_SECRET:-}
EOF
    # Preserve optional provider settings supplied on the first startup.
    for setting in "${llm_settings[@]}"; do
        if [[ -n "${!setting:-}" ]]; then
            printf '%s=%s\n' "$setting" "${!setting}" >> compose/backend.env
        fi
    done
fi
# Keep explicit shell settings together when switching providers for one startup.
override_names=()
override_values=()
for setting in OPENAI_API_KEY "${llm_settings[@]}"; do
    if [[ -n "${!setting:-}" ]]; then
        override_names+=("$setting")
        override_values+=("${!setting}")
    fi
done
# shellcheck source=/dev/null
source compose/backend.env
for ((i=0; i<${#override_names[@]}; i++)); do
    printf -v "${override_names[i]}" '%s' "${override_values[i]}"
done
if [[ -z "${OPENAI_API_KEY:-}" || -z "${JWT_SECRET_KEY:-}" ]]; then
    echo "Set OPENAI_API_KEY and JWT_SECRET_KEY in compose/backend.env before starting." >&2
    exit 1
fi

# Do not stop an IDE instance or another port-forward owned by the user.
if command -v lsof >/dev/null; then
    ports=(8080 8081 8090)
    if [[ "$local_backend" == true ]]; then ports+=(6379); fi
    for port in "${ports[@]}"; do
        if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
            echo "Port $port is already in use. Stop the existing listener before running this script." >&2
            exit 1
        fi
    done
fi

# Build once and reuse the images for a quick restart with --skip-build.
if [[ "$skip_build" == false ]]; then
    # Package the JAR on the host, reusing the local Maven dependency cache.
    if [[ "$local_backend" == false ]]; then
        ./mvnw --batch-mode -DskipTests package
        docker build -t prompt2app-backend:local .
    fi
    docker build -t preview-reverse-proxy:latest proxy

    # Reuse installed frontend dependencies until the lockfile changes.
    (
        cd "$frontend_dir"
        lock_hash="$(node -e 'console.log(require("node:crypto").createHash("sha256").update(require("node:fs").readFileSync("package-lock.json")).digest("hex"))')"
        if [[ ! -f node_modules/.prompt2app-lock || "$(cat node_modules/.prompt2app-lock)" != "$lock_hash" ]]; then
            npm ci --prefer-offline --no-audit --no-fund
            printf '%s\n' "$lock_hash" > node_modules/.prompt2app-lock
        fi
        # Vite embeds these public URLs into the browser bundle at build time.
        VITE_API_BASE_URL=http://localhost:8080 VITE_PREVIEW_DOMAIN=localhost npm run build
    )
    "${compose[@]}" build frontend
fi

# Start the core development services first. PostgreSQL and MinIO volumes
# survive cluster recreation.
"${compose[@]}" up -d --wait --no-build postgres minio frontend

# Kind's control plane is itself a Docker container. Reuse the existing node
# whether it is running or stopped, and create it only on a fresh setup.
node_name="$cluster_name-control-plane"
if docker container inspect "$node_name" >/dev/null 2>&1; then
    if [[ "$(docker inspect --format '{{.State.Running}}' "$node_name")" != true ]]; then
        docker start "$node_name" >/dev/null
    fi
else
    # Pin the tested Kind node image so new local clusters use the same Kubernetes version.
    kind create cluster --name "$cluster_name" \
        --image kindest/node:v1.37.0@sha256:a1ed56cfb0e7b93589bdf97c8cd566405a265939e3620fc4f5de89adff580ae5 \
        --wait 120s
fi
kind export kubeconfig --name "$cluster_name"
# Keep kubectl's default namespace aligned with the local application.
kubectl config set-context "kind-$cluster_name" --namespace "$namespace" >/dev/null

# A restarted node may take a few seconds to accept Kubernetes API requests.
for ((attempt=0; attempt<60; attempt++)); do
    if "${kube[@]}" get nodes >/dev/null 2>&1; then break; fi
    sleep 2
done
"${kube[@]}" wait --for=condition=Ready nodes --all --timeout=120s

# Docker's image store and Kind's container runtime are separate. Loading
# the images copies them into Kind without needing to publish to a registry.
kind load docker-image preview-reverse-proxy:latest --name "$cluster_name"
if [[ "$local_backend" == false ]]; then
    kind load docker-image prompt2app-backend:local --name "$cluster_name"
else
    # The IDE uses kubeconfig. Stop the in-cluster backend before starting a second instance.
    kubectl config use-context "kind-$cluster_name" >/dev/null
    if [[ -n "$("${kube[@]}" get deployment prompt2app-backend --ignore-not-found -o name)" ]]; then
        "${kube[@]}" scale deployment/prompt2app-backend --replicas=0
        # Wait until its reaper and other scheduled jobs have stopped.
        if [[ -n "$("${kube[@]}" get pods -l app=prompt2app-backend -o name)" ]]; then
            "${kube[@]}" wait --for=delete pod -l app=prompt2app-backend --timeout=120s
        fi
    fi
fi

# Create the storage account, Secret and template, apply network policies,
# and bring up Redis and the idle preview pool.
scripts/setup-preview-access.sh

# Start the trace receiver before Spring Boot when monitoring is requested.
# Grafana's database role is configured later, after the backend creates its tables.
if [[ "$observability" == true ]]; then
    scripts/setup-observability.sh --collectors-only
fi

if [[ "$local_backend" == false ]]; then
    # Keep the public observability settings separate from backend credentials.
    # Inside Kind, localhost refers to the backend pod. The OTLP destination is on
    # the Docker host, just like the existing PostgreSQL and MinIO connections.
    "${kube[@]}" create configmap prompt2app-backend-observability \
        --from-literal=OTLP_TRACING_ENABLED="$observability" \
        --from-literal=OTLP_TRACING_ENDPOINT=http://host.docker.internal:4318/v1/traces \
        --dry-run=client -o yaml | "${kube[@]}" apply -f -

    # Pass the trusted backend credentials to Kubernetes. Only the separate
    # read-only account is available in the preview syncer containers.
    # shellcheck source=/dev/null
    source compose/minio.env
    {
        # Write resolved provider settings once, without forwarding the spare vault key.
        grep -vE '^(OPENAI_API_KEY|OPENROUTER_API_KEY|LLM_[A-Z_]+)=' compose/backend.env
        for setting in OPENAI_API_KEY "${llm_settings[@]}"; do
            if [[ -n "${!setting:-}" ]]; then
                printf '\n%s=%s\n' "$setting" "${!setting}"
            fi
        done
        printf '\nMINIO_ROOT_USER=%s\nMINIO_ROOT_PASSWORD=%s\n' "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"
    } | "${kube[@]}" create secret generic prompt2app-backend-secrets --from-env-file=/dev/stdin --dry-run=client -o yaml |
        "${kube[@]}" apply --server-side -f -

fi

# A local image tag stays the same after a rebuild. Restart the deployments
# that already exist so they pick up the new image and Secret. On a fresh
# installation the initial Deployment creation already starts them.
existing_deployments=()
deployments=(reverse-proxy)
if [[ "$local_backend" == false ]]; then deployments+=(prompt2app-backend); fi
for deployment in "${deployments[@]}"; do
    if [[ -n "$("${kube[@]}" get deployment "$deployment" --ignore-not-found -o name)" ]]; then
        existing_deployments+=("deployment/$deployment")
    fi
done
"${kube[@]}" apply -f k8s/dev/reverse-proxy.yml
if [[ "$local_backend" == false ]]; then
    "${kube[@]}" apply -f k8s/dev/backend.yml
    # Restore the backend when switching back from IDE mode.
    "${kube[@]}" scale deployment/prompt2app-backend --replicas=1
fi
if (( ${#existing_deployments[@]} > 0 )); then
    "${kube[@]}" rollout restart "${existing_deployments[@]}"
fi
"${kube[@]}" rollout status deployment/reverse-proxy --timeout=120s
if [[ "$local_backend" == false ]]; then
    "${kube[@]}" rollout status deployment/prompt2app-backend --timeout=300s
    if [[ "$observability" == true ]]; then
        scripts/setup-observability.sh --grafana-only
    fi
fi

# Keep port-forwards attached to this script. Ctrl+C closes the forwards,
# while the Compose services and Kind cluster continue running.
workers=()
cleanup() {
    if (( ${#workers[@]} > 0 )); then
        kill "${workers[@]}" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 0' INT TERM

if [[ "$local_backend" == true ]]; then
    "${kube[@]}" port-forward svc/redis-service 6379:6379 &
else
    "${kube[@]}" port-forward svc/prompt2app-backend 8080:8080 8081:8081 &
fi
api_forward=$!
workers+=("$api_forward")
"${kube[@]}" port-forward svc/reverse-proxy-service 8090:80 &
proxy_forward=$!
workers+=("$proxy_forward")

log_forward=""
if [[ "$observability" == true && "$local_backend" == false ]]; then
    # Forward only the Spring Boot container's stdout, including its startup logs.
    # Alloy reads this host file through its existing read-only log directory mount.
    mkdir -p logs
    (
        umask 077
        exec "${kube[@]}" logs --follow --tail=-1 deployment/prompt2app-backend \
            -c backend >> logs/prompt2app-kind.log
    ) &
    log_forward=$!
    workers+=("$log_forward")
fi

# The IDE creates the database tables when Spring Boot starts. Provision Grafana afterwards.
if [[ "$observability" == true && "$local_backend" == true ]]; then
    (
        until curl --fail --silent --max-time 2 http://127.0.0.1:8081/actuator/health >/dev/null; do
            sleep 2
        done
        exec scripts/setup-observability.sh --grafana-only
    ) &
    workers+=("$!")
fi

if [[ "$local_backend" == true ]]; then
    echo "Start Spring Boot from IntelliJ (repository root, Java 21)."
    echo "Kind context: kind-$cluster_name | Namespace: $namespace"
    echo "Redis: localhost:6379"
    echo "IDE environment: PROMPT2APP_NAMESPACE=$namespace OTLP_TRACING_ENABLED=$observability"
    if [[ "$observability" == true ]]; then
        echo "Also set MANAGEMENT_ADDRESS=0.0.0.0 so Prometheus in Docker can scrape the host."
    fi
fi

echo "Prompt2App frontend: http://localhost:5173"
echo "Spring Boot API: http://localhost:8080"
echo "Actuator: http://localhost:8081/actuator/health"
echo "Preview proxy: http://localhost:8090 (project-specific .localhost hostnames)"
if [[ "$observability" == true ]]; then
    if [[ "$local_backend" == true ]]; then
        echo "Grafana: http://localhost:3000 (provisioned after Spring Boot is ready)"
    else
        echo "Grafana: http://localhost:3000"
    fi
fi
echo "Press Ctrl+C to close port-forwards and the optional log follower."

while kill -0 "$api_forward" "$proxy_forward" 2>/dev/null; do
    if [[ -n "$log_forward" ]] && ! kill -0 "$log_forward" 2>/dev/null; then
        # A monitoring interruption should not disconnect a working application.
        echo "Backend log forwarding stopped. Restart the startup script to reconnect it." >&2
        log_forward=""
    fi
    sleep 2
done
echo "A port-forward stopped. Restart the script to reconnect." >&2
exit 1
