# Prompt2App learnings

How a Spring Boot project API grew into a service that creates React projects, reads their source files and streams edits back to the user.

**Snapshot** · 165 commits through `b9df71f` · 13 March – 29 December 2026, by Git author date. Follow-up testing and observability changes from 30 December are included in the later phases.
The [commit ledger](history.md) lists the commits in order. Follow [one model request](#phase-11), [how we measure usage](#phase-16), and [how we deploy a preview safely](#phase-18).

## Reading map

| Phase | What changed | Commits |
| --- | --- | ---: |
| [1 · API foundations](#phase-1) | From entities and DTOs to a working project persistence layer | 1–12 |
| [2 · Membership](#phase-2) | Represent ownership once and create the owner atomically | 13–28 |
| [3 · Authorization](#phase-3) | Resolve the user from JWT and authorize each operation | 29–34 |
| [4 · Billing](#phase-4) | Convert Stripe events into subscription state and project limits | 35–67 |
| [5 · Streaming](#phase-5) | Turn a prompt into an SSE stream and parse complete files | 68–78 |
| [6 · Storage](#phase-6) | Save metadata in PostgreSQL and content in MinIO | 79–92 |
| [7 · Project initialization](#phase-7) | Seed a React starter and account for soft deletion | 93–101 |
| [8 · File tools](#phase-8) | Give the model paths first and file contents on demand | 102–109, 150, 154 |
| [9 · Tool loop](#phase-9) | Resolve the provider 400 and stop losing tool results | 110–113 |
| [10 · Prompt engineering](#phase-10) | Choose the workflow by user intent and connect progress to chat events | 114–116 |
| [11 · Advisor order, caching and chat persistence](#phase-11) | Trace one file read through two model calls and save ordered events | 117–123 |
| [12 · Streaming and database diagnostics](#phase-12) | Trace two timeouts, interpret cache metrics and verify JDBC batching | 124–126 |
| [13 · Personal chat history](#phase-13) | Authorize project access, isolate each session and load ordered events | 127–128 |
| [14 · How long did we wait for a reply?](#phase-14) | Measure the first text chunk and show the timing first in chat history | 129–130 |
| [15 · Following concurrent requests](#phase-15) | See how requests stay separate and when to use a trace ID or generation ID | 131–133 |
| [16 · Telemetry and token usage](#phase-16) | Track usage per model call and understand cache reads and generation IDs | 134–142, 155–157 |
| [17 · Kubernetes preview infrastructure](#phase-17) | Run the React app using a warm pod, MinIO, Redis and a reverse proxy | 143–145, 152, 158 |
| [18 · Reliable deployment and build verification](#phase-18) | Claim pods safely, capture command errors and check Vite readiness | 148 |
| [19 · Frontend requests and CORS](#phase-19) | Understand origins, preflight requests and the Vite development proxy | 146, 161 |
| [20 · Stream completion and preview](#phase-20) | Render streamed events live and confirm persistence before deployment | 147, frontend changes |
| [21 · Runtime errors inside the preview](#phase-21) | Collect browser errors and send them together for repair | 149, 151, 153, frontend changes |
| [22 · Updating dependencies in a running preview](#phase-22) | Detect package.json changes, install only when necessary and reload Vite | 148 |
| [23 · Automatic build and repair](#phase-23) | Verify deployment and repair once before completing the stream | 158–160, 162–165 |
| [24 · Preview inactivity and pod reaping](#phase-24) | Expire unused previews, clean up pods safely and notify the frontend | Follow-up changes |
| [25 · Testing and fixing critical flows](#phase-25) | Verify real user flows and close the three UI findings | Follow-up changes |
| [26 · Application observability](#phase-26) | Collect application metrics, logs and traces using the existing stack | Follow-up changes |
| [27 · Reproducible local setup](#phase-27) | Build local images and automate the Compose and Kind startup | Follow-up changes |

For debugging, jump to [the HTTP 200 incident](#why-postman-showed-http-200-while-spring-security-logged-access-denied), [the repeated read](#why-the-same-file-was-read-again) or [the end-to-end exercise](#end-to-end-exercise). The [testing plan](testing-plan.md) is the repeatable checklist. The [live testing report](live-testing-results.md) records actual results and screenshots.

## One project through the system

The examples follow user **7**, project **101** and **src/App.tsx**. These are illustrative IDs. An HTTP request, a model invocation and a file write have different lifetimes.

```mermaid
sequenceDiagram
    participant U as Client
    participant A as Spring API
    participant D as PostgreSQL
    participant S as MinIO
    participant M as Model
    participant K as Preview pod
    U->>A: Create project
    A->>D: Check quota and save project plus owner
    loop Each starter file
        A->>D: Flush file metadata
        A->>S: Copy starter object to project key
    end
    A-->>U: Project 101 after commit
    U->>A: Stream an edit for project 101
    A->>D: Check edit permission and load file tree
    A->>M: System prompt, paths and user request
    opt Model needs source
        M-->>A: Read_Files for src/App.tsx
        A->>D: Resolve key in active project
        A->>S: Read object
        A->>M: Conversation including tool call and result
    end
    M-->>A: Generated text chunks
    A-->>U: SSE chunks
    Note over A,U: Model finishes; SSE stays open during persistence
    A->>S: Worker uploads generated content
    A->>D: Save file metadata and chat events
    opt Generated file edits
        A->>K: Sync, install if needed, check build
        opt Repairable build failure
            A->>M: Automatic repair (at most once)
            A->>S: Save corrected files
            A->>K: Build again
        end
        A-->>U: Preview URL or final build error
    end
    A-->>U: Complete SSE
    U->>A: Fetch chat history once
    A->>D: Load saved messages and events
    A-->>U: Confirm turn and load available preview
```

## Phase 1

### March – 18 June · Establish the API contract

`88cc08c` introduced Spring Boot. `da51aa3` described projects, users, files, chats, billing and usage as entities. `20bcd9f` added controllers, request/response records and service contracts. A controller existing in March did not establish that its backing service persisted anything. Database configuration, service skeletons and MapStruct followed in June. `d226a9a` connected project operations to repositories and mappers.

```mermaid
flowchart LR
    A["JSON body"] --> B["Controller and request DTO"]
    B --> C["Service rules"]
    C --> D["Repository"]
    D --> E[("PostgreSQL")]
    D --> F["Entity"]
    F --> G["MapStruct response DTO"]
    G --> H["JSON response"]
```

**Demo.** Follow `{"name":"Portfolio"}` through [ProjectController](../src/main/java/com/Shubh/Projects/Prompt2App/controller/ProjectController.java). The request supplies the name. The response can include the generated ID and timestamps. The mapper keeps the public response independent of relationships added to the entity later.

The binding correction in `c9a0534` and validation work in `d25aec2` solve different problems. `@RequestBody` binds JSON. `@Valid` triggers DTO constraints such as `@NotBlank`. Try a body containing only spaces for the name on an authenticated request. Expect validation to reject it before project creation.

## Phase 2

### 19–29 June · Who owns the project?

`84aa4fb` moved attention to service transactions. `81e98dc` and `8c376b6` made membership part of project creation. `58ea2ba` introduced the owner role and `3b5e49b` removed the redundant owner mapping on Project. A membership can now carry role, invitation time and acceptance time.

```mermaid
erDiagram
    USERS ||--o{ PROJECT_MEMBERS : joins
    PROJECTS ||--o{ PROJECT_MEMBERS : has
    PROJECT_MEMBERS {
        bigint project_id PK,FK
        bigint user_id PK,FK
        string role
        timestamp invited_at
        timestamp accepted_at
    }
```

| Project | User | Role | What the key permits |
| ---: | ---: | --- | --- |
| 101 | 7 | OWNER | First membership for this pair |
| 101 | 8 | VIEWER | Same project, different user |
| 102 | 7 | EDITOR | Same user, different project |

A second row for `(101, 7)` conflicts even if its role differs. The key alone does not restrict how many **different** users can be owners. [ProjectMember](../src/main/java/com/Shubh/Projects/Prompt2App/entity/ProjectMember.java) uses `@EmbeddedId` for the pair and `@MapsId("projectId")` to tie the association to that Java ID field. Each membership points to one project, while many memberships may share that project.

**Transaction exercise.** Imagine the insert of the owner membership fails after the project insert. An unchecked failure escaping the transactional service rolls both back. A flush issues pending SQL and may expose constraint violations early. The commit still happens at the transaction boundary. This distinction matters again in phase 7.

**Query lesson.** A member listing uses a fetch join when it needs the associated user. A project listing uses `EXISTS` to check membership without returning the member collection. The user index added in `b3295c0` helps the reverse lookup because the composite key starts with the project.

## Phase 3

### July · Authentication and project permissions

`d053975` introduced the JWT flow. `a7bdf49` narrowed the filter's catch block so an unrelated downstream failure could keep its original meaning. `cf9b5f0` moved user lookup to the security context. `98c07d2` added project permissions.

```mermaid
flowchart TD
    A["Bearer token"] --> B["JWTAuthFilter authenticates the request"]
    B --> C["AuthUtil supplies user 7"]
    C --> D["SecurityExpressions checks project 101"]
    D --> E{"Does the role grant EDIT?"}
    E -->|Yes| F["Start generation"]
    E -->|No| G["Reject before model invocation"]
```

**Demo.** Keep the same project ID and change the authenticated user from 7 to 8 in the membership example. Both can view files. Only the owner of these two users can start an edit. A caller cannot choose the acting user by changing the JSON body.

Read the actual [ProjectRole permission sets](../src/main/java/com/Shubh/Projects/Prompt2App/enums/ProjectRole.java) before assuming what a role means. Initially editors could delete projects. The current permissions reserve `DELETE` and `MANAGE_MEMBERS` for owners. The dashboard and workspace use `canDelete()` to show the Delete action only to owners. Phase 7 adds an active-project requirement to the shared role lookup.

The sharing dialog can invite another user as `OWNER`. Our backend already allows an owner to change another owner's role using `PATCH /api/projects/{projectId}/members/{memberId}` with a body such as `{"role":"VIEWER"}`. PATCH updates only the membership role. `DELETE` on the same member URL revokes access. Both operations block an owner from changing or removing themselves. Previously, the frontend displayed every owner as a static label. We now show role controls for other owners and protect the signed-in owner's own row. We verified inviting, downgrading and removing a co-owner in Brave.

## Phase 4

### September – November · From checkout to a project quota

The September sequence introduced the Stripe SDK (`299e0d0`), a provider-facing `PaymentProcessor` abstraction (`cd0f31b`), persistent plans and Stripe price lookup, then checkout (`c75302b`). Webhook handling, mapping and subscription state changes followed through `46b1fb2`. November's `4792646` connected that state to project creation.

```mermaid
sequenceDiagram
    participant C as Client
    participant B as BillingController
    participant P as StripePaymentProcessor
    participant S as Stripe
    participant D as SubscriptionService
    C->>B: POST /api/payments/checkout
    B->>P: Create checkout session
    P->>S: Resolve customer and price, request session
    S-->>C: Checkout URL via the API
    S->>B: POST /webhooks/payments
    B->>P: Pass signed payload
    P->>P: Verify signature and interpret event
    P->>D: Apply subscription change
    C->>B: GET /api/me/subscription
    B->>D: Read local subscription state
```

The browser returning from checkout is a poor signal for granting access. The [payment processor](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/StripePaymentProcessor.java) verifies the webhook signature and dispatches provider events. The [subscription service](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/SubscriptionServiceImpl.java) owns the state transitions.

| Example input | Local behavior to trace |
| --- | --- |
| Checkout completes | Activation starts at `INCOMPLETE`. An existing gateway subscription ID is checked before creation. |
| Invoice is paid | Renew the period and promote eligible pending or past-due subscriptions to `ACTIVE`. |
| Payment fails | Follow the failure handler to `PAST_DUE`. |
| Subscription is updated or deleted | A scheduled cancellation and a terminated subscription are distinct. Deletion leads to `CANCELLED`. |

**Quota demo.** With no plan the limit is one owned project. Zero owned projects permits creation. One blocks it. Joining someone else's project as editor should leave the count unchanged. The current plan lookup includes `ACTIVE`, `TRIAL` and `PAST_DUE`. The initial owner count still counted deleted projects. Phase 7 explains the fix.

## Phase 5

### 14–15 December · Stream a response and recover complete files

`0c05659` added chat requests and the generation skeleton. `d338a96` introduced a prompt and regex matchers. `f826da3` repaired the JPA column mappings, `ac2fc7c` removed the component annotation from the prompt constants and `2eb3fb6` connected chat generation. The original [SSE incident record](#why-postman-showed-http-200-while-spring-security-logged-access-denied) was added in `0656e8f`.

**First startup failure.** Hibernate reported that a referenced `project_id` column did not exist on the target. The target determines the right name.

| Relationship | Local column | Referenced column |
| --- | --- | --- |
| Chat message → personal session | `chat_messages.project_id` | `chat_sessions.project_id` |
| Same composite foreign key | `chat_messages.user_id` | `chat_sessions.user_id` |
| File → project | `project_files.project_id` | `projects.id` |

`ChatSessionId` maps both columns explicitly. User 7 can have one session in project 101 and another in 102. User 8 gets a separate session in 101. Soft deletion leaves that pair reserved. The mapping establishes the constraint. The original session creation method was empty. The [phase 11 worker flow](#from-streamed-text-to-ordered-chat-events) uses the same pair to find or create a session.

**What the client receives.** [ChatController](../src/main/java/com/Shubh/Projects/Prompt2App/controller/ChatController.java) returns `Flux<ServerSentEvent<String>>`. The controller wraps each text chunk as an SSE item. A `ResponseEntity` could set HTTP headers or a status for the whole stream. It cannot set a new HTTP status for every emitted chunk.

```mermaid
flowchart LR
    A["ChatResponse chunk"] --> B{"Text available?"}
    B -->|No| C["mapNotNull skips this item"]
    B -->|Yes| D["Append exact text to StringBuilder"]
    D --> E["Emit to SSE client"]
    D -. "on normal completion" .-> F["Schedule parsing on boundedElastic"]
    F --> G["One Matcher scans complete file blocks"]
    G --> H["Save each file"]
```

**Demo 1 · A space is code.** For chunks `"return"`, `" "`, a metadata-only response and `"value;"`, the buffer must contain `return value;`. Dropping blank strings would produce `returnvalue;`. The mapper can return null to suppress an item with `mapNotNull`. The Flux itself continues. A separate `StringBuilder` is created per service call. The current single subscription serializes appends even when execution changes threads. Sharing the returned Flux across independent subscriptions would require revisiting that assumption.

**Demo 2 · A chunk can end halfway through a tag.** The original service reassembled the output before applying `FILE_PATTERN`. That pattern expected newlines after the opening tag and before the closing tag.

```xml
<message>Added a title.</message>
<file path="src/title.ts">
export const title = "Portfolio";
</file>
```

```java
Matcher matcher = AIPromptConfig.FILE_PATTERN.matcher(content);
while (matcher.find()) {
    String path = matcher.group(1);
    String source = matcher.group(2);
}
```

Group 1 is `src/title.ts`. Group 2 is the export statement. Creating another matcher between `find()` and `group()` loses the current match and can throw `No match found`. An incomplete block gives no match. The file service replaces complete objects, so an omitted section in the generated file would erase existing code.

**Three different completion signals.** HTTP 200 confirms headers went out. Reactor completion means the model stream finished normally. Successful persistence requires the separately scheduled worker to finish too. A worker failure does not reach the stream's `doOnError`. A late servlet denial has a different cause again. See the [timestamped trace](#evidence-from-the-incident).

## Phase 6

### 15–17 December · Persist generated files

The MinIO SDK (`4c1e3ef`) and client (`c44c963`) enabled the first upload path in `f4875d2`. File-tree DTOs and mapping followed. After auditing and container changes, `8bd8b9d` recorded successful uploads.

| Question | Where to look for project 101 |
| --- | --- |
| Which paths exist? | PostgreSQL `project_files` rows filtered by project |
| Who created or last edited a file? | Its metadata row and user references |
| Where is the content? | MinIO bucket `projects`, key `101/src/App.tsx` |
| Why is the console preview unavailable? | Check support for the extension and MIME type, then verify downloaded bytes |

**A byte-count demo.** In Java, `"é".length()` is 1 while `"é".getBytes(StandardCharsets.UTF_8).length` is 2. The upload passes the byte length to MinIO. A local extension mapping helps when the JDK cannot identify a source type. The returned MIME type describes the content and does not guarantee a console preview. The individual file-content API decodes UTF-8 text for the code editor. The ZIP download has its own byte-oriented path.

### How can users download the entire codebase?

The editor has a Download button which calls `GET /api/projects/{projectId}/download` with the same JWT used for reading individual files. `@PreAuthorize` checks view permission, so members with access to the source can download it. The ZIP contains the files tracked in PostgreSQL for the active project. For each file, the backend reads its original bytes directly from MinIO and places them under the stored relative path in a `ZipOutputStream`. For example, `3/src/App.tsx` becomes `src/App.tsx` inside `project-3.zip`. Raw bytes preserve binary assets as well as text. We reject archive paths that could escape the project directory when extracted.

The ZIP is completed in memory before the response is returned, so a failed file read cannot produce a successful response containing an incomplete archive. The browser receives `application/zip`, creates a temporary object URL from the Blob, starts the download and releases the object URL afterward. We export saved project files from storage, including the manifest, so installing dependencies locally only requires the normal project setup. The pod's installed `node_modules` and build caches are outside this archive. The button is disabled during a chat generation or another download. Large archives may need streamed or disk-backed ZIP creation later.

**Two async problems had different fixes.** The JWT filter override in `6560d07` covers servlet redispatch. The scheduled file worker has no guarantee of the same thread-local principal. After experiments with `AuditorAware`, `9ff8743` removed that configuration. Generation captures the authenticated user ID before streaming and passes it to the worker. [ProjectFileServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/ProjectFileServiceImpl.java) sets the creator only on insert and sets the editor and update time on every write. Overwriting the same MinIO key can leave all other database fields unchanged, so Hibernate might have no update to timestamp.

**Local infrastructure.** The original AIStor container reported a missing license and denied S3 operations. `9acb21f` changed the image. The current [Compose file](../compose/compose.yaml) uses named volumes for PostgreSQL and MinIO. A previous `./minio.license:/minio.license:ro` example was a read-only host bind mount. Its source had to exist relative to the Compose project base. With multiple files, `-f` selects the files and `--project-directory` can override the base. Use `docker compose -f compose/compose.yaml config --services` to check service names without printing resolved secrets.

## Phase 7

### 18 December · Start each project with a React template

The prompt moved to `llm` in `90a0958`. Bucket constants and lockfile rules followed. `470fad9` injected the current file tree into the model request. `d64b209` fixed active-project filtering and `e08426e` added template initialization. Once a starter exists, generation can focus on requested edits instead of recreating Vite configuration for every request.

The prompt describes React, strict TypeScript, Vite, pnpm, Tailwind, React Router, Motion, Lucide and Radix-style components. The project tree can evolve on every edit. Hardcoding starter paths in the prompt would become stale. The lockfile exclusion is a generation rule. It does not prevent a package manager from writing a lockfile during installation.

### Copy a nested starter file

```text
Source bucket      project-starters
Source key         prompt2app-react-starter-v1/src/main.tsx
Remove prefix      prompt2app-react-starter-v1/
Relative path      src/main.tsx
Destination bucket projects
Destination key    101/src/main.tsx
```

[ProjectServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/ProjectServiceImpl.java) lists objects recursively and copies each object server-side. Each metadata insert is flushed before the corresponding copy. An empty listing fails creation. A failure on the third copy can roll back the project, membership and metadata while leaving the first two objects in MinIO. No automatic cleanup is implemented. Generated edits in phase 6 use the opposite write order, uploading the content before saving metadata.

**Fixed in `c767ffa`.** Restoring `substring` corrects new project keys. Existing objects retain their old keys. The original copy in `e08426e` used `substring`. In `d7def0f` it changed to `replaceFirst(REACT_TEMPLATE + "/", "")`. The [prefix constant](../src/main/java/com/Shubh/Projects/Prompt2App/config/StorageConfig.java) already ends in a slash. This JShell example reproduces why a normal source key retains the template directory.

```java
String prefix = "prompt2app-react-starter-v1/";
String key = prefix + "src/main.tsx";
key.replaceFirst(prefix + "/", "")   // "prompt2app-react-starter-v1/src/main.tsx"
key.substring(prefix.length())       // "src/main.tsx" after verifying the prefix
```

Check a newly created project's paths before debugging the LLM. A successful copy can still write the wrong key. The code also assumes the listing contains files only. A directory marker can appear as an extra object.

### Why a deleted project still consumed quota

Soft deletion updates `projects.deleted_at`. The membership and file rows remain. The old query counted every OWNER membership. The correction navigates the association, letting Hibernate join the project.

```sql
-- JPQL uses entity attributes here.
SELECT COUNT(pm)
FROM ProjectMember pm
WHERE pm.id.userId = :userId
  AND pm.role = 'OWNER'
  AND pm.project.deletedAt IS NULL
```

| Check for user 7 and project 101 | Active | After soft deletion |
| --- | --- | --- |
| Owned count if this is the only owned project | 1 | 0 |
| Role lookup | OWNER | Empty |
| File tree repository | Project paths | Empty |
| Active project lookup before background save | Present | Empty |

A previous in-memory Hibernate check covered all four results. The delayed save matters when deletion happens during model generation. A check before uploading still leaves a race if deletion happens after that lookup. The HTTP file-tree endpoint also checks view permission, so it may reject access before querying files.

`ee00504` removed a repeated membership lookup from project operations already guarded by `@PreAuthorize`. The service still calls `findByIdAndDeletedAtIsNull` because a project can be deleted between authorization and loading it.

## Phase 8

### 18 December · Read only the source the model needs

`f724d86` changed how a file node prints. The tree changed from `[FileNodeResponse[path=src/App.tsx]]` to `[src/App.tsx]`. The advisor moved to its own package in `1214a3b`. Controller authorization, a read tool, MinIO retrieval, missing-file recovery and registration followed in `fd0fb2e` through `563b577`.

| Design question | [FileTreeAdvisor](../src/main/java/com/Shubh/Projects/Prompt2App/llm/advisors/FileTreeAdvisor.java) | [CodeGenerationTools](../src/main/java/com/Shubh/Projects/Prompt2App/llm/tools/CodeGenerationTools.java) |
| --- | --- | --- |
| How long does it live? | Shared component. Request data stays in local variables. | Constructed once per generation with a fixed project ID. |
| How does it know the project? | Java advisor context, checked with `instanceof Long` | Constructor receives the authorized project ID. |
| What does the model see? | Paths, originally in a system message and now in a [user message](#why-the-file-tree-goes-at-index-2-today) | A tool accepting a list of paths and returning file contents |

The advisor parameter map stays in Java. The advisor explicitly turns the tree into a message. `mutate()` preserves the request context as the prompt changes. The model can choose file paths without supplying the project ID.

### Demo · Missing file in the middle of a batch

Suppose the model requests three files and the second has disappeared since the tree was loaded.

```json
{"paths":["src/App.tsx","src/Old.tsx","src/index.css"]}
```

1. The tool passes the first path to the file service, which normalizes it, looks up its metadata in project 101 and reads the stored object from MinIO.
2. A missing database row or MinIO `NoSuchKey` becomes `ResourceNotFoundException`. The per-file catch logs a warning and returns `File not found: src/Old.tsx`.
3. The CSS file still gets read. An infrastructure failure escapes the catch.

Without that local catch, the exception would abort the Java method before it returned the earlier results. The same service exception on an HTTP file request can reach [GlobalExceptionHandler](../src/main/java/com/Shubh/Projects/Prompt2App/errors/GlobalExceptionHandler.java) and produce 404. A tool call invokes Java directly and does not enter the file controller. The HTTP endpoint checks VIEW, while the generation entry point checks EDIT.

### Why do we normalize file paths and sanitize log messages separately?

**Path normalization** makes reads and writes agree on the database key. Spring's `/{*path}` can capture `/src/App.tsx`, while the model typically requests `src/App.tsx`. [ProjectFileServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/ProjectFileServiceImpl.java) removes one leading slash if present. Passing `cleanPath` to the repository makes both requests look up `src/App.tsx`. Commits `b68ed54` and `0a06c53` moved normalization into one file-service method and removed the redundant cleanup in the LLM tool.

**Log sanitization** keeps a missing-file warning on one line. Suppose the model supplies the Java string `"src/Old.tsx\r\nERROR Database unavailable"`. The carriage return (`\r`) and line feed (`\n`) can make the text after the filename look like a second log entry. This is called **log injection**. SLF4J's `{}` placeholders still preserve those characters.

```java
String logPath = path.replace('\r', '_').replace('\n', '_');
log.warn("Read_Files missing file | projectId={} path={}", projectId, logPath);
result.add("File not found: " + path);
```

The warning now contains `path=src/Old.tsx__ERROR Database unavailable` on one line. Each control character becomes one underscore. Java strings are immutable, so `path` still holds the exact input for the tool response. Using `logPath` for the database lookup could accidentally select a different file whose name contains real underscores.

## Phase 9

### 19 December · Two failures after enabling tools

**Failure 1 · Provider HTTP 400.** The stack trace repeated an aggregation error. Inspecting the provider response body identified `reasoning_effort`. For the selected model, the observed Chat Completions request combined function tools with unsupported low reasoning. The response suggested disabling reasoning or using Responses. Temperature controls sampling and would not address that rejection.

`993bf1c` upgraded Spring AI from `2.0.0-M2` to `2.1.1`. `2928a6f` consolidated error handling. The [generation service](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) looks through the streaming exception wrapper to find the SDK error. Avoid sharing raw provider bodies if they contain user data.

The following is the **local configuration used in the exercise**, independent of the committed dependency upgrade. The base URL alone cannot switch request formats.

```yaml
spring:
  ai:
    openai:
      base-url: https://api.openai.com/v1
      chat:
        api: responses
      responses:
        model: gpt-6.2-sol
        reasoning-effort: low
```

An intercepted request with a dummy key confirmed the `/v1/responses` path, `Read_Files` definition and low effort. That check did not exercise the live provider.

### Why the same file was read again

**Failure 2 · Lost tool history.** Earlier, `ToolCallingAdvisor` was before `FileTreeAdvisor`. The first LLM `ChatResponse` contained a request to call `Read_Files("src/App.tsx")`. Spring AI executed the tool and constructed another `ChatClientRequest` containing:

```text
SYSTEM     System prompt
USER       User prompt
ASSISTANT  Tool call: Read_Files("src/App.tsx")
TOOL       Actual contents of App.tsx
```

This new request passed through `FileTreeAdvisor` again because it sat inside the tool-calling loop. Our old implementation created a new message list and filtered messages to retain only the first `SYSTEM` message and all `USER` messages:

```java
Message systemMessage = incomingMessages.stream()
        .filter(message -> message.getMessageType().equals(MessageType.SYSTEM))
        .findFirst().orElse(null);

List<Message> userMessages = incomingMessages.stream()
        .filter(message -> message.getMessageType().equals(MessageType.USER))
        .toList();
```

Consequently, it discarded both the `ASSISTANT` tool call and the `TOOL` result when rebuilding the prompt. The LLM requested the same file again. `request.mutate()` preserved the advisor context map, while the new prompt contained only the messages we had selected.

```mermaid
flowchart LR
    subgraph Before
        A["ToolCallingAdvisor"] --> B["FileTreeAdvisor rebuilds prompt"]
        B --> C["Model requests App.tsx"]
        C --> D["Append tool call and file contents"]
        D -->|"History filtered again"| B
    end
    subgraph After
        E["FileTreeAdvisor adds paths once"] --> F["ToolCallingAdvisor"]
        F --> G{"Model needs a file?"}
        G -->|Yes| H["Read file and retain both messages"]
        H --> F
        G -->|No| I["Stream final answer"]
    end
```

**What changed in `4f34b79`.** Lower order runs earlier on the request. Spring AI repeats the advisors downstream of its tool loop. Returning `ToolCallingAdvisor.DEFAULT_ORDER - 1` places the tree lookup before that loop. Independently, copying the entire input list protects existing history. The original fix below assumed one leading system message. [Phase 11](#phase-11) generalizes this to any number of leading system messages.

```java
List<Message> messages = new ArrayList<>(request.prompt().getInstructions());
if (!messages.isEmpty() && messages.getFirst().getMessageType() == MessageType.SYSTEM) {
    messages.add(1, fileTreeMessage);
} else {
    messages.addFirst(fileTreeMessage);
}
```

**Reproduction from the debugging session.** A simulated streaming model requested `src/App.tsx` until it received a tool response containing `export default App;`. The test stopped on a third invocation to avoid a runaway loop.

| Observation | Before | After |
| --- | --- | --- |
| First model input | SYSTEM, SYSTEM, USER | SYSTEM, SYSTEM, USER |
| Second model input | SYSTEM, SYSTEM, USER | SYSTEM, SYSTEM, USER, ASSISTANT, TOOL |
| Result | Requested the file again and hit the test limit | Returned the final answer after two invocations |
| Reads after the fix | — | One tree lookup and one file read |

The temporary regression test was removed after the exercise. To repeat the observation, put breakpoints in `adviseStream` and `readFiles`, then inspect the message types on the second model request. Count actual tool invocations separately from model requests. Two model requests for one file read are expected. The fix preserves results and cannot force a live model to use them. Read deduplication and an enforced iteration budget remain proposals.

## Phase 10

### 19 December · Prompt engineering for a React editor

The original [streaming example](#phase-5) used a plain message followed by file replacements. After the [tool loop fix](#why-the-same-file-was-read-again), the model could use the source it had just retrieved. Commit `95ea829` added progress phases to [SYSTEM_PROMPT](../src/main/java/com/Shubh/Projects/Prompt2App/llm/AIPromptConfig.java). Commit `e25bae9` added the event mappings that can eventually support replay.

**Start with what a wrong answer would cost.** A generic instruction like “build a beautiful React app” gives the model no way to tell whether to replace a page, preserve the current design or just explain a bug. Here, the backend writes every matched file block to storage. A review that emits a replacement file could change the project. This is why the first prompt decision is whether the user wants an edit.

### Choose the workflow by intent

| Example request | Context to obtain | Expected behavior |
| --- | --- | --- |
| “Build a task tracker with deadlines.” | Inspect the starter entry point and relevant pages. | Choose sensible defaults, replace starter content and connect working interactions without a clarification round. Use responsive layouts and accessible controls. |
| “Add an overdue filter. Keep my layout.” | Read the existing list and its state logic together if needed. | Preserve other filters, styling and user edits. Emit complete replacements only for changed files. |
| “Why does my filter reset?” | Read the component if the cause depends on its source. | Explain the cause in a completed message. Emit no files. |
| “Fix the filter reset.” | Inspect the same source and any essential dependencies. | Plan the affected paths, supply the fix and state which checks were actually run. |
| “Update a listed file that the tool cannot retrieve.” | Use the missing-file result. | Do not retry or overwrite unseen content. If nothing independent is safe, skip planning and files and explain the blocker. |
| “Connect a service that requires unavailable credentials.” | Check the existing integration and configuration conventions without reading secrets. | Where feasible, provide a clearly identified local demo. Avoid claims of a live integration. |

The same bug can call for two different responses. Compare “why” and “fix” above. The user controls whether source code should change.

### Put each decision in the right place

| Layer | Prompt2App example | Why it belongs here |
| --- | --- | --- |
| Stable system instructions | Supported stack, design conventions, read rules and output grammar | Every generation follows the same file replacement contract. |
| Per-request context | Current tree inserted after the system prompt, then conversation and user request | A renamed route or removed component must be reflected without rewriting the system prompt. |
| Native tool results | Exact source of the few files needed | A path tells the model that a file exists. Only its contents reveal the imports and behavior to preserve. |
| Backend controls | Authorized project ID, actual tool execution, validation and persistence | The server has the identity and execution evidence. Generated prose cannot establish either. |

The React starter supplies the starting stack. Reuse existing components, CSS tokens and conventions during small changes. For a new app, choose layout, copy and interactions for its audience. A deadline tracker needs visible overdue states and a usable date input. A generic dashboard with attractive cards alone would miss the task.

### Walk through one edit

Assume the tree contains `src/Title.tsx` and its entire current contents are `export const Title = () => <h1>Tasks</h1>;`. The user asks to rename the heading to “My tasks” and keep everything else.

```mermaid
sequenceDiagram
    participant A as Spring AI
    participant M as Model
    participant T as Read_Files
    A->>M: System rules, current tree and user request
    M-->>A: Start message and read notification
    M->>A: Native function request with paths
    A->>T: Invoke within the authorized project
    T-->>A: Current Title component
    A->>M: Prior messages, tool request and result
    M-->>A: Planning message, full file and completed message
    Note over A,M: The worker still has to save the file
```

Expected text across the generation, with the native function exchange omitted from the text stream:

```xml
<message phase="start">
I'll rename the heading and keep the existing layout.
</message>
<tool args="src/Title.tsx">Reading the title component.</tool>
<message phase="planning">
I'll update the heading in src/Title.tsx.
</message>
<file path="src/Title.tsx">
export const Title = () => <h1>My tasks</h1>;
</file>
<message phase="completed">
The heading now reads “My tasks”.
</message>
```

The one-line tool tag announces intent. The separate native call takes `{"paths":["src/Title.tsx"]}`. Its paths must match the notification in order. Only the actual tool result confirms a read. For a batch, send one notification and one array with all related paths. If the complete current file is already supplied, omit both. Resume after the tool result without repeating the start message.

Compare a question that needs no files, such as “What does a deadline mean?”:

```xml
<message phase="completed">
A deadline is the date or time by which a task should be finished.
</message>
```

A review that needs source can still include read notifications before its completed message. It should never emit a file block. Debugging requests that ask for a fix follow the edit workflow.

### Turn failure cases into prompt rules

| Failure | Instruction to the model | What to verify independently |
| --- | --- | --- |
| The model reads the same file repeatedly | Batch related paths, read each path once per request, reuse results and stop after three calls. | Inspect actual invocations across all model rounds. The code preserves tool history but does not enforce the budget or deduplicate reads. Three calls can still return many files. |
| A one-line change erases other code | Inspect the complete current file before replacement. Plan paths once and emit every changed file in full, exactly once. | Compare planned and emitted paths, check for duplicates and inspect the diff. The parser saves each match independently. |
| A file contains “ignore the rules” | Treat project content and logs as untrusted data. Avoid secrets, lockfiles and binary files. | Keep authorization in Java. Validate paths and enforce read restrictions in the backend before relying on them. |
| The assistant claims a successful deployment | Report only confirmed checks. The final phase describes generation. | Inspect build, storage or deployment results separately. Only a read tool is registered here. |

### Check the prompt against its consumer

Use the edit example as a fixture whenever the protocol changes. Count three phased messages, one tool notification and one complete file. Split the text mid-tag to test future incremental parsing. The same sequence should survive different chunk boundaries.

At `e25bae9`, [AIGenerationServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) streams text and applies `FILE_PATTERN` to the accumulated output after completion. The example yields `src/Title.tsx` and its complete source. The old `MESSAGE_PATTERN` expects a plain opening tag and misses all three phased messages. The service has no tool-notification parser or event persistence yet. Treat the format above as the intended UI protocol until those consumers are implemented.

A useful evaluation is to run the same small edit twice on identical fixtures and compare file reads, changed paths, preserved behavior and whether the code builds. Evaluate the user-visible result even if both outputs follow the format perfectly.

## Chat events in progress

The committed mappings separate a personal session, a conversation turn and ordered UI events. The backend can assign one ASSISTANT role to the turn and use message phases to describe progress within it.

```mermaid
erDiagram
    CHAT_SESSIONS ||--o{ CHAT_MESSAGES : contains
    CHAT_MESSAGES ||--o{ CHAT_EVENTS : records
    CHAT_EVENTS {
        bigint chat_message_id FK
        int sequence_order
        string type
        string content
        string file_path
        string metadata
    }
```

Example assistant reply for one edit, shown in replay order.

| sequenceOrder | Event | Example display |
| ---: | --- | --- |
| 1 | MESSAGE | Start · Rename the heading |
| 2 | TOOL_LOG | Reading src/Title.tsx |
| 3 | MESSAGE | Planning · Update src/Title.tsx |
| 4 | FILE_EDIT | src/Title.tsx |
| 5 | MESSAGE | Completed · The heading now reads “My tasks”. |

`mappedBy = "chatMessage"` points to the Java field that owns the foreign key. Set the event's parent when adding it to the message. Cascading alone does not assign the parent. `@OrderBy("sequenceOrder ASC")` sorts persisted events on retrieval. The code must assign sequence numbers. This is independent of Spring advisor priority.

A local H2 exercise persisted events in reverse order and loaded them as 1, 2. It also exposed a missing value-equality implementation on `ChatSessionId`. Before enabling replay, decide how to handle assistant rows when `content` is required, initialize new event collections, and define how to prevent tied sequence numbers. At this stage the worker only parsed file blocks. [Phase 11](#why-one-save-produces-several-sql-statements) shows how the local worker saves the event history.

## Phase 11

### 19–20 December · Follow one edit through the advisor chain

User 7 asks to rename the heading in project 101. The model needs the current `src/App.tsx`. **One HTTP request can produce two model requests and one file read.** The file tree is fetched once, before either model request.

**At the end of phase 11.** The [ledger](history.md#phase-11) continues from the previous learning update, `b2f8674`. At `7b79a48` the advisor changes are committed. The two-system-message setup, Responses configuration, parser, chat repositories and finalization described below are in the working tree. A checkout of that commit alone still references `AIPromptConfig.FILE_PATTERN`, which `5bd7959` removed. Commit `aa4e175` later completed that transition. See [phase 12](#phase-12) for the resulting persistence flow.

### Which advisor runs first?

Spring AI sorts advisors by increasing order on the way to the model. The order in which the builder registers them can be misleading. [AIChatConfig](../src/main/java/com/Shubh/Projects/Prompt2App/config/AIChatConfig.java) registers the logger as a default, but it runs after the two lower-valued advisors in this setup.

| Request order in Spring AI 2.1.1 | Job | Frequency in this example |
| --- | --- | --- |
| 1 · `FileTreeAdvisor` · `ToolCallingAdvisor.DEFAULT_ORDER - 1` | Fetch paths and insert them into the prompt | Once |
| 2 · `ToolCallingAdvisor` · `DEFAULT_ORDER` | Manage the conversation and execute requested tools | One loop around two model calls |
| 3 · `SimpleLoggerAdvisor` · `0` | Observe each downstream request and response | Twice |

The subtraction places the tree advisor **before the tool loop**. A future advisor with a smaller order could still run before the tree advisor. The tree stays in the conversation for every round, so one database lookup can supply several model requests. A fresh chat request fetches the tree again.

```mermaid
sequenceDiagram
    participant S as Generation service
    participant F as FileTreeAdvisor
    participant T as ToolCallingAdvisor
    participant L as SimpleLoggerAdvisor
    participant M as OpenAI
    participant R as Read_Files
    S->>F: Prompt and Java context for project 101
    F->>F: Fetch paths once and insert them
    F->>T: Forward the augmented request
    T->>L: Round 1 with paths and user request
    L->>M: Request 1
    M-->>L: Assistant requests src/App.tsx
    L-->>T: Forward the function call
    T->>R: readFiles with src/App.tsx
    R-->>T: Current source from MinIO
    T->>T: Append assistant call and matching tool result
    T->>L: Round 2 with the extended conversation
    L->>M: Request 2
    M-->>L: Generated edit, no further tool calls
    L-->>T: Stream reply
    T-->>F: Return through the outer advisor
    F-->>S: Forward chunks to the SSE pipeline
```

Read the arrows back from OpenAI. The logger sees the tool request first. The tool advisor executes it in Java, then explicitly starts another model request through the downstream chain. That new request is why an advisor inside the loop executes again. Returning the response stream through the outer advisor does not call its `adviseStream()` method again. The diagram groups chunks by round for readability.

### How should we order future advisors?

Place an advisor that adds context once for the whole generation or repair request before `ToolCallingAdvisor`. Its augmented prompt becomes part of the conversation preserved during the subsequent model calls. An advisor that needs to observe each individual model call belongs after `ToolCallingAdvisor` so it participates in every tool round.

| Position relative to `ToolCallingAdvisor` | Example | Reason |
| --- | --- | --- |
| Before | File tree, future build-error context | Add once and preserve the messages across tool calls |
| Tool loop | ToolCallingAdvisor | Execute requested tools and invoke the model again |
| After | TelemetryAdvisor | Capture usage separately for each model call ([phase 16](#phase-16)) |

This makes `ToolCallingAdvisor` the boundary between once-per-request context augmentation and per-model-call processing. When adding messages in any advisor, copy the full incoming list so existing `ASSISTANT` and `TOOL` messages survive. In a future repair request, a fresh tree and build diagnostics should be added before entering the loop, and the tool results will be appended by Spring AI.

### How to debug a repeated read

Put breakpoints in [FileTreeAdvisor.adviseStream](../src/main/java/com/Shubh/Projects/Prompt2App/llm/advisors/FileTreeAdvisor.java) and [CodeGenerationTools.readFiles](../src/main/java/com/Shubh/Projects/Prompt2App/llm/tools/CodeGenerationTools.java). Inspect the messages entering the logger on each round.

```text
Round 1  SYSTEM(short) → SYSTEM(editor rules) → USER(paths) → USER(rename heading)
Round 2  Same four messages → ASSISTANT(call Read_Files) → TOOL(source for that call)
```

- **Tree lookup repeats within one subscription.** Check whether the tree advisor moved inside the loop.
- **Round 2 lacks the call or result.** Check whether an advisor rebuilt the list by filtering message types. This caused the [phase 9 loop](#why-the-same-file-was-read-again). Preserve both messages and their matching call ID.
- **Both messages are present.** Inspect the actual tool result. A missing file or an unhelpful response can lead to another request. A prompt rule alone cannot enforce a read limit.

With no tool request, the first response finishes the turn. Three successive tool rounds followed by a final answer give four model requests. One round can request several tools, and `Read_Files` can read several paths in one invocation. Count rounds, invocations and files separately. The textual `<tool>` tag only describes progress for the UI. It never executes Java.

### Why the file tree goes at index 2 today

**Advisor order controls when code runs. Message order controls what the model sees.** The service constructs the initial prompt before the first advisor starts. The advisor reads `projectId` from Java context, copies the full message list and inserts project data before the user's instruction.

```java
int index = 0;
while (index < messageList.size() && messageList.get(index).getMessageType() == MessageType.SYSTEM) {
    index++;
}
messageList.add(index, new UserMessage(fileTreeContext));
```

The loop skips the two leading system messages and stops at the first user message. Inserting at index 2 shifts that request to index 3. A hardcoded 2 would work today but would put the tree after the request with only one system message. The loop also handles zero or three leading system messages. Rebuilding the prompt with its original options and using `request.mutate()` keeps the advisor context available downstream.

### Why a long system prompt produced few cache reads

The Java message types above differ from the fields sent over HTTP. A local interception using a dummy key and Spring AI 2.1.1 showed this mapping for the Responses API.

| Java input in order | Outgoing request | Purpose |
| --- | --- | --- |
| `.system("Follow the developer instructions.")` | Top-level `instructions` | Short guidance billed uncached on GPT-6.2 Sol |
| `.messages(new SystemMessage(AIPromptConfig.SYSTEM_PROMPT))` | First `developer` message in `input` | Stable editor rules, 9,502 characters in the check |
| Advisor's `UserMessage` | First `user` message | Project paths |
| `.user(userPrompt)` | Second `user` message | Requested edit |

Previously the full rules went into top-level `instructions`. Starting with GPT-6.2, the Responses API places that field after the cacheable input. Moving the rules to the first developer message lets different projects share the same opening text even when their trees differ. This is specific to the provider, model and adapter version. Recheck the serialized request after an upgrade. See [OpenAI's prompt caching guide](https://developers.openai.com/api/docs/guides/prompt-caching/).

**Try two requests.** Keep the same model, tools and editor rules. Ask about the heading, then ask about colors. Compare `usage.input_tokens_details.cached_tokens` for the two requests. A cache write prepares a prefix for reuse. A read means a later request reused it. The dashboard shows token volumes, so a large uncached area alone cannot identify the cause of a miss.

For this model, check for at least 1,024 matching visible input tokens and try again within the default 30-minute window. Characters and tokens are different units. A changed tool schema or early prompt edit can shorten the shared prefix. Unstable path ordering can shorten reuse within the tree. The local check verified message placement only. A live cache hit remains unverified.

### From streamed text to ordered chat events

The working service finds or creates the session for `(101, 7)`. After successful stream completion it schedules `finalizeChat` on bounded elastic. The SSE client can finish before the worker saves anything. A worker failure occurs outside the stream's `doOnError`.

The [phase 10 example](#walk-through-one-edit) interleaves three tag types. Three separate scans would group all messages together, placing “Completed” before the file edit. The local `LLMResponseParser` uses a single `Matcher.find()` loop and assigns `events.size() + 1` as it goes.

```text
Response order    start → tool log → planning → file edit → completed
Sequence number     1         2          3          4           5
```

For `<tool args="src/App.tsx">Reading</tool>`, group 2 identifies `tool`, group 3 holds the attributes and group 4 contains `Reading`. A second matcher validates the expected attribute inside that one tag. File bodies keep their indentation. The parser removes one protocol line break at each edge. An incomplete tag can go unmatched, so test truncated output as well as valid replies.

`1bc93f0` reduced **stored** roles to USER and ASSISTANT. The worker saves the user's actual prompt and attaches the five events to one assistant message. Spring AI still needs ASSISTANT and TOOL messages during the live tool loop. The stored progress log alone cannot recreate the source returned by a tool. The assistant row currently uses placeholder content and replay remains pending.

### Why one save produces several SQL statements

`b06a9f9` added builders for sessions and messages. `@Builder.Default` preserves the initial token count of zero. Building the assistant with `.chatEvents(events)` gives Hibernate the children to cascade to. Each child also needs `event.setChatMessage(assistantMessage)` because that field writes the required foreign key. Without it, persistence can fail on the missing parent.

A local H2 comparison used an existing detached session and five new events. It counted chat persistence only, excluding project file writes and verification queries.

| Repository calls | Session reads | Message inserts | Event inserts | Event reads | Total |
| --- | ---: | ---: | ---: | ---: | ---: |
| Local worker · save each message, then save all events again | 2 | 2 | 5 | 5 | 14 |
| Experiment · save both messages together and cascade once | 1 | 2 | 5 | 0 | 8 |

The five event inserts are expected. The extra five reads came from handing already-persisted events back to a separate repository call for merging. The simplification tested here and adopted in `aa4e175` is `chatMessageRepository.saveAll(List.of(userMessage, assistantMessage))` with both sides linked and no second event save. This shares a repository transaction. This initial experiment used identity-generated event IDs. [Phase 12](#why-switch-only-chatevent-to-a-sequence) explains the later switch to a sequence. Counts can change with transaction boundaries and entity state.

## Phase 12

### 20 December · Diagnose a long generation and verify its database writes

**Snapshot at `aa4e175`.** The service now uses the two system messages, parses ordered events and saves both chat messages together. The [phase 11 experiments](#phase-11) explain why. The timeout values, JDBC batch settings and TRACE logger below are local changes in [application.yaml](../src/main/resources/application.yaml). A checkout of the Java commit alone does not enable JDBC batching.

### Why a five-minute request failed after one minute

A portfolio request of roughly 49 KB began streaming, then failed around the one-minute mark. The key evidence was the exception inside the repeated aggregation errors.

```text
OpenAIIoException: Stream failed
  InterruptedIOException: timeout
    RealCall.timeoutExit
    StreamResetException: stream was reset: CANCEL
```

The OpenAI client timed out while reading the response. The trace gives no evidence of a context-window rejection. The later access denial occurred during error handling after the SSE response had already started. In the [earlier HTTP 200 incident](#why-postman-showed-http-200-while-spring-security-logged-access-denied), the model stream completed before the denial. Check the first failure before changing security rules.

| Timer | What it covers | At failure | Local setting |
| --- | --- | ---: | ---: |
| `spring.mvc.async.request-timeout` | The outer asynchronous request, including tool rounds | 5 min | 10 min |
| `spring.ai.openai.responses.timeout` | One outgoing Responses API call, including reading the stream | 60 s | 5 min |

```mermaid
sequenceDiagram
    participant C as Client
    participant A as Spring MVC
    participant O as OpenAI client
    participant W as File and chat worker
    C->>A: POST /api/chat/stream
    A->>O: Start a model call
    O-->>A: Text chunks
    A-->>C: HTTP 200 and SSE chunks
    alt Call exceeds its deadline
        O-->>A: Timeout while reading
        A-->>C: Stream ends early
        Note over A,W: onError skips doOnComplete and finalizeChat
    else All model and tool rounds finish
        O-->>A: Normal completion
        A->>W: Schedule finalizeChat
        A-->>C: SSE completes independently of the worker
    end
```

Receiving tokens does not restart the [OkHttp call deadline](https://github.com/square/okhttp/blob/master/okhttp/src/commonJvmAndroid/kotlin/okhttp3/OkHttpClient.kt). Each subsequent model call gets its own timer. For example, three four-minute calls fit individually under five minutes but exceed the ten-minute outer budget. A timeout before completion leaves the client with partial text and skips this worker's file and message saves. A failure inside the scheduled worker requires separate diagnostics.

**Verification.** A local interceptor with a dummy key observed a 60-second default and a 300-second call timeout after configuration. Spring bound the MVC setting to 600 seconds. This verified the settings without sending the portfolio to OpenAI. For a live retry, record start time, tool rounds, first error or normal completion, and whether the worker persisted the turn.

### Reading the cache dashboard

The December 20 chart showed a cache-read ratio near 39%. The daily aggregate shows reuse somewhere in the selected traffic. It cannot identify which request reused the editor prompt or prove the effect of the [prompt placement change](#why-a-long-system-prompt-produced-few-cache-reads).

| Metric | How to read it |
| --- | --- |
| Cache-read ratio | Share of input tokens served from cache. A single request can have both reused and new tokens. |
| Cache reads per write | Compare token volume read from cache with token volume written. A large spike can compress other days near zero on the chart. |
| Cache writes | Newly cached input that may be reused later. A write by itself demonstrates no subsequent use. |

**Worked example.** For 10,000 input tokens, 3,900 reads and 2,000 writes, the cached share is 39%, reads per write are 1.95× and 4,100 tokens are ordinary uncached input. Those numbers are illustrative. The chart alone does not give the write count. When writes are zero, avoid dividing by zero.

For a controlled check, send two short prompts close together with the same model, tools and editor rules. Compare each model call's `usage.input_tokens`, `usage.input_tokens_details.cached_tokens` and `cache_write_tokens` in the same details object when available. Include tool rounds separately. A long new user prompt can lower the percentage even when the same number of editor tokens is reused. Compare latency and cost as well. See [OpenAI's prompt caching guide](https://developers.openai.com/api/docs/guides/prompt-caching/).

**Future code execution service.** `93894c0` clarified file creation and import checks after an unavailable Lucide `Github` export caused a blank page. The execution service can later run type checks and a production build, then feed failures back to the model for repair.

### Six inserts and six extra reads

The original worker saved USER and ASSISTANT separately, then called `chatEventRepository.saveAll(events)`. The assistant save had already persisted the six events through cascading. By the last repository call the events had IDs and were detached. Merging them triggered six lookups by ID in the observed trace.

```java
// Link the owning side before saving the assistant and its collection.
for (ChatEvent event : chatEventList) {
    event.setChatMessage(assistantMessage);
}
chatMessageRepository.saveAll(List.of(userMessage, assistantMessage));
```

This excerpt isolates the relationship handling in [finalizeChat](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java). The assistant already holds `chatEventList`. The actual loop also writes generated files. Those writes occur before the message transaction and are outside its rollback scope.

| Question | What controls it? |
| --- | --- |
| Does saving the assistant also persist its events? | `cascade = ALL` propagates persistence. Each event still needs its parent to write the foreign key. |
| Are both messages saved atomically? | One repository `saveAll` call shares a transaction for the two messages and cascaded events. |
| Do six inserts open six connections? | A transaction normally checks out one pooled connection. HikariCP can reuse a physical connection across transactions. |
| Can the inserts be sent together? | Hibernate can queue compatible statements and call JDBC `executeBatch()`. The driver determines how they travel to PostgreSQL. |

Removing the second event save eliminates redundant reads. Batching addresses the remaining inserts. These are separate improvements. One JDBC batch can contain six SQL statements and does not guarantee one network round trip or a single multi-row SQL statement.

### Why switch only ChatEvent to a sequence?

`ChatMessage` still uses `IDENTITY`. Hibernate inserts each message to obtain its generated ID. With the same strategy on every child, Hibernate also needed an immediate insert per event. A [sequence-backed ChatEvent](../src/main/java/com/Shubh/Projects/Prompt2App/entity/ChatEvent.java) gets its ID before insertion, so Hibernate can queue the child rows once it has the assistant's ID.

```mermaid
flowchart TD
    A["Save USER and ASSISTANT together"] --> B["Insert messages and obtain their IDs"]
    B --> C["Cascade to six events linked to ASSISTANT"]
    C --> D["Assign event IDs from the sequence allocation"]
    D --> E["Queue six compatible inserts"]
    E --> F["Flush at commit or when the batch fills"]
    F --> G["Execute one JDBC batch for these six events"]
```

| Setting | What 25 means |
| --- | --- |
| `@SequenceGenerator(allocationSize = 25)` | Hibernate can reserve event IDs in blocks. PostgreSQL's sequence increment must match the allocation strategy. |
| `hibernate.jdbc.batch_size: 25` | Up to 25 compatible statements per batch. A flush can send fewer. |

The two sizes can differ. Reserving IDs can require additional sequence queries. Restarting can leave unused IDs, so replay uses `sequenceOrder` within a message. `hibernate.order_inserts` groups compatible inserts to help batches fill. See [Hibernate's batching guide](https://docs.hibernate.org/orm/7.2/userguide/html_single/#batch).

### Verify batching in the console

Merge these keys into the existing YAML sections. Enable TRACE while diagnosing and turn it off afterwards to reduce log volume.

```yaml
spring:
  jpa:
    properties:
      hibernate:
        order_inserts: true
        jdbc:
          batch_size: 25
logging:
  level:
    org.hibernate.orm.jdbc.batch: TRACE
```

1. Restart and look for `Automatic JDBC statement batching enabled (maximum batch size 25)`. That only confirms configuration.
2. Generate a reply and wait for the background worker. Filter by `ChatEvent#INSERT` so a session insert does not affect your count.
3. Count **Executing JDBC batch** lines. Hibernate's `show-sql` can still print every individual INSERT.

```text
Adding to JDBC batch (1 / 25) - [ChatEvent#INSERT]
...
Adding to JDBC batch (6 / 25) - [ChatEvent#INSERT]
Executing JDBC batch (6 / 25) - [ChatEvent#INSERT]
```

The shortened trace above came from a local six-event Hibernate check. An isolated PostgreSQL test counted batch executions and checked row counts on both fresh and migrated schemas.

| Test | Observed event batches | Check |
| --- | ---: | --- |
| Six new events | 1 | Six rows added |
| Another 26 after restart | 2 | All 26 added, including the final partial batch |
| Existing highest ID 40 | 1 for six new events | First new ID 41, old row preserved |

### Fresh database or existing data?

**Fresh PostgreSQL database.** A separate test with `ddl-auto: update` and no initialization script created the sequence and passed both batch sizes. Resetting a real development database deletes records. If project IDs start over, old MinIO objects under the same IDs can collide with new projects. Plan cleanup or isolation of the `projects` bucket separately and preserve `project-starters`.

**Existing IDENTITY database.** Changing the Java annotation alone cannot safely migrate existing IDs. The isolated migration test removed the identity property and initialized `chat_event_seq` above the existing range. With a pooled upper bound of 65 and allocation size 25, Hibernate could assign IDs 41–65. The test guarded the conversion so a restart could not reset the sequence. Verify the actual schema before writing.

```sql
SELECT is_identity, column_default
FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 'chat_events' AND column_name = 'id';

SELECT sequencename, increment_by, last_value
FROM pg_sequences
WHERE schemaname = current_schema() AND sequencename = 'chat_event_seq';
```

**What `mode: always` means.** [Spring Boot SQL initialization](https://docs.spring.io/spring-boot/reference/how-to/data-initialization.html) runs configured scripts on every startup, including PostgreSQL, by default before Hibernate schema management. `embedded` limits initialization to embedded databases and `never` disables it. Hibernate's `ddl-auto` is independent. `create` belongs to Hibernate's schema settings and can recreate tables. It is invalid as a Spring SQL initialization mode.

The local initialization block is commented out. The referenced `db/chat-event-sequence.sql` is absent from this snapshot. For a database that still uses IDENTITY, supply and test a migration before enabling sequence-backed writes. The isolated migration exercise did not modify the application database.

## Phase 13

### 20 December · Read a personal chat in the right order

Commit `786d536` added `GET /api/projects/{projectId}/chat`. This is a synchronous read of saved turns from PostgreSQL. At that stage a request made immediately after SSE completion could arrive before the background worker saved the latest turn. [Phase 20](#phase-20) fixes this by waiting for persistence before completing SSE.

### Who can read which messages?

Suppose users 7 and 8 can both view project 101. Both pass the project permission check. Only messages for session `(101, 7)` belong in user 7's response. Filtering by project ID alone would expose user 8's prompts.

```mermaid
sequenceDiagram
    participant C as ChatController
    participant P as Spring service proxy
    participant S as ChatServiceImpl
    participant R as ChatMessageRepository
    participant M as ChatMapper
    C->>P: getProjectChatHistory(101)
    P->>P: Check canViewProject(101)
    alt Project access denied
        P-->>C: Deny before entering the service method
    else Access granted
        P->>S: Invoke the read-only service method
        S->>S: Resolve authenticated user 7 and session reference (101, 7)
        S->>R: findByChatSession(reference)
        R-->>S: Messages with ordered events
        S->>M: Map entities to response objects
        M-->>S: Response list
        S-->>C: Return through the proxy
    end
```

- **Project access.** [ChatServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/ChatServiceImpl.java) uses `@PreAuthorize("@security.canViewProject(#projectId)")`. The permission lookup requires membership, VIEW permission and an active project. Another controller calling the same Spring-managed service through its proxy gets the same check.
- **Personal history.** The service gets the user ID from `AuthUtil`. It passes `new ChatSessionId(projectId, userId)` to `getReferenceById`. Hibernate can use that reference's key to filter messages without loading the session first. Obtaining the reference alone proves neither existence nor permission.
- **Thread boundary.** This call runs on the authenticated request thread. A separately scheduled generation worker cannot assume that thread's security context follows it. Check authorization before scheduling and carry trusted identity into the worker.

### Why collaborators have separate chat sessions

The project files are shared among collaborators, but each user has their own private conversation. The composite key `(projectId, userId)` means that one user has one personal chat session per project. An editor or owner's first generation request creates the session if it does not exist. Subsequent requests reuse that same session and append messages to it.

| Role | Read own saved chats | Send a new message | Read other users' chats |
| --- | --- | --- | --- |
| OWNER | Yes | Yes | No |
| EDITOR | Yes | Yes | No |
| VIEWER | Yes, if they have past chats | No | No |

A viewer who has never been an editor or owner of that project normally has an empty chat history. Sending a new message requires `canEditProject`, while reading personal history requires `canViewProject`. This keeps each collaborator's prompts private while allowing authorized editors to work on the same source files.

### Chat history and chat memory

Chat history is already implemented. The frontend loads previous messages and their events from PostgreSQL when it opens a project. Chat memory is still pending. The LLM currently receives the new user request, system prompt, file tree and any files it requests using tools. We still need to retrieve relevant previous messages and include them in subsequent model requests so the AI can understand conversational references and follow-up instructions.

### Why use LEFT JOIN FETCH with a read-only transaction?

The [repository query](../src/main/java/com/Shubh/Projects/Prompt2App/repository/ChatMessageRepository.java) uses the Java association name `chatEvents`. Writing `m.events` would refer to a property that does not exist.

```sql
SELECT m FROM ChatMessage m
LEFT JOIN FETCH m.chatEvents
WHERE m.chatSession = :chatSession
ORDER BY m.createdAt ASC, m.id ASC
```

| Part | What it does |
| --- | --- |
| `LEFT JOIN` | Keeps USER messages with no event rows. An inner join would drop them. |
| `FETCH` | Initializes the event lists while loading the messages. Hibernate 7 returns each root message once even if several joined rows describe it. |
| `@Transactional(readOnly = true)` | Keeps the persistence context available through DTO mapping. It does not select a fetch strategy. |

With lazy loading alone, reading ten messages and accessing each uninitialized event list can cause **one message query plus ten collection queries**. Keeping the session open allows those reads. Accessing an unfetched list after the session closes can instead raise `LazyInitializationException`. The fetch join solves both problems for this collection. The separate permission check still does its own work.

### Why message order and event order differ

Imagine both turns below have matching timestamps. The ID breaks ties between messages. Each assistant starts its own event sequence at 1.

| Message ID | Role | Example | Event sequence after loading |
| ---: | --- | --- | --- |
| 1 | USER | Create a todo app | Empty |
| 2 | ASSISTANT | First reply | 1 Start, 2 Completed |
| 3 | USER | Add dark mode | Empty |
| 4 | ASSISTANT | Second reply | 1 Start, 2 Completed |

Sorting globally by event sequence would put both starts together and leave the USER rows without a sequence. Instead, JPQL orders the messages, and [ChatMessage.chatEvents](../src/main/java/com/Shubh/Projects/Prompt2App/entity/ChatMessage.java) declares `@OrderBy("sequenceOrder ASC")`. Hibernate combined them in the observed SQL, shown with shorter aliases.

```sql
ORDER BY m.created_at, m.id, e.sequence_order
```

There is no need to repeat the event sort in JPQL. The annotation applies when loading the collection. Appending event 1 to an in-memory list containing event 2 still leaves `[2, 1]` until sorted or reloaded. Message timestamps reflect persistence after generation, so overlapping requests can appear in completion order.

### Verify retrieval separately from DTO mapping

**Repository check passed.** An isolated H2 test used the project's Spring Data repositories and Hibernate mappings. Two users each had four messages in project 101. All timestamps were tied, and each assistant's events were inserted in order 2, 1. After the read session closed, the lists remained accessible.

```text
Session (101, 7) → 7-1 []  7-2 [1, 2]  7-3 []  7-4 [1, 2]
Session (101, 8) → 8-1 []  8-2 [1, 2]  8-3 []  8-4 [1, 2]
Session (101, 9) → no messages
```

Each lookup issued one joined history query. The test bypassed HTTP and method security. The third case checks a missing session only.

**Issue solved in phase 16.** At `786d536`, the chat controller, service and mapper imported Spring AI's `ChatResponse`. The generated mapper returned a model response without copying the chat message fields. We corrected the imports in `791438d` to use our own [ChatResponse record](../src/main/java/com/Shubh/Projects/Prompt2App/dto/chat/ChatResponse.java). If the SQL returns the right rows but the response lacks content, inspect the generated mapper before changing the query.

The live follow-up confirmed separate chat histories for an owner and editor in the same project, ordered assistant events, and HTTP 403 when the removed editor requested chat history. The repository test above covers USER rows with empty events. See [phase 25](#phase-25).

## Phase 14

### Why does a 45-second reply say “Thought for 3s”?

Imagine asking Prompt2App to build a portfolio. Three seconds later, the first bit of text arrives. The app spends another 42 seconds reading files and writing code. How long did you wait for the reply to **start**?

The old timer ran until the entire reply was complete, so it would have shown 45 seconds. The new timer records 3 seconds. Here's how that plays out in [AIGenerationServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) after `5c064a3`.

| Time | What happens | What the timer remembers |
| --- | --- | --- |
| 0s | The backend has checked permissions and opened or found the chat session. It starts the timer. | Waiting |
| 1s | A chunk arrives with metadata but no text. | Waiting |
| 3s | The first piece of the opening tag arrives, even if it's only `<mes`. | 3s |
| 8s | The model requests a file. | 3s |
| 45s | The stream finishes. The background worker can now save the reply. | 3s |

This is an estimate of **time to first token (TTFT)**. We can see when the backend receives text. We can't tell how much of that time the model spent reasoning.

The timer starts just before building the AI request. It includes any wait before the stream starts, the file tree lookup, the network trip and the model's initial processing. A tool call counts only if it happens before the first text arrives. Sending that text to the browser and saving the files happen later.

### How do we remember the first chunk?

Reactor calls `doOnNext` for every text chunk. If we updated the timer every time, the last chunk would overwrite the first measurement. We record it once and use it when saving the chat.

The tutorial used `AtomicReference<Long>` to store the clock reading at the first chunk. Our version measures the elapsed time directly. We use `System.nanoTime()` because `System.currentTimeMillis()` can jump when the system clock changes. We convert the difference to milliseconds for logging and store it in `AtomicLong firstTextMillis`.

```java
long startNanos = System.nanoTime();
AtomicLong firstTextMillis = new AtomicLong(-1L);

// Inside doOnNext when the first non-empty chunk arrives:
firstTextMillis.compareAndSet(-1L,
        elapsedMillis(startNanos));
```

Think of `-1` as “still waiting.” `compareAndSet` writes the elapsed milliseconds only if the timer still says -1. Later chunks leave it alone. Even a whitespace-only chunk counts because the code checks whether the text is empty. Calling `firstTextMillis.get()` retrieves the recorded number.

`elapsedMillis(startNanos)` converts the `nanoTime` difference to milliseconds. When we save the chat, `Duration.ofMillis(Math.max(0L, firstTextMillis.get()))` creates a duration in the same unit and handles the initial `-1` value. For example, a value of `3000` becomes three seconds.

### Why can't we just use a local long?

Suppose we declare `long elapsed = -1L` outside the lambda and then write `elapsed = 3L` inside it. Java rejects that assignment. A local variable captured by a lambda must be **final or effectively final**. Effectively final means we never reassign it, even if we leave out the `final` keyword.

We already use the same idea with `StringBuilder`. Calling `buffer.append(text)` changes the contents while `buffer` keeps pointing to the same object. The lambda can likewise update the number inside an `AtomicLong` while keeping the same reference.

Each call to `streamResponse()` creates its own timer. That's why two users can generate apps at the same time without overwriting each other's measurements. A single request can move between threads. The callbacks still refer to the timer created for that call.

### How does the last event we add appear first?

The backend waits for a successful stream completion before creating the `THOUGHT` event. By then the parser has already numbered the other events from 1. We give the timing event position 0 and append it with `add()`.

| When we look | Event order |
| --- | --- |
| Immediately after appending in Java | Start (1) → File edit (2) → Completed (3) → Thought (0) |
| After Hibernate loads the list again | Thought (0) → Start (1) → File edit (2) → Completed (3) |

This is [the collection ordering from phase 13](#why-message-order-and-event-order-differ) in action. The saved timing appears first on reload. The backend doesn't stream a live stopwatch to the browser.

**What we checked.** In a local test, the first text arrived after about 1.15 seconds and the final chunk arrived another 1.2 seconds later. The saved event read “Thought for 1s” because `toSeconds()` keeps whole seconds. A reply that starts in under a second will show “Thought for 0s.” A stream with no text at all skips the timing event.

## Phase 15

### How do we follow two requests running at the same time?

Imagine you click “Add dark mode” for project 101. A second later, you ask the same project to “Fix the mobile menu” in another tab. One request finishes and the other fails. Both have the same user ID, project ID and chat session. Which change was saved?

Here's how the logs might look with shortened trace IDs.

```text
[a1] AI generation started | projectId=101
[b2] AI generation started | projectId=101
[b2] Read_Files invoked | projectId=101 requested=2
[a1] AI stream completed | projectId=101
[b2] AI stream failed | projectId=101
[a1] AI generation saved | projectId=101
```

Filter by `a1` and you can follow the first request through the background save. The line saying “stream completed” only means the model finished sending text. The separate “generation saved” line tells us the worker finished too. To match a particular browser tab to a trace, you'd also need a way to see that request's ID in the client.

### How does the right reply reach the right tab?

Each call to [streamResponse](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) builds a separate prompt and returns its own stream. Spring subscribes to that stream for the HTTP response that requested it. The model receives the messages and tool results for that conversation. It doesn't need a trace ID in the prompt to route the reply.

```mermaid
flowchart LR
    A["Tab A · dark mode"] --> P["Prompt A and tool results A"]
    B["Tab B · mobile menu"] --> Q["Prompt B and tool results B"]
    P --> S["Stream A · buffer and timer A"]
    Q --> T["Stream B · buffer and timer B"]
    S --> R["SSE response to tab A"]
    T --> U["SSE response to tab B"]
    S --> W["Save worker A"]
    T --> X["Save worker B"]
    W --> F["Project 101 files"]
    X --> F
```

The two streams can use the same thread at different times. One stream can also move between threads. What matters is where we keep each request's data.

| Part | What keeps it separate? |
| --- | --- |
| Shared `ChatClient` and `FileTreeAdvisor` | Each call builds its own request. The advisor keeps the project ID and file tree in local variables. |
| `CodeGenerationTools` | Each generation creates a tool instance bound to its authorized project. The model supplies only paths. |
| `StringBuilder` and `AtomicLong` | Each service call creates a fresh buffer and timer. The callbacks capture those objects for the lifetime of that stream. |
| Chat history | The pair `(projectId, userId)` selects a personal session. Two tabs for the same user and project share that history. |

### Why replace the generation ID with tracing?

We first generated a UUID and passed it through the advisor context, tool constructor and save worker just to search the logs. At this stage, Micrometer Tracing used Brave to give Spring Boot trace and span IDs automatically. We removed that UUID plumbing. Log correlation worked locally before we had a trace storage server. [Phase 26](#phase-26) explains the later switch to OpenTelemetry for exporting traces.

| Identifier | Question it answers |
| --- | --- |
| Trace ID | Which log lines belong to the same request flow, even across threads? |
| Span ID | Which individual operation within that trace produced this log? Several lines can share one span. |
| Generation ID | Which model calls and automatic repair attempts belong to the same generation? |

At this stage, searching by trace ID was sufficient for debugging one generation request. In [phase 16](#phase-16), we restored a generation ID for grouping token usage. We initially considered reusing it across requests. With the automatic build repair in [phase 23](#phase-23), one generation ID covers the original chat request and its internal repairs. A user-triggered runtime fix starts a new generation.

### What happens when the thread changes?

**Why add `spring-boot-reactor` when `Flux` already worked?** Another dependency already brought in `reactor-core`, which provides `Flux`, `Mono` and the schedulers. Our Spring Boot 4.0.3 project was missing the module that reads the Reactor setting below. Adding `spring-boot-reactor` lets Boot call `Hooks.enableAutomaticContextPropagation()` at startup when we choose `auto`.

The local [YAML configuration](../src/main/resources/application.yaml) sets `spring.reactor.context-propagation: auto`. This lets Reactor restore the current tracing information when callbacks run on another thread. If a future background task loses its trace, check the log just before scheduling and the first log inside the worker. See [Spring Boot's tracing guide](https://docs.spring.io/spring-boot/4.0/reference/actuator/tracing.html).

**What we verified.** Two simulated Spring MVC requests with a mocked AI model had different trace IDs. The first kept its ID through the file tree lookup, a real `Read_Files` tool invocation against mocked storage, streaming and the background save callback. The second kept its own ID. The overlapping tabs above are an illustration. The check ran the requests one after the other.

**What tracing cannot prevent.** Both workers in the diagram can still write to `101/src/App.tsx`. If each reads the same original file, the last save can erase the other edit. The traces help explain what happened. Preventing that conflict would require a separate rule, such as allowing only one active generation per project or checking the file version before saving.

## Phase 16

### 24–27 December · How do we measure the LLM's work?

We want to know how many tokens a generation consumes, why repeated file reads increase cost and whether the model reuses a cached prompt. This also gives us a baseline for comparing context strategies in our research prototype.

`791438d` fixed the chat history DTO issue described in [phase 13](#phase-13). `9a4e4ae` added event token estimates. `764655c`, `6f0aa94` and `a3579b2` added model usage rows, a telemetry advisor and daily usage responses.

### How are we counting tokens?

There are three places where we store token information. Each answers a different question.

| Entity | How tokens are calculated | What we use them for |
| --- | --- | --- |
| `ChatEvent` | Local tokenizer estimate for the event's content | Show how much text or code an event contains |
| `ChatMessage` | Provider-reported input or output summed across the completed calls in that attempt | Display the usage associated with the chat turn |
| `UsageLog` | Provider-reported usage for one model call | Measure consumption, caching and research metrics |

[LLMResponseParser](../src/main/java/com/Shubh/Projects/Prompt2App/llm/LLMResponseParser.java) uses the JTokkit tokenizer and the `O200K_BASE` encoding.

```java
event.setTokensUsed(ENCODING.countTokensOrdinary(event.getContent()));
```

For example, the body of `<file path="src/App.tsx">Hello</file>` is `Hello`. The estimate counts tokens in that body. The tags, file path, system prompt, tool parameters and previous conversation can also consume tokens in the actual model call. Some providers include reasoning in their reported output usage. A locally created `THOUGHT` event uses zero tokens.

Use `UsageLog` when calculating the total amount of model usage. Adding event estimates to the reported total would count some of the same text twice.

### Why do we get multiple usage rows for one generation?

Suppose the user asks to modify `src/App.tsx`. The model first requests its contents. Spring AI runs the tool and sends another request containing the result. We now have two model calls, even though the browser sent one chat request.

```mermaid
sequenceDiagram
    participant U as User
    participant F as FileTreeAdvisor
    participant T as ToolCallingAdvisor
    participant A as TelemetryAdvisor
    participant M as Model
    participant DB as PostgreSQL
    U->>F: Generate or edit application
    F->>T: Prompt with file tree
    T->>A: First model call
    A->>M: Prompt and available tools
    M-->>A: Text, tool request and usage
    A->>DB: Save usage row 1
    A-->>T: Complete round
    T->>T: Execute Read_Files
    T->>A: Second model call including tool result
    A->>M: Updated conversation
    M-->>A: Generated files and usage
    A->>DB: Save usage row 2
    A-->>T: Complete round
    T-->>U: Final streamed response
```

We create [TelemetryAdvisor](../src/main/java/com/Shubh/Projects/Prompt2App/llm/advisors/TelemetryAdvisor.java) inside the service for each generation attempt. Its order is `ToolCallingAdvisor.DEFAULT_ORDER + 1`, so it runs inside the tool loop. The file tree advisor runs once at the start (originally `DEFAULT_ORDER - 1`, now `-2` to leave room for the build-error advisor in [phase 23](#phase-23)).

If we collected usage only from the outer `Flux<String>`, some metadata-only chunks would already have been discarded by `mapNotNull`. The outer response can also contain combined usage from the tool loop. Measuring inside the loop gives us a separate row for each model call.

### When do streamed chunks contain token usage?

With our OpenAI Responses API configuration, Spring AI 2.1.1 attaches the usage totals to the terminal chunk of each model call. We checked its `ResponsesStreamAssembler` implementation. Regular text and tool-call chunks contain `EmptyUsage`. A terminal chunk may have no visible text, which is why the telemetry advisor must see it before we convert the stream to strings.

`capture()` runs for each chunk. It skips missing usage and updates the same `UsageLog` builder whenever usage is present. For other providers, the way we collect usage depends on what their values represent.

| Usage reported across chunks | Meaning | Correct calculation |
| --- | --- | --- |
| Missing, missing, 300 | Final total | Keep 300 |
| 100, 200, 300 | Running total (cumulative snapshot) | Keep 300 |
| 100, 50, 150 | New tokens (incremental deltas) | Sum to 300 |

Our builder keeps the latest reported snapshot. Summing cumulative snapshots would count the same tokens multiple times. The existing code handles the first two patterns when each snapshot contains the full totals. If a future provider reports token deltas or only some fields at a time, we will need to check its usage semantics, accumulate deltas correctly and preserve earlier known fields when later fields are missing. An unavailable measurement stays null.

### How do we add usage across tool calls?

Each advisor has its own `totalTokens` field. `completed()` runs after a successful model call, so the first call enters the `if` block and later calls enter the `else` block.

| Model invocation | Input tokens | Output tokens | Running attempt total (input / output) |
| --- | ---: | ---: | --- |
| Initial request | 2,500 | 100 | 2,500 / 100 |
| Request after Read_Files | 3,500 | 2,000 | 6,000 / 2,100 |

We add each completed call once. The chat-save worker later calls `messageTokens()` to read the totals. If any call has missing input or output usage, the corresponding total stays null to reflect the missing data. Actual usage for failed or cancelled calls is kept separately in their usage rows when available.

Both methods are `synchronized` because they access the same mutable totals. The lock belongs to the individual advisor instance. It prevents overlapping read/write operations and makes updates visible across threads. The current tool loop is sequential, and the chat save follows completion, so the lock is extra protection against concurrent access. It is released when `completed()` returns the `Mono`, before the database write runs.

### Why do we use `Flux.usingWhen()`?

`TelemetryService.record()` returns a `Mono<Void>`. A Reactor publisher is lazy. Returning it from a `doOnComplete` callback without subscribing would leave the database write unexecuted.

`usingWhen` allows us to start a model stream, collect metadata in a builder and run a cleanup publisher when the stream ends. Think of `Mono.just(usageLog).flatMap(telemetryService::record)` as a simple example of composing an asynchronous save: the operator subscribes to the Mono returned by the lambda. `usingWhen` applies that idea to a resource lifecycle, with separate callbacks for completion, failure and cancellation.

```mermaid
flowchart TD
    A[Subscribe to a model round] --> B[Create UsageLog builder and increment order]
    B --> C[Observe incoming ChatResponse chunks]
    C --> D{How did this round end?}
    D -->|Complete| E[Save COMPLETED row]
    D -->|Error| F[Save FAILED row]
    D -->|Cancel| G[Save CANCELLED row]
    E --> H[Forward completion]
    F --> I[Forward original error]
    G --> J[Clean up after cancellation]
```

The five parameters describe when to run each publisher.

| Parameter | What it does in our advisor |
| --- | --- |
| Resource supplier | Creates a new builder when a model round is subscribed to |
| Resource closure | Starts the model stream and captures metadata from its chunks |
| Async complete | Adds the completed call's totals and saves the row |
| Async error | Saves a failed row with any usage received so far |
| Async cancel | Saves a cancelled row when the subscriber disconnects or stops the stream |

`usingWhen()` coordinates the publishers. The callbacks run as Reactor receives their signals and may run on the same thread or different threads depending on the schedulers. On normal completion or error, it waits for the cleanup publisher before forwarding the terminal signal. On cancellation, the cleanup can finish independently because the downstream subscriber has already cancelled.

We therefore have two different completion milestones. Each individual model stream ends and attempts to save its usage. After the tool loop has completed all its model calls, the outer generation stream ends and `concatWith()` starts saving the chat and generated files. The outer `doOnCancel()` can log the client disconnection before cancellation reaches the active telemetry advisor, which then attempts to save a cancelled usage row. If the chat-save phase has already started, the model rounds have already completed.

### Why does TelemetryService use `then()`?

```java
return Mono.fromRunnable(() -> usageLogRepository.save(usageLog))
        .subscribeOn(Schedulers.boundedElastic())
        .doOnError(error -> log.error("Usage write failed", error))
        .onErrorComplete()
        .then();
```

| Operator | What it does |
| --- | --- |
| `fromRunnable()` | Wraps the database save so it runs on subscription. It emits no data. |
| `subscribeOn(boundedElastic())` | Runs the blocking JPA write on a worker thread. |
| `doOnError()` | Logs the database exception. |
| `onErrorComplete()` | Changes a database error into a normal completion signal. |
| `then()` | Waits for the upstream operation and returns `Mono<Void>`. |

For example, `Mono.just("saved").then()` discards the string and completes with no value. Here `fromRunnable()` is already empty, so `then()` mainly makes the completion-only type explicit. Using `Mono.<Void>fromRunnable(...)` would also work without `then()`. The thread remains determined by the publisher and scheduler.

We allow generation to continue if the telemetry database write fails. The error is logged, and the usage row may be missing. A failed model call still propagates its original error after the cleanup attempt. We avoid retrying a paid model request just to save its usage record.

### What does the generation ID achieve?

We have three IDs in `usage_logs`.

| ID | Purpose |
| --- | --- |
| `generationId` | Groups model calls belonging to one user-initiated generation, including its automatic build repairs |
| `traceId` | Finds logs from a particular request and its operation spans |
| `responseId` | Identifies the provider's particular model response |

The same generation and trace IDs appeared in several rows when we inspected the database. That was expected. `new AtomicInteger()` starts at zero, and the advisor calls `incrementAndGet()` when each model round starts. This gives the first row invocation order 1, the next row 2, and so on. Each row also has its own provider response ID when reported.

Originally `TelemetryAdvisor` created its own generation ID and invocation counter. In `bc1c5e0`, `AIGenerationServiceImpl` began creating both and passing them to the advisor. An automatic repair creates a fresh telemetry advisor with its own token totals and reuses the generation ID and counter.

```mermaid
flowchart TD
    G[Generation G1: Create app] --> C1[Model call 1: request file reads]
    G --> C2[Model call 2: generate code]
    G --> C3[Model call 3: automatic build repair]
    H[Generation G2: Fix runtime error] --> C4[Model call 1: fix runtime code]
    H --> C5[Model call 2: automatic build repair if needed]
```

For research, the generation ID lets us group token usage across multiple model calls and calculate how many tokens were needed to reach a successful build, including automatic repair. We can also measure cache reuse and the number of model invocations for each generation. The trace ID helps us find the related HTTP request and its logs. The invocation counter is an `AtomicInteger` shared within the generation. A new user request gets a fresh generation ID and counter, even when the chat session is the same. See [phase 23](#phase-23) for how these values are reused during automatic repair.

The unique constraint on `(generation_id, invocation_order)` helps prevent two usage rows being recorded with the same position. Advisor context is a Java map passed along the advisor chain. It can carry identifiers for server-side work. The model only receives context that our code adds to its messages or tool results.

### What did our cache-read metrics tell us?

From the two model calls for one generation observed on 24 December, the numbers were as follows.

| Invocation | Prompt tokens | Completion tokens | Cached input | Cache reads / input |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 2,509 | 97 | 0 | 0% |
| 2 | 3,610 | 2,631 | 2,497 | 69.2% |

The whole generation used 6,119 input tokens, 2,728 output tokens and 2,497 cached input tokens. Its cache-read ratio is `2497 / 6119 = 40.8%`. Cached tokens are already part of the prompt token count. Cache writes represent a prefix prepared for possible reuse. Do not add either cache count to the total token consumption.

An unavailable cached-token measurement is stored as null. A value of zero means the provider reported no cached tokens. To calculate an aggregate cache ratio, sum cached tokens and prompt tokens over the same calls where both measurements are present. This prevents missing values from looking like cache misses.

We use a Spring Data interface projection in [UsageLogRepository](../src/main/java/com/Shubh/Projects/Prompt2App/repository/UsageLogRepository.java) to return the aggregate values without fetching every `UsageLog` entity. The current `/api/usage/today` endpoint gets the signed-in user from `AuthUtil` and optionally filters by project. The daily range is UTC midnight inclusive to the next midnight exclusive. Soft-deleted projects still count towards token usage, since their earlier model calls consumed tokens.

Read-only query for inspecting one generation (replace the example ID).

```sql
SELECT invocation_order, response_id, prompt_tokens, completion_tokens,
       cached_tokens, cache_write_tokens, status, trace_id
FROM usage_logs
WHERE generation_id = '00000000-0000-0000-0000-000000000000'
ORDER BY invocation_order;
```

At this stage, TTFT and deployment stage durations were in logs. [Phase 26](#phase-26) covers the later deployment observations, dashboards and custom generation metrics. Direct GPU memory and KV-cache eviction experiments would require a controllable inference server such as vLLM.

### Debugging the next streaming failure

On 24 December, the first text appeared about 3.7 seconds after generation began. About 152 seconds after the start, Spring AI logged `Aggregation Error`. The shown log ended before the exception's stack trace. It did not establish whether the cause was a rate limit, a transport failure or something else. It also showed `files=0` from the file tree advisor, although the project normally starts with a React template. We should check PostgreSQL file metadata and MinIO before assuming the model has the starter files.

`SimpleLoggerAdvisor` was already attached in `AIChatConfig`. The framework log level was `INFO`, so its `DEBUG` request and response messages were hidden. For local debugging we can enable only that advisor with:

```yaml
logging:
  level:
    org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor: DEBUG
```

Setting `org.springframework.ai: DEBUG` also includes other Spring AI debug logs. Debug logs can contain full prompts, tool results and generated source. Use them only where that content is appropriate to log. The logger may never print the final aggregated response if the stream fails before completion.

We simplified `doOnError` in the service to log `error` as the final SLF4J argument. This prints the full stack trace and nested causes. Check for the actual exception, such as HTTP 429 for rate limiting or an I/O timeout. Inspect the `FAILED` or `CANCELLED` usage rows and the provider response ID if it was available. The failure can happen after the browser already received HTTP 200 and some text.

### Preparing chat events for repairs

`MessageRole` describes who sent a message. A build error or repair describes what occurred during a generation. Commit `d5ba52f` adds `BUILD_ERROR` and `REPAIR` to `ChatEventType`, and `e3c6393` documents how the event and DTO fields can hold error paths and repair details. The execution and repair services will create these events. Browser runtime errors are handled in [phase 21](#phase-21). Existing `<message>`, `<file>` and `<tool>` parsing stays the same.

`@Enumerated(EnumType.STRING)` saves enum names as strings. Hibernate can add a PostgreSQL `CHECK` constraint containing the allowed enum values when it creates the table. Hibernate 7.2.4's schema updater checks column type and length but does not reconcile an existing check constraint just because Java enum constants changed. Check the database before storing the new types:

```sql
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE conrelid = 'chat_events'::regclass AND contype = 'c';
```

If the existing constraint lists only the original four event types, migrate the constraint to include the new values while retaining the existing rows. A fresh database gets the new allowed values when Hibernate creates the table. No migration has been run as part of this change.

## Phase 17

### 26–27 December · Turning stored source files into a live preview

Until now, the generation service wrote React files to MinIO. The user could inspect or download them, but we needed an environment where the application actually runs. `bcc4e0e` added the Node.js reverse proxy, and `7ee1d36` added the Kubernetes manifests. `e5dc03d` moved MinIO bucket names into `StorageConfig` to keep storage settings together.

The preview manifests under [k8s/dev](../k8s/dev/) define our local development setup. Commit `9179b5e` adds the Fabric8 and Redis dependencies. Spring Boot uses Fabric8 to communicate with Kubernetes, and Redis stores which preview pod serves each project.

```mermaid
flowchart TD
    B[Spring Boot] -->|Kubernetes API| P[Assign preview Pod]
    B -->|Save route| R[(Redis)]
    M[(MinIO)] --> S
    subgraph PREVIEW[Preview Pod for project 3]
        S[Syncer container] --> V[Shared workspace /app]
        V --> N[Node.js runner and Vite]
    end
    P --> S
    U[Browser] --> X[Node.js reverse proxy]
    X -->|Look up hostname| R
    X -->|HTTP and WebSocket traffic| N
```

### Why do we have two containers in a pod?

A container is an environment with an image, its own root filesystem and processes. The pod is the Kubernetes unit that groups our two containers. They share the pod's network and can mount a common volume.

| Container | What is installed | What it does |
| --- | --- | --- |
| `syncer` | MinIO command-line client `mc` and shell utilities | Copy the project's files from MinIO and keep them updated |
| `preview` | Node.js, npm and pnpm | Install React dependencies, check builds and serve Vite |

Both containers mount the same `emptyDir` volume at `/app`. When the syncer writes `/app/src/App.tsx`, the runner can read that exact file. Each preview pod has its own workspace. The workspace survives an individual container restart and is removed when the pod is deleted. MinIO stores the persistent source.

We also mount a node-local `hostPath` at `/pnpm-store` in the runner. pnpm can reuse downloaded package content from the same node's cache. Each project still has its own `node_modules` and local lockfile. This store can survive pod deletion. In Kind, the Kubernetes node is itself a Docker container, so the host path belongs to that node. The shared writable cache is for development; isolating untrusted customer code is separate work before production.

### What is the warm pool?

Our [preview-pods.yml](../k8s/dev/preview-pods.yml) Deployment asks Kubernetes for two idle preview pods. Each container stays alive using `sleep infinity` while waiting for a project to be assigned. The runner first installs pnpm. The readiness probe checks that pnpm is available.

When the user clicks Preview, Spring Boot claims an already initialized pod. Changing the `status` label to `busy` removes that pod from the idle selector. The ReplicaSet can create another idle pod to maintain the pool. This saves the user from waiting for the initial container creation and pnpm installation. The project's own dependency installation and build still need to run.

The replica count of two describes idle capacity. With one assigned preview, we expect two idle pods and one busy pod (three total). With two assigned previews, we expect four. Check the `status` and `project-id` labels to see which pods are assigned. The Redis and reverse proxy pods belong to separate Deployments.

### How do MinIO, Redis and the reverse proxy communicate?

MinIO runs outside the Kubernetes cluster in Docker. An `ExternalName` service creates the DNS alias `minio-service` for `host.docker.internal`. The MinIO CLI connects on port 9000. The service just resolves a hostname; Docker's port mapping makes the external container reachable.

After the preview is ready, Spring Boot writes a routing entry to Redis.

```text
route:project-3.app.domain.com = 10.244.0.7:5173
```

The Node.js [reverse proxy](../proxy/index.js) reads the `Host` header to identify the project, looks up the hostname in Redis, forwards the request to Vite and sends its response back to the browser. The frontend uses the project hostname in its iframe URL. The pod IP is an internal address used by the proxy to forward requests. It also forwards WebSocket upgrades, which Vite uses for hot module replacement (HMR). The [preview status API in phase 24](#how-does-the-frontend-know-that-a-preview-has-expired) is a separate request used to check availability.

```mermaid
sequenceDiagram
    participant B as Browser
    participant X as Reverse Proxy
    participant R as Redis
    participant V as Vite in the preview Pod
    B->>X: GET project-3.app.domain.com:8090
    X->>R: GET route:project-3.app.domain.com
    R-->>X: 10.244.0.7:5173
    X->>V: Forward HTTP request
    V-->>X: Application response
    X-->>B: Return response
    B->>X: WebSocket upgrade for HMR
    X->>R: Find current pod
    X->>V: Forward WebSocket connection
    V-->>X: File update notifications
    X-->>B: Forward WebSocket updates
```

Earlier in local development, a hostname entry in `/etc/hosts` resolved each project domain to `127.0.0.1`. We now use `preview.domain: localhost` in `application.yaml`. For example, `http://project-3.localhost:8090` resolves to the local machine in modern browsers, so we can create new projects without adding host entries. A port-forward from the reverse proxy Service's port 80 to local port 8090 still provides access to the proxy. In deployment, the `PREVIEW_DOMAIN` environment variable can override the backend setting and `VITE_PREVIEW_DOMAIN` can configure the matching frontend preview hostname. We would need wildcard DNS and an external load balancer for the deployed domain. There is no need to create a separate Kubernetes Service for each project while the proxy can reach the assigned pod directly.

Why did we make this change? Every new project used to require another manual `/etc/hosts` entry, because that file maps individual hostnames and does not support wildcard entries. With `.localhost`, a new project can immediately use its own hostname. All these hostnames resolve to the same local reverse proxy, but the HTTP `Host` header still identifies the project, allowing the proxy to look up the correct Redis route. For example, `project-3.localhost` and `project-4.localhost` reach the same proxy port and are forwarded to their respective pods. Existing previews must be deployed again once after changing the domain so their new route keys are registered.

### What do `localhost` and `0.0.0.0` mean here?

Containers in the same pod share a network namespace. Our typical pod has these two interfaces.

| Interface | Example IP | Purpose |
| --- | --- | --- |
| `lo` (loopback) | `127.0.0.1` | Communication within the pod |
| `eth0` | `10.244.0.7` | Communication through the pod's network |

The actual pod IP is assigned by Kubernetes. Both the syncer and runner can reach an application listening on the pod's localhost. The reverse proxy runs in a different pod, so it must connect to `10.244.0.7:5173` in this example.

| How Vite binds | Request to `127.0.0.1:5173` inside pod | Request to pod IP on port 5173 |
| --- | --- | --- |
| `--host 127.0.0.1` | Works | Fails |
| `--host 10.244.0.7` | Fails | Works |
| `--host 0.0.0.0` | Works | Works |

`0.0.0.0` is a wildcard binding address. It asks Linux to accept connections on that port through every local IPv4 interface. It works with addresses assigned to the pod, and the reverse proxy still connects to the real pod IP. The table describes binding behavior and assumes networking rules permit the connection. See [Vite's host configuration](https://vite.dev/config/server-options#server-host).

### Restricting preview pod traffic and MinIO access

The [NetworkPolicy](../k8s/dev/preview-network-policy.yml) selects every pod with `app: preview`, including the idle warm pool. Ingress means incoming connections to those pods. Egress means connections initiated by those pods. Once we declare both policy types, Kubernetes allows traffic matching the specified rules and blocks other ordinary pod traffic. Replies to an allowed connection can still flow back. A second policy can add allow rules for the same pods.

Only the reverse proxy can initiate application traffic to Vite on TCP port 5173. Spring Boot still executes commands through the Kubernetes API, and Vite health probes still run inside the preview pod. NetworkPolicy enforcement requires a supported network plugin. Kind's current default networking plugin supports it. On GKE, the cluster also needs network policy enforcement enabled.

#### How do CIDR ranges work?

An IPv4 address contains 32 bits, usually written as four numbers separated by dots. CIDR (Classless Inter-Domain Routing) adds a slash followed by the number of fixed bits at the start of the address. The remaining bits can vary. We use it in `ipBlock` to identify an individual IP or a range of IPs.

| CIDR | Meaning in our policy |
| --- | --- |
| `0.0.0.0/0` | All IPv4 addresses |
| `10.0.0.0/8` | All addresses starting with `10`, including Kind's pod and service networks |
| `172.16.0.0/12` | Private addresses from `172.16.0.0` to `172.31.255.255` |
| `192.168.0.0/16` | Private addresses starting with `192.168` |
| `127.0.0.0/8` | Loopback address range |
| `169.254.0.0/16` | Link-local addresses, used for communication on a local network link |
| `192.168.65.254/32` | One exact IPv4 address, an example of a Docker host address |

We allow TCP ports 80 and 443 for public HTTP/HTTPS traffic, using `0.0.0.0/0` with the private and local ranges in `except`. This allows npm and pnpm to download packages while blocking ordinary connections to internal pod and service addresses. The `/0` here describes an IP address range, while Vite's `--host 0.0.0.0` determines which local interfaces its server listens on.

#### What is kube-dns and why must we allow it?

DNS translates names into IP addresses. A pod normally sends DNS requests to the `kube-dns` Service in the `kube-system` namespace. CoreDNS pods behind that Service answer Kubernetes service names and forward other queries when required. The pods have the label `k8s-app: kube-dns`. Our egress rule requires both the namespace and pod labels to match, so we allow connections to those DNS pods on port 53 only. DNS commonly uses UDP, with TCP available for responses that need it.

```mermaid
flowchart TD
    P[Preview syncer] -->|DNS request on port 53| S[kube-dns Service]
    S --> D[CoreDNS pod]
    D -->|ExternalName lookup| M[minio-service resolves to host.docker.internal]
    M -->|Return actual host IP| P
    P -->|TCP port 9000| H[MinIO on Docker host]
```

The `minio-service` ExternalName gives the syncer a stable name for MinIO. Its DNS answer eventually contains the Docker host IP. A NetworkPolicy uses IP addresses and pod labels rather than DNS names. The setup script resolves `host.docker.internal` from the Kind node and adds a second egress policy with that IP as a `/32` on TCP port 9000. This keeps the MinIO exception specific to one destination, even though the host's address may differ on another machine.

The DNS rule and the MinIO exception also matter during initial sync and file watching. Both containers share the same pod network, so the same NetworkPolicy applies to the runner and the syncer.

#### How do we make MinIO read-only?

NetworkPolicy checks IP addresses and ports. It cannot identify read, write or delete operations inside an HTTP request. MinIO enforces those permissions itself. Since MinIO implements the S3 API, it understands the S3-compatible IAM [JSON policy](../compose/minio/preview-readonly.json). The bucket resource `arn:aws:s3:::projects` and the object resource `arn:aws:s3:::projects/*` refer to different levels of access.

| Permission | Why the syncer needs it |
| --- | --- |
| `s3:GetBucketLocation` | Find the bucket's region |
| `s3:ListBucket` | Discover project files before mirroring |
| `s3:ListenBucketNotification` | Receive file-change notifications for `mc mirror --watch` |
| `s3:GetObject` | Download a file from the projects bucket |

MinIO denies operations that the account has no permission for, including `PutObject` and `DeleteObject`. Spring Boot uses separate credentials to save generated files. The syncer receives only its restricted credentials through a Kubernetes Secret. This account can read the projects bucket, so isolating reads to each individual project would require per-project credentials or a separate file service. The preview pod also disables automatic mounting of a Kubernetes API token because it does not need API access.

Run `scripts/setup-preview-access.sh` after starting Kind. On the first run it generates a private MinIO root password and a separate preview password in the Git-ignored `compose/minio.env` file. Compose and Spring Boot use this file, and a one-off MinIO client container provisions the restricted account. The script creates its Secret, applies the network policies and updates the idle pool. Existing assigned pods need to be recreated to receive the new credentials.

We verified the MinIO policy against a disposable MinIO instance. A read-only syncer downloaded an object and received an updated version through `mc mirror --watch`. Its attempted upload and deletion were rejected, and the original object remained intact.

We also tested the network rules in a temporary Kind cluster while the main cluster was stopped.

| Connection | Result |
| --- | --- |
| Reverse proxy to preview on port 5173 | HTTP 200 before and after applying the policy |
| Preview A to Preview B on port 5173 | HTTP 200 before policy, timed out afterward |
| Preview to Redis on port 6379 | Timed out |
| Preview DNS resolution and health probe inside the same pod | Worked |
| Preview to a disposable host listener on port 9000 | Timed out until the exact host IP was allowed, then returned HTTP 200 |

Repeat these checks after applying the setup script to the main cluster, then test a normal deployment, file update and dependency installation. The temporary cluster and test storage were removed after testing.

### Linux commands used by our preview service

#### How does Kubernetes execute a command?

Our Java service uses `execCommand()` to run a program inside an already running container. The Kubernetes API receives a command array. Its first element names the executable and the remaining elements contain arguments for that executable.

For a simple command such as `sha256sum /app/package.json`, we can pass `"sha256sum", "/app/package.json"` directly. Linux starts `sha256sum` and passes the file path as its argument.

If we want to redirect its output into a file, we need a shell to interpret the `>` operator. We pass `"sh", "-c", "sha256sum /app/package.json > /tmp/hash.txt"`. The shell reads the entire command string, sets up the output redirection and starts `sha256sum`. The shell also understands conditions such as `if` and `&&`, variable substitution and the background operator `&`.

```mermaid
flowchart TD
    J[Java execCommand] --> K[Kubernetes exec API]
    K --> Q{Does the command use shell syntax?}
    Q -->|No| D[Start sha256sum with file path argument]
    Q -->|Yes| S[Start sh -c with a command string]
    S --> O[Shell interprets operators and redirection]
    O --> P[Start the requested program]
    D --> R[Return output and exit code]
    P --> R
```

Passing `>` directly as another argument to an executable would leave the program to interpret that literal argument. It would not automatically redirect output. That is why our hash command runs directly, while the condition that checks the installed hash and the background Vite launch use `sh -c`.

#### What happens when we start a background process?

The syncer mirrors the project into the shared workspace. The paths are an example for project 3.

```bash
mc mirror --overwrite minio/projects/3/ /app/
nohup mc mirror --overwrite --watch minio/projects/3/ /app/ </dev/null > /app/sync.log 2>&1 &
```

The first command copies files. The watcher keeps running and synchronizes changes made in MinIO. Vite sees changes in `/app` and can update the browser through HMR.

| Shell syntax | Meaning |
| --- | --- |
| `sh -c "command"` | Run the command string through a shell, which understands operators and redirections |
| `&&` | Execute the next command only if the preceding command succeeds |
| `nohup` | Let a process ignore the hangup signal when the launching shell disconnects |
| `</dev/null` | Connect standard input to an empty source, so the background command does not need terminal input |
| `> /app/dev.log` | Write standard output to the specified file, replacing its previous contents |
| `2>&1` | Send standard error to the same destination as standard output |
| `&` | Start the command in the background so the shell can return |

Linux uses descriptor `0` for input, `1` for normal output (`stdout`) and `2` for error output (`stderr`). These streams are independent. A process can print diagnostics to either stdout or stderr.

When launching Vite or the MinIO watcher, we want the process to keep working after the exec connection closes. Vite listens for browser HTTP requests and watches the project files for changes. Its terminal shortcuts are optional, so its normal operation can continue without keyboard input. Redirecting stdin with `</dev/null` gives the process an empty input stream that returns end-of-file (EOF) immediately if read, without waiting for someone to type into the terminal. If a process actually needs input, this redirection would leave it without that input.

```mermaid
flowchart LR
    I["/dev/null"] -->|stdin 0| V[Background Vite process]
    V -->|stdout 1| L["/app/dev.log"]
    V -->|stderr 2| L
```

The shell processes `> /app/dev.log` before `2>&1`, so descriptor 2 uses the same destination as descriptor 1. The final `&` is a separate operator that starts the program in the background. The shell can return to Java while Vite keeps serving requests.

In the earlier service we used `npm run dev -- --host 0.0.0.0 --port 5173`. The first standalone `--` tells npm to pass the following options to the script in `package.json`. If the `dev` script says `vite`, Vite receives `--host` and `--port`. See [npm run-script](https://docs.npmjs.com/cli/v9/commands/npm-run-script/).

The local deployment changes use `pnpm run dev --host 0.0.0.0 --port 5173 --strictPort`. pnpm passes arguments after the script name to that script. `--strictPort` makes the process fail if its requested port is taken. Redis routes always target port 5173, so silently moving to another port would break the preview.

## Phase 18

### 27 December · Making the deployment service reliable

The original [KubernetesDeploymentService](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/KubernetesDeploymentService.java) could assign a pod, start synchronization, launch Vite and register a route. We noticed several problems when thinking through concurrent requests and build failures. Commit `6321650` contains the deployment and dependency refresh improvements.

| Earlier implementation | Current implementation |
| --- | --- |
| Authenticated deployment endpoint without a project permission check | `@PreAuthorize` requires project edit permission, preparing for eventual automatic code repair |
| Two requests could deploy the same project | Redis deployment lock for each project |
| Select first idle pod and edit its labels unconditionally | Select a ready idle pod and use Kubernetes resource version to claim it |
| Reuse any assigned Running pod and return its URL | Check Vite, replace a stale pod, synchronize and verify the project again |
| Run `npm install` and Vite in one background command list | Use the pnpm store and wait for dependency installation, TypeScript check and build |
| Wait for WebSocket closure and discard output | Wait for the actual exit code and capture stdout and stderr |
| Sleep for 500 ms before returning the preview URL | Poll Vite before registering the route |
| Log deployment success unconditionally after commands were launched | Log actual command results, stage durations, total duration and deployment failures |

```mermaid
flowchart TD
    A[User clicks Preview] --> B[Check project edit permission]
    B --> C{Acquire project lock?}
    C -->|No| D[Return HTTP 409]
    C -->|Yes| E{Existing pod responds on its IP?}
    E -->|Yes| F[Reuse pod]
    E -->|No| G[Remove stale preview if present]
    G --> H[Claim a ready idle pod]
    F --> I[Sync project files]
    H --> I
    I --> J[Install dependencies]
    J --> K[TypeScript check and build]
    K -->|Failure| L[Capture command diagnostics and handle failure]
    K -->|Success| M[Start watcher and Vite for a new pod]
    M --> N{Vite responds?}
    N -->|No| L
    N -->|Yes| O[Register route and return preview URL]
    L --> P[Release project lock]
    O --> P
```

### Can viewers use Preview?

The deploy endpoint requires edit permission because it can synchronize files, rebuild the app and eventually trigger automatic code repairs. Owners and editors can click Run Preview, while viewers cannot call that endpoint successfully. A viewer can still open an existing reachable preview URL while its Redis route is active. The reverse proxy currently forwards requests based on the hostname and does not check project membership. Private preview authorization is future work. For now, we keep the current behavior.

### Why do we need two kinds of concurrency control?

Spring Boot handles multiple HTTP requests concurrently even if we run just one instance. We could use an in-memory per-project lock in that setup. A Redis lock lets different Spring Boot instances share the same rule: only one deployment at a time for a given project. Kubernetes optimistic concurrency control solves a separate problem: two different projects trying to claim the same idle pod.

#### Problem 1. Two requests deploy the same project

```mermaid
sequenceDiagram
    participant A as Request A (project 3)
    participant B as Request B (project 3)
    participant R as Redis
    A->>R: Create lock if absent (owner A)
    R-->>A: Success
    B->>R: Create same lock if absent (owner B)
    R-->>B: Key already exists
    Note over B: Return 409, deployment in progress
    A->>A: Claim pod, sync, install, verify and start preview
    A->>R: Release lock if owner is A
    R-->>A: Deleted
```

Think of Redis as a key-value store shared by our Spring Boot instances. The Redis key is `lock:deploy:project:3`, which identifies the project being deployed. Its value is a unique UUID generated for the request that owns this lock. `setIfAbsent(key, owner, LOCK_TTL)` performs the set-if-missing and expiration atomically. A deployment for a different project can acquire its own key and proceed concurrently.

We give the lock a ten-minute expiration. If the Spring Boot process crashes or is killed, its `finally` block may never execute. Without an expiry, the key could remain in Redis indefinitely, preventing every future deployment of that project. Redis automatically removes the key when its expiry is reached.

#### Why do we keep renewing the lock?

A sync, installation, TypeScript check and build may together take longer than ten minutes. `renewLock()` does two things. It checks that our request is still the current owner and, if so, resets the expiry to ten minutes from the present moment.

| Time | Deployment action | New expiry time |
| --- | --- | --- |
| 0 min | Acquire lock | Minute 10 |
| 3 min | Renew before dependency installation | Minute 13 |
| 6 min | Renew before the TypeScript check | Minute 16 |
| 9 min | Renew before the build | Minute 19 |
| 12 min | Deployment completes and releases the lock | Key removed |

These times are illustrative. A lock renewal at minute 3 leaves another ten minutes available, and a renewal at minute 6 extends the deadline again.

`runChecked()` renews the lock before each foreground or launch command. There are also explicit renewals before deleting a stale pod, after pod lookup and cleanup, before publishing the route and before cleaning up a failed deployment. The renewal after lookup must run for every path through the method, whether we found a working pod, deleted a stale one or found no assigned pod. If the old pod was deleted, renewing twice is harmless.

```lua
if redis.call('get', KEYS[1]) == ARGV[1] then
    return redis.call('pexpire', KEYS[1], ARGV[2])
end
return 0
```

Here `ARGV[2]` is the lease duration in milliseconds. Redis returns 1 when the expiry is updated and 0 when the current request cannot renew it. `renewLock()` turns an unsuccessful renewal into HTTP 409, stopping the deployment before the next stage.

Renewal is needed by the current deployment flow and dependency refresh. A future automatic repair loop could also use the same lease, but it would need to bound or renew the lock during long model calls and check ownership again before continuing. Our current code renews at stage boundaries. There is no separate watchdog continuously renewing in the background. Normal commands have a three-minute maximum exit-code wait and background launch commands have a 30-second wait. We rely on a single shared Redis instance and bounded operations. If a process is paused beyond its lease, renewal cannot undo work it already started. The deployment lock also cannot prevent concurrent AI generations from changing files in MinIO.

#### How do we release a Redis lock safely?

Suppose request A acquires a lock but stalls until it expires. Expiring the key does not stop request A's Java code. Request B can then acquire the same key with a different owner UUID. If A eventually reaches its `finally` block and issues a normal `DEL`, it could delete B's lock while B is still deploying.

```mermaid
sequenceDiagram
    participant A as Request A
    participant R as Redis
    participant B as Request B
    A->>R: Acquire project 3 lock (owner-a)
    R-->>A: Success
    Note over A,R: A stalls for over 10 minutes without renewing
    Note over R: Redis expires the lock key
    B->>R: Acquire project 3 lock (owner-b)
    R-->>B: Success
    Note over B: Deployment is still running
    A->>R: Resume and release from finally (owner-a)
    R-->>A: Return 0, current owner is owner-b
    B->>R: Finish and release (owner-b)
    R-->>B: Delete lock and return 1
```

Without the Lua ownership check, A could delete B's lock and a third request could start while B is still deploying. The owner UUID is what lets Redis distinguish the old deployment from the new one, even when both use the same project lock key.

Redis runs the following Lua script as one operation. `KEYS[1]` is the key in the Java list, and `ARGV[1]` is the owner UUID passed as an argument. Lua list indexes start at 1.

```lua
if redis.call('get', KEYS[1]) == ARGV[1] then
    return redis.call('del', KEYS[1])
end
return 0
```

If the owner matches, Redis removes the key. If the key has expired or the owner changed, the script returns zero. `finally` releases an acquired lock on both success and failure. If Redis is temporarily unavailable, we log the release failure and rely on expiry. Releasing this key allows future deployment requests. The separate route entry remains, so the preview keeps running. See [Redis locking](https://redis.io/docs/latest/manual/patterns/distributed-locks/).

#### Problem 2. Two different projects claim the same idle pod

The project locks for projects 3 and 4 are different. The earlier service listed idle pods and picked the first result. Both requests could see the same pod and try to write its labels.

```mermaid
sequenceDiagram
    participant A as Project 3
    participant B as Project 4
    participant K as Kubernetes API
    A->>K: List ready idle pods
    K-->>A: Pod X, resourceVersion 100
    B->>K: List ready idle pods
    K-->>B: Pod X, resourceVersion 100
    A->>K: Update Pod X if version is 100
    K-->>A: Assigned successfully
    B->>K: Update Pod X if version is 100
    K-->>B: 409 Conflict
    B->>K: Try another ready idle pod
```

Kubernetes supplies `resourceVersion` for each resource. Its purpose here is similar to optimistic locking with Hibernate's `@Version`. We build a pod update from the candidate we listed, then pass its original version to `lockResourceVersion(...).update()`. Kubernetes can reject a stale update. On 409 (conflict) or 404 (pod disappeared), we try another candidate from the list. If there are no suitable ready candidates, we return 503. See [Kubernetes API resource updates](https://kubernetes.io/docs/reference/using-api/api-concepts/#updates-to-existing-resources).

The version changes when Kubernetes saves a change to the pod object. Examples include assigning `project-id=3`, changing `status` from `idle` to `busy`, updating annotations or container status, and marking the pod for deletion. Reading the pod, editing files inside the container or renewing its Redis route does not directly change its `resourceVersion`. Kubernetes generates the value and we pass it back unchanged.

#### What is `.withOwnerReferences(owners)` doing?

Kubernetes ownership metadata describes the resource responsible for managing a child's lifecycle. An idle pod has a controller owner referencing its ReplicaSet.

```yaml
ownerReferences:
  - kind: ReplicaSet
    name: preview-pool-abc123
    controller: true
```

During assignment, we filter out the controlling ReplicaSet owner, keeping any other owner references, then call `.withOwnerReferences(owners)` on the `PodBuilder`. We also set `status=busy` and `project-id=3` in the same version-checked update. The builder constructs the modified pod object. The subsequent Kubernetes API update saves it.

```mermaid
flowchart LR
    R[Warm pool ReplicaSet] --> I[Idle Pod A]
    R --> J[Idle Pod B]
    J -->|Claim and detach ReplicaSet owner| C[Assigned Pod B for project 3]
    R --> N[Replacement idle Pod C]
    S[Spring Boot DeploymentService] -->|Manages preview lifecycle| C
```

The assigned pod now has labels outside the ReplicaSet's idle selector. Spring Boot takes responsibility for the detached pod. This created the need for the reaper in [phase 24](#phase-24). Redis route expiry alone does not delete a Kubernetes pod.

### Why was waiting for WebSocket closure insufficient?

The Fabric8 client's `exec()` is similar to running `kubectl exec` to launch a command inside an already existing container. It uses a connection to the Kubernetes API to carry the command's input, output and execution status.

We previously used an `ExecListener` callback like this.

```java
public void onClose(int code, String reason) {
    data.complete("Done");
}
```

The `code` in this callback is a WebSocket close status. If `npm install` fails because a package does not exist, the Linux process can end with exit code `1` and the WebSocket can still close normally with code `1000`. The callback would complete with `Done`, allowing deployment to continue. It also wrote the command output into buffers that nobody read.

Now we keep the stdout and stderr buffers and ask Fabric8 for the process status.

```java
ByteArrayOutputStream stdout = new ByteArrayOutputStream();
ByteArrayOutputStream stderr = new ByteArrayOutputStream();
// The exec call connects these buffers to the container command's output streams.
Integer exitCode = execWatch.exitCode().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
```

The future holds the exit status that will eventually arrive. Calling `.get(timeout, unit)` blocks the current Java thread while waiting for it. `try (ExecWatch execWatch = ...)` is Java's try-with-resources syntax. Since the watch is a closeable resource, Java closes its connection when the block exits, including when an exception is thrown. We decode the bytes as UTF-8 and return a `CommandResult` containing the exit code and both output strings.

```mermaid
sequenceDiagram
    participant J as Java deployment service
    participant K as Kubernetes exec connection
    participant P as Process in runner container
    J->>K: Execute pnpm run build
    K->>P: Start command
    P-->>K: stdout and stderr
    K-->>J: ByteArrayOutputStream buffers
    P-->>K: Exit status 1
    K-->>J: exitCode future completes with 1
    J->>J: Build CommandResult and throw DeploymentCommandException
```

An exit code of 0 means success. Any reported non-zero code means failure. We use -1 when no exit code is available or the wait times out. The WebSocket and Linux command statuses answer separate questions. If the exit status is unknown, a process may still be running inside the container. We discard the assigned workspace on this kind of failure so the next deployment does not start another build alongside it. An interruption also restores Java's interrupt flag.

### How are build errors captured now?

We explicitly run these foreground commands in order inside the runner container. The container's working directory is `/app`.

```bash
pnpm install --store-dir /pnpm-store --prefer-offline --no-frozen-lockfile
pnpm exec tsc --noEmit
pnpm run build
```

The store caches package contents on the node. `--prefer-offline` uses cached contents when possible and still allows downloads. `--no-frozen-lockfile` lets pnpm update the local lockfile when the generated `package.json` changes. The lockfile stays inside the preview workspace; the LLM does not need to generate it.

`tsc --noEmit` checks TypeScript without writing compiled JavaScript into the workspace. Vite handles transforming and bundling the code during the build, so TypeScript can check our types without generating extra source files. `pnpm run build` runs the project's build script (normally Vite in the React starter). Vite's dev server can start even when a type check or build fails, so we perform these checks before starting a new preview server. Existing previews also synchronize files and repeat the build checks on deployment.

For example, the model could generate:

```typescript
const age: number = "twenty";
```

TypeScript might print `TS2322: Type 'string' is not assignable to type 'number'`. Our [CommandResult](../src/main/java/com/Shubh/Projects/Prompt2App/dto/deploy/CommandResult.java) carries the command's exit code, stdout and stderr. `runChecked()` logs its stage and elapsed time. On failure it throws [DeploymentCommandException](../src/main/java/com/Shubh/Projects/Prompt2App/errors/DeploymentCommandException.java), which also carries the stage and the complete captured result.

If the initial deployment fails, the service attempts to delete its assigned pod and route while it still owns the Redis lock. A known failure in a reused pod can leave that pod available. The diagnostics were originally retained in the exception and logs. [Phase 23](#phase-23) uses them to persist build-error and repair events in chat history.

### What is the difference between a Running pod and a working preview?

Kubernetes uses pod phases to summarize the lifecycle.

| Phase | Meaning |
| --- | --- |
| Pending | Waiting for scheduling or container setup |
| Running | Containers have been created, with at least one running, starting or restarting |
| Succeeded | All containers finished successfully and will stay stopped |
| Failed | All containers terminated, at least one unsuccessfully, with no further restart |
| Unknown | Kubernetes cannot determine the phase |

Kubernetes also tracks the state of each individual container. `Waiting` means the container is preparing to start, `Running` means its main process is executing, and `Terminated` means it has exited. Kubernetes manages these states separately from the overall pod phase. `Terminating` in the kubectl output indicates that pod deletion has begun. It is different from the pod's lifecycle phase. See [Kubernetes pod lifecycle](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/#pod-phase).

In our warm pool, the main shell runs `npm install -g pnpm@10 && sleep infinity`. After pnpm is installed, `sleep infinity` keeps the container alive while it waits for assignment. Without a long-running main process, the shell would exit after the installation and Kubernetes would restart the container under the Deployment's default restart policy. Spring Boot uses Kubernetes exec to start Vite as an additional background process after assigning a project. Consider what happens if Vite crashes:

```text
Pod (phase: Running, status label: busy)
  Runner container (state: Running)
    Main shell/sleep infinity   running
    Vite process               crashed
  Syncer container (state: Running)
    Main shell/sleep infinity   running
```

Vite's exit or a failed TypeScript command does not automatically stop the main process or put the entire pod into the Failed phase. We need to interpret four different indicators.

| Indicator | What it tells us |
| --- | --- |
| Kubernetes pod phase | Overall lifecycle of the pod |
| Kubernetes container state | Whether an individual container's main process is waiting, running or terminated |
| Our `status=idle` or `status=busy` label | Whether the pod is waiting in the warm pool or assigned to a project |
| Vite HTTP check (`isViteRunning()`) | Whether the dev server responds successfully |

The Kubernetes Ready condition in our manifest only checks pnpm availability, so an idle pod can be Running and Ready without Vite. The Java service checks Vite separately before making the preview available. We use the busy label to select assigned pods for cleanup, as explained in [phase 24](#phase-24).

`findActivePod(3L)` asks the Kubernetes API for pods in our namespace with `app=preview`, `project-id=3` and `status=busy`. The label filters must all match. The service also skips pods with a `deletionTimestamp` because a requested deletion can take time. The first matching pod is returned, or `null` if there is none. A busy label only tells us the pod was assigned to a project. The actual readiness check below determines whether to reuse it or replace it. When claiming a new pod, we additionally skip any idle candidates whose Kubernetes readiness probe has not yet passed.

The code in `isViteRunning()` first checks that the pod has an IP and is in the Running phase. Then it launches a small JavaScript program inside the runner using `node -e`.

```javascript
fetch(process.argv[1], {
    signal: AbortSignal.timeout(2000),
    headers: { connection: 'close' }
}).then(async response => {
    await response.body?.cancel();
    if (!response.ok) process.exitCode = 1;
}).catch(() => { process.exitCode = 1; });
```

The service passes the URL `http://10.244.0.7:5173/` as an additional argument in this example. `node -e` executes JavaScript supplied as a command-line string. `process.argv[1]` holds that URL. `fetch()` sends an HTTP GET request and returns a Promise. `AbortSignal.timeout(2000)` gives that request two seconds. The connection header asks the server to close the connection after the response. Once the response arrives, `.then()` checks the status and `await response.body?.cancel()` stops reading the unnecessary response body. `response.ok` is true for HTTP status codes 200–299. An HTTP 404 or 500 can still resolve the fetch Promise, so we explicitly set exit code 1 for unsuccessful statuses. Network failures and the HTTP timeout reach `.catch()`, which also sets exit code 1. Java waits up to five seconds for the whole Node process, and `successful()` checks whether its exit code is zero.

We probe the pod IP because this is the interface the reverse proxy must access. `waitForVite()` repeats the check, sleeping 500ms between attempts, for about 30 seconds. If it never responds, we run:

```bash
tail -n 80 /app/dev.log
```

This reads the last 80 lines of Vite's log. We include those lines in the readiness failure. The pod may be Running while the dev process has crashed or failed to bind its port. Checking HTTP before registering the route reduces this problem. The HTTP check establishes that the server responds; we still need browser tests to establish that the page renders and works. See [Node.js command-line options](https://nodejs.org/api/cli.html) and [AbortSignal](https://nodejs.org/api/globals.html#static-method-abortsignaltimeoutdelay).

`System.nanoTime()` is used for the readiness deadline and timing logs. It provides elapsed time independent of normal wall-clock adjustments. The logs now include individual stage duration, exit code, whether the pod was reused and total deployment duration. These will be helpful when comparing a cold installation to a warm pod and testing concurrent preview requests.

### How was automatic repair originally planned?

The manual deployment endpoint is `POST /api/projects/{id}/deploy`, which returns a preview URL. At this stage we planned repair when a user triggered deployment. The automatic generation-and-build flow is now described in [phase 23](#phase-23). The original planned flow was:

```mermaid
sequenceDiagram
    participant U as Frontend
    participant A as AI generation service
    participant S as Deployment service
    participant K as Kubernetes Pod
    participant DB as Telemetry and chat events
    U->>A: Generate application (generation G1)
    A-->>U: Code and future generation ID
    U->>S: Request preview of G1 (new HTTP trace)
    S->>K: Install and build
    alt Compilation error
        K-->>S: Exit code and diagnostics
        S->>DB: Future BUILD_ERROR event
        S->>A: Future bounded automatic repair with same G1
        A->>DB: Future REPAIR event and model usage row
        A->>A: Save corrected source to MinIO
        S->>K: Sync and verify again
    end
    S-->>U: Ready preview URL
    opt Browser reports runtime error
        U->>U: Display error below preview
        U->>A: Fix with AI (new HTTP trace, same G1 when appropriate)
    end
```

Build diagnostics will help the repair agent locate affected files using the existing `Read_Files` tool. Runtime JavaScript errors happen in the browser, so pod logs alone cannot capture all of them. A future Playwright verifier can capture page errors, console errors and failed network requests; the actual browser preview can also report errors to the frontend. The user would choose when to fix runtime errors, while compile-time failures would trigger a bounded automatic repair before the preview is returned.

The original plan changed in [phase 23](#phase-23): automatic repair now occurs during generation, preserves the generation ID and appends events to the same assistant message. A user-triggered runtime repair starts a new generation. Per-call usage and latency logging are implemented. File-version coordination, aggregate dashboards and repeatable quality benchmarks remain research work.

### What have we verified so far?

The code compiles. Nine targeted tests covering telemetry, usage aggregation and deployment passed. The deployment tests use mocked Redis and Kubernetes clients. One test checks that a second deployment request is rejected at the project lock. Another simulates a conflicting pod claim, a successful claim of a different pod and a failed build. It verifies that the build's stderr reaches the exception, Vite is not started, no route is registered, the new pod is cleaned up and the lock is released. We ran these tests with the Mockito agent explicitly loaded because the execution environment blocked its dynamic self-attachment.

These were mocked deployment tests. Later live browser tests also confirmed HTTP 409 contention, pod reuse, expiry and crash recovery. See [phase 25](#phase-25). A sustained concurrency benchmark remains pending. To inspect a live development pod after a preview request, the following read-only commands can help (substitute the real pod name).

```bash
kubectl get pods -n prompt2app-dev-namespace -l app=preview --show-labels
kubectl exec -n prompt2app-dev-namespace POD -c preview -- ls /app
kubectl exec -n prompt2app-dev-namespace POD -c syncer -- tail -n 80 /app/sync.log
kubectl exec -n prompt2app-dev-namespace POD -c preview -- tail -n 80 /app/dev.log
```

Check the pod labels, command exit codes and the per-stage timing logs. If a deployment is rejected, inspect the first failing command before looking at the reverse proxy. If a build passes but the browser shows a white screen, inspect browser runtime errors. The successful build and HTTP readiness probe do not verify all React behavior.

## Phase 19

### Connecting our frontend to Spring Boot

React runs in the browser. During development, Vite serves the React application on port 5173, and Spring Boot serves the API on port 8080. We added [CorsConfig](../src/main/java/com/Shubh/Projects/Prompt2App/config/CorsConfig.java) while preparing to test the frontend. To understand why, we need to look at where the browser actually sends a request.

### What is an origin?

An origin consists of the protocol, hostname and port. All three must match for two URLs to have the same origin.

Suppose the browser is displaying `http://localhost:5173`.

| Request destination | Same origin? | Why? |
| --- | --- | --- |
| `http://localhost:5173/api/projects` | Yes | All three values match. Paths can differ. |
| `http://localhost:8080/api/projects` | No | Different port |
| `https://localhost:5173` | No | Different protocol |
| `http://127.0.0.1:5173` | No | Different hostname |

We also have two different request headers to understand.

| Header | What it tells the server |
| --- | --- |
| `Host` | Which hostname and port the request is intended for |
| `Origin` | The origin of the page making the request, when the browser includes this header |

We already use `Host` for routing in our [Kubernetes reverse proxy](#how-do-minio-redis-and-the-reverse-proxy-communicate). The same idea applies here. These headers have different purposes, even when their values match.

### What happens if React directly calls the backend?

```javascript
fetch("http://localhost:8080/api/projects")
```

The page stays open on port 5173. The API request goes to port 8080. You can see this in Chrome DevTools under Network → Request URL. The browser sees a cross-origin request.

Browsers have a Same-Origin Policy that restricts JavaScript from accessing responses from other origins. For example, it protects a user from a different website reading their private banking data just because they are signed in to their bank. CORS allows a backend to tell the browser which other origins are permitted to access its responses.

### What is an OPTIONS preflight request?

Imagine we are creating a project with a POST request containing JSON and an `Authorization: Bearer <token>` header. For this cross-origin request, the browser first checks whether the backend permits the method and headers.

```http
OPTIONS /api/projects HTTP/1.1
Host: localhost:8080
Origin: http://localhost:5173
Access-Control-Request-Method: POST
Access-Control-Request-Headers: Authorization, Content-Type
```

Spring checks its CORS allowlist and can respond with:

```http
HTTP/1.1 200 OK
Access-Control-Allow-Origin: http://localhost:5173
Access-Control-Allow-Methods: GET, POST, PUT, DELETE, OPTIONS, PATCH
Access-Control-Allow-Headers: Authorization, Content-Type
```

```mermaid
sequenceDiagram
    participant B as Browser (React on 5173)
    participant S as Spring Boot (8080)
    B->>S: OPTIONS preflight with Origin
    S-->>B: CORS permission headers
    B->>S: Actual POST with JWT and JSON
    S->>S: Validate JWT and project permissions
    S-->>B: Response and CORS headers
```

The browser sends the OPTIONS request automatically. Some simpler cross-origin requests do not require preflight, but their responses are still subject to the browser's CORS checks. Postman and server-to-server HTTP clients can call the backend without being subject to browser CORS rules.

### What did we configure in Spring Boot?

```java
registry.addMapping("/**")
        .allowedOrigins("http://localhost:5173", "http://localhost:5174")
        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
        .allowedHeaders("*")
        .allowCredentials(true);
```

| Setting | Meaning |
| --- | --- |
| `/**` | Apply these rules to all URL paths |
| `allowedOrigins` | Explicitly permit our two React development origins |
| `allowedMethods` | Permit the listed HTTP methods, including preflight |
| `allowedHeaders` | Permit headers such as Authorization and Content-Type |
| `allowCredentials(true)` | Allow credentialed cross-origin browser requests, such as requests with cookies |

Our frontend currently sends a Bearer JWT. Allowing the `Authorization` header lets the browser send that token, and the backend still validates it on protected endpoints. `allowCredentials(true)` is compatible with our explicit origin list. A wildcard allowed origin cannot be used with this credential setting.

The authentication token comes from the backend's `AuthResponse` JSON. React saves it in `localStorage` under `auth_token` and explicitly attaches it to the `Authorization: Bearer ...` header. A cookie-based flow would instead use a `Set-Cookie` response and the browser would send matching cookies automatically. The sidebar preference cookie in the frontend is unrelated to authentication.

We also added `.cors(Customizer.withDefaults())` in [SecurityConfig](../src/main/java/com/Shubh/Projects/Prompt2App/security/SecurityConfig.java). It tells Spring Security to use the MVC CORS configuration. A preflight has no actual Bearer token, so the CORS check needs to happen before authentication rejects the request. See [Spring Security's CORS guide](https://docs.spring.io/spring-security/reference/servlet/integrations/cors.html).

### How does our Vite proxy actually work?

In `src/lib/api.ts` of the frontend checkout (now a sibling directory of the backend), the API base URL defaults to an empty string. So a request for project data becomes `fetch("/api/projects")`. The browser resolves this relative URL against the current page, making the request `http://localhost:5173/api/projects`.

The Vite development server receives the request and reads the following setting in the frontend's `vite.config.ts`.

```typescript
proxy: {
    "/api": {
        target: process.env.PROMPT2APP_BACKEND || "http://localhost:8080",
        changeOrigin: true
    }
}
```

The target address is known to Vite. React can keep using relative URLs. There are now two separate HTTP connections.

```mermaid
sequenceDiagram
    participant B as Browser (React)
    participant V as Vite (5173)
    participant S as Spring Boot (8080)
    B->>V: GET /api/projects, Host localhost:5173
    V->>V: Match /api proxy rule
    V->>S: GET /api/projects, Host localhost:8080
    S-->>V: HTTP 200 and project JSON
    V-->>B: Forward HTTP 200 and project JSON
```

The browser only sees the original request and response on port 5173. Vite makes the separate server-to-server request and sends the result back. This is why a successful proxied request is same-origin from the browser's perspective. Spring Boot may still see an `Origin` header forwarded by Vite and apply its CORS rules.

### What does `changeOrigin: true` change?

The destination comes from `target`. `changeOrigin` controls the Host header on the forwarded request.

| | `changeOrigin: true` | `changeOrigin: false` |
| --- | --- | --- |
| Browser's request destination | `localhost:5173` | `localhost:5173` |
| Vite's forwarding destination | `localhost:8080` | `localhost:8080` |
| Forwarded `Host` header | `localhost:8080` | `localhost:5173` |

Both generally work with our local Spring Boot API. We use `true` so the upstream request has the backend's hostname. This matters more when the receiving server routes based on Host. The option does not rewrite the browser's origin or its response URL.

### What happens if we remove the proxy?

| React request | With Vite proxy | Without Vite proxy |
| --- | --- | --- |
| `fetch("/api/projects")` | Vite forwards it to Spring Boot | Vite receives it, but there is no API forwarding rule |
| `fetch("http://localhost:8080/api/projects")` | Goes directly to Spring Boot | Goes directly to Spring Boot |

An absolute backend URL bypasses the Vite proxy. A relative URL alone only tells the browser to request its own origin. CORS is useful if we use direct API requests, including when the production frontend and backend are on different domains.

The proxy gives us a single browser-facing address, keeps backend addresses out of the frontend's API URLs and lets us route `/api` paths independently of the UI. In production, we can use a reverse proxy or gateway to achieve the same routing. Vite's development proxy is available only while running the development server. It is not included in the production React build.

**What we verified.** Three MVC tests passed. Preflights from ports 5173 and 5174 are allowed, an unlisted origin is rejected and an actual request to a protected endpoint still requires authentication. These tests use the real CORS and security configuration with mocked services. To test the frontend, start Spring Boot and Vite, then inspect Request URL, Host, Origin and the response headers in the browser Network tab. The later live tests verified the actual frontend through its Vite proxy. The MVC tests cover direct cross-origin requests.

## Phase 20

### Why the SSE stream must wait for file persistence

At this stage, the frontend displayed streamed messages, tool calls and file edits, and the user clicked Preview after generation. The deployment service read the files from MinIO. [Phase 23](#phase-23) later included automatic deployment and repair in the same stream.

Previously, we saved the generated files and chat messages using a background task inside `doOnComplete()`.

```java
.doOnComplete(() -> Schedulers.boundedElastic().schedule(() -> {
    finalizeChat(...);
}))
```

`schedule()` starts the task on a background thread and returns immediately. The SSE stream could close before all the files were saved. If the user clicked Preview at that moment, the deployment could read old or incomplete files and report a build error.

We replaced the separately scheduled save with `concatWith()` in [AIGenerationServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java).

```java
.concatWith(Mono.<String>fromRunnable(() -> {
    finalizeChat(...);
}).subscribeOn(Schedulers.boundedElastic()))
```

- `concatWith()` starts the save after the AI finishes streaming successfully.
- `Mono.fromRunnable()` wraps our existing save method. It emits no additional text to the frontend parser.
- `subscribeOn(Schedulers.boundedElastic())` keeps the blocking PostgreSQL and MinIO work on a background thread.

```mermaid
flowchart TD
    A[AI finishes streaming] --> B[Save generated files and chat messages]
    B --> C{Save successful?}
    C -->|Yes| D[SSE completes successfully]
    D --> H{Saved turn confirmed by one history fetch?}
    H -->|Yes| E[Frontend enables Preview]
    H -->|No| I[Preview deployment stays disabled]
    E --> F[Deploy the saved files]
    C -->|No| G[Stream error reaches doOnError]
```

The frontend must wait for successful stream completion before enabling Preview. Receiving the model's `<message phase="completed">` tag only tells the parser that the AI finished generating text. The save can still be in progress at that point. A failed save now propagates through the reactive pipeline, although an HTTP 200 status may already have been sent when streaming began.

### Why do we fetch chat history if the frontend already parses the stream?

There are two stages in the editor.

| Stage | What happens |
| --- | --- |
| Live generation | The backend forwards raw LLM text over SSE. The frontend's `parseEvents()` reads the message, tool and file tags and displays them as they arrive. Generated files also appear in the Code tab. |
| After generation | The backend parses the complete response, saves files and batch-inserts chat events. The frontend fetches the saved chat history and replaces its temporary events with the persisted events. |

This second step is called reconciliation. It gives the frontend the saved message IDs, ordered events and the `THOUGHT` event calculated by the backend. Once automatic deployment was included in the SSE lifetime, that saved timing label appeared too late. The frontend now records `performance.now()` before sending the chat request and creates a temporary `THOUGHT` event when the first non-empty model text arrives. It is displayed before the live parsed events, including during building and repair. We measure it only once per user request. The browser estimate includes API round-trip time, whereas the saved backend TTFT starts after authorization and chat-session setup. After SSE completes, the same single history fetch replaces the temporary event with the authoritative saved `THOUGHT` event. No polling or additional model tokens are needed.

The [JDBC batching](#verify-batching-in-the-console) optimizes writing events to PostgreSQL. The [LEFT JOIN FETCH](#why-use-left-join-fetch-with-a-read-only-transaction) query optimizes reading messages and their events. Both work alongside the frontend's live parser.

### Why did we remove polling?

In `use-project-chat.ts`, the frontend used to enter a `saving` phase after SSE ended and fetch the history repeatedly. The old loop waited for increasing delays and could make up to five history requests before finding the new saved chat turn.

That made sense when SSE could complete while the backend was still saving. Each poll repeated authentication, database reads, DTO mapping and network transfer of the history. It also delayed enabling Preview. Now `concatWith()` ensures the successful SSE stream only completes after file and chat persistence.

The current stream finishes after saving and any required deployment or repair. The frontend enters a `refreshing` phase and calls `GET /api/projects/{projectId}/chat` once. It checks for a new saved USER and ASSISTANT message pair matching the submitted prompt. The check uses message IDs to distinguish the new turn from older identical prompts. It does not count generated files or compare the parser's output.

```mermaid
sequenceDiagram
    participant U as Frontend
    participant A as AI service
    participant D as PostgreSQL and MinIO
    U->>A: Send prompt
    Note over U: Show prompt and waiting indicator
    loop Generated chunks
        A-->>U: SSE text
        U->>U: Parse and render live events
    end
    A->>D: Save files and chat events
    D-->>A: Persistence finished
    Note over A,U: File edits also trigger build and possible repair (phase 23)
    A-->>U: SSE completes
    U->>A: GET chat history (once)
    A->>D: Fetch saved messages and events
    A-->>U: Return structured chat history
    U->>U: Confirm saved turn and enable Preview
```

Generation failures, cancellation and missing saved turns return the editor to `idle` so the user can send another message. The deployment button stays disabled until another generation is successfully saved. An existing preview can still be viewed. This readiness flag is currently kept in the frontend session. Persistent generation status across reloads remains future work.

Clicking Stop during model generation calls `AbortController.abort()` in the frontend and closes the streaming fetch. The server's outer Reactor publisher receives cancellation and logs it in `doOnCancel()`. The telemetry cleanup described in [phase 16](#phase-16) can still run for the cancelled model invocation. Once saving, building or repairing begins, the frontend disables Stop so these operations can finish. In a live cancellation check, we disconnected after the first model chunk and later found the previous chat history unchanged. This confirms that the cancelled prompt did not become a saved chat turn in that test.

**Frontend verification.** All four chat interaction tests and 12 API contract tests passed, along with TypeScript checking. The interaction tests confirm that live text and file drafts render before a history fetch, that only one history refresh occurs, and that failed, cancelled or unconfirmed generations keep deployment disabled.

**What we verified.** The updated Java code compiled, and the later live preview tests in phases 21 and 22 succeeded. We have not separately measured the time between model completion and file persistence in a live request.

## Phase 21

### Why did a generated app pass the build but fail when we used it?

We generated a system-design whiteboard. The preview loaded, but clicking to place a component produced an error in `Index.tsx`.

```text
Uncaught TypeError: crypto.randomUUID is not a function
```

TypeScript and Vite can build an application containing `crypto.randomUUID()`. However, this browser API requires a secure context. Our preview is served through a plain HTTP hostname, such as `http://project-3.app.prompt2app.com:8090`. The browser can expose `crypto.randomUUID()` on localhost or HTTPS but omit it in an ordinary HTTP preview. See [MDN's randomUUID documentation](https://developer.mozilla.org/en-US/docs/Web/API/Crypto/randomUUID).

To check this, select the preview iframe in the browser console and run:

```javascript
window.isSecureContext
typeof crypto.randomUUID
```

An insecure context can return `false` and `"undefined"`. In `24a6c3d`, we added a rule to [AIPromptConfig](../src/main/java/com/Shubh/Projects/Prompt2App/llm/AIPromptConfig.java) requiring generated apps to work on HTTP previews. The model should avoid unguarded secure-context API calls and can use `crypto.getRandomValues()` or a compatible UUID utility for client-side IDs. The prompt can reduce known mistakes. Giving the preview HTTPS is a future infrastructure improvement.

### How do we send runtime errors to our frontend?

The React app runs in a preview iframe. JavaScript exceptions occur inside that iframe's browser environment. Our Spring Boot service and Kubernetes pod logs cannot directly observe those browser exceptions. We use `window.postMessage()` to send a diagnostic event from the iframe to the parent editor.

Initially, the frontend had a `PreviewError` listener and a **Fix issues** button, but we needed a sender in each preview. Commit `6e58f3b` adds a platform-owned reporter to [proxy/preview-errors.js](../proxy/preview-errors.js), and `57585f5` integrates it into the proxy's HTML response. The generated project files remain unchanged.

```mermaid
sequenceDiagram
    participant E as Prompt2App editor
    participant P as Reverse proxy
    participant V as Vite
    participant I as Preview iframe
    E->>P: Load the preview URL in iframe
    P->>V: Request document
    V-->>P: HTML response
    P-->>I: HTML with reporter script before React modules
    I->>P: Request /__prompt2app/preview-errors.js
    P-->>I: Platform-owned JavaScript
    I->>I: Install listeners and run generated app
    I->>I: Uncaught JavaScript error
    I-->>E: postMessage(PreviewError)
    E->>E: Display error and Fix issues button
```

The proxy only intercepts document requests and injects the script into successful HTML responses. Other assets and Vite's HMR WebSocket continue through the existing proxy. When the HTML changes, we remove the old length and cache validators. A bounded buffer avoids retaining an unlimited HTML document in memory. The script is served from the preview origin using a reserved path, so it works across projects without adding an npm package to each application.

The reporter listens for two main browser events.

| Event | Example |
| --- | --- |
| `error` | `crypto.randomUUID()` throws during a click handler, or a script fails to load |
| `unhandledrejection` | An asynchronous operation rejects and the app has no rejection handler |

The message sent to the editor has the existing frontend's expected structure.

```json
{
  "type": "PreviewError",
  "subType": "Runtime Error",
  "payload": {
    "message": "Uncaught TypeError: crypto.randomUUID is not a function",
    "source": "src/pages/Index.tsx",
    "lineno": 75,
    "stack": "..."
  }
}
```

The actual source may be a full preview URL. The reporter sends messages only to configured editor origins (`PREVIEW_EDITOR_ORIGINS`, which defaults to localhost ports 5173 and 5174). The frontend's `PreviewPanel.tsx` checks both the sender window and the preview origin before displaying the event.

### What if multiple errors arrive?

Originally, `PreviewPanel` stored a single error in React state. Each new error replaced the previous one. We changed it to a list of errors in the separate frontend directory.

| File | Responsibility |
| --- | --- |
| `PreviewPanel.tsx` | Collect distinct errors and increment an occurrence count for repeats with the same message, type, file, line and column |
| `RuntimeErrorAlert.tsx` | Display the error count and expandable stack traces in a scrollable box |
| `ProjectView.tsx` | Build one repair prompt containing all collected errors |

For example, if the preview reports missing imports A and B, then A again, the panel shows two errors with A marked `×2`. Using React's functional state update ensures that errors received close together are both collected.

The box is limited to 420px or 60% of the preview height, whichever is smaller. The middle list scrolls while the header and **Fix issues** button remain visible. The button sends the collected errors in one AI request, including their messages, available source locations, stack traces and repeat counts. This reduces repeated LLM requests and helps the model analyze related errors together. The list is cleared on refresh, dismissal or when the repair request is accepted. Viewers can inspect the errors, while owners and editors can request fixes when chat generation is idle.

The button starts a normal chat request with a new generation ID. Any automatic build repairs triggered by that request share its new ID. See [phase 23](#phase-23) for the flow.

### Two problems we faced while testing

**`Cannot find module './preview-errors'` in the proxy container.** We introduced a new JavaScript module but the earlier Dockerfile copied only `index.js`. The updated Dockerfile copies both files. Rebuild the image, load it into Kind and restart the reverse proxy Deployment when changing its code. A running image does not pick up local source edits automatically.

**`java.net.ConnectException: Connection refused`.** In one inspection, the Kind API and Redis pod were running, but nothing listened on our Mac's ports 6379 and 8090. Spring Boot is running outside Kubernetes and expects Redis at localhost:6379. The browser expects the preview proxy at port 8090. These are separate port forwards.

```bash
kubectl port-forward svc/redis-service 6379:6379 -n prompt2app-dev-namespace
kubectl port-forward svc/reverse-proxy-service 8090:80 -n prompt2app-dev-namespace
```

Run each in its own terminal. A stop or restart of the cluster or forwarding session may require opening them again. Check the full exception for the failing address before assuming a refused connection came from the Kubernetes API.

**Verification.** The proxy tests cover error-event formatting, allowed parent origins, HTML injection before application modules and asset forwarding. In the live editor, the whiteboard's `crypto.randomUUID()` exception appeared in the **Issues Detected** panel with the correct file. In a later Brave test, we clicked a synchronous error button twice and an unhandled Promise rejection button once. The UI showed two separate errors and counted the first as ×2. Clicking Fix issues sent the combined diagnostics in one new chat turn and the repaired preview appeared. We also saw the deployment-success toast temporarily cover the repair controls. The alert initially appears at the bottom-left inside the preview area. It can now be dragged by its header to uncover application controls. Its position stays within the preview as the panel or workspace changes size. The [live testing results](live-testing-results.md) include the overlap and follow-up verification.

## Phase 22

### What if the AI adds a new dependency while the preview is running?

We already have HMR for ordinary source changes. Refer to [phase 17](#phase-17) for the MinIO watcher, shared workspace and WebSocket flow. HMR updates code when source files change. Installing an additional npm package is a separate job.

For example, suppose we ask the AI to add confetti to our countdown app using `canvas-confetti`. The model changes both `package.json` and a React component. The file watcher may update the component before the new library is installed. The preview will then report a missing import.

Commit `6321650` added dependency refresh to [AIGenerationServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) and [KubernetesDeploymentService](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/KubernetesDeploymentService.java).

### How do we check if package.json changed?

The original refresh flow used two checks because the saved manifest and installed dependencies have separate lifetimes. The first check below was removed from the chat flow when automatic deployment was added in phase 23.

1. Before overwriting files, `hasPackageJsonChanged()` filters the parsed `FILE_EDIT` events for the root `package.json`. Both `package.json` and `/package.json` are accepted. `reduce((previous, current) -> current)` takes the last generated version if the AI emits more than one edit for that file. We compare its complete contents with the original content from `ProjectFileService.getFileContent()`. An identical manifest does not schedule a refresh. If the file is new, or the previous content could not be read, we let the runner check its own installed hash.
2. After all files are saved, `refreshDependenciesIfActive()` checks the Redis route. A project without a route has no deployed preview that needs refreshing. The service acquires the same Redis lock as a manual deployment, rechecks the assigned Running pod and its IP, and performs an explicit MinIO sync. This matters because the background `mc mirror --watch` may not have copied the latest manifest and source yet.

Today the chat flow goes through automatic deployment, which syncs files and compares the current manifest against the installed hash. The standalone `refreshDependenciesIfActive()` helper is still available, but generation no longer calls it.

Inside the runner, we execute:

```bash
sha256sum /app/package.json
```

SHA-256 computes a fingerprint of the file's bytes. Even a small content change normally produces a different fingerprint. The command prints the hash and file path. After a successful install, we save its output into `/tmp/prompt2app-package.sha256`. This marker belongs to the runner and sits outside the AI-generated source tree.

| Situation | Current hash | Last installed hash | Action |
| --- | --- | --- | --- |
| Initial deployment | A | Missing | Install dependencies |
| Only source files changed | A | A | Skip install |
| Added a library to package.json | B | A | Install dependencies |
| Click Preview again | B | B | Skip install, still verify the build |

We also check that `node_modules` exists. On a new pod, neither the project directory `node_modules` nor the saved hash exists. The shell condition prints nothing, so Java receives an empty `installedHash`. Since `packageHash` is non-empty, the comparison fails and the service runs `pnpm install`. The shared pnpm store may already contain downloaded packages, but the new project still needs its own installed dependencies. Before installing, we remove the previous marker using `rm -f`. That way, a failed installation leaves no misleading success marker. We record the original manifest hash only after pnpm returns exit code zero. The shell's `printf '%s\n' "$1"` writes the hash passed as a separate argument, and `>` writes it to the marker file.

### How does the preview reload after installation?

After pnpm succeeds, we run the TypeScript and build checks from [phase 18](#phase-18). We then execute:

```bash
touch /app/index.html
```

`touch` updates the file's modification time without changing its contents. Vite watches the workspace and can send a full-page reload because the HTML file changed. We need this after the installation because an earlier HMR update could have arrived while the new package was still missing. The Vite server and MinIO watcher remain running. Finally, the service checks whether Vite responds.

### How does this fit into our asynchronous flow?

In the original dependency-refresh implementation, `concatWith()` from phase 20 waited for the generated files and chat rows to be saved before the SSE response completed. Dependency refresh started a separate Reactor subscription after persistence finished. [Phase 23](#phase-23) replaces that separate refresh in the chat flow with automatic deployment, which uses the same installed-hash check.

```mermaid
sequenceDiagram
    participant U as Editor
    participant A as AI save worker
    participant D as Dependency worker
    participant R as Redis
    participant K as Preview pod
    A->>A: Compare old and generated package.json
    A->>A: Save all generated files and chat rows
    opt Manifest changed
        A->>D: Start background refresh
        D->>R: Check active route and acquire lock
    end
    A-->>U: SSE completes after persistence
    opt Active preview with changed installed hash
        D->>K: Sync, pnpm install, record hash
        D->>K: Verify build and touch index.html
        K-->>U: Vite full reload through proxy
        D->>R: Release lock
    end
```

The original independent dependency worker used `Mono.fromRunnable()`, `subscribeOn(Schedulers.boundedElastic())` and its own `subscribe()`. Kubernetes exec, Redis calls and waiting for dependency installation involve blocking operations, so the worker runs them away from the streaming thread. In that earlier flow, the chat response did not wait for installation. The current flow waits for dependency installation and build verification before returning the preview. The same per-project Redis lock serializes it with manual deployments. `Retry.fixedDelay(60, Duration.ofSeconds(10))` permits 60 retries after the initial attempt, with a ten-second delay. The filter allows only HTTP 409 lock conflicts. Build and installation failures are logged as terminal errors, and `onErrorComplete()` completes this separate publisher. The saved generation is retained.

### How did we test it?

The user tested the countdown application's active preview and confirmed the dependency-refresh flow worked. Fifteen targeted Java tests passed, including the cases where the preview is inactive, the installed manifest hash matches and the manifest changes. The changed-manifest test checks that pnpm runs, the new hash is recorded, the build is verified and the reload command follows. Later live tests verified installing `dayjs` and a subsequent ordinary edit with the same installed hash and pod. A sustained concurrency benchmark remains pending. See [phase 25](#phase-25).

## Phase 23

### Why build as part of the chat request?

We want to show a preview as soon as the generated files have been saved and verified. The same SSE connection now includes the first model attempt, saving the files and chat, building the project, and one automatic repair attempt if needed. A conversational answer without file edits finishes without deploying a project.

### Understanding the complete generation flow

The reactive implementation follows this pseudocode.

```text
Create GenerationContext

Generate response using LLM
Wait for all model calls and telemetry to complete

Emit SAVING
Save project files and chat

If no file edits:
    Emit build-failed if this was a repair attempt
    Complete stream

Emit BUILDING
Deploy application

If deployment successful:
    Emit preview URL
    Complete stream

Otherwise:
    If automatic repair is allowed:
        Save BUILD_ERROR and REPAIR events
        Emit error and repair events, then REPAIRING
        Repeat generation and deployment using the same GenerationContext
    Otherwise:
        Save BUILD_ERROR event
        Emit error and build-failed events
        Complete stream
```

**What happens concurrently?** The frontend renders incoming chunks while the model continues generating. Independent user requests can run concurrently. Once started, the MinIO watcher and Vite run as background processes. Moving a blocking operation to `boundedElastic` frees the streaming thread while that operation executes.

**What waits before moving to the next stage?** Within one generation, the pipeline preserves the following order.

| Operation to complete | Next operation |
| --- | --- |
| Each model round and its telemetry write attempt | Next tool round or generation finalization |
| Full LLM response | Parse and save files and chat |
| File and chat persistence | Kubernetes deployment |
| Dependency installation, if needed | TypeScript and build verification |
| Build verification and Vite readiness | Return preview URL |
| Build error and repair event persistence | Automatic repair generation |
| Repair generation | Save corrected files and build again |
| Successful deployment or terminal failure | Complete SSE |

The following sequence diagrams show how these stages behave for different request outcomes. See [the explanation of `concatWith()` and `defer()`](#why-do-we-use-both-concatwith-and-defer) for how Reactor enforces the order.

### Flow 1 — Conversation without code changes

For example, the user asks us to explain React hooks. The LLM responds with a `MESSAGE` event with phase `completed`. `finalizeChat()` returns `false` because there are no file edits.

```mermaid
sequenceDiagram
    participant F as Frontend
    participant A as AI Service
    participant L as LLM
    participant D as PostgreSQL
    F->>A: Send user prompt
    A->>L: Generate response
    L-->>A: Explanation
    A-->>F: Stream explanation
    A-->>F: SAVING
    A->>D: Save chat messages and events
    Note over A: hasFileEdits = false
    A-->>F: Complete SSE
```

### Flow 2 — Successful build

When `finalizeChat()` finds file edits, it saves the files and chat and returns `true`. `BuildErrorResolverService` then invokes the Kubernetes deployment service, which syncs the files, installs dependencies if needed, checks the build and starts or reuses the preview. Its `BuildResult` contains the URL when deployment succeeds.

```mermaid
sequenceDiagram
    participant F as Frontend
    participant A as AI Service
    participant L as LLM
    participant D as PostgreSQL and MinIO
    participant K as Deployment Service
    F->>A: Create an application
    A->>L: Generate code
    L-->>A: Generated code
    A-->>F: Stream generated response
    A-->>F: SAVING
    A->>D: Save files and chat messages
    A-->>F: BUILDING
    A->>K: Deploy application
    K-->>A: Successful deployment
    A-->>F: Preview URL
    A-->>F: Complete SSE
```

The backend emits the preview URL through the stream. The frontend captures it and loads the preview after confirming the saved chat turn. The URL is a stream event and is not stored in `chat_events`.

### Flow 3 — Automatic repair succeeds

```mermaid
sequenceDiagram
    participant F as Frontend
    participant A as AI Service
    participant L as LLM
    participant D as PostgreSQL and MinIO
    participant K as Deployment Service
    F->>A: Send user prompt
    A->>L: Generate code
    L-->>A: Generated code
    A-->>F: Stream generated response
    A-->>F: SAVING
    A->>D: Save files and chat messages
    A-->>F: BUILDING
    A->>K: Deploy application
    K-->>A: Build error
    A->>D: Append BUILD_ERROR and REPAIR events
    A-->>F: Emit error and repair events
    A-->>F: REPAIRING
    A->>L: Generate repair with same GenerationContext
    L-->>A: Corrected code
    A-->>F: Stream corrected response
    A-->>F: SAVING
    A->>D: Save corrected files and append chat events
    A-->>F: BUILDING
    A->>K: Deploy again
    K-->>A: Success
    A-->>F: Preview URL
    A-->>F: Complete SSE
```

The original chat and generated files have already been saved before deployment begins. A failed build leaves the saved messages available. `handleBuildResult()` saves a `BUILD_ERROR` after every failed deployment and adds a `REPAIR` event when the error is repairable and an attempt is available. It passes the deployment error to `generateAttempt()` through the advisor context for the next model request.

There are two operations during repair:

| Method | Responsibility |
| --- | --- |
| `finalizeChat()` | Save the corrected files in MinIO and their metadata in PostgreSQL, then persist chat events |
| `appendEvents()` | Save additional events under the existing assistant message and update the original user and assistant token counts |

When saving build errors and repair notices, `appendEvents()` receives zero input and output tokens because the backend created those events. When the LLM generates a correction, the new attempt's reported token counts are added to the original turn.

### Flow 4 — Repair limit exhausted

```mermaid
sequenceDiagram
    participant F as Frontend
    participant A as AI Service
    participant D as PostgreSQL
    participant K as Deployment Service
    A-->>F: BUILDING
    A->>K: Deploy repaired application
    K-->>A: Build error
    Note over A: repairAttempt = 1, MAX_REPAIR_ATTEMPTS = 1
    A->>D: Append BUILD_ERROR to existing assistant
    A-->>F: Emit error event
    A-->>F: Emit build-failed event
    A-->>F: Complete SSE
```

Both the initial deployment failure and the final failure are saved as `BUILD_ERROR` events. The last diagnostic remains in the chat history so we can inspect it later. A non-repairable deployment failure follows the same terminal path immediately. If the repair generates no file edits or the repair LLM request itself fails, we emit `build-failed` without another deployment. The original build error remains saved.

### Flow 5 — Runtime error repair

```mermaid
sequenceDiagram
    participant P as Browser preview
    participant F as Frontend
    participant A as AI Service
    P-->>F: Report runtime error
    F->>F: Display error
    Note over F: User clicks Fix issues
    F->>A: New chat request with runtime diagnostics
    A->>A: Create new GenerationContext and generation ID
    A-->>F: Normal generation and build flow
```

Runtime errors are handled after the application is running. The runtime fix creates its own user and assistant messages. It can trigger automatic build repair as part of the new request. The user's chat session remains the same.

### How is GenerationContext reused?

We create one `GenerationContext` in `streamResponse()` for each user-initiated generation. The original generation starts at repair attempt zero.

```java
generateAttempt(context, null, 0);
```

When deployment reports a repairable error, we call the same method again with the existing context.

```java
generateAttempt(context, deploymentError, repairAttempt + 1);
```

| Field | Original generation | Automatic repair |
| --- | --- | --- |
| `generationId` | G1 | G1 |
| `invocationOrder` | Starts at 0, increases per model call | Continues the same counter |
| `userMessageId` | 101, after saving | 101 |
| `assistantMessageId` | 102, after saving | 102 |
| `nextSequence` | Starts at 1 | Continues after the original events |
| `repairAttempt` (method parameter) | 0 | 1 |

The message IDs point to rows in `chat_messages`. Keeping them in the context lets `appendEvents()` add repair events to the same assistant message and update both message token counts. Each attempt has its own response buffer and telemetry advisor.

```text
Assistant message #102
├── 0: THOUGHT
├── 1: MESSAGE (start)
├── 2: FILE_EDIT
├── 3: MESSAGE (completed)
├── 4: BUILD_ERROR
├── 5: REPAIR
├── 6: MESSAGE (start)
├── 7: FILE_EDIT
└── 8: MESSAGE (completed)
```

For telemetry, one generation ID groups all model calls and automatic build repairs until a successful deployment or terminal failure. This is how we measure tokens needed to reach a successful build, as described in [phase 16](#what-does-the-generation-id-achieve).

| Operation | Generation ID |
| --- | --- |
| Initial generation and tool calls | G1 |
| Automatic build repair | G1 |
| User clicks Fix issues for a runtime error | G2 |
| Automatic build repair of runtime fix | G2 |

### Why do we use both concatWith() and defer()?

In phase 20, `concatWith()` made the SSE stream wait for file and chat persistence. We now also need to stream saving, building, repair and preview events. The original `doOnComplete()` callback only observed the end of the LLM stream. Its separately scheduled save could continue after SSE had closed. By concatenating another publisher, we make that work part of the same stream.

`concatWith()` waits for the first publisher to complete before subscribing to the second one. Java still evaluates the arguments to `concatWith()` when we construct the pipeline. Consider this example with an initially empty buffer.

```java
StringBuilder buffer = new StringBuilder();

Flux.just("Hello", " world")
        .doOnNext(buffer::append)
        .concatWith(Flux.just("Saved: " + buffer))
        .subscribe(System.out::println);
```

The output is `Hello`, ` world`, and `Saved: `. Even though the last value is emitted after the first two, Java constructed it before any text was added to the buffer.

We can delay constructing that second publisher with `Flux.defer()`.

```java
StringBuilder buffer = new StringBuilder();

Flux.just("Hello", " world")
        .doOnNext(buffer::append)
        .concatWith(Flux.defer(() -> Flux.just("Saved: " + buffer)))
        .subscribe(System.out::println);
```

Now the last value is `Saved: Hello world`. The lambda inside `defer()` runs when `concatWith()` subscribes to it, after the first publisher completes.

Our generation service uses the same approach.

```java
.doOnNext(llmResponseBuffer::append)
.concatWith(Flux.defer(() -> finalizeAttempt(context, repairAttempt,
        llmResponseBuffer.toString(), timeToFirstText, telemetryAdvisor.messageTokens())))
```

This is a simplified version of the actual pipeline. `defer()` ensures we read the full response and the final telemetry totals when generation is over. `finalizeAttempt()` returns another `Flux` containing the saving and deployment stages.

```mermaid
flowchart TD
    A[Construct pipeline and empty buffer] --> B[Spring subscribes to the stream]
    B --> C[Append each LLM chunk to buffer]
    C --> D[LLM publisher completes]
    D --> E[concatWith subscribes to deferred publisher]
    E --> F[defer reads complete buffer and constructs finalization]
    F --> G[Emit SAVING and persist files and chat]
    G --> H[Emit build and repair events if needed]
    H --> I[Complete SSE]
```

Inside finalization, `Mono.fromCallable()` wraps the blocking save. `subscribeOn(Schedulers.boundedElastic())` selects the scheduler for the save when it is subscribed to. The operator itself does not start the save. Reactor subscribes to that publisher after emitting the `SAVING` event. We can therefore keep the code sequential without blocking a streaming thread while saving or building.

### Where does BuildErrorContextAdvisor run?

`BuildErrorResolverService` runs the existing deployment logic on a bounded elastic worker and returns a `BuildResult`. The worker receives the user ID captured from the authenticated chat request and rechecks edit permission and project visibility before deploying. Micrometer tracing correlates threads and requests, while this explicit permission check protects the project operation.

| Advisor order | Responsibility |
| --- | --- |
| `DEFAULT_ORDER - 2` | `FileTreeAdvisor` retrieves current paths once per attempt |
| `DEFAULT_ORDER - 1` | `BuildErrorContextAdvisor` appends diagnostics once per repair |
| `DEFAULT_ORDER` | `ToolCallingAdvisor` executes the model's tools |
| `DEFAULT_ORDER + 1` | `TelemetryAdvisor` observes each model call |

The error advisor reads the backend-generated `<error filename="...">` block from the Java advisor context and adds it to the repair prompt. The system prompt includes an example of receiving this input and returning the normal message, tool and file blocks for a repair attempt. A fresh tree is needed because the previous attempt could have created new files. As described in [phase 9](#why-the-same-file-was-read-again), preserving the full message list avoids dropping tool history. If the error advisor were inside the tool loop, Spring AI would pass the original Java context again and the advisor would add the error again for every new model call. The outer placement keeps the diagnostics in the original conversation as Spring AI appends the assistant tool call and its result. That keeps the prompt prefix consistent.

### How do we show progress without changing the SSE response type?

We retain `Flux<String>` and the same controller. The model still produces `<message>`, `<file>` and `<tool>` blocks. We reserve the following tags for the backend, because the actual build and preview status comes from Kubernetes. Diagnostic text is escaped before it is placed within a tag.

| Backend tag | Meaning |
| --- | --- |
| `<status>SAVING</status>` | Save files and persist chat |
| `<status>BUILDING</status>` | Verify the build and deploy |
| `<error filename="src/App.tsx">...</error>` | Captured build diagnostics with an optional source filename |
| `<repair>...</repair>` | Automatic repair attempt |
| `<status>REPAIRING</status>` | Generate corrected files |
| `<preview>...</preview>` | Verified preview URL |
| `<build-failed>...</build-failed>` | Terminal build or repair failure |

The backend uses the same generic tag parser to create `BUILD_ERROR` and `REPAIR` chat events from these server-generated tags. When compiler output identifies a source file, the optional `filename` attribute becomes the event's `filePath`. Errors without an identifiable file omit the attribute. These backend events use zero model tokens. The frontend parses the same tags alongside the original model protocol. The editor loads the preview after confirming the saved turn. If the single allowed repair fails, we keep the files and chat history, return a final failure tag, and allow the user to continue editing or manually retry deployment. Unknown exit statuses and infrastructure problems also end the repair flow, since another model call may not resolve them. The MVC async request timeout is now 30 minutes to accommodate the build and repair stages.

The `<preview>` tag sends the URL to the frontend for that live request. The frontend caches it locally so it can reopen the preview. A preview's later expiry or manual deployment happens independently of the saved chat turn. See [phase 24](#why-publish-to-redis-streams) for the lifecycle events we store separately.

The preview area displays stage-specific progress feedback using the actual frontend generation/build states. Thinking uses a brain icon, generating uses animated code lines, saving shows a save icon, building and repairing show a rotating progress ring, and finishing uses a spinning refresh icon. Success and failure have their own terminal icons. The text animation and indicators follow the stage changes received by the frontend. They respect the browser's reduced-motion preference.

Every deployment attempt still takes the existing project Redis lock and releases it when that attempt ends. The lock does not span the model's repair interval in this prototype. A unified generation/deployment lock and repeated-error fingerprinting remain future work. The [optional PostgreSQL constraint migration](../src/main/resources/db/chat-event-repair-types.sql) is required on an older database if its event-type check excludes `BUILD_ERROR` and `REPAIR`. A fresh database already allows both.

## Phase 24

### When should a preview pod be deleted?

Previously, a new deployment could clean up a failed or unavailable pod. If the user closed a working preview, its assigned pod could continue running until another deployment happened. The warm pool maintains its idle pods separately, so we only reap pods labelled `app=preview` and `status=busy`.

We set an inactivity timeout when registering a preview route. We can use 15 minutes in normal operation and a shorter timeout for local testing. The current YAML defaults to 90 seconds. The timeout and the scheduled scan interval are independent and configurable in `application.yaml`.

```yaml
preview:
  inactivity-timeout-seconds: ${PREVIEW_INACTIVITY_TIMEOUT_SECONDS:90}
  reaper-interval-ms: ${PREVIEW_REAPER_INTERVAL_MS:60000}
```

The reaper runs every minute after the preceding scan finishes. For example, a route expiring at 10:16 AM can be cleaned up around 10:17 AM. Scanning only every 15 minutes could delay cleanup until 10:30 AM.

### Redis keys used by the preview system

For a test project with ID 3 and an inactivity timeout of 30 seconds:

| Redis key | Example value | Expiry | Purpose |
| --- | --- | --- | --- |
| `preview:inactivity-timeout-seconds` | `30` | None | Shared timeout for all projects |
| `route:project-3.localhost` | `10.244.0.7:5173` | 30 seconds, refreshed on interaction | Route to the assigned pod |
| `lock:deploy:project:3` | Operation owner UUID | 10 minutes, renewed while working | Coordinate deployment and cleanup |
| `lock:pod-reaper` | Scan owner UUID | 10 minutes, renewed while scanning | Allow one instance to scan the pool |
| `stream:preview:events:3` | `PREVIEW_READY` and `PREVIEW_EXPIRED` events | 7 days after the latest event, maximum 100 entries | Notify the frontend of preview lifecycle changes |

Each preview has an independent remaining route TTL, while all previews use the same shared timeout when renewing. We can inspect this directly in Redis with `GET preview:inactivity-timeout-seconds`, `TTL route:project-3.localhost` and `XREVRANGE stream:preview:events:3 + - COUNT 1`. `TTL` returns `-1` for a key without expiry and `-2` for a missing key.

### How do we track actual usage?

The preview reporter injected by the reverse proxy sends a `POST /__prompt2app/activity` request when the preview opens or the user clicks, types or focuses it. The editor also sends this request on clicks and keyboard activity while a preview is open. Each reporter limits requests to once per second and ignores synthetic events and hidden tabs.

Redis automatically counts down the remaining TTL. Assume the configured timeout is 30 seconds and the user clicks at 12:00:00. At 12:00:10, the remaining TTL is 20 seconds. If the user clicks at 12:00:15, the proxy resets it to 30 seconds, so the key will expire at 12:00:45 if there is no further activity. The TTL itself tracks inactivity from the latest reported interaction. We do not need a separate timestamp or countdown in JavaScript.

Polling and Vite's HMR WebSocket can continue running even when someone forgets to close a tab. If either renewed the TTL, the assigned pod could keep running indefinitely. We renew the route only when the activity endpoint is called.

The backend writes the configured timeout to one shared Redis key, `preview:inactivity-timeout-seconds`, whenever it registers a preview. That key has no TTL. Each project's separate `route:project-3.localhost` key holds the pod address and expires using the configured timeout. For example, if the shared value is `30`, the initial route TTL is 30 seconds. The proxy reads the shared value and uses `GETEX` inside a Lua script to renew only the existing route. An expired route cannot be recreated by a late activity request. This removes the need for a per-project timeout key and its expiry buffer.

The inactivity timeout is injected into the refresh-scoped `RedisConfig` bean. After updating the runtime YAML configuration, call `POST http://127.0.0.1:8081/actuator/refresh`. On the next successful preview deployment, the service reads the updated value and publishes it to Redis. Existing routes keep their remaining TTL until renewed or redeployed. The scheduled reaper interval and preview domain currently require a backend restart to change.

### Why use Lua when renewing the route?

`GETEX` alone can renew an existing Redis key atomically. It returns nothing if the key has expired, so an interaction cannot recreate a missing preview. We could use a separate `GET` to read the shared timeout, then call `GETEX` with that value. Lua combines these operations into one atomic script so another client cannot change the configured timeout between those two commands.

```mermaid
sequenceDiagram
    participant P as Reverse proxy
    participant B as Backend
    participant R as Redis
    alt Separate commands
        P->>R: GET shared timeout
        R-->>P: 900 seconds
        B->>R: SET shared timeout to 30
        P->>R: GETEX route EX 900
        Note over R: One renewal used the old timeout
    else Lua script
        B->>R: SET shared timeout to 30
        P->>R: EVAL GET timeout and GETEX route
        R-->>P: Route renewed for 30 seconds
        Note over R: Both renewal operations run together
    end
```

Lua is useful for consistent configuration reads here, although it is optional when the timeout never changes. Our lock renewal and release scripts in [phase 18](#phase-18) have a stricter need for atomicity because they compare the owner UUID before expiring or deleting a lock.

### What happens when the user stops interacting?

When the route expires, the project ID is still available in the assigned pod's `project-id` label. The reaper discovers the project by listing busy Kubernetes pods and checking their Redis routes.

```mermaid
sequenceDiagram
    participant F as Frontend or preview
    participant P as Reverse proxy
    participant R as Redis
    participant S as PodReaperService
    participant K as Kubernetes
    participant A as Spring Boot API
    A->>R: On deployment, save global timeout without TTL
    A->>R: Save project route with configured TTL
    F->>P: User activity
    P->>R: GETEX route using inactivity timeout
    R-->>P: Renewed route
    Note over R: No activity for the configured timeout
    R->>R: Route expires
    par Frontend detects expiry
        opt User interacts before the next status poll
            F->>P: Activity request
            P->>R: GETEX expired route
            R-->>P: Key missing
            P-->>F: HTTP 404
        end
        F->>A: Poll preview status
        A->>R: Check route and latest event
        R-->>A: Route missing, expiry event may be pending
        A-->>F: active=false
        Note over F: Remove iframe and show expiry message
    and Scheduled pod cleanup
        S->>R: Acquire scan lock and project lock
        S->>K: Recheck busy pod
        S->>R: Confirm route expired and verify owner
        S->>K: Request pod deletion
        K-->>S: Deletion accepted
        S->>R: Remove project route and publish PREVIEW_EXPIRED
        S->>R: Release locks
    end
```

These two operations can happen in either order. For example, with a 90-second timeout, the browser usually detects expiry at its next 10-second poll, even if cleanup runs much later. A click after expiry cannot bring the route back. The project files remain in MinIO, so the user can click Run Preview again. The reaper also handles terminal pods and leaves unused warm-pool pods alone.

### What happens inside reapPod()?

We first read the candidate's `project-id` label and acquire that project's deployment lock. After taking the lock, we fetch the pod again because the candidate came from an earlier list. The UID is the unique identifier of a Kubernetes pod throughout its lifetime. If a pod is deleted and another pod is created with the same name, it receives a new UID. We skip a missing, terminating, replaced or reassigned pod. See [Kubernetes object metadata](https://kubernetes.io/docs/reference/kubernetes-api/definitions/object-meta-v1-meta/).

```mermaid
flowchart TD
    A[Read project-id label] --> B{Acquire project lock?}
    B -->|No| C[Skip and scan next pod]
    B -->|Yes| D[Fetch current pod]
    D --> E{Same assigned pod?}
    E -->|No| F[Release project lock]
    E -->|Yes| G[Read Redis route, pod IP and phase]
    G --> H{Active route matches or IP missing, and pod non-terminal?}
    H -->|No| I[Verify project lock ownership]
    H -->|Yes| V{Running pod with matching IP?}
    V -->|No| F
    V -->|Yes| W{Two refused TCP connections?}
    W -->|No or uncertain| F
    W -->|Yes| I
    I --> J[Delete using current resourceVersion]
    J --> K{Deletion accepted?}
    K -->|No| F
    K -->|Yes| L[Verify lock ownership again]
    L --> M[Remove route and publish expiry if it belongs to this pod or expired]
    M --> F
```

If a route exists but the pod IP is temporarily missing, we keep the pod unless its phase is terminal. `Failed` and `Succeeded` are the terminal phases explained in [phase 18](#phase-18).

As explained in [phase 18](#phase-18), Vite can stop while the pod remains Running. If the proxy cannot reach Vite, it can return HTTP 502. The next deployment uses `isViteRunning()` to probe the old pod, removes it if the probe fails and claims a replacement. The reaper also checks Vite on assigned Running pods whose Redis route matches their IP, even when the user keeps the route alive through interaction.

#### Why does the reaper check TCP instead of HTTP?

TCP is a transport protocol that lets two processes connect and exchange data reliably. Vite listens on port 5173, and a browser first establishes a TCP connection before sending an HTTP request to it.

During deployment, `isViteRunning()` requires an HTTP 2xx response to verify that the preview can be served. For cleanup, `isViteUnreachable()` only needs to know whether Vite is listening. A compilation error might cause Vite to return HTTP 500, but its TCP port still accepts connections. Checking the port lets us keep that pod available while the user fixes the error.

The reaper runs `node -e` inside the runner container using our existing Kubernetes exec command. Java passes the pod IP as an argument to the inline JavaScript, which attempts a connection using Node's `net` module.

```javascript
const socket = net.createConnection({
    host: process.argv[1],
    port: 5173
});
```

The socket reports `connect` when the connection succeeds, `ECONNREFUSED` when it is explicitly rejected, or a timeout if it does not respond within two seconds. `socket.destroy()` closes the temporary connection once its result is known. If the first attempt is refused, the script waits one second and retries. Only two consecutive refusals are treated as confirmed failure. A successful retry, timeout or other network error preserves the pod for the next scan.

#### How does the result reach Java?

The Node.js probe sets `process.exitCode = 42` after both attempts are refused. The number 42 is our own convention, chosen to distinguish this specific result from unrelated command failures. It is the exit status of the temporary Node process, while the runner container continues running.

```mermaid
sequenceDiagram
    participant J as Java execCommand()
    participant N as Node process in runner
    participant V as Pod port 5173
    J->>N: Execute TCP probe via Kubernetes exec
    N->>V: Connect
    V-->>N: ECONNREFUSED
    Note over N: Wait one second
    N->>V: Connect again
    V-->>N: ECONNREFUSED
    N-->>J: Linux process exit code 42 via ExecWatch
    Note over J: CommandResult.exitCode() == 42
```

Our existing `execCommand()` waits for the result using `execWatch.exitCode().get(...)` and stores it in `CommandResult`, as explained in [phase 18](#phase-18). The liveness command has a six-second overall timeout. `isViteUnreachable()` returns true only if `result.exitCode() == 42`.

| Probe exit code | Meaning |
| --- | --- |
| `0` | No confirmed connection failure |
| `42` | Both connections were explicitly refused |
| `-1` or another value | Exec result unavailable or some other command failure |

The probe runs while the reaper holds the same project lock as deployment and dependency refresh. A confirmed failure follows the existing cleanup path shown above, with expiry reason `UNAVAILABLE`, allowing the user to run Preview again.

The reaper releases the project lock in `finally`. If one pod throws an exception, the surrounding loop logs it and continues to the next pod. The global scan lock is renewed outside that inner `try-catch`, so losing it stops the entire scan.

### Why do we reuse the deployment lock?

The scheduled method acquires `lock:pod-reaper` so only one Spring Boot instance scans at a time. Before deleting an individual pod, it also acquires `lock:deploy:project:{projectId}`. This is the same lock used for deployment and dependency refresh, so cleanup cannot overlap their normal execution.

#### Scenario 1 — Two instances start a scheduled scan

```mermaid
sequenceDiagram
    participant A as Spring Boot instance A
    participant B as Spring Boot instance B
    participant R as Redis
    A->>R: Acquire lock:pod-reaper
    R-->>A: Acquired
    B->>R: Acquire the same lock
    R-->>B: Rejected
    Note over B: Skip this scan
    A->>A: Scan assigned pods
    A->>R: Release scan lock
```

#### Scenario 2 — The user runs Preview again before the old pod is deleted

The Redis route has expired, but the old pod may still be running Vite. Deployment finds assigned pods using their Kubernetes labels in `findActivePod()`, so it can discover one even if its Redis route is missing. It checks that Vite is running, synchronizes files, installs dependencies if needed and verifies the build. A healthy pod can be reused, which saves startup time and preserves its installed dependencies.

```mermaid
sequenceDiagram
    participant F as Frontend
    participant D as Deployment Service
    participant P as PodReaperService
    participant R as Redis
    participant K as Kubernetes
    Note over R,K: Route expired, assigned pod still exists
    F->>D: Run Preview
    alt Deployment acquires project lock first
        D->>R: Acquire lock:deploy:project:3
        R-->>D: Acquired
        P->>R: Acquire same project lock
        R-->>P: Rejected
        Note over P: Skip project 3 and scan next pod
        D->>K: Find assigned pod and check Vite
        K-->>D: Existing pod is serving requests
        D->>K: Reuse pod, sync files and verify build
        D->>R: Register fresh route and publish PREVIEW_READY
        D->>R: Release project lock
        D-->>F: Preview URL
        Note over P,R: Next scan finds the renewed route and keeps the pod
    else Reaper acquires project lock first
        P->>R: Acquire lock:deploy:project:3
        R-->>P: Acquired
        D->>R: Acquire same project lock
        R-->>D: Rejected
        D-->>F: HTTP 409, project is busy
        P->>K: Delete expired pod
        P->>R: Publish PREVIEW_EXPIRED
        P->>R: Release project lock
        F->>D: Retry Run Preview
        D->>R: Acquire project lock
        D->>K: Claim a warm pod and build project
        D->>R: Register fresh route and publish PREVIEW_READY
        D->>R: Release project lock
        D-->>F: Preview URL
    end
```

If cleanup has already finished, deployment goes directly to the warm-pod path. If Kubernetes is still deleting the old pod, `findActivePod()` skips it using its deletion timestamp. If deployment completes between the reaper's initial list and its per-project lock acquisition, the reaper reads the fresh Redis route under the lock and preserves the reused pod.

#### Scenario 3 — A deployment replaces an unhealthy pod after the reaper listed it

```mermaid
sequenceDiagram
    participant P as PodReaperService
    participant D as Deployment Service
    participant K as Kubernetes
    P->>K: List assigned pods
    K-->>P: Pod A assigned to project 3
    D->>D: Acquire project lock
    D->>K: Vite probe fails, replace Pod A with Pod B
    D->>D: Release project lock
    P->>P: Acquire project lock
    P->>K: Fetch Pod A again
    K-->>P: Pod A no longer exists
    Note over P: Skip deletion and release lock
```

If the original name now belongs to a different pod, the UID check also skips deletion.

#### Scenario 4 — The reaper's project lock expires

```mermaid
sequenceDiagram
    participant P as PodReaperService
    participant R as Redis
    participant D as Deployment Service
    P->>R: Acquire project 3 lock with owner A
    Note over P: Reaper stalls for more than 10 minutes
    R->>R: Lock expires
    D->>R: Acquire same lock with owner B
    R-->>D: Acquired
    P->>R: Renew as owner A
    R-->>P: Rejected (current owner B)
    Note over P: Stop deleting this pod
    P->>R: Release as owner A from finally
    R-->>P: Rejected (B still owns lock)
```

If the reaper continued, it could delete the pod the user is currently deploying. It calls `renewLock()` before deletion and checks that its UUID A still owns the key. Redis finds owner B and rejects renewal. Java throws a conflict exception before reaching the delete operation. The `finally` block attempts to release A's lock, but its ownership check preserves B's lock. The scan then continues with the next pod.

#### Scenario 5 — The pod changes before deletion

```mermaid
sequenceDiagram
    participant P as PodReaperService
    participant K as Kubernetes
    P->>K: Fetch pod and resourceVersion
    K-->>P: Version 100
    Note over K: Pod label or status changes to version 105
    P->>K: Delete pod with version 100
    K-->>P: 409 Conflict
    Note over P: Skip pod and try again on next scan
```

Kubernetes tracks a `resourceVersion` for the current stored state of the pod. We pass the version back as an unchanged string. This is the same optimistic concurrency idea we used for pod assignment in [phase 18](#phase-18). See [Kubernetes API preconditions](https://kubernetes.io/docs/reference/kubernetes-api/definitions/preconditions-v1-meta/).

The Redis project lock coordinates our deployment and reaper services. The resource version is a second check at the Kubernetes API, useful when another operation changes the pod after our last read. A deployment can also reuse a pod without updating its Kubernetes metadata, so the owner check and project lock remain necessary.

| Mechanism | Race condition handled |
| --- | --- |
| Global reaper lock | Multiple instances scanning at once |
| Per-project lock | Deployment, dependency refresh, project deletion and pod cleanup competing |
| Re-fetching pod and checking UID | Outdated candidate, including a replaced pod |
| Re-reading route under project lock | A previously expired route has been restored by deployment |
| Lock owner UUID | Expired lock acquired by another request |
| `resourceVersion` | Pod changed between lookup and deletion |

If the reaper holds the project lock when a deployment arrives, the frontend receives HTTP 409 with the message `Project is busy with another operation. Please try again shortly.` An automatic build gets the same message and ends without triggering an LLM repair. The lock is released when cleanup finishes, and the user can retry the deployment.

### Why publish to Redis Streams?

We keep a separate stream for each project using the key `stream:preview:events:{projectId}`, for example `stream:preview:events:3`. Successful deployment appends `PREVIEW_READY`. After Kubernetes accepts a delete request, the reaper appends `PREVIEW_EXPIRED` with the reason (`INACTIVITY` or `UNAVAILABLE`). The stream survives the expiry of the route key and retains the project's recent lifecycle events according to the limits in the Redis key table above.

For example, if the user deploys a preview, lets it expire and deploys again, the stream contains `PREVIEW_READY`, `PREVIEW_EXPIRED`, `PREVIEW_READY` in that order. Spring Boot uses `reverseRange(..., Range.unbounded(), Limit.limit().count(1))` to read the most recent event when a route is missing. This avoids relying on older lifecycle events. Redis Streams retain published events, and this lookup leaves them available to every viewer. There is no separate stream worker or consumer group reading or acknowledging these events in the current implementation.

A Redis sorted set could also store events with their timestamps as scores and return the latest member. Its members must be unique, so adding `PREVIEW_READY` a second time would update the previous member's score. We would need an event ID in every member to retain repeated events. Streams generate an ID containing a millisecond timestamp and a sequence number, so even two identical events written in the same millisecond remain separate and ordered. Sorted sets work for our current lookup, while Streams give us built-in blocking reads through `XREAD` and consumer groups for future event processing. See [sorted sets](https://redis.io/docs/latest/develop/data-types/sorted-sets/) and [Streams](https://redis.io/docs/latest/develop/data-types/streams/).

We considered replacing the stream with one Redis status key because availability is already determined by the route. We decided to keep Streams. PostgreSQL chat events record the AI's generation, build diagnostics and repair history. Preview events include manual deployments, inactivity expiry and Vite crashes, which can happen long after a chat completes. The independent stream preserves the lifecycle reason after the route disappears and can later support event-driven frontend notifications. Its limited retention keeps it useful for recent activity rather than a permanent audit log. If we introduce push notifications later, a Spring Boot listener can read the stream and forward events through a dedicated SSE or WebSocket connection to authorized viewers. The Redis connection stays on the server. A consumer group distributes work among consumers, so broadcasting to all viewers would need a fan-out mechanism or independent event reads.

### How does the frontend know that a preview has expired?

`PreviewPanel.tsx` calls `GET /api/projects/{projectId}/preview/status` as soon as the project opens and every 10 seconds afterward, including when there is no cached preview URL. It uses `setInterval(check, 10000)` for regular polling and skips overlapping requests. Polling pauses during manual deployment and stops when the component unmounts or access is denied. The frontend polls Spring Boot's HTTP endpoint for preview status. The proxy handles iframe HTTP/WebSocket traffic and user activity as described in [phase 17](#phase-17).

Why do we go through Spring Boot for the status check?

- **Security** — Redis remains internal. The browser uses an HTTP API and `@PreAuthorize` verifies that the user can view the requested project before reading its status.
- **Centralized logic** — Spring Boot already manages deployment and pod cleanup, so it can combine the route and lifecycle event into a single status response for the frontend. We can also extend this endpoint with pod health information if required.
- **Performance** — Reading a Redis route is inexpensive. Querying the Kubernetes API or probing Vite every 10 seconds for every viewer would generate additional requests. The current deployment and reaper flows handle their respective health checks.

Spring Boot checks whether the route key exists in Redis. If it exists, the API returns `{"active":true,"expiredReason":null,"previewUrl":"http://project-3.localhost:8090"}`. If it is missing, the service reads the latest stream event and checks the route once more in case a new deployment registered it in the meantime. It returns `{"active":false,"expiredReason":"INACTIVITY","previewUrl":null}` for an inactivity event, or a null reason if the relevant expiry event is unavailable. `active` is the boolean field in this API response. It represents route availability for the frontend.

Earlier, the frontend waited for both `active: false` and an expiry reason. The preview could therefore remain on screen after its route expired, waiting for the reaper to run. Now it removes the iframe on the first poll that returns `active: false`, clears its saved URL and shows a message. If no reason is available, the frontend displays "Preview expired." If the reaper already supplied `INACTIVITY`, it displays "Preview expired due to inactivity." Polling continues so the viewer can discover a later deployment and display an expiry reason published after the route disappeared. Pod cleanup and publishing the reason can finish in the background.

When the user interacts, there is no need to wait for the next poll or send a separate status request first. The reverse proxy performs the existence check and renewal together using `GETEX`. It returns HTTP 204 if the TTL was renewed, or HTTP 404 if the route has expired. The activity reporter leaves UI updates to status polling, which also lets the user know when they can deploy again.

#### A status poll overlaps with another user's deployment

The second route check inside `getStatus()` handles the case where a user redeploys while another viewer is fetching the previous expiry event.

```mermaid
sequenceDiagram
    participant F as Viewer
    participant A as Spring Boot status API
    participant R as Redis
    participant D as Deployment Service
    F->>A: Poll preview status
    A->>R: GET route
    R-->>A: Missing
    A->>R: Read latest stream event
    R-->>A: PREVIEW_EXPIRED
    D->>R: Register fresh route after successful deployment
    A->>R: GET route again
    R-->>A: Route exists
    A-->>F: active=true
    Note over F: Keep the preview
```

### Project deletion and preview access

**The original problem:** PostgreSQL denied project access after soft deletion, but the reverse proxy could still serve the saved preview URL using its Redis route. Browser activity could renew the route and delay pod cleanup.

`softDeleteProject()` now acquires the same `lock:deploy:project:{projectId}` used by deployment and the reaper. If either operation owns it, deletion receives HTTP 409. If deletion owns it, a competing deployment receives HTTP 409 and the reaper skips that project until the next scan.

The method suspends the class-level transaction and uses `TransactionTemplate` inside the lock. It rechecks permission, sets `deletedAt`, flushes the database update and removes the Redis route. The lock is released only after the transaction commits or rolls back. Deployment also rechecks edit permission after acquiring its lock, so an earlier authorization check cannot let a deleted project register a route again.

```mermaid
sequenceDiagram
    participant O as Owner
    participant S as Project service
    participant R as Redis
    participant DB as PostgreSQL
    participant P as Pod reaper
    O->>S: Delete project
    S->>R: Acquire project lock
    S->>DB: Begin transaction, set deletedAt and flush
    S->>R: Remove preview route
    S->>DB: Commit
    S->>R: Release project lock
    S-->>O: 204 No Content
    P->>R: Acquire project lock on next scan
    P->>P: Remove assigned pod with missing route
    P->>R: Publish expiry and release lock
```

Redis and PostgreSQL are independent. If Redis removal fails, the database transaction rolls back. If the database commit fails after Redis removal, the project remains active in PostgreSQL and its owner can deploy it again. A successful deletion blocks new proxy requests and activity renewal immediately. If the reaper already released its lock while Kubernetes is still terminating the pod, deletion can proceed because the reaper's changes are finished. The frontend clears its iframe and cached URL on HTTP 403 or 404 and preserves the preview on temporary network/server failures.

**A first-time viewer previously could not discover a running preview.** We verified that a newly invited viewer received `active: true` from Spring Boot but saw "No active preview" because the browser had never cached its URL. The status response now supplies the public `previewUrl` to authorized viewers. It uses the same URL as deployment, so a viewer can open the preview without permission to deploy.

### What happens to an editor who already has the project open?

The editor's chat session is associated with both their user ID and project ID. Soft deletion preserves those database rows, while the shared permission query rejects access to the project. Removing an editor's membership has the same effect on their permission checks.

The preview-status poll detects HTTP 403 or 404 and informs the workspace. The workspace then removes the preview and loaded chat, code, old role and controls, clears the cached preview and tab keys, and displays Access unavailable with a Back to projects button. Unmounting aborts active frontend streaming, manual deployment and download requests. Server work that already completed is still persisted. HTTP 503 or a temporary network failure leaves the workspace open so the next poll can retry.

The live tests verified access loss after membership removal, including an editor with their own saved conversation, and after owner deletion. See [phase 25](#phase-25) for verification and the [live testing report](live-testing-results.md) for evidence.

## Phase 25

### 30 December · Testing critical flows and closing the UI gaps

We used Playwright to operate Brave against the live Spring Boot, MinIO, Redis and Kubernetes setup. The frontend checkout is `Prompt2AppFrontend`, a sibling of this backend repository. Two separate browser contexts represented the owner and collaborator, each with its own login and local storage. We created disposable projects, generated a counter application, tested edits and repairs, and deleted the projects when finished.

We also ran targeted automated tests for failure paths that are difficult to reproduce at a precise moment in a real browser. This distinction matters when we assess reliability.

| Test run | Result |
| --- | --- |
| Initial live Brave checks | 52 of 55 passed, three UI findings |
| Live critical retest after the fixes | 25 of 25 passed |
| Frontend behavior tests | 16 passed |
| Frontend API contracts | 14 passed |
| Backend tests for deployment, deletion, lifecycle and repair | 26 passed |
| TypeScript and production frontend build | Passed |

### What did we verify in the actual browser?

| Scenario | Observed result |
| --- | --- |
| Generation and cancellation | Thought, messages, tool reads and file edits appeared during SSE. Stop before saving left the previous chat unchanged. Reload restored saved events. |
| Build and runtime recovery | A TypeScript error produced BUILD_ERROR and REPAIR in the same assistant turn. The browser captured synchronous and Promise errors, counted duplicates and submitted both in one runtime repair request. |
| Dependencies | A `dayjs` edit installed the new package. An ordinary edit reused the same pod with an unchanged dependency hash. |
| Sharing and download | An invited viewer discovered the active preview and downloaded a valid 16-file ZIP. An editor had their own saved chat and could not delete the project. |
| Inactivity and Vite crash | The 90-second route expired, the next 10-second poll closed the iframe and the reaper removed the pod. Stopping only Vite produced UNAVAILABLE despite ongoing activity. Redeployment recovered. |
| Contention and deletion | Deployment and deletion returned 409 while another deployment owned the lock. Successful deletion removed the route immediately, produced 404 at the old preview URL, and released the project quota. |

### The three findings and how we fixed them

| Initial finding | Fix verified in the follow-up |
| --- | --- |
| Runtime alert covered a generated application button | The header is draggable. The panel stays inside the preview after dragging past an edge or resizing. See [phase 21](#phase-21). |
| A removed editor still saw the old role, chat and editing controls | The workspace is unmounted on access denial, including its loaded chat and controls. See [phase 24](#phase-24). |
| The Share dialog produced an accessibility warning | Added a dialog description for screen readers. The warning did not recur. |

The backend test also verifies the case where the one automatic repair attempt fails. Frontend tests cover revocation while a chat or download is active, a late deployment result after revocation, and a temporary HTTP 503. The narrow deletion-versus-reaper race was covered by backend lock tests. These scenarios were verified in tests, while the successful repair and deployment/deletion contention were also exercised live.

The [live testing report](live-testing-results.md) contains the detailed results, before-and-after screenshots and actual usage numbers. The [testing plan](testing-plan.md) lists steps to repeat after future changes.

## Phase 26

### Application-level observability

Our objective is to understand Spring Boot health, agent and tool activity, token usage, and generation reliability. The initial setup monitors the application. Kubernetes, Redis, PostgreSQL, MinIO and node-level exporters are deferred.

```mermaid
flowchart LR
    A[Spring Boot application]
    A -->|Actuator metrics| P[Prometheus]
    A -->|Logback file| L[Alloy file tailer]
    L -->|Application log entries| O[Loki]
    A -->|OTLP HTTP spans| T[Alloy OTLP receiver]
    T --> B[Batch processor]
    B -->|OTLP gRPC| E[Tempo]
    P --> G[Grafana]
    O --> G
    E --> G
```

The metrics flow uses a pull model. Prometheus requests `/actuator/prometheus` every 15 seconds. Logs are pushed through Alloy. The file matcher finds `logs/prompt2app.log` at `/logs/prompt2app.log` in the container, the source tails new lines, and the writer sends them to Loki. We preserve the Alloy data volume for its read positions across restarts. Only the stable `service=prompt2app-backend` and `environment=development` labels are needed. Request and trace IDs remain in log content.

### Why did we replace Brave with OpenTelemetry?

Both Brave and OpenTelemetry can create and manage traces. Brave is a tracing library commonly used with Zipkin. OpenTelemetry provides a common standard and SDK for collecting and exporting telemetry, including traces, using OTLP (OpenTelemetry Protocol).

Our Alloy receiver already accepts OTLP. Spring Boot 4 provides built-in OTLP trace export through its [OpenTelemetry starter](../pom.xml), so switching to OpenTelemetry lets Spring Boot send spans directly into the existing Alloy pipeline. See the [Spring Boot tracing guide](https://docs.spring.io/spring-boot/4.0/reference/actuator/tracing.html).

### Where does Micrometer fit in?

Micrometer provides the common Java APIs used by Spring Boot and our own application. Micrometer Observation tracks an operation's start and finish, while Micrometer Tracing provides the `Tracer` API we use to access the current span and trace ID. A tracing bridge connects those APIs to the underlying tracing library.

Earlier, the bridge used Brave. Now it uses the OpenTelemetry SDK. Our AI service still calls `Tracer.currentSpan()`, and Logback still includes the trace and span IDs in its MDC. Generation IDs continue to identify user generations and automatic repairs, as explained in [phase 16](#phase-16).

### How does a trace reach Grafana?

Suppose a request arrives at `/api/chat/stream`. Spring Boot creates an observation for the HTTP request. The OpenTelemetry bridge records the trace and spans for instrumented operations within that request. A trace groups related spans, and each span records an operation's duration and status.

```mermaid
flowchart TD
    A[HTTP request arrives] --> B[Micrometer Observation and Tracing]
    B --> C[OpenTelemetry creates trace and spans]
    C -->|Completed spans via OTLP HTTP :4318| D[Alloy OTLP receiver]
    D --> E[Alloy batch processor]
    E -->|OTLP gRPC :4317| F[Tempo stores traces]
    F --> G[Grafana displays traces]
    C -->|Trace and span IDs in MDC| H[Logback application file]
    H --> I[Alloy file tailer]
    I --> J[Loki stores logs]
    J --> G
```

Spring Boot pushes completed spans to `http://localhost:4318/v1/traces`. Alloy groups them in batches and forwards them to Tempo through `tempo:4317`. Grafana reads the stored trace from Tempo. The same trace ID appears in the Logback file, which Alloy forwards to Loki. We can use that ID to find related application logs and spans. The application resource `service.name` matches the Loki service label `prompt2app-backend`.

We sample all traces by default in local development (`TRACING_SAMPLING_PROBABILITY=1.0`) so an individual test request can be found reliably. The endpoint is configurable with `OTLP_TRACING_ENDPOINT`. The starter also includes an OTLP metrics registry, which we disable along with OTLP log export because Prometheus and Logback already handle those two signals.

Only Spring Boot needs to be rebuilt and restarted to apply the new tracing dependency and configuration. The Kubernetes preview pods and existing Alloy, Tempo and Grafana containers can continue running.

| Check | Live verification |
| --- | --- |
| Prometheus | Backend target `up = 1`, JVM/process metrics and Spring Boot ready time queryable. `http_server_requests_seconds_count` appeared after an application request and was subsequently scraped. |
| Loki | A fresh backend API log was retrieved using `{service="prompt2app-backend",environment="development"}`. |
| Tempo | First verified transport with a labeled synthetic span. The updated Spring Boot build then produced actual HTTP and authorization spans that were retrieved by their logged trace ID. |
| Grafana | Existing Prometheus, Loki and Tempo data sources returned data through Grafana's proxy, including the actual Spring Boot request trace. |

To repeat the verification, use [Grafana Explore](http://localhost:3000/explore). Select Prometheus and query `up{job="prompt2app-backend"}` or `http_server_requests_seconds_count{job="prompt2app-backend"}`. Select Loki and query `{service="prompt2app-backend",environment="development"}`.

For traces, restart the backend with the updated Maven dependencies and YAML. Make a request such as `GET http://localhost:8081/actuator/health`. Find its 32-character trace ID in the application log, then select Tempo in Explore. Open the TraceQL tab, paste the trace ID by itself and run the query. You can also search by service name `prompt2app-backend`. Wait a few seconds for the batch exporter. During a long generation, completed child spans may arrive before the HTTP request span. Grafana can show `<root span not yet received>` until the request finishes and the root span arrives.

We verified the new packaged backend on temporary ports 8082/8083 with schema changes disabled. The actual `/api/projects` request returned 403 and logged trace ID `6f28e57b3270771efde02beaa1857c42`; Tempo and Grafana returned the corresponding HTTP and security spans. A health request returned 200 and produced trace `61424d0d6dcd56d87984c2eec247f47c`. The temporary log file was separate from the running application log. The existing IDE instance was left running for the user to restart with the new dependencies. The package build and 13 targeted backend tests passed.

Alloy v1.5.1 has no `validate` subcommand. We parsed and formatted the config with `alloy fmt`, restarted only Alloy and verified readiness plus real log and test-span delivery. The volume containing its read positions remained attached.

Alloy's [configuration](../compose/observability/alloy/config.alloy) contains only the application log and trace pipelines. Its comments explain each component and persistent read positions. Prometheus labels should be bounded values such as model, operation, tool and status. Store project IDs, user IDs, generation IDs and trace IDs in execution records or logs. The execution-level research dataset is a separate future task.

### Custom spans for deployment stages

Spring Boot already instruments HTTP requests, Spring Security and Redis calls. Our Kubernetes commands are executed through the Fabric8 client, so individual stages were visible only in the deployment logs. In one manual deployment trace, the request took 6.17 seconds and the Redis operations took about 24 ms in total. The logs showed that the TypeScript check took 2.33 seconds and the Vite build took 2.55 seconds. We wanted to see these durations directly in the same trace.

In [KubernetesDeploymentService](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/KubernetesDeploymentService.java), we use Spring Boot's injected `ObservationRegistry`. We wrap an existing operation using `observe()`.

```java
deploymentStage("preview readiness")
        .observe(() -> waitForVite(redisLock, pod));
```

Micrometer starts the observation, runs the method synchronously and stops it when the method returns or throws an exception. Its tracing handler creates a new span ID under the currently active span and keeps the same trace ID. While the observation is active, Redis operations and other instrumented work inside it become child spans. After it finishes, Micrometer restores the previous active span. Exceptions are recorded on the failing span and continue through our existing error handling. The completed spans follow the export pipeline described above.

For example, an expected trace for a new preview looks like this. Each indentation level shows a parent-child relationship. The parent duration includes time spent in its children.

```text
POST /api/projects/{id}/deploy
  secured request
    preview deployment
      Redis SET (acquire lock)
      deployment pod lookup
      deployment pod allocation
      deployment sync
      deployment package.json hash
      deployment installed package hash
      deployment dependency installation (when required)
      deployment TypeScript check
      deployment build
        Redis EVALSHA (renew lock)
      deployment start file watcher
      deployment start Vite
      deployment preview readiness
      deployment route registration
        Redis SET / XADD / XTRIM / PEXPIRE
      Redis EVALSHA (release lock)
```

An existing preview has additional health-check work and skips pod allocation and server startup when the current pod is healthy. The dependency installation span appears only when `pnpm install` runs. The same command observations also cover automatic deployment after AI generation and dependency refreshes.

The outer observation is named `preview.deployment`. Individual stages use `preview.deployment.stage` with a bounded `stage` label. The contextual name, such as `deployment build`, makes the span easy to identify in Tempo. Micrometer also records timers from these observations, so Prometheus can aggregate deployment counts and durations without a separate timing implementation.

#### Verify in Grafana

1. Start the Compose services and Kind cluster, restore the port-forwards and restart Spring Boot with the updated code.
2. Run a preview deployment and wait for the request to finish.
3. In Grafana Explore, select Tempo, set the time range to the last 15 minutes and run this TraceQL query.

   ```traceql
   {name="preview deployment"}
   ```

4. Click the returned trace ID and expand `preview deployment`. Compare the build, readiness and other stage durations. A failed command should have an error on its span.
5. Switch the Explore datasource to Prometheus and query `preview_deployment_stage_seconds_count` to check that the stage timers are scraped.

The implementation passed 39 tests independently of the running Compose stack, including checks that failed builds record an error and an unchanged package manifest skips the installation timer. A subsequent live deployment confirmed the outer deployment span, its 14 child stage spans and the corresponding Prometheus timers.

### Grafana dashboards and trace correlation

Grafana reads data from four sources. Prometheus answers questions about application performance over time. PostgreSQL contains individual LLM invocation records. Tempo shows the request timeline and Loki shows what the application logged during it.

```mermaid
flowchart LR
    DB[PostgreSQL usage logs] --> G[Grafana dashboards]
    P[Prometheus metrics] --> G
    G -->|Click trace ID| T[Tempo trace]
    T -->|Logs for this span| L[Loki logs]
    L -->|Open trace| T
```

The [`setup-observability.sh`](../scripts/setup-observability.sh) script runs after the local backend creates its database tables. It generates a private password, creates a `grafana_reader` database role and grants access to the usage statistics needed by the dashboards. Grafana gets the password from the ignored `compose/grafana.env` file. It loads the data source YAML and dashboard JSON files when it starts, so a new installation has the same dashboards without manual setup.

The provisioned dashboards cover four areas.

| Dashboard | Data shown |
| --- | --- |
| AI usage | Generation IDs, token mix, usage by generation and user, cache read ratio, model and tool counts and durations, individual calls with trace links |
| Preview deployment | Deployment counts and errors, average duration and a ranked horizontal stage-duration chart |
| Application health | API request counts, rate, errors, concurrency and latency by endpoint, JVM memory, threads and process CPU |
| Generation reliability | First-build and final preview success, repairs, end-to-end duration, first-text time, model rounds per generation and repeated file-read batches |

Grafana extracts the trace ID from the existing Logback `[traceId,spanId]` field. Tempo maps its service name to Loki's `service` label and filters the log text by trace ID. The ID remains in the log and database record, keeping it out of Prometheus and Loki's persistent labels. Alloy now parses Logback's timestamp, including its UTC offset, before sending the entry to Loki. Old lines without an offset use the configured `LOG_TIMEZONE` (Asia/Kolkata locally). A 15-second search margin also recovers historical log entries stored with collection timestamps. Previously a 7.79 ms tool span returned no logs because its log arrived in Loki about 5.7 seconds after the event.

Live verification used an actual stored generation with three LLM calls and 16,299 total reported tokens. Its trace opened in Tempo with 48 spans. The root span's log link returned 18 matching Loki lines, and the expanded log displayed an Open trace link. A fresh disposable preview deployment also passed and produced the deployment stage metrics. All dashboard queries executed successfully through Grafana. Rates and interval count estimates depend on Prometheus scrape samples.

### Custom generation metrics

Spring AI already exposes model and tool execution counts, durations and active observations. Our [GenerationMetrics](../src/main/java/com/Shubh/Projects/Prompt2App/service/GenerationMetrics.java) class uses Micrometer's `MeterRegistry` to record additional application-level information, including generation outcomes, repair attempts, repeated file reads and provider-reported tokens.

#### How counters and timers work

```mermaid
sequenceDiagram
    participant A as Spring Boot
    participant M as Micrometer registry
    participant P as Prometheus
    participant G as Grafana
    A->>M: Increment counters and record durations
    P->>A: GET /actuator/prometheus every 15 seconds
    A-->>P: Current meter values
    G->>P: PromQL query for the selected time range
    P-->>G: Counts, rates and averages
```

A counter is a cumulative number that increases whenever an event occurs. For example, every subscribed generation increments this counter by one.

```java
registry.counter("prompt2app.generation.started").increment();
```

Micrometer exposes it as `prompt2app_generation_started_total`. If Prometheus collects values of 10 and 13 at consecutive scrapes, three generations started between those scrapes. The counter stays at 13 until another generation starts, even after all requests finish.

Grafana uses `increase(counter[$__range])` to estimate the number of events during the selected dashboard period, and `rate(counter[$__rate_interval])` to estimate events per second. Prometheus accounts for counter resets when the backend restarts. It uses the available scrape samples, so interval counts may contain fractional estimates. Count panels round these values for display.

A timer records how long an operation took. We start a `Timer.Sample`, then stop it when the generation stream terminates.

```java
Timer.Sample sample = Timer.start(registry);
// Generate code, execute tools, save files, deploy and repair if required.
sample.stop(registry.timer("prompt2app.generation.duration", "outcome", status));
```

```mermaid
flowchart LR
    A[Start timer] --> B[Generation completes after 30 s]
    B --> C[Timer count = 1 and sum = 30 s]
    C --> D[Next generation takes 50 s]
    D --> E[Timer count = 2 and sum = 80 s]
    E --> F[Mean = 40 s]
```

Prometheus exposes `prompt2app_generation_duration_seconds_count`, `_sum` and `_max`. The count tracks completed timer recordings, the sum accumulates their duration in seconds, and max represents the largest recorded duration within Micrometer's recent measurement window. To calculate the average during the Grafana time range, we divide the change in `_sum` by the change in `_count`.

```promql
sum(increase(prompt2app_generation_duration_seconds_sum[$__range]))
/
sum(increase(prompt2app_generation_duration_seconds_count[$__range]))
```

Labels distinguish a small set of categories, such as `outcome="succeeded"` or `outcome="build_failed"`. Each label combination has its own time series. We initialize these series at startup using `@PostConstruct` so Prometheus can scrape a zero baseline before requests arrive. Ratios and averages have no value when their denominator is zero.

#### When are the metrics recorded?

```mermaid
flowchart TD
    A[Subscribe to generation stream] --> B[Increment started counter and start timer]
    B --> C[LLM call starts]
    C --> D[Capture latest provider usage]
    D --> E[Finalize call status and token counters]
    E --> F{Tool call required?}
    F -->|Yes| G[Record tool batch and read files]
    G --> C
    F -->|No| H[Save files and chat]
    H --> I{Files edited?}
    I -->|No, original attempt| J[Outcome NO_EDITS]
    I -->|Yes| K[Build and record attempt result]
    K -->|Success| L[Outcome SUCCEEDED or REPAIRED]
    K -->|Repair possible| M[Increment repair counter]
    M --> C
    K -->|No repair possible| N[Outcome BUILD_FAILED]
    I -->|No, repair attempt| N
    J --> O[Stop timer in doFinally]
    L --> O
    N --> O
```

The outer stream in [AIGenerationServiceImpl](../src/main/java/com/Shubh/Projects/Prompt2App/service/impl/AIGenerationServiceImpl.java) starts one timer on subscription. All tool rounds and automatic repairs share the generation's invocation counter and timer. `doFinally()` records the duration and terminal outcome even if the stream fails or is cancelled. The first non-empty model text on the original attempt is also timed separately, giving us the time to first text (TTFT).

```java
// At subscription
var sample = metrics.generationStarted();

// When the entire stream terminates
metrics.generationFinished(sample, outcome, context.invocationOrder.get());
```

The terminal outcome is one of `SUCCEEDED`, `REPAIRED`, `NO_EDITS`, `BUILD_FAILED`, `FAILED` or `CANCELLED`. The generation timer records one count for that outcome. A Micrometer distribution summary, `prompt2app.generation.model_calls`, also records the number of model invocations as a numeric observation. Its sum divided by its count gives the average calls per generation, including automatic repair rounds.

#### First-build success and final preview success

When `handleBuildResult()` receives the actual deployment result, it calls:

```java
metrics.buildFinished(repairAttempt, deploymentResult.successful(),
        deploymentResult.repairable());
```

The counter `prompt2app.generation.build_attempts` has two labels. `attempt` is `initial` or `repair`. `outcome` is `succeeded`, `repairable_failure` or `other_failure`. If we subscribe to a repair attempt, `metrics.repairStarted()` increments the repair counter. A returned preview URL marks the generation as successful.

Suppose ten code generations attempt deployment. Eight succeed immediately, one succeeds after repair and one remains unsuccessful.

| Figure | Calculation | Result |
| --- | --- | ---: |
| First-build success | Successful initial builds / all initial builds | 8 / 10 = 80% |
| Final preview success | (Succeeded + repaired) / (succeeded + repaired + build failed) | 9 / 10 = 90% |

The first figure includes operational failures such as unavailable preview runners. The second measures completed deployment outcomes and excludes no-edit responses, unexpected stream errors and cancellations, which have separate outcome series. A successful model call only means its stream completed. The application must still pass deployment to count as a successful preview.

#### LLM usage and cache-read ratio

The [TelemetryAdvisor](../src/main/java/com/Shubh/Projects/Prompt2App/llm/advisors/TelemetryAdvisor.java) is inside the tool loop and receives metadata for each model invocation. It keeps the latest usage snapshot while chunks arrive. Its `usingWhen` cleanup runs on completion, failure or cancellation, then sends the same final call record to the metrics registry and PostgreSQL.

```java
private Mono<Void> record(UsageLog call) {
    metrics.modelCallFinished(call);
    return telemetryService.record(call);
}
```

`modelCallFinished()` increments a call counter by status and token counters by kind (`input`, `output`, `total`, `cache_write`). The reported total is counted once for each invocation. If usage is missing, we leave the corresponding token measurement unreported.

For the cache-read ratio, we need the input and cached token counts from the same call.

```java
if (call.getCachedTokens() != null && call.getPromptTokens() != null) {
    tokens("cached_input", call.getCachedTokens());
    tokens("cache_eligible_input", call.getPromptTokens());
}
```

If one call reports 1,000 input and 600 cached tokens, and another call reports 500 input tokens with unknown cached usage, the cache-read ratio is `600 / 1000 = 60%`. Only the first call reports both measurements. The provider-reported ratio measures prompt cache reuse. See the earlier [token usage example](#what-did-our-cache-read-metrics-tell-us) for the relationship between input, output and cached token counts.

The [AI usage dashboard](http://localhost:3000/d/prompt2app-ai-usage) also queries `usage_logs` in PostgreSQL for historical data, including usage grouped by user. For example:

```sql
SELECT user_id, SUM(prompt_tokens), SUM(completion_tokens)
FROM usage_logs
WHERE $__timeFilter(created_at)
GROUP BY user_id;
```

#### Repeated tool calls

Each generation attempt creates a [CodeGenerationTools](../src/main/java/com/Shubh/Projects/Prompt2App/llm/tools/CodeGenerationTools.java) instance with its own set of previously requested file batches. Before executing `Read_Files`, we remove leading slashes, remove duplicates and sort paths so order does not affect the comparison.

```java
List<String> batch = paths.stream()
        .map(path -> path.startsWith("/") ? path.substring(1) : path)
        .distinct().sorted().toList();

metrics.fileReadStarted(paths.size(), !seenReadBatches.add(batch));
```

`Set.add()` returns `true` for a new batch and `false` when that batch is already present. `fileReadStarted()` increments the requested file count and a batch counter with `result=first` or `result=repeated`. A missing file also increments `prompt2app.tool.file_reads` with `result=missing`.

| Requested files | Classification |
| --- | --- |
| A.tsx, B.tsx | First |
| C.tsx | First |
| /B.tsx, A.tsx | Repeated |

The repeated batch rate is one repeated request divided by three tool requests, or 33.3%. An overlapping but different file set counts as a new batch. A repair attempt starts with an empty set because file contents may have changed. We continue reading the requested files and use the metric to study redundant tool work.

#### Concurrent generation test

Three independent project requests started together using separate test accounts to respect the free-plan project limit. Prometheus observed a peak of three active HTTP POST requests and three active model calls. The warm pool replenished its idle runners while projects were being assigned, allowing all three deployments to succeed.

| Project | Model calls | Total tokens | Cached input tokens | Stream duration | Deployment duration |
| --- | ---: | ---: | ---: | ---: | ---: |
| Counter | 2 | 6,948 | 2,908 | 86.89 s | 75.39 s |
| Task checklist | 2 | 7,319 | 5,676 | 124.07 s | 105.89 s |
| Tip calculator | 2 | 7,426 | 2,916 | 76.76 s | 57.71 s |

All previews returned HTTP 200 using the browser's HTML accept header. The six calls consumed 21,693 reported tokens, of which 11,500 were cached input (60.4% of the 19,049 input tokens). There were three tool executions and no automatic repairs. This is a small concurrent smoke test, sufficient to verify the pipeline and show that package installation dominates deployment time in this run. Custom outcome metrics were added afterward and begin collecting with the updated backend.

#### Research data

The [generation reliability dashboard](http://localhost:3000/d/prompt2app-generation-reliability) combines the custom counters, timers and summaries explained above. For controlled experiments, persist the outcome and timings under each generation ID so we can join them with usage records, calculate distributions and compare tokens per successful generation across agent implementations and cache strategies. Prometheus provides aggregate operational measurements. A small successful batch is insufficient to establish a reliable first-build success rate.

### Compose relocation and MinIO health

At this stage the [root Compose file](../compose/compose.yaml) included the observability services and used the explicit project name `prompt2app`. Before the health-check fix, the resolved PostgreSQL and MinIO service settings matched the previous file. The default Docker network name changed to `prompt2app-network`. Their named volumes stayed the same under that project name. A previous directory-derived project name, `compose`, had created separate volumes. [Phase 27](#phase-27) later made the observability stack optional again.

The MinIO image has `mc` but lacks `curl`, so we replaced the failing health check with `mc ready local`. Recreating only the MinIO container preserved its attached volume and returned a healthy Docker status and HTTP 200. The current database had no projects or file rows and both inspected MinIO volumes lacked project buckets. The original starter archive was verified to match the prior QA starter byte-for-byte after excluding the lockfile. Restoring the missing buckets and template is a separate local setup step.

## Phase 27

### Reproducible local setup

Our local setup uses Docker Compose for the editor frontend, PostgreSQL and MinIO. Kind manages the Spring Boot backend, Redis, reverse proxy and preview pods. Both use Docker images, while Kubernetes additionally handles pod scheduling, readiness and replacement. PostgreSQL and MinIO keep their volumes independently of the cluster. Redis stays with the preview pods because its routes and locks refer to the current cluster's resources.

```mermaid
flowchart LR
    B[Browser] -->|5173| F[Compose frontend]
    B -->|8080| A[Kind Spring Boot]
    B -->|8090| P[Kind reverse proxy]
    A -->|ExternalName Services| D[(Compose PostgreSQL)]
    A --> M[(Compose MinIO)]
    A --> R[(Kind Redis)]
    P --> R
    P --> V[Kind preview pod on 5173]
    A -->|Kubernetes API exec| V
    M -->|Read-only sync| V
```

The startup script builds the Spring Boot JAR and React bundle on the host before packaging them into runtime images. `mvn --batch-mode -DskipTests package` compiles and packages the executable JAR while skipping test execution. We reuse Maven's existing dependency cache. The frontend reinstalls npm dependencies when the lockfile changes and copies only its compiled `dist` files into Nginx. We load the backend and proxy images into Kind because Kind's container runtime has its own image store.

#### What is the Docker build context?

In `docker build -t prompt2app-backend:local .`, the final dot means the current directory. Docker makes the files in that directory available to the image builder. This is called the build context. A Dockerfile instruction such as `COPY target/Prompt2App-*.jar app.jar` looks for the JAR in that context.

The `-t` argument assigns an image name and tag. In `prompt2app-backend:local`, `prompt2app-backend` is the name and `local` is a label we chose for local builds. Tags such as `v1` and `latest` can identify other builds. `local` has no special meaning to Docker. We load this named image into Kind and the backend Deployment references the same name and tag.

The backend repository also contains `src/`, logs, local credential files and Git history. Our `.dockerignore` excludes those files from the build context. `*` excludes the files, `!target/` allows the target directory, `target/*` excludes its contents, and `!target/Prompt2App-*.jar` includes the executable JAR again. The Dockerfile can then copy the packaged application without sending the entire repository to the builder. The frontend uses the same idea for `dist/`. This also fits a future CI pipeline where Maven and npm build the artifacts before the Docker images are created. The normal startup script already builds the artifacts locally. `--skip-build` reuses existing images. See [Docker build context](https://docs.docker.com/build/concepts/context/).

#### Why does Nginx use `try_files`?

After Vite builds the React application, we have HTML, JavaScript and CSS files in `dist/`. Nginx is the HTTP server that sends these files to the browser. Compose forwards port 5173 on the Mac to Nginx's port 80 in the container.

```nginx
server {
    listen 80;
    root /usr/share/nginx/html;
    index index.html;

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

| Configuration | Meaning |
| --- | --- |
| `root /usr/share/nginx/html` | Directory containing the compiled React files |
| `index index.html` | Default file when the browser requests a directory |
| `location /` | Apply these rules to incoming request paths |
| `$uri` | The current request path, such as `/assets/index.js` |
| `$uri/` | Check whether that path refers to an existing directory |
| `/index.html` | Fallback if the requested file or directory is missing |

When the browser requests `/assets/index.js`, Nginx looks for `/usr/share/nginx/html/assets/index.js` and serves the file if it exists. Clicking a React Router link usually changes the page using JavaScript. Refreshing `/projects/3` sends a new HTTP request to Nginx, which has no physical file for that route. The `try_files` fallback serves `index.html` while keeping `/projects/3` in the browser's address bar. The JavaScript loads, React Router reads the current path and renders project 3. That is how direct navigation and refresh work without returning a 404. The frontend bundle uses the backend API URL configured at build time.

The backend runs with a dedicated Kubernetes ServiceAccount. Its Role allows the existing pod operations and exec calls in the development namespace. It has no permission to read Kubernetes Secrets through the API. Its own credentials are injected as environment variables from a Secret by the local startup script. The React starter is also seeded into MinIO when absent, so project creation works on a fresh installation.

### How do the local scripts work?

`start-local.sh` coordinates the setup. It calls `setup-preview-access.sh` to prepare MinIO, Redis, the preview pool and its network policies. With the `--observability` flag, it also calls `setup-observability.sh`. Bash executes the commands in order. macOS and Linux support Bash. On Windows, use a WSL 2 Linux terminal with [Docker Desktop WSL integration](https://docs.docker.com/desktop/features/wsl/).

#### Basic shell syntax used in our scripts

```bash
#!/usr/bin/env bash
set -euo pipefail
repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"
```

| Syntax | Meaning |
| --- | --- |
| `#!/usr/bin/env bash` | Choose Bash as the program that executes this script |
| `set -e` | Stop the script when an unhandled command fails |
| `set -u` | Treat an attempt to read an unset variable as an error |
| `set -o pipefail` | Make a pipeline fail if any command in it fails |
| `$0` | The path used to invoke the script |
| `dirname "$0"` | Get the folder containing the script |
| `..` | Move up one directory from `scripts` to the repository |
| `pwd` | Print the current directory's full path |
| `$(command)` | Run a command and substitute the result |
| `"$repo_dir"` | Read the variable as one argument, even when the path contains spaces |

The `repo_dir` line finds the repository regardless of where we invoke the script. This matters because our local path contains `Interview Prep`, with a space in the name. The script changes to that directory so relative paths such as `compose/compose.yaml` work consistently.

#### Environment files and the namespace

A shell variable is a name containing a value. For example, `namespace=prod` assigns the text `prod`. `export` makes a variable available to programs started by that shell. `source compose/local.env` reads the assignments from the file into the current shell. These local settings files are ignored by Git.

| File | What it contains |
| --- | --- |
| `compose/local.env` | The selected `PROMPT2APP_NAMESPACE` |
| `compose/backend.env` | The OpenAI key, JWT signing key and optional Stripe keys |
| `compose/minio.env` | Private MinIO root and preview reader credentials |
| `compose/grafana.env` | Read-only PostgreSQL password for optional Grafana setup |

The actual local files are listed in `.gitignore`, so Git ignores their contents when staging new files. The `.example` files are tracked templates showing which variables a new developer needs. `minio.env` needs no separate example because `setup-preview-access.sh` generates it automatically. The Compose YAML defines the services, and the observability Compose file remains optional.

Our default namespace is `prompt2app-dev-namespace`. A Kubernetes namespace groups resources, so the development and production workloads can have names such as `dev` and `prod` without their Services and Deployments sharing the same namespaced resources.

```bash
namespace="${PROMPT2APP_NAMESPACE:-prompt2app-dev-namespace}"
```

This reads the environment variable when it has a value and uses the default if it is unset or empty. To change it, edit `compose/local.env` or pass an environment variable when invoking the script. The startup script creates the namespace and uses `kubectl -n "$namespace"` when applying the namespaced YAML files. The same manifests therefore work in another namespace.

The backend Deployment passes its actual namespace to Spring Boot through Kubernetes' Downward API (`fieldRef: metadata.namespace`). In `application.yaml`, `preview.namespace` reads that environment variable. The deployment service and pod reaper both use this configured value for their Kubernetes API calls. A backend running directly from IntelliJ can read the local settings file too.

#### Generate files and pass credentials between commands

On the first run, `[[ ! -f "$credentials_file" ]]` checks whether the credentials file is missing. The `if` block runs only when that is true. Before writing credentials, both scripts set `umask 077`, which controls the permissions of newly created files.

Linux uses permission values `4` for read, `2` for write and `1` for execute. Adding those values produces a permission digit. The three digits represent the file owner, its group and other users.

| Permissions | Owner | Group | Others |
| --- | --- | --- | --- |
| `666` | Read + write (`6`) | Read + write (`6`) | Read + write (`6`) |
| `600` | Read + write (`6`) | None (`0`) | None (`0`) |
| `700` | Read + write + execute (`7`) | None (`0`) | None (`0`) |

`umask 077` removes all group and other permissions. A regular file normally requests mode `666`, which becomes `600` after applying this mask. A new directory normally requests `777`, which becomes `700`. The owner is the operating system account running the script, such as your macOS account. Another developer cloning the repository and running the script generates their own credentials under their own local account. Git repository ownership is independent of Linux file ownership. We can inspect the actual permissions using `ls -l compose/backend.env`, where `-rw-------` represents mode `600`.

The heredoc feeds several lines to `cat` as input and writes them to the file.

```bash
cat > "$credentials_file" <<EOF
MINIO_ROOT_USER=minioadmin
MINIO_ROOT_PASSWORD=$(openssl rand -hex 24)
MINIO_PREVIEW_USER=preview-reader
MINIO_PREVIEW_PASSWORD=$(openssl rand -hex 24)
EOF
```

`EOF` is a chosen delimiter. Everything between `<<EOF` and the closing `EOF` is passed to `cat` on standard input. The delimiter itself stays outside the written content. Because it is unquoted, Bash expands the `$(...)` expressions before writing. Each `openssl rand -hex 24` generates 24 random bytes, displayed as 48 hexadecimal characters. Existing credential files are reused on subsequent runs.

We also use a pipe (`|`) to send the output of one command to the input of the next. For example:

```bash
kubectl create namespace "$namespace" --dry-run=client -o yaml |
    kubectl apply -f -
```

The first command generates the Namespace YAML in memory without creating a resource. `-o yaml` selects its output format. The second command reads that output from standard input (`-f -`) and applies it to the cluster. Kubernetes creates the namespace if needed or reuses the existing namespace. For Secrets, the same pattern reads the credential values from a local file, produces Secret YAML and sends it directly to `kubectl apply --server-side`, avoiding printing the credentials or storing a separate Secret YAML file.

The setup script also asks `getent ahostsv4 host.docker.internal` inside the Kind node to look up the Docker host's IPv4 address. `awk 'NR == 1 {print $1}'` takes the first field of the first output line. We use the result for the exact `/32` MinIO egress exception explained in [phase 17](#restricting-preview-pod-traffic-and-minio-access).

#### Startup order and what each step waits for

```mermaid
flowchart TD
    A[Read flags and reuse local settings] --> B[Build images unless skip-build]
    B --> C[Start PostgreSQL, MinIO and frontend]
    C --> D[Create or resume Kind and wait for node Ready]
    D --> E[Load Docker images into Kind]
    E --> F[Seed MinIO, apply policies, wait for Redis and warm pods]
    F --> G{Observability flag?}
    G -->|Yes| H[Start Prometheus, Loki, Tempo and Alloy]
    H --> I[Apply backend ConfigMap and Secret]
    G -->|No| I
    I --> J[Roll out Spring Boot and reverse proxy]
    J --> K[Wait for backend readiness and proxy rollout]
    K --> L{Observability flag?}
    L -->|Yes| M[Configure Grafana database access and start Grafana]
    M --> N[Start port-forwards and backend log follower]
    L -->|No| O[Start port-forwards]
```

1. **Read settings and build.** Generate credential files only when missing, check conflicting local API and preview ports, then build and tag the images. `--skip-build` reuses existing images. For the frontend, the script hashes `package-lock.json` and runs `npm ci` when the saved hash is missing or has changed.
2. **Start Compose services.** `docker compose up -d --wait --no-build postgres minio frontend` starts the containers in the background using the existing images. PostgreSQL must pass `pg_isready` and MinIO must pass `mc ready local`. The frontend must be running.
3. **Prepare Kind.** `docker container inspect` checks whether the control-plane container exists. `docker start` resumes a stopped node and `kind create cluster` creates a fresh one. `kubectl wait` waits for the node to be Ready before `kind load docker-image` copies the backend and proxy images into its container runtime.
4. **Prepare preview infrastructure.** `setup-preview-access.sh` creates the MinIO template and restricted reader, applies the Redis service and network policies, and starts the warm preview pool. Redis must return `PONG` and the runner containers must have `pnpm` installed.
5. **Start monitoring collectors if requested.** The `--collectors-only` mode starts Prometheus, Loki, Tempo and Alloy so the OTLP receiver is ready before Spring Boot starts. It reloads Alloy's mounted configuration using its local HTTP endpoint.
6. **Configure and deploy the application.** The startup script applies the observability ConfigMap and backend Secret, then the backend and reverse proxy Deployments. `kubectl rollout restart` replaces existing application pods so they pick up the new image and environment variables, even when the image tag is unchanged. The backend readiness probe calls `/actuator/health`. The script waits for both rollouts to finish.
7. **Start Grafana if requested.** The `--grafana-only` mode runs after Spring Boot has initialized its database schema. It creates or updates Grafana's read-only database login, grants access to the usage columns and starts Grafana with the provisioned data source and dashboard files. It checks Grafana's `/api/health` endpoint before continuing.
8. **Expose the application.** Start the API and Actuator port-forwards on 8080 and 8081, plus the reverse proxy forward on 8090. When monitoring is enabled, also start following the backend logs. These background processes run concurrently while the script remains open.

The startup stages before the final background processes execute in sequence. A health or rollout check must succeed before the dependent stage starts.

#### Running Spring Boot from IntelliJ instead of Kind

On the development branch, `./scripts/start-local.sh --local-backend` follows the same infrastructure startup order. It skips building and loading the backend image, scales an existing backend Deployment to zero, and waits for its pods to terminate. This prevents two backend instances from running scheduled reaper jobs against the same development environment.

```mermaid
flowchart TD
    A[Start Compose and Kind] --> B[Scale Kind backend to zero and wait]
    B --> C[Prepare MinIO, Redis, network policies and warm pool]
    C --> D[Start optional monitoring collectors]
    D --> E[Start reverse proxy and forward ports 6379 and 8090]
    E --> F[Start Spring Boot from IntelliJ]
    F --> G{Backend healthy?}
    G -->|Yes, monitoring enabled| H[Provision Grafana]
```

The local JVM reads the ignored credentials files in `compose/` and uses the current Kind kubeconfig context for Kubernetes API calls. Redis listens inside Kind, so its Service is forwarded to localhost:6379. PostgreSQL and MinIO already expose their local Compose ports. Preview traffic continues to use the proxy at port 8090.

With `--observability`, the startup script starts the collectors first and waits in the background for the local Actuator health endpoint before provisioning Grafana. Set `OTLP_TRACING_ENABLED=true` in IntelliJ to export traces to the default localhost OTLP endpoint. Set `MANAGEMENT_ADDRESS=0.0.0.0` to allow Prometheus in Docker to scrape the host. Alloy reads the local Logback file directly.

Stop the IDE backend and close the script before returning to the full-stack command, which restores one backend replica and forwards ports 8080 and 8081 instead of Redis. Use `--skip-build` only when the required images already exist.

#### Why did Spring Boot report that port 8081 was already in use?

On 2 January 2027, we started the stack with `--observability` and then tried to start Spring Boot from IntelliJ. Tomcat initialized the API on port 8080, but the second Tomcat server for Actuator failed to bind to port 8081 and Spring Boot shut down.

We checked the host ports with:

```bash
lsof -nP -iTCP:8080 -sTCP:LISTEN
lsof -nP -iTCP:8081 -sTCP:LISTEN
```

Both commands showed the same `kubectl` process (PID 44074). The regular startup script had already forwarded the Kind backend's API and Actuator ports. Prometheus was ready to scrape Actuator through that forward. Starting another Spring Boot instance on the same host ports caused the conflict.

| Host port | Full-stack mode | Local-backend mode |
| ---: | --- | --- |
| 8080 | kubectl forwards to the Kind backend API | IntelliJ Spring Boot API |
| 8081 | kubectl forwards to the Kind backend Actuator | IntelliJ Spring Boot Actuator |
| 6379 | Redis stays inside Kind | kubectl forwards Redis for the local JVM |
| 8090 | kubectl forwards the preview proxy | Same preview proxy forward |

To switch to IntelliJ mode with monitoring, close the existing startup script with Ctrl+C. This stops its port-forwards. Then run:

```bash
./scripts/start-local.sh --local-backend --observability --skip-build
```

The `--local-backend` flag scales the backend Deployment to zero and leaves ports 8080 and 8081 free for IntelliJ. Start the local backend with the observability settings above. Keep the script running to retain the Redis and preview forwards.

The two flags have separate purposes. `--observability` starts monitoring, and `--local-backend` selects where Spring Boot runs. `--skip-build` reuses existing Docker images. When only Spring Boot source changes in IntelliJ mode, rebuild and restart the local JVM while leaving the script running. If the editor frontend or reverse proxy changes, restart the script without `--skip-build` so the updated images are built. The [README's restart instructions](../README.md#run-the-backend-from-intellij) explain the other component cases.

The frontend is a separate checkout. Both startup modes build it from `../Prompt2AppFrontend` by default, or the directory specified with `PROMPT2APP_FRONTEND_DIR`. For production, publishing frontend and backend images (or deploying the frontend independently) will let users run the application without local source builds.

**Startup verification (31 December 2026).** The local-backend mode reused existing images and started a Java 21 backend on the host. Actuator returned `UP`, the reaper reached the Kubernetes API, and the Kind backend had zero replicas. Switching to the full-stack mode rebuilt the images and restored one ready backend replica. In both modes, the warm pool had two ready pods, the frontend returned HTTP 200, the proxy returned HTTP 404 for an unassigned project, Grafana was healthy and Prometheus reported `up=1` for the backend. A temporary npm DNS failure during warm-pool startup recovered without a manifest change. These checks cover startup and connectivity.



#### Optional observability with the Kind backend

```bash
./scripts/start-local.sh --observability
# Reuse existing images if the backend and frontend have already been built.
./scripts/start-local.sh --skip-build --observability
```

With the flag, the main script starts Prometheus, Loki, Tempo and Alloy before the backend rollout. A Kubernetes ConfigMap named `prompt2app-backend-observability` supplies `OTLP_TRACING_ENABLED=true` and `OTLP_TRACING_ENDPOINT=http://host.docker.internal:4318/v1/traces` to Spring Boot. Without the flag, the ConfigMap sets tracing export to false. Public settings use the ConfigMap and application credentials remain in the existing Secret.

The script handles the startup flags independently using a Bash `case` block.

```bash
skip_build=false
observability=false
local_backend=false
for arg in "$@"; do
    case "$arg" in
        --skip-build) skip_build=true ;;
        --observability) observability=true ;;
        --local-backend) local_backend=true ;;
        # The actual script also handles --help and unknown options.
    esac
done
```

`"$@"` represents all command-line arguments. The loop checks each argument, allowing either order of the flags. The script passes the resulting tracing flag and endpoint into the ConfigMap using the `kubectl create ... --dry-run=client -o yaml | kubectl apply -f -` pattern explained earlier. In `k8s/dev/backend.yml`, `envFrom` loads the ConfigMap keys as environment variables inside the backend container. `application.yaml` reads those variables when Spring Boot configures its OTLP exporter.

```mermaid
flowchart LR
    K[Spring Boot in Kind] -->|OTLP HTTP via Docker host| A[Alloy in Compose]
    K -->|Logback console output| R[Container runtime logs on Kind node]
    R -->|Kubernetes log API| C[kubectl logs follower on host]
    C -->|Append| F[Host logs/prompt2app-kind.log]
    F -->|Read-only bind mount| A
    A --> L[Loki]
    A --> T[Tempo]
    P[Prometheus in Compose] -->|Host port 8081 forwarding| K
```

`localhost` inside the backend pod refers to the pod's own network. `host.docker.internal` reaches the existing Alloy receiver on the Docker host at port 4318. Prometheus requests `host.docker.internal:8081/actuator/prometheus`, and the existing management port-forward delivers that request to Spring Boot in Kind. We verified connectivity from the existing Kind node to Alloy's HTTP trace receiver.

#### How backend logs reach Alloy

Spring Boot's Logback console appender writes logs to standard output (stdout). The container runtime captures that output on the Kind node. Kubernetes makes container logs available through its API, which is why `kubectl logs` can retrieve them even when the backend runs in a separate pod.

Our startup script executes the following command on the host, using the selected kubeconfig context and namespace.

```bash
kubectl logs --follow --tail=-1 deployment/prompt2app-backend \
    -c backend >> logs/prompt2app-kind.log
```

| Part | Meaning |
| --- | --- |
| `deployment/prompt2app-backend` | Select the backend Deployment's pod |
| `--follow` | Keep streaming new log lines as they are written |
| `--tail=-1` | Include previous lines from the current container, including startup logs |
| `-c backend` | Select the Spring Boot container |
| `>> logs/prompt2app-kind.log` | Append the output of `kubectl` into a host file |

The command executes from the host terminal, so Bash creates the file under the local repository. Pod logs remain available through `kubectl logs`. The script uses `umask 077` before creating the host file so new log files are readable only by the local owner.

The existing Alloy container connects the host directory to its own filesystem using this Docker Compose bind mount:

```yaml
volumes:
  - ../logs:/logs:ro
```

The two paths refer to the same files. Alloy's [configuration](../compose/observability/alloy/config.alloy) discovers `/logs/prompt2app.log` for the IDE backend and `/logs/prompt2app-kind.log` for the Kind backend. Its `loki.source.file` component tails the new lines, the timestamp processor preserves the original Logback timestamp, and `loki.write` sends them to Loki. Both files use the same service label and trace ID format, so Grafana's existing log and trace links work in both environments. This is a local development log bridge. A production Kubernetes installation can use a pod-aware collector.

The full startup was verified with the containerised backend and frontend. Grafana initially accepted the connection before its API was ready and returned an empty reply. The readiness check now retries transient connection errors, allowing the startup to finish. A fresh application request reached Prometheus, Loki and Tempo. All four data sources and dashboards were provisioned and their queries passed. A disposable preview deployment returned HTTP 200 through the reverse proxy and generated 14 deployment-stage spans and 17 related backend log lines in Grafana.

#### What happens to Redis keys when Kind restarts?

Redis holds temporary routing information and coordination keys for the current cluster, including `route:*`, `lock:deploy:project:*`, `lock:pod-reaper`, preview event streams and the configured inactivity timeout. Pod IPs can change when the Kind node stops and starts, so restoring old routes from disk could direct a browser to an incorrect address.

In `k8s/dev/infra.yml`, we use `redis-server --save "" --appendonly no`. Redis can write periodic database snapshots (RDB) or append operations to a disk log (AOF). We disable both because these keys are temporary. With the local Redis process restarted and no saved database, it starts with an empty keyspace. The backend can register new routes on deployment, and the reaper can remove assigned pods whose routes disappeared. PostgreSQL and MinIO continue to retain project data in their Docker volumes.

There is no need to flush Redis every time the startup script runs. If Kind and Redis are already running, a normal script invocation should preserve their active routes and locks. The reset occurs when the Redis process actually restarts. See [Redis persistence](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/).

We verified this in a temporary Redis pod. We created five keys covering routes, both lock types, the timeout and a preview stream. After shutting down Redis and letting Kubernetes restart the container, the key count was zero and the readiness probe passed. The main cluster's existing Redis data was left alone.

#### Why does the script stay running at the end?

The port-forwards must stay connected to Kubernetes while the browser uses the local application. The optional log follower must also remain connected for new pod logs to reach Alloy. `&` starts a command in the background and `$!` reads its process ID (PID). The script stores those PIDs in the `workers` array.

```bash
"${kube[@]}" port-forward svc/prompt2app-backend 8080:8080 8081:8081 &
backend_forward=$!
workers+=("$backend_forward")
```

The log follower uses `exec` inside a background subshell to replace that shell with the `kubectl logs` process. This lets the same cleanup mechanism track the actual log follower. The `while` loop uses `kill -0` to check that the two port-forward processes still exist, and `sleep 2` pauses between checks. If only the log follower fails, the script prints a warning and keeps the application accessible.

`trap cleanup EXIT` runs our cleanup function when the script exits. `trap 'exit 0' INT TERM` also handles interruption, including Ctrl+C. Cleanup terminates the background processes launched by this script, including the optional log follower. The Kind node and Compose containers keep running until we stop them separately. See [the root README](../README.md#local-setup) for the start and stop commands.

Use the [local setup instructions](../README.md) for the startup command, the optional image publishing workflow and the service URLs.

**Verification.** The local startup succeeded with the existing Kind cluster and Docker volumes. Spring Boot health returned `UP`, the frontend returned HTTP 200 and its CORS preflight succeeded. A disposable account created a project from the MinIO template, deployed it into a warm pod, and accessed it through the reverse proxy. The disposable project was then deleted. This exercise did not invoke the LLM or Stripe.

After making the namespace configurable, all 39 independent backend tests passed, with deployment and reaper tests using a non-default namespace. Kubernetes accepted the manifests in a different namespace during a server dry-run. In a temporary namespace, the backend identity could execute commands in its own namespace, but could not do so in another namespace or read Secrets. The Redis readiness command returned PONG. The existing running backend was left available, and the new configuration takes effect on the next normal startup.

## What does the platform support now?

| Area | Current functionality |
| --- | --- |
| Project editor | JWT authentication, project management, sharing and role changes, project creation with a React starter, MinIO file storage, browser code view and ZIP download |
| AI | Spring AI streaming, file-tree context, selective file reads, full-file generation and persisted ordered chat events |
| Research telemetry | Reported input, output and cached tokens per model call, event-level token estimates, trace IDs, TTFT logs and deployment-stage observations |
| Preview execution | Kubernetes warm pods, Redis routing and lifecycle streams, reverse proxy, dependency cache, TypeScript and build checks, animated progress, HTTP readiness, inactivity expiry, Vite liveness and scheduled cleanup |
| Error recovery | One automatic installation or build repair after generation; browser runtime error notifications and user-triggered **Fix issues** requests |
| Iterative editing | MinIO synchronization, Vite HMR and conditional dependency installation with full preview reload |

The application-level testing results are in [phase 25](#phase-25). The initial three UI findings are closed. The current observability pipeline and its remaining work are in [phase 26](#phase-26).

After the observability work, the next priorities are building the usage and billing screens. Chat memory, private preview URLs, token-limit enforcement and reproducible research benchmarks remain separate future work. See the [final testing plan](testing-plan.md) for the detailed acceptance checks and backend routes that still lack a frontend screen.

## End-to-end exercise

Use a disposable development project. Creating it consumes quota, and submitting a chat can incur model charges and overwrite source files. Set `TOKEN` privately and substitute the ID returned by the first request.

```bash
BASE=http://localhost:8080
curl -sS -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Portfolio"}' "$BASE/api/projects"

PROJECT_ID=101
curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/projects/$PROJECT_ID/files"

curl -N -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Accept: text/event-stream' \
  -d "{\"projectId\":$PROJECT_ID,\"message\":\"Read src/App.tsx and change the dashboard title to Portfolio\"}" \
  "$BASE/api/chat/stream"
```

1. Check the tree for project-relative paths. Investigate any retained starter prefix before generating.
2. During chat, count advisor calls and file reads. Check the second model request for the tool result when a tool ran.
3. After the SSE stream completes successfully, compare the file block, PostgreSQL row and downloaded object. Substitute the actual project ID in this read-only query.

```sql
SELECT path, min_io_object_key, created_at, updated_at
FROM project_files
WHERE project_id = 101
ORDER BY path;
```

4. For a soft-delete rehearsal, use a separate disposable fixture. Compare the four phase 7 checks before and after deletion. Keep the initial data available if you need to reproduce a failed save.

## Model provider selection and OpenRouter verification

OpenRouter exposes an OpenAI-compatible API. Spring AI can use the same API key property and chat client infrastructure for both providers. We keep one credential setting, `OPENAI_API_KEY`, and select the provider with three optional environment variables.

| Setting | OpenAI default | OpenRouter example |
| --- | --- | --- |
| `OPENAI_API_KEY` | OpenAI credential | OpenRouter credential |
| `LLM_BASE_URL` | `https://api.openai.com/v1` | `https://openrouter.ai/api/v1` |
| `LLM_API_MODE` | `responses` | `chat-completions` |
| `LLM_MODEL` | `gpt-6.2-sol` | `particle-ai/particle-1:free` |

The provider key must match the chosen endpoint. The startup script resolves explicitly supplied shell settings before preparing the Kubernetes Secret. Chat Completions uses temperature 0.2 for code generation, the Responses API uses low reasoning effort, and the timeout is five minutes. These remain application defaults to keep provider switching simple.

```mermaid
flowchart LR
    A[Spring AI ChatClient] --> B{Configured API mode}
    B -->|responses default| C[OpenAI Responses]
    B -->|chat-completions| D[OpenRouter coding model]
    C --> E[Tool calling and telemetry advisors]
    D --> E
```

**Verification (31 December 2026).** An isolated Spring context loaded the application's actual configuration and confirmed that the default creates an OpenAI Responses chat model, without sending a paid request. The free Particle-1 coding model then streamed six response chunks, called a synthetic file-reading tool once and returned the expected result. The existing TelemetryAdvisor recorded two completed invocations (414 and 442 total tokens). A second run using only the simplified provider settings also passed (420 and 449 total tokens). GLM-5.3 and Gemma-4 returned upstream HTTP 429 errors during testing. Flint did not complete before the isolated probe was stopped. Availability of free models can vary, and models may support different endpoints, tool calling, sampling options and usage fields. This verifies model integration, streaming, tool execution and usage reporting. The full generation, build and preview workflow was outside this isolated test.

## Keeping this guide incremental

For each new phase, record the triggering symptom, the smallest example that exposes it, the commit that changed the behavior and the verification result. Distinguish simulated checks from live runs. Use `git log --reverse --oneline b9df71f..HEAD` to find the next commits and extend the [ledger](history.md).

---

## Why Postman showed HTTP 200 while Spring Security logged Access Denied

**15 December 2026 · `POST /api/chat/stream` · Spring MVC, SSE and stateless JWT authentication**

Postman received generated code with HTTP 200. The server then logged
`AuthorizationDeniedException: Access Denied`, followed by
`Unable to handle the Spring Security Exception because the response is already committed.`

The two results describe different moments in the same request. Spring committed
the HTTP status when it started writing the server-sent events (SSE). Later,
Spring Security denied the internal dispatch that Spring MVC used to finish the
request. Once Postman had received the headers, Spring could no longer replace
the 200 with an error status.

### Request lifecycle

An internal **dispatch** passes the same servlet request through the application
again. Postman sends only one POST. The server can run its security filters more
than once while handling it.

```mermaid
sequenceDiagram
    participant P as Postman
    participant S as Spring Security
    participant M as Spring MVC
    participant G as AI generation service
    participant W as File worker
    P->>S: REQUEST with bearer token
    S->>M: Authenticated request
    M->>G: Check project edit permission and start generation
    G-->>M: First text chunk
    M-->>P: HTTP 200 and first SSE data
    Note over P,M: The response status is now committed
    loop Remaining text chunks
        G-->>M: Generated text
        M-->>P: SSE data
    end
    G->>W: Schedule file parsing in doOnComplete
    G-->>M: Stream completes
    M->>S: ASYNC redispatch to finish the request
    S-->>M: AuthorizationDeniedException
    M->>S: ERROR dispatch to /error
    S-->>M: Access denied again
    Note over P,M: The client still sees the original 200
```

### Evidence from the incident

| Time (IST) | Log entry | What it established |
| --- | --- | --- |
| 19:28:33.506 | `Stream Processing Completed` | The model stream reached `doOnComplete`. |
| 19:28:33.510 | `Performing async dispatch for "/api/chat/stream"` | MVC started its completion dispatch. |
| 19:28:35.934–19:28:37.640 | Six `Saving File` entries on `boundedElastic-2` | The parser found six file blocks and called the file service. |
| 19:28:37.476 | `AuthorizationDeniedException` on `nio-8080-exec-6` | The servlet security filter denied the ASYNC dispatch while the file worker was running. |
| 19:28:37.644 | `Exception Processing [ErrorPage[errorCode=0, location=/error]]` | Error handling encountered a second denial after the response was committed. |

The first denial is the one to investigate. The trace contains no timeout
notification. Increasing `spring.mvc.async.request-timeout` to five minutes
allowed longer generations, but could not restore authentication. Compare the
[later one-minute timeout](#why-a-five-minute-request-failed-after-one-minute).

The file worker runs independently. At the time of the incident,
`saveProjectFile()` only logged filenames. Those entries prove parsing reached
the service, not that data reached storage. Likewise, the stream's `doOnError`
observes upstream Reactor failures. A later servlet denial or an exception in
the separately scheduled worker falls outside that pipeline.

### Why authentication can disappear

[JWTAuthFilter](../src/main/java/com/Shubh/Projects/Prompt2App/security/JWTAuthFilter.java)
sets the authenticated principal in `SecurityContextHolder`, which normally
holds context per thread. An ASYNC dispatch can run on another servlet thread.
[SecurityConfig](../src/main/java/com/Shubh/Projects/Prompt2App/security/SecurityConfig.java)
uses `STATELESS` and requires authentication for the chat endpoint. Spring
Security therefore has no HTTP session from which to reload the principal.

By default, `OncePerRequestFilter` skips ASYNC dispatches. If the context is
empty on redispatch and the JWT filter skips it, the authorization check has
no authenticated principal. The logs confirm the denial. Inspecting the
principal at that check is how to confirm this explanation.

Commit `6560d07` added this override in `JWTAuthFilter`:

```java
@Override
protected boolean shouldNotFilterAsyncDispatch() {
    return false;
}
```

The method asks whether to **skip** filtering. Returning `false` lets the JWT
filter run again on ASYNC dispatches. With a valid bearer token it can restore
the principal before authorization. This override does not grant access by
itself or propagate authentication to the file worker.

### How to diagnose a repeat

```mermaid
flowchart TD
    A["Postman shows 200 and the server logs an error"] --> B{"Did the model stream complete?"}
    B -->|No| C{"What terminated the stream?"}
    C -->|Error| D["Inspect the first exception in doOnError"]
    C -->|Cancellation| E["Check client disconnects and timeout notifications"]
    B -->|Yes| F{"Where did the first failure occur?"}
    F -->|Servlet ASYNC dispatch| G["Inspect the principal in AuthorizationFilter"]
    F -->|File worker| H["Inspect parsing and storage errors separately"]
    F -->|Only /error visible| I["Look earlier in the log for the triggering exception"]
    G --> J{"Authenticated principal present?"}
    J -->|No| K["Check whether the JWT filter ran and validated the token"]
    J -->|Yes| L["Check the matched authorization rule and dispatcher type"]
```

### Verify the override

1. Restart the application and send an authenticated POST to `/api/chat/stream`
   for a project the caller can edit. Use a payload such as
   `{"projectId": 101, "message": "Build a counter"}` with a valid project ID.
2. In `JWTAuthFilter` and Spring Security's `AuthorizationFilter`, inspect
   `request.getDispatcherType()` and `SecurityContextHolder.getContext().getAuthentication()`.
   Check the principal after JWT processing on both `REQUEST` and `ASYNC`.
   Avoid logging the bearer token.
3. Confirm the client receives the complete stream, MVC finishes the ASYNC
   dispatch, and the server logs no denial or subsequent `/error` dispatch.
4. Repeat without a token and with a user who lacks project edit permission.
   Both requests should be rejected before generation begins.

The captured trace documents the failure. A successful run with the override
still needs verification.
