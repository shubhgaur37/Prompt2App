# Prompt2App

An AI application generator with a Spring Boot control plane, React frontend and isolated Kubernetes previews.

## Local setup

Install Docker Desktop, a Java 21 or newer JDK, Node.js 22 with npm, Kind, kubectl and curl. The local setup uses the included Maven wrapper to build the Java 21 JAR and Vite to build the frontend. Kind v0.33.0 is the tested version. Clone the backend and frontend repositories as sibling directories. The startup script expects `../Prompt2AppFrontend` by default. Set `PROMPT2APP_FRONTEND_DIR` to an absolute path if your frontend checkout is elsewhere.

On Windows, use a WSL 2 Linux terminal with [Docker Desktop's WSL integration](https://docs.docker.com/desktop/features/wsl/) enabled. Install the development tools in that Linux environment and run the same Bash script there.

```bash
git clone -b prod https://github.com/shubhgaur37/Prompt2App.git
git clone -b prod https://github.com/shubhgaur37/Prompt2AppFrontend.git
cd Prompt2App
```

From the backend directory, run:

```bash
./scripts/start-local.sh
```

On a fresh checkout, the script generates ignored local configuration files under `compose/`.

| File | Purpose |
| --- | --- |
| `compose/local.env` | Local settings, including the Kubernetes namespace |
| `compose/backend.env` | OpenAI, JWT and optional Stripe credentials |
| `compose/minio.env` | Backend and read-only preview storage credentials |

Set your OpenAI API key in `compose/backend.env` and rerun the script. Existing local credentials are reused. To change the namespace, edit `PROMPT2APP_NAMESPACE` in `compose/local.env` or supply it when invoking the script. The default is `prompt2app-dev-namespace`.

```bash
PROMPT2APP_NAMESPACE=prompt2app-prod ./scripts/start-local.sh
```

This command still starts a local Kind environment. In another Kubernetes cluster, the same namespaced manifests can be applied with `kubectl -n <namespace>`. The backend receives its namespace from the pod's metadata, so its Java code needs no environment-specific changes.

The script runs the following sequence.

1. Package the backend and compile the frontend locally, then build the backend, frontend and reverse proxy Docker images.
2. Start the frontend, PostgreSQL and MinIO with Docker Compose.
3. Start the existing Kind node or create a cluster using the pinned node image.
4. Load the local images into Kind, provision the MinIO reader and initial React starter, and wait for Redis and the preview pool to become ready.
5. Apply the Spring Boot and reverse proxy Deployments and wait for them to become ready.
6. Keep the necessary port-forwards open until you press Ctrl+C.

| Local endpoint | Purpose |
| --- | --- |
| `http://localhost:5173` | Prompt2App editor |
| `http://localhost:8080` | Spring Boot API |
| `http://localhost:8081/actuator/health` | Application health |
| `http://project-1.localhost:8090` | Example project preview |
| `http://localhost:9001` | MinIO console |

When the images already exist, restart without rebuilding them:

```bash
./scripts/start-local.sh --skip-build
```

To start the full local stack including observability, add `--observability`. The flags can be combined.

```bash
./scripts/start-local.sh --observability
./scripts/start-local.sh --skip-build --observability
```

Pressing Ctrl+C stops the port-forwards. PostgreSQL and MinIO keep their named volumes, and the Kind cluster remains running. Use the following commands to stop the services when finished:

```bash
docker compose -f compose/compose.yaml stop
docker stop prompt2app-execution-control-plane
```

## Optional OpenRouter provider

Spring AI uses the same `OPENAI_API_KEY` setting for both providers. Put your OpenRouter key in that setting in `compose/backend.env` (or export it for a single run), then select the OpenRouter endpoint and model.

```bash
LLM_BASE_URL=https://openrouter.ai/api/v1 \
LLM_API_MODE=chat-completions \
LLM_MODEL=particle-ai/particle-1:free \
./scripts/start-local.sh
```

If you keep an OpenRouter key under a separate variable in your shell, you can also prefix the command with `OPENAI_API_KEY="$OPENROUTER_API_KEY"` to override the key for that run.

The script saves settings supplied on the first run in the Git-ignored `compose/backend.env`. On later runs, explicitly supplied shell settings override saved provider settings for that startup. To return to OpenAI, use an OpenAI key and the default OpenAI endpoint, Responses API and model. See [the example settings](compose/backend.env.example) for persistent configuration.

**Model compatibility**

- Select a model that supports streaming and function tools. Prompt2App also requests token usage in streaming responses. Providers may omit some usage fields, including cached tokens.
- Models differ in supported API endpoints and sampling parameters. Chat Completions uses temperature 0.2, while reasoning models using Responses may reject temperature and use reasoning effort instead. Adjust the relevant Spring AI settings if a chosen model requires different options.
- Check the provider's model catalog for current pricing and capability support. Free endpoints can be rate limited or temporarily unavailable.

| Model | Isolated integration test |
| --- | --- |
| `particle-ai/particle-1:free` | Passed streaming, tool calling and usage reporting |
| `z-ai/glm-5.3:free` | Upstream HTTP 429 |
| `google/gemma-4-26b-a4b-it:free` | Upstream HTTP 429 |
| `recursive/flint-v1.1:free` | No completed response before the probe was stopped |

OpenAI's default Responses configuration was also verified to initialize correctly without a live paid request.

## Local architecture

[Interactive architecture and system flows](https://shubhgaur37.github.io/Prompt2App/) · [Research motivation and roadmap](https://github.com/shubhgaur37/Prompt2App/blob/dev/README.md#research-motivation)

Docker Compose runs the React frontend, PostgreSQL and MinIO. Kind runs Spring Boot, Redis, the reverse proxy and two warm preview pods. Spring Boot uses a namespace-scoped ServiceAccount to manage the pods. The preview syncer has its own read-only MinIO account. The browser communicates with the backend and project previews through the forwarded ports.

The observability services remain optional in `compose/observability-compose.yaml`. When the startup script receives `--observability`, it starts the collectors before deploying Spring Boot and provisions Grafana after the database tables are available.

## Local monitoring

When developing with Spring Boot directly on your machine, start PostgreSQL and the preview infrastructure first. After the backend has created its database tables, run the following command.

```bash
./scripts/setup-observability.sh
```

Both startup paths create an ignored `compose/grafana.env` file, grant Grafana read access to selected usage statistics and provision the same dashboards. Open [Grafana](http://localhost:3000) and sign in with `admin` / `admin` on a fresh local installation. The Prompt2App dashboard folder contains application health, deployment performance, AI usage and generation reliability dashboards. Data sources and dashboards are automatically provisioned from `compose/observability/grafana/`.

When Spring Boot runs in Kind, the startup script configures its tracing flag and `http://host.docker.internal:4318/v1/traces` OTLP endpoint using a Kubernetes ConfigMap. Prometheus scrapes Actuator through the management port-forward on 8081. The script also follows the backend container's stdout through `kubectl logs` and appends it to `logs/prompt2app-kind.log`. Alloy tails this file alongside the local JVM's Logback file. The same service label and trace IDs make the existing Grafana log and trace links work in either mode. Keep the startup script running to maintain the forwards and log follower.

The startup script checks for conflicting API and preview ports before starting and restarts pods in existing backend and proxy Deployments to load their new configuration. The observability setup recreates its Grafana container to reload provisioning while retaining its data volume.

To investigate a generation, open the [AI usage dashboard](http://localhost:3000/d/prompt2app-ai-usage) and click a Trace ID in the invocation table. In Tempo, the log icon beside a span opens its related Loki logs. Expanding a log line shows an Open trace link back to Tempo.

## Build the images locally

The startup script builds all three images automatically. To build them manually from the sibling checkouts:

```bash
cd ../Prompt2AppFrontend
npm ci
VITE_API_BASE_URL=http://localhost:8080 VITE_PREVIEW_DOMAIN=localhost npm run build
docker build -t prompt2app-frontend:local .
cd ../Prompt2App
./mvnw --batch-mode -DskipTests package
docker build -t prompt2app-backend:local .
docker build -t preview-reverse-proxy:latest proxy
./scripts/start-local.sh --skip-build
```

For production, a GKE deployment with CI/CD and independently published images or hosted frontend remains planned.

See [learnings/README.md](learnings/README.md) for the implementation history, design decisions and verification details.
