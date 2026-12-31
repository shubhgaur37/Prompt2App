#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
credentials_file="$repo_dir/compose/minio.env"

# Generate the credentials once and reuse them after container recreation.
# The file is ignored by Git and readable only by the local user.
if [[ ! -f "$credentials_file" ]]; then
    umask 077
    cat > "$credentials_file" <<EOF
MINIO_ROOT_USER=minioadmin
MINIO_ROOT_PASSWORD=$(openssl rand -hex 24)
MINIO_PREVIEW_USER=preview-reader
MINIO_PREVIEW_PASSWORD=$(openssl rand -hex 24)
EOF
fi

if [[ "${1:-}" == "--credentials-only" ]]; then
    exit 0
fi

cluster_name="${KIND_CLUSTER_NAME:-prompt2app-execution}"
# The startup script exports the selected namespace. Standalone runs can also
# read the local settings file or accept PROMPT2APP_NAMESPACE from the shell.
# shellcheck source=/dev/null
if [[ -z "${PROMPT2APP_NAMESPACE:-}" && -f "$repo_dir/compose/local.env" ]]; then
    source "$repo_dir/compose/local.env"
fi
namespace="${PROMPT2APP_NAMESPACE:-prompt2app-dev-namespace}"
kube=(kubectl --context "kind-$cluster_name" -n "$namespace")

# Restrict the MinIO connection to the host address that Kind actually resolves.
# Check that the intended cluster is running before making any configuration changes.
"${kube[@]}" get nodes >/dev/null
minio_ip="$(docker exec "$cluster_name-control-plane" getent ahostsv4 host.docker.internal | awk 'NR == 1 {print $1}')"
if [[ -z "$minio_ip" ]]; then
    echo "Could not resolve host.docker.internal from Kind." >&2
    exit 1
fi

# MinIO and the init container read the same local credentials file.
# shellcheck source=/dev/null
source "$credentials_file"
if [[ "$MINIO_ROOT_PASSWORD" == "minioadmin" || "$MINIO_ROOT_PASSWORD" == "$MINIO_PREVIEW_PASSWORD" ]]; then
    echo "Use a private MinIO root password different from the preview password." >&2
    exit 1
fi

docker compose -f "$repo_dir/compose/compose.yaml" up -d --wait minio
docker compose -f "$repo_dir/compose/compose.yaml" run --rm minio-preview-init

# Generate the Namespace manifest so the same files work in any namespace.
"${kube[@]}" create namespace "$namespace" --dry-run=client -o yaml |
    "${kube[@]}" apply -f -
"${kube[@]}" apply -f "$repo_dir/k8s/dev/infra.yml"
# Redis must be accepting commands before the backend starts.
"${kube[@]}" rollout status deployment/redis-server --timeout=120s

# Pass the secret through stdin so credentials are not printed or passed as command arguments.
printf 'MC_HOST_minio=http://%s:%s@minio-service:9000\n' "$MINIO_PREVIEW_USER" "$MINIO_PREVIEW_PASSWORD" |
    "${kube[@]}" create secret generic preview-minio-reader --from-env-file=/dev/stdin --dry-run=client -o yaml |
    "${kube[@]}" apply --server-side -f -

"${kube[@]}" apply -f "$repo_dir/k8s/dev/preview-network-policy.yml"

# NetworkPolicy cannot match DNS names. This additional rule permits port 9000
# only on the resolved MinIO host. Its allow rule combines with the static policy.
"${kube[@]}" apply -f - <<EOF
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: preview-minio-egress
  namespace: $namespace
spec:
  podSelector:
    matchLabels:
      app: preview
  policyTypes:
    - Egress
  egress:
    - to:
        - ipBlock:
            cidr: $minio_ip/32
      ports:
        - protocol: TCP
          port: 9000
EOF

"${kube[@]}" apply -f "$repo_dir/k8s/dev/preview-pods.yml"
"${kube[@]}" rollout status deployment/preview-pool --timeout=180s

echo "Preview network policies and read-only MinIO credentials configured."
echo "Existing assigned previews need a fresh pod to pick up the new credentials."
