# Prompt2App learnings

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
allows longer generations, but cannot restore authentication.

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

The working tree contains this override in `JWTAuthFilter`:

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
