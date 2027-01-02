# Prompt2App

**An AI-powered application builder with live Kubernetes previews and an experimental platform for studying reliable, resource-efficient coding agents.**

Prompt2App turns natural-language requests into React applications, validates generated code, attempts automatic build repair, and serves working previews in isolated project environments. Its observability stack makes it possible to investigate the model calls, tool executions and deployment stages behind each generation.

Built with Spring Boot, Spring AI, React, Kubernetes, Redis, PostgreSQL and MinIO.

[Demo](#demo) · [Run locally](#run-locally) · [Features](#features) · [Architecture](#architecture) · [Research](#research-motivation) · [Future work](#future-work)

## Demo

<!-- Embed the demo video here. -->

> Build a counter with increment, decrement and reset buttons. Show the last five values below the counter.

Watch the editor stream file changes, then try the buttons in the preview. Ask for an undo button to see how Prompt2App updates an existing project.

## Run locally

**Dependencies**

- Docker Desktop with Docker Compose, Kind (tested with `v0.33.0`) and kubectl.
- JDK 21 and Node.js 22 with npm. The repository includes the Maven wrapper.
- Bash, curl and OpenSSL. On Windows, use WSL 2 with [Docker Desktop integration](https://docs.docker.com/desktop/features/wsl/) enabled.
- An OpenAI or OpenRouter API key.

**Start the stack**

- Start Docker Desktop.
- Clone the backend and frontend repositories into the same parent directory, then enter the backend checkout.

  ```bash
  git clone --branch dev https://github.com/shubhgaur37/Prompt2App.git
  git clone --branch dev https://github.com/shubhgaur37/Prompt2AppFrontend.git
  cd Prompt2App
  ```

  The startup script finds the sibling `Prompt2AppFrontend` checkout automatically. If you use a different location, set `PROMPT2APP_FRONTEND_DIR` to its absolute path.
- From the backend directory, run the startup script. For OpenRouter, use the command in the expandable section below.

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
2. Run one of the commands above. It starts Docker Compose and Kind with Redis, the preview pool and reverse proxy. An existing Kubernetes backend is scaled to zero before starting the local JVM.
3. Run the Spring Boot main class from IntelliJ using Java 21 and the repository root as the working directory. Spring reads credentials from the ignored Compose files and Fabric8 uses the selected Kind kubeconfig context.
4. Set `PROMPT2APP_NAMESPACE` to the namespace printed by the startup script if you use a custom namespace. Set `OTLP_TRACING_ENABLED=false` when monitoring is disabled. With monitoring enabled, set `OTLP_TRACING_ENABLED=true` and `MANAGEMENT_ADDRESS=0.0.0.0` in the IDE environment for Docker-based Prometheus to reach Actuator.
5. When the backend is healthy, open the editor at [localhost:5173](http://localhost:5173). Keep the startup script running for the Redis and reverse proxy port-forwards. Grafana is provisioned after Spring Boot creates its database tables.

**Why scale the backend to zero?**

Both Spring Boot instances would use the same PostgreSQL database, Redis routes and locks, MinIO files, and Kubernetes preview pool. Each would also run its own scheduled PodReaper job. The project locks coordinate competing operations, but running two copies during local development adds unnecessary contention and makes requests, logs and debugging harder to follow.

Scaling to zero tells Kubernetes to terminate the backend pod while retaining its Deployment configuration. The local JVM then becomes the only backend instance. Redis, the reverse proxy, the preview pool and persistent data remain available. The full-stack startup command restores the backend Deployment to one replica.

When you change Spring Boot code in local-backend mode, rebuild and restart the IntelliJ backend. Keep the startup script running so Redis and the preview proxy remain reachable. You can reuse the frontend and proxy images with `--local-backend --skip-build` when their code has not changed. To return to the fully containerized setup, stop the IDE backend, close the startup script and run `./scripts/start-local.sh` again.

| Component | Full stack | Local backend |
| --- | --- | --- |
| Spring Boot | Kind | IntelliJ or Maven on host |
| Redis | Kind | Kind via localhost:6379 |
| Preview pool and reverse proxy | Kind | Kind |
| Frontend, PostgreSQL, MinIO | Docker Compose | Docker Compose |
| Optional observability | Docker Compose | Docker Compose |

<details>
<summary><strong>Use OpenRouter instead</strong></summary>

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

</details>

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

Use `./scripts/start-local.sh --skip-build` to reuse existing images. Both backend modes accept `--observability` and `--skip-build` when their required images already exist. Whether a rebuild is required depends on which component changed.

| Changes made | What to do |
| --- | --- |
| Spring Boot code in IntelliJ mode (`--local-backend`) | Rebuild and restart the IDE backend. Leave the startup script running. |
| Spring Boot code or backend Dockerfile in full-stack mode | Restart the startup script without `--skip-build` to build and load the updated backend image. |
| Editor frontend or its Dockerfile | Restart the startup script without `--skip-build` to compile the frontend and rebuild its image. |
| Reverse proxy code or its Dockerfile | Restart the startup script without `--skip-build` to build and load the updated proxy image. |
| Kubernetes or Compose configuration only | Reapply or restart the affected services. Existing images can be reused if their contents have not changed. |
| Generated React project files | The normal MinIO synchronization and preview update flow handles these changes. No platform image rebuild is needed. |

When restarting the script, close the previous invocation with **Ctrl+C** and stop the IDE backend if it is running. Keep the same mode and observability flags for the new invocation.

Press **Ctrl+C** to close the port-forwards and optional log follower. The containers keep running. To stop the default local stack while retaining its volumes, run the following commands.

```bash
docker compose -f compose/compose.yaml -f compose/observability-compose.yaml stop
docker stop prompt2app-execution-control-plane
```

</details>

<details>
<summary><strong>Build the container images locally</strong></summary>

The startup script builds the images automatically. To build the frontend image manually, run these commands from the backend checkout with the editor cloned alongside it.

```bash
cd ../Prompt2AppFrontend
npm ci
VITE_API_BASE_URL=http://localhost:8080 VITE_PREVIEW_DOMAIN=localhost npm run build
docker build -t prompt2app-frontend:local .
cd ../Prompt2App
```

The frontend Dockerfile copies the compiled `dist/` directory into an Nginx image. The local Compose service uses the tag `prompt2app-frontend:local`.

To prepare the other two local images from the backend repository, run:

```bash
./mvnw --batch-mode -DskipTests package
docker build -t prompt2app-backend:local .
docker build -t preview-reverse-proxy:latest proxy
```

You can then start the stack using `./scripts/start-local.sh --skip-build`. For IDE mode, the frontend and proxy images are sufficient.

</details>

## Features

| Capability | What Prompt2App supports |
| --- | --- |
| AI-assisted development | Streaming chat, file-tree context, selective file reads, iterative editing and saved conversation history. |
| Build and recovery | Dependency installation, TypeScript and build validation, one automatic repair attempt, and user-triggered repair for browser runtime errors. |
| Live previews | Kubernetes warm-pod allocation, Vite hot module replacement, Redis-based routing, inactivity expiry and scheduled cleanup. |
| Collaboration | JWT authentication, project sharing, role-based access and source code download as a ZIP. |
| Observability | Per-model-call usage records, application metrics, distributed traces, correlated logs and provisioned Grafana dashboards. |
| Reproducibility | Scripted local startup with Docker Compose, Kind and optional observability. |

The [implementation guide](learnings/README.md) covers design decisions, failure scenarios and testing evidence in more detail.

## Architecture

The current backend is a Spring Boot modular monolith. Kubernetes manages preview execution, Redis coordinates project operations, and persistent storage is independent of the preview pods. This keeps the local deployment manageable while leaving clear boundaries for future service extraction.

[**Open the interactive 3D architecture**](https://shubhgaur37.github.io/Prompt2App/) · [Explore the source map](https://shubhgaur37.github.io/Prompt2App/system.html)

[![The React editor calls Spring Boot for chat and the reverse proxy for previews. Both services use Redis and reach the project pod.](docs/diagrams/architecture-3d.png)](https://shubhgaur37.github.io/Prompt2App/)

Select a flow to highlight its arrows, then choose a numbered step or a service to narrow the view. **Auto repair** follows a failed build through its single retry. **Cleanup** explains expiry and pod deletion. **Monitor** shows the optional observability stack separately.

The browser uses two connections. Spring Boot streams chat and build progress on port `8080`. Once the preview is ready, the browser loads a project URL such as `http://project-1.localhost:8090`. The reverse proxy looks up that hostname in Redis and forwards the request to the right pod.

### Component responsibilities

| Layer | Components | Responsibility |
| --- | --- | --- |
| Client | React, Nginx | Chat, project management, code viewing and preview controls. |
| Application | Spring Boot, Spring AI | Authorization, generation, tool execution, persistence, build orchestration and preview lifecycle. |
| Execution | Kind, Kubernetes, Vite | Claim isolated preview pods, validate code and serve the development app. |
| Coordination | Redis, Node.js reverse proxy | Project locks, expiring routes, lifecycle streams and preview traffic forwarding. |
| Persistence | PostgreSQL, MinIO | Project metadata, membership, chat history and usage records in PostgreSQL, source objects in MinIO. |
| Observability | Micrometer, Prometheus, Alloy, Loki, Tempo, Grafana | Application metrics, logs, traces and usage analysis. |

### Follow a request

<details open>
<summary><strong>Generation and automatic repair</strong> · When does chat trigger a build?</summary>

[![Prompt context enters the model and tool loop. Saving file edits triggers deployment. Each failure streams diagnostics, and one eligible error can trigger repair.](docs/diagrams/generation.svg)](https://shubhgaur37.github.io/Prompt2App/generation.html)

`POST /api/chat/stream` keeps one server-sent event stream open through generation, saving and deployment. The model can request existing files with `Read_Files`. Spring AI appends each assistant tool call and its tool result to the next `ChatClientRequest`. The file tree and optional build diagnostics are added once per attempt, while telemetry observes every model call. A chat-only answer finishes after saving.

[Interactive request and response sequence with advisor ordering](https://shubhgaur37.github.io/Prompt2App/advisor-chain.html) · [Static advisor sequence](docs/diagrams/advisor-chain.svg)

If dependency installation, TypeScript or the build exits with code 1–127, the backend can send diagnostics back to the model **once**. The repair reuses the generation ID and appends events to the same assistant message. Every failed deployment saves and streams its diagnostics immediately. The frontend receives the final `build-failed` event if the error is ineligible for repair, the single retry fails, or the repair produces no edits.

Browser errors follow a separate path. **Fix issues** sends the collected runtime errors together as a new generation.

[Interactive generation flow](https://shubhgaur37.github.io/Prompt2App/generation.html) · [Repair rules](src/main/java/com/Shubh/Projects/Prompt2App/service/BuildErrorResolverService.java) · [Streaming details](learnings/README.md#phase-23)

</details>

<details>
<summary><strong>Deployment</strong> · How does a project get a preview?</summary>

[![Deployment takes a project lock, reuses a healthy pod or claims an idle one, builds the project and checks Vite before registering a route.](docs/diagrams/deployment.svg)](https://shubhgaur37.github.io/Prompt2App/deployment.html)

Automatic deployment, **Run Preview**, dependency refresh, project deletion and the PodReaper share the same Redis project lock. Project busy means another operation holds the lock or the current operation lost ownership. Manual callers receive HTTP 409, and automatic deployment reports the conflict via SSE without an LLM repair. Kubernetes maintains **two idle pods** and replaces each one as it is claimed.

The syncer copies files from MinIO into the runner’s workspace. The runner installs dependencies when the saved package hash or installed modules are missing, or when `package.json` changes. It runs `tsc --noEmit` and `pnpm run build`. Spring Boot waits for Vite to respond before registering the route and returning the preview URL. If readiness times out after 30 seconds, the backend reads the last 80 lines of `/app/dev.log`, reports the diagnostics and ends automatic deployment without repair. Manual deployment failures return an HTTP error.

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

## Research motivation

Coding agents can produce convincing responses while generating code that fails to compile or does not satisfy a task. They can also spend additional inference on repeated tool calls, large contexts and unsuccessful repair attempts. Prompt2App is designed to make these trade-offs measurable through an application that generates, builds and serves real projects.

The research objective is to investigate how agent design and context management affect **generation reliability, inference efficiency and end-to-end latency**.

### What can be measured today?

Prompt2App records individual model calls in PostgreSQL and aggregates operational metrics in Prometheus. A generation ID groups calls from one user request, including tool rounds and automatic repair. Trace IDs allow individual execution records to be investigated alongside application spans and logs.

| Research question | Signals to compare |
| --- | --- |
| How reliable is generated code? | First-pass build success, successful repairs, exhausted repairs and generation failures. |
| What does automatic repair cost? | Extra model calls, input/output tokens and time to reach a working preview. |
| How efficient is tool use? | Tool duration, repeated file-read batches and model invocations per generation. |
| Does context reuse improve inference efficiency? | Provider-reported cached input tokens and time to first text. |
| Where is the end-to-end latency spent? | Model execution, file persistence, deployment-stage timings and repair duration. |

Provider-reported cache counts measure reported token reuse. Internal KV-cache behavior would require inference-server telemetry. Build success is a useful automated reliability signal, while functional correctness requires task-specific tests.

### Planned experimental methodology

- Create a versioned benchmark of generation and editing tasks, including dependency changes and deliberately introduced build errors.
- Run each task multiple times with fixed model settings and equivalent starting files.
- Compare context strategies, file-read policies and automatic repair budgets using the same benchmark.
- Report success rates, token consumption, repeated tool calls, latency distributions and cost per successful task.
- Export execution-level datasets containing model, generation ID, invocation order, tool activity, build outcome and timing for reproducible statistical analysis.

These experiments are planned. The existing dashboards and usage records provide the foundation for collecting results.

## Future work

### Distributed architecture

The current modular monolith is the baseline for future experiments with distributed execution. The proposed evolution is to extract the generation and preview-management workloads into independently scalable services while retaining a unified client-facing API.

| Planned improvement | Motivation |
| --- | --- |
| Separate generation workers | Scale LLM and tool workloads independently of HTTP requests and preview management. |
| Dedicated build and preview service | Isolate pod orchestration, build verification, route management and cleanup. |
| Durable asynchronous jobs | Use a queue or stream with explicit job states, acknowledgements and bounded retries so work can recover from worker restarts. |
| Reliable event delivery | Preserve generation IDs and event ordering across services. Use idempotent consumers and durable state transitions to handle retries and duplicate deliveries. |
| Production deployment | Target GKE with CI/CD, published container images or a separately hosted frontend, managed credentials, resource limits, authenticated preview access and health-based scaling. |

One research direction is to compare the existing monolith and a distributed implementation under concurrent generation workloads, measuring queueing delay, throughput, failure recovery and operational cost. Service separation and production deployment remain future work.

### Agent reliability and efficiency

- Experiment with context compaction, selective retrieval and detection of redundant tool calls.
- Evaluate repair strategies against both build checks and functional tests.
- Study token-aware scheduling and model selection under different budget and latency constraints.
- Extend the current telemetry into a reproducible generation-level and tool-level research dataset.

### Product and platform

- Add user-facing usage dashboards, subscription management and token-limit enforcement.
- Introduce chat memory with explicit context limits.
- Strengthen preview access controls and isolation for multi-tenant production use.
- Expand automated integration and concurrency tests for generation, deployment and cleanup.

## References

- [Lovable](https://lovable.dev/) inspired the chat and live preview workflow.
- [Archify](https://github.com/tt-a1i/archify) generated the interactive source map and flowcharts.
- [Spring AI](https://docs.spring.io/spring-ai/reference/) covers chat clients, advisors and tool calling.
- [Kind](https://kind.sigs.k8s.io/) runs the local Kubernetes cluster in Docker.
- [Implementation guide](learnings/README.md) documents the project’s design decisions, concurrency scenarios and testing notes.
