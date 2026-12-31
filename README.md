# Prompt2App

Turn a chat prompt into a React app with a live Kubernetes preview.

[Demo](#demo) · [Run locally](#run-locally) · [Architecture](#architecture) · [Research scope](#research-scope) · [References](#references)

## Demo

<!-- Embed the demo video here. -->

> Build a counter with increment, decrement and reset buttons. Show the last five values below the counter.

Watch the editor stream file changes, then try the buttons in the preview. Ask for an undo button to see how Prompt2App updates an existing project.

## Run locally

**Dependencies**

- Docker Desktop with Docker Compose, Kind (tested with `v0.33.0`) and kubectl.
- JDK 21 and Node.js 22 with npm. The repository includes the Maven wrapper.
- Bash, curl and OpenSSL. On Windows, use WSL 2 with [Docker Desktop integration](https://docs.docker.com/desktop/features/wsl/) enabled.
- An OpenAI API key.

**Start the stack**

- Start Docker Desktop. The React editor is a separate repository. Obtain the editor source and place the checkout at `../Prompt2AppFrontend` relative to this repository, or set `PROMPT2APP_FRONTEND_DIR` to its absolute path. The editor source must be published separately for a public source-based setup.
- From the backend directory, run the startup script.

  ```bash
  ./scripts/start-local.sh
  ```

- OpenAI Responses is the default. The first run creates Git-ignored settings under `compose/`. If the script exits at the key check, fill in `OPENAI_API_KEY` in `compose/backend.env` and run it again.
- Keep the terminal open for the port-forwards. Once [backend health](http://localhost:8081/actuator/health) reports `UP`, open the [editor](http://localhost:5173), sign up and create a project.
- Send the [demo prompt](#demo). A successful build opens the preview. **Run Preview** reopens an expired preview from saved files.

### Run the backend from IntelliJ

Use this mode when developing Spring Boot locally.

```bash
./scripts/start-local.sh --local-backend
# With the optional monitoring stack:
./scripts/start-local.sh --local-backend --observability
```

1. Close the previous startup script with **Ctrl+C** and stop any running IDE backend before switching modes.
2. Run one of the commands above. It starts Docker Compose and Kind with Redis, the preview pool and reverse proxy. An existing Kubernetes backend is scaled to zero to avoid two instances sharing the same development environment.
3. Run the Spring Boot main class from IntelliJ using Java 21 and the repository root as the working directory. Spring reads credentials from the ignored Compose files and Fabric8 uses the selected Kind kubeconfig context.
4. Set `PROMPT2APP_NAMESPACE` to the namespace printed by the startup script if you use a custom namespace. Set `OTLP_TRACING_ENABLED=false` when monitoring is disabled. With monitoring enabled, set `OTLP_TRACING_ENABLED=true` and `MANAGEMENT_ADDRESS=0.0.0.0` in the IDE environment for Docker-based Prometheus to reach Actuator.
5. When the backend is healthy, open the editor at [localhost:5173](http://localhost:5173). Keep the startup script running for the Redis and reverse proxy port-forwards. Grafana is provisioned after Spring Boot creates its database tables.

You can reuse the frontend and proxy images with `--local-backend --skip-build`. To return to the fully containerized setup, stop the IDE backend, close the startup script and run `./scripts/start-local.sh` again.

| Component | Full stack | Local backend |
| --- | --- | --- |
| Spring Boot | Kind | IntelliJ or Maven on host |
| Redis | Kind | Kind via localhost:6379 |
| Preview pool and reverse proxy | Kind | Kind |
| Frontend, PostgreSQL, MinIO | Docker Compose | Docker Compose |
| Optional observability | Docker Compose | Docker Compose |

<details>
<summary><strong>Startup order, settings and ports</strong></summary>

1. [The startup script](scripts/start-local.sh) packages the backend, compiles the editor and builds three Docker images.
2. [Docker Compose](compose/compose.yaml) starts Nginx, PostgreSQL and MinIO. The script creates or reuses the local Kind cluster and loads the backend and proxy images.
3. [Preview setup](scripts/setup-preview-access.sh) seeds the React starter, creates a read-only MinIO account for the syncer, applies network policies and waits for Redis and the idle pod pool.
4. With `--observability`, collectors start before Spring Boot. The script deploys the backend and proxy, waits for readiness, then provisions Grafana once the database tables exist.
5. The script forwards the API, management and proxy ports. Starting again rolls out existing backend and proxy deployments to pick up new settings.

| Local address | Service |
| --- | --- |
| [localhost:5173](http://localhost:5173) | React editor served by Nginx |
| [localhost:8080](http://localhost:8080) | Spring Boot API |
| [localhost:8081/actuator/health](http://localhost:8081/actuator/health) | Backend health |
| `project-<id>.localhost:8090` | Live preview for one project |
| [localhost:9001](http://localhost:9001) | MinIO console |
| [localhost:3000](http://localhost:3000) | Grafana with monitoring enabled |

The script generates and reuses these Git-ignored files.

| File | Contents |
| --- | --- |
| `compose/local.env` | Local namespace, defaulting to `prompt2app-dev-namespace` |
| `compose/backend.env` | Model settings, JWT signing key and optional Stripe credentials |
| `compose/minio.env` | Backend and preview reader credentials |
| `compose/grafana.env` | Database reader password for optional monitoring |

Set `PROMPT2APP_NAMESPACE` in the shell to override the namespace for a run. The backend reads the namespace from its pod metadata.

</details>

<details>
<summary><strong>Restart or stop the local stack</strong></summary>

Use `./scripts/start-local.sh --skip-build` to reuse existing images. Omit the flag after changing application code. Both backend modes accept `--observability` and `--skip-build` (when their required images already exist).

Press **Ctrl+C** to close the port-forwards and optional log follower. The containers keep running. To stop the default local stack while retaining its volumes, run the following commands.

```bash
docker compose -f compose/compose.yaml -f compose/observability-compose.yaml stop
docker stop prompt2app-execution-control-plane
```

</details>

<details>
<summary><strong>Share prebuilt images</strong></summary>

The local stack expects `prompt2app-backend:local`, `prompt2app-frontend:local` and `preview-reverse-proxy:latest`. To share a verified build, tag each image with your registry account and version. For example, publish the backend with these commands.

```bash
docker tag prompt2app-backend:local YOUR_DOCKER_HUB_USER/prompt2app-backend:v1
docker push YOUR_DOCKER_HUB_USER/prompt2app-backend:v1
```

Repeat for the editor and proxy. Other developers can pull compatible images, tag them with the expected local names and start with `--skip-build`.

</details>

## Introduction

Prompt2App starts each project from a React template. Spring AI gives the model a file tree and a tool to read individual files. You can follow the edits in chat, share the project with collaborators and download the source as a ZIP.

When the model edits files, the backend saves them and checks the build. It can attempt one automatic repair before the stream ends. If an error appears later in the browser, **Fix issues** starts a new request with the collected errors.

## Architecture

[**Open the interactive 3D architecture**](https://shubhgaur37.github.io/Prompt2App/) · [Explore the source map](https://shubhgaur37.github.io/Prompt2App/system.html)

[![The React editor calls Spring Boot for chat and the reverse proxy for previews. Both services use Redis and reach the project pod.](docs/diagrams/architecture-3d.png)](https://shubhgaur37.github.io/Prompt2App/)

Select a flow to highlight its arrows, then choose a numbered step or a service to narrow the view. **Auto repair** follows a failed build through its single retry. **Cleanup** explains expiry and pod deletion. **Monitor** shows the optional observability stack separately.

The browser uses two connections. Spring Boot streams chat and build progress on port `8080`. Once the preview is ready, the browser loads a project URL such as `http://project-1.localhost:8090`. The reverse proxy looks up that hostname in Redis and forwards the request to the right pod.

### Follow a request

<details open>
<summary><strong>Generation and automatic repair</strong> · When does chat trigger a build?</summary>

[![A prompt streams a reply. Saving file edits triggers deployment. One eligible failure can loop back to the model, while a second failure ends the request.](docs/diagrams/generation.svg)](https://shubhgaur37.github.io/Prompt2App/generation.html)

`POST /api/chat/stream` keeps one server-sent event stream open through generation, saving and deployment. The model can request existing files with `Read_Files`. A chat-only answer finishes after saving.

If dependency installation, TypeScript or the build exits with code 1–127, the backend can send diagnostics back to the model **once**. The repair reuses the generation ID and appends events to the same assistant message. If the repair produces no edits or the next build fails, the user can still read the saved chat and diagnostics.

Browser errors follow a separate path. **Fix issues** sends the collected runtime errors together as a new generation.

[Interactive generation flow](https://shubhgaur37.github.io/Prompt2App/generation.html) · [Repair rules](src/main/java/com/Shubh/Projects/Prompt2App/service/BuildErrorResolverService.java) · [Streaming details](learnings/README.md#phase-23)

</details>

<details>
<summary><strong>Deployment</strong> · How does a project get a preview?</summary>

[![Deployment takes a project lock, reuses a healthy pod or claims an idle one, builds the project and checks Vite before registering a route.](docs/diagrams/deployment.svg)](https://shubhgaur37.github.io/Prompt2App/deployment.html)

Automatic deployment and **Run Preview** use the same project lock. A competing manual deployment receives HTTP 409. Kubernetes maintains **two idle pods** and replaces each one as it is claimed.

The syncer copies files from MinIO into the runner’s workspace. The runner installs dependencies when the saved package hash or installed modules are missing, or when `package.json` changes. It runs `tsc --noEmit` and `pnpm run build`. Spring Boot waits for Vite to respond before registering the route and returning the preview URL.

[Interactive deployment flow](https://shubhgaur37.github.io/Prompt2App/deployment.html) · [Deployment service](src/main/java/com/Shubh/Projects/Prompt2App/service/impl/KubernetesDeploymentService.java) · [Warm pool](k8s/dev/preview-pods.yml)

</details>

<details>
<summary><strong>Preview lifecycle</strong> · What happens when a tab sits idle?</summary>

[![Activity renews a route. After expiry, a redeployment can restore it before cleanup. A stopped pod or repeated connection refusals can also trigger cleanup.](docs/diagrams/previews.svg)](https://shubhgaur37.github.io/Prompt2App/previews.html)

The local route expires after **90 seconds** without reported activity. Opening or interacting with the preview renews a live route. The editor checks `GET /api/projects/{projectId}/preview/status` on open and every 10 seconds. These checks let viewers discover a preview or close an expired one without extending its lifetime.

The reaper scans assigned pods with a **60-second delay** between scans. A redeployment that gets the project lock first can reuse a healthy pod. If cleanup gets the lock, it rechecks the assignment, route and pod version before deleting. Deleting a project also uses this lock and removes its route immediately.

[Interactive lifecycle](https://shubhgaur37.github.io/Prompt2App/previews.html) · [Reaper](src/main/java/com/Shubh/Projects/Prompt2App/service/impl/PodReaperService.java) · [Routing and activity](proxy/index.js)

</details>

### Monitoring

Start with `./scripts/start-local.sh --observability` to provision [Grafana](http://localhost:3000). A fresh local installation uses `admin` for both username and password.

| Question | Dashboard |
| --- | --- |
| Which HTTP requests are slow? | [Application health](http://localhost:3000/d/prompt2app-health) |
| Which build stage took the most time? | [Deployment performance](http://localhost:3000/d/prompt2app-deployment) |
| Which model calls used the most tokens? | [AI usage](http://localhost:3000/d/prompt2app-ai-usage) |
| How often does a generation need repair? | [Generation reliability](http://localhost:3000/d/prompt2app-generation-reliability) |

<details>
<summary><strong>Trace a generation from a dashboard to its logs</strong></summary>

[![Prometheus scrapes Actuator, Alloy forwards logs to Loki and traces to Tempo, and Grafana reads these stores alongside PostgreSQL usage data.](docs/diagrams/monitoring.svg)](https://shubhgaur37.github.io/Prompt2App/monitoring.html)

In **AI usage**, find **Investigate individual LLM calls** and select a **Trace ID**. Tempo shows the request timeline. Choose the log icon beside a span to search Loki for matching entries. **Open trace** on a matching log line takes you back to Tempo.

Prometheus scrapes Actuator every 15 seconds. The startup script follows backend pod output into `logs/prompt2app-kind.log`. Alloy reads that file and forwards application logs to Loki. Spring Boot sends spans to Alloy over OTLP, and Alloy batches them for Tempo. Grafana reads selected usage columns through a read-only PostgreSQL role.

For a backend running directly on your machine, run `./scripts/setup-observability.sh` after Spring Boot creates the database tables. Alloy also reads the local JVM log at `logs/prompt2app.log`.

[Interactive monitoring flow](https://shubhgaur37.github.io/Prompt2App/monitoring.html) · [Dashboard definitions](compose/observability/grafana/dashboards) · [Metric calculations](learnings/README.md#custom-generation-metrics)

</details>

## Research scope

Prompt2App records individual model calls in PostgreSQL and aggregates operational metrics in Prometheus. A generation ID groups calls from one user request, including tool rounds and automatic repair.

| Research question | Signals to compare |
| --- | --- |
| How often does generated code build on the first try? | First-pass successes, successful repairs and final build failures |
| How much extra work does repair require? | Model calls and input/output tokens per generation, grouped by outcome |
| Do repeated file reads increase latency? | Repeated read batches, tool duration and end-to-end generation time |
| Does prompt reuse reduce time to first text? | Provider-reported cached input tokens, eligible input tokens and first-text latency |

Cache counts describe what the provider reports. Measuring internal key/value cache behavior would require inference-server telemetry. Reproducible comparisons also need a fixed task set and consistent model settings.

## References

- [Lovable](https://lovable.dev/) inspired the chat and live preview workflow.
- [Archify](https://github.com/tt-a1i/archify) generated the interactive source map and flowcharts.
- [Spring AI](https://docs.spring.io/spring-ai/reference/) covers chat clients, advisors and tool calling.
- [Kind](https://kind.sigs.k8s.io/) runs the local Kubernetes cluster in Docker.
- [Implementation guide](learnings/README.md) documents the project’s design decisions, concurrency scenarios and testing notes.
