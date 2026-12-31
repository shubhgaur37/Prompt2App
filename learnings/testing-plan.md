# Prompt2App final testing plan

Use this as a repeatable acceptance checklist when changing the frontend or backend. See [live testing results](live-testing-results.md) for the completed rounds. The [learnings README](README.md) explains the architecture and individual mechanisms. This plan focuses on what to do, what should happen, and what evidence to capture.

## 1. Prepare the test environment

- Use a disposable local database or confirm the schema configuration before restarting Spring Boot. The current `ddl-auto: update` setting preserves existing data during a normal restart. The earlier `create` setting recreated the schema. Confirm the active configuration and volumes before restarting.
- Start PostgreSQL, MinIO, Kind, Redis, the reverse proxy, Spring Boot and the frontend. See [preview infrastructure](README.md#phase-17) for the local port forwards.
- Open `http://localhost:5173/` in Brave using a normal window. Use a separate browser profile or Playwright browser context for the collaborator, so each user has their own session and local storage.
- Create two QA accounts, one owner and one collaborator. Use only disposable projects, since generation changes their files and consumes model tokens.
- Record the project ID and preview URL. The current inactivity timeout is 90 seconds and the reaper runs every 60 seconds. A shorter timeout can be configured for an isolated test environment using the refresh flow in [phase 24](README.md#how-do-we-track-actual-usage).
- For each failed check, record the exact steps, expected and actual behavior, screenshot, HTTP status, project ID, and relevant logs. For generation problems, include the generation ID and trace ID when available.

## 2. Retest the preview-access fixes

Run these first after changes to the preview lifecycle. The fixes passed live testing; see [live testing results](live-testing-results.md) for evidence, including the subsequent critical-flow fixes.

| Test | Steps | Expected result |
| --- | --- | --- |
| Deleted project preview | Create a disposable project, deploy it, open the preview URL in another tab, then delete the project. Reload the old preview tab and attempt interaction. | Project disappears from the dashboard. Status/file APIs deny access. The direct preview immediately stops serving requests, activity cannot renew its route, and its assigned pod is eventually removed. |
| Deletion during deployment | In two authorized tabs for the same project, start deployment and request deletion as an owner. Retry after deployment finishes. | HTTP 409 shows the retry message while deployment owns the lock. Once deletion succeeds, a late deployment cannot recreate the Redis route. |
| Deletion during pod cleanup | Pause the reaper in a disposable test while it owns the project lock. Request deletion, allow cleanup to finish and retry. | The first request receives HTTP 409. The retry succeeds when the lock is released, even if Kubernetes is still terminating the pod. |
| First-time viewer | Owner deploys a project and invites a viewer. Viewer signs in using a fresh browser profile and opens the shared project. | Status is requested as the project opens. The existing preview loads automatically, without a cached URL or permission to deploy. |
| Access revoked | Open a viewer or editor workspace. For the editor, save an independent chat and optionally start another stream. Remove that membership as owner. | The next status poll returns 403, the entire workspace closes, cached project state is cleared, in-flight client requests are aborted and protected APIs deny access. HTTP 503 leaves the workspace open for retry. |

## 3. Authentication, projects and collaboration

| Test | Steps | Expected result |
| --- | --- | --- |
| Account creation | Sign up with a valid new email and password. Try a duplicate account and invalid fields. | Valid signup opens Projects. Invalid or duplicate input shows a clear error. |
| Login and logout | Try an incorrect password, then sign in correctly. Log out and attempt to open a protected project URL. | Invalid credentials are rejected. Valid login succeeds. Logout returns to sign-in and protected access is denied. |
| Expired JWT | Use an invalid or expired token against a protected API, or wait for session expiry. | HTTP 401 clears the saved session and returns the browser to login. |
| Project creation | Create a project and reject a blank name. Open the Code tab. | A named project appears with the starter file tree and OWNER role. A blank name is rejected. |
| Project quota | Attempt a second owned project on the current Free plan, then delete the first test project and try again. | The project limit is enforced. Soft deletion releases the project-count quota. |
| Dashboard | Search for an existing project, clear the search and rename it. Refresh the page. | Search filters the list and the renamed title persists. |
| Invite and role checks | Invite an existing account as VIEWER. Try an unknown account, duplicate invitation and self-invite. Sign in as the viewer. | Valid invite appears in both users' project/member lists. Unknown, duplicate and self-invites are rejected. Viewer can read saved files and cannot generate, edit or deploy. |
| Promote and revoke | Change VIEWER to EDITOR. Try generating/deploying, then remove the collaborator. | Editor permissions apply and member-management actions remain owner-only. Removal revokes protected API access. |
| Co-owner management | Invite another OWNER. Use their role dropdown to downgrade them to VIEWER, then remove them. | The current owner's row stays protected and the other owner's role can be changed. |
| Project deletion permission | Check the project menu as an editor and make a direct DELETE API request. Repeat as an owner. | The editor cannot see Delete and receives HTTP 403 from the API. The owner can delete. |

## 4. Source files and complete ZIP download

| Test | Steps | Expected result |
| --- | --- | --- |
| Code view | Open nested files, switch between Code and Preview, refresh the file tree and inspect updated code after generation. | Files match the saved project in MinIO and PostgreSQL. Nested paths work and a missing file returns 404. |
| Download | Open a saved project, click Download, extract the ZIP and open its source files. | `project-{id}.zip` downloads with `package.json`, `index.html`, nested `src/` files and other saved assets. Files retain their paths and bytes. |
| Download access | Repeat as a viewer, non-member and after project deletion. | Authorized viewers can download. Non-members and deleted projects cannot. |
| Download errors | On an isolated QA project/automated test, use a missing stored file or unsafe archive path. | Download reports failure instead of returning a partial or unsafe archive. The button becomes available again. |
| Download while generation runs | Start an edit and inspect the Download button before and after saving/building. | Download is disabled during the active chat workflow and enabled after it finishes. |

To inspect an exported archive, run `unzip -l project-3.zip` with the actual filename. Check that other projects' files are absent and install/build the extracted application locally when validating portability. The archive comes from saved project files, so it excludes the pod's dependency cache and local build artifacts.

## 5. AI generation, cancellation and automatic build repair

### Test a normal generation

Prompt: “Add a heading called QA Demo and a reset button to the existing counter. Keep the current dependencies.”

- [ ] The user message appears immediately, and the thinking indicator is displayed before the first assistant text.
- [ ] As model chunks arrive, assistant text, tool/file events and live code drafts render. Check that tool reads follow the existing file tree instead of repeatedly requesting the same file unnecessarily.
- [ ] Generating shows animated code lines, saving shows the save icon, and building shows a rotating progress indicator. Failure and ready states have distinct terminal icons. Check reduced-motion mode as well.
- [ ] The preview loads automatically after a successful build. The reset button works and the heading is correct.
- [ ] Refresh the project. The saved user/assistant turn, THOUGHT event, tool/file events and ordering remain correct. One history fetch follows normal stream completion.
- [ ] Check that the response telemetry records each model invocation and uses the same generation ID across tool calls belonging to this request.

### Test Stop and automatic repair

| Test | Steps | Expected result |
| --- | --- | --- |
| Stop during model generation | Submit a request with enough work to stream for several seconds. Click Stop after the first assistant text. Refresh chat history. | Fetch is aborted, the backend logs cancellation, no partial saved turn appears in the pre-save cancellation case, and the editor can accept another prompt. |
| Stop during saving/build | Start another generation and inspect Stop as Saving or Building begins. | Stop is disabled during saving, building and automatic repair. |
| Automatic repair success | In a disposable QA project, back up an existing TypeScript file such as `src/pages/NotFound.tsx`. Temporarily append a type error such as `export const qaFixture: number = "test";` to that stored source file using the QA storage tooling. Send an unrelated edit prompt targeting `src/pages/Index.tsx`. | Initial TypeScript build fails. The chat shows the filename and diagnostic, a Repair event and the Repairing indicator. The second build succeeds, the original assistant turn includes BUILD_ERROR and REPAIR, and a preview URL arrives. Restore the original fixture if the repair leaves it broken. |
| Repair limit exhausted | Use the existing backend test `AIGenerationRepairTest` to simulate two consecutive failed builds. Optionally run a controlled live fixture where the repair cannot resolve the failure. | At most one automatic repair attempt is made. The terminal failure is visible and saved; the editor becomes usable again. A lock conflict or infrastructure error does not trigger an unnecessary model repair. |

## 6. Preview deployment, activity and cleanup

The detailed mechanics are in [phase 24](README.md#phase-24). Use the actual project ID in the commands below.

```bash
kubectl get pods -n prompt2app-dev-namespace -l app=preview -L status,project-id
kubectl exec -n prompt2app-dev-namespace deployment/redis-server -- redis-cli TTL route:project-3.localhost
kubectl exec -n prompt2app-dev-namespace deployment/redis-server -- redis-cli XREVRANGE stream:preview:events:3 + - COUNT 3
```

| Test | Steps | Expected result |
| --- | --- | --- |
| Manual deployment | Run Preview on a starter project without generating code first. Click its counter after deployment. | Preview loads. The page is interactive and the correct pod is assigned. |
| Activity renewal | Observe TTL decrease, then click or type inside the preview/editor. Read TTL again. | The activity request returns 204 and TTL resets to the configured duration. |
| Idle expiry | Leave the tab open without interaction for the configured timeout. | Background polling and Vite's WebSocket do not renew TTL. Route expires and the iframe is removed on the next successful status poll, even before reaper cleanup. |
| Redeploy before cleanup | Immediately after the expiry message, click Run Preview. | A healthy existing pod may be reused. A fresh Redis route is registered. If cleanup owns the lock, the friendly 409 message is shown and a later retry works. |
| Redeploy after cleanup | Let the reaper remove an inactive assigned pod, then click Run Preview. | PREVIEW_EXPIRED is recorded, the next warm pod is assigned and the project rebuilds using its saved files. |
| Concurrent deployment | Open the project in two authorized tabs and click Run Preview at almost the same time. | One deployment succeeds and the competing operation receives HTTP 409. A subsequent legitimate deployment can still succeed. |
| Pool capacity | Keep two authorized test projects active, then let both expire. | Two idle warm pods remain available throughout normal operation. Busy pods are additional capacity and are eventually removed. |
| Shared timeout refresh | In an isolated test environment, update the runtime timeout, call the local Actuator refresh endpoint and deploy. | The shared Redis timeout is updated on the next deployment; later activity uses it for renewal. Restore the chosen configuration after the test. |
| Stream retention and status | Read the latest stream event twice and observe a ready/expired/ready sequence for one project. | Neither read removes the event; the live route determines `active` and the latest expiry event provides the reason when the route is missing. |

### Vite crash check

1. Deploy a disposable test project and identify its assigned pod using the project label above.
2. In that pod's `preview` container, list processes with `kubectl exec -n prompt2app-dev-namespace <qa-pod> -c preview -- ps -o pid,args` and identify the Vite process serving port 5173.
3. Stop only that Vite process in the QA pod with `kill -TERM <vite-pid>`. Leave the container's main process running.
4. Continue interacting with the editor, so the preview route stays active. Check proxy errors, pod phase and the next reaper scan.

Expected: the pod can still show `Running`. The reaper detects confirmed refused TCP connections, removes the pod and route and publishes `UNAVAILABLE`. The frontend shows that the preview is unavailable. Run Preview again, and verify that the replacement preview works. A temporary refusal that recovers on retry, an inconclusive connectivity failure, or a live Vite server returning a build error must not trigger this cleanup.

## 7. Runtime errors and dependency updates

### Browser runtime errors

Prompt: “Add two click-only buttons to the counter, one that throws `new Error('QA_SYNC')` and another that triggers `Promise.reject(new Error('QA_ASYNC'))`. Keep the counter working.”

- [ ] Click the synchronous error twice and the asynchronous error once. The alert shows two distinct entries and a ×2 occurrence count for the first.
- [ ] Expand one entry to see its stack trace. Verify the file and line information where available.
- [ ] Trigger an error immediately after successful deployment. Verify that the runtime dialog appears at the bottom-left and the success toast does not cover Fix issues. Drag the alert to uncover a generated app control, drag beyond both edges, resize the preview and check that the alert stays inside it.
- [ ] Dismiss the alert and reproduce errors again. Click Fix issues. The combined prompt contains both error types and occurrence counts, and a new generation begins.
- [ ] Confirm that the repaired preview reloads, the alert clears and the normal counter still works.

### Dependency updates and HMR

1. With an active preview, change a label or style without adding packages. Verify that the changed UI appears and check deployment logs for a skipped dependency installation.
2. Ask the AI to add a small library absent from the current manifest, for example `dayjs`, and render a date using it. Verify that `package.json` changes, the new library is installed, the build succeeds and the updated preview loads on a reusable pod.
3. Make an ordinary edit again. Verify that the installed manifest hash remains the same and pnpm installation is skipped.

## 8. Usage and billing integration

These are backend routes with incomplete frontend coverage. Test the backend in the current development setup and run UI acceptance once the corresponding screens have been implemented.

| Route | Missing UI or remaining verification |
| --- | --- |
| `GET /api/auth/me` | Refresh account/session details from the server. |
| `GET /api/plans` | Pricing and plan selection. Seed active test plans first if the database returns an empty list. |
| `GET /api/me/subscription` | Current plan, subscription status and cycle information. |
| `POST /api/payments/checkout` | Upgrade flow and redirect handling using Stripe test mode. |
| `POST /api/payments/portal` | Subscription and billing management in Stripe test mode. |
| `GET /api/usage/today` | Usage dashboard with prompt, completion, cached/cache-write tokens, calls and cache ratio; verify the optional project ID filter. |
| `GET /api/usage/limit` | Display plan limits and quota messages. Test whether configured AI token limits are actually enforced. The live Free response had a null daily token limit. |
| `POST /webhooks/payments` | Verify signed test webhooks and resulting subscription state on the backend. This route requires no frontend screen. |

Use `/actuator/prometheus` on the configured management port for operational metrics. Validate trace correlation across generation and build stages, the same generation ID for automatic repairs within a turn, and a different generation ID for a new runtime repair request. The usage response still has null preview-count/limit fields, which need implementation if exposed on a dashboard.

## 9. Current verification status and release checklist

The 30 December 2026 live testing rounds are complete. [Phase 25](README.md#phase-25) summarizes the coverage and the [live testing report](live-testing-results.md) provides screenshots and results. The first round passed 52 of 55 checks. The targeted follow-up passed 25 of 25 checks after fixing the draggable error alert, complete workspace access revocation and Share dialog description. All three findings are closed.

**Verified live:** project/role permissions, independent chats, source access and ZIP download, streaming and cancellation, build and runtime repair, dependencies, preview discovery, inactivity and crash recovery, deletion and deployment contention, animations and reduced motion.

**Verified with automated tests:** repair-limit exhaustion, deletion contention with the reaper lock, access revocation during an active chat/download/deployment, and temporary API failure handling. These narrow or destructive paths do not require an artificial failure in every browser regression run.

**Still pending:** full usage/billing UI, custom metrics, dashboards and workload benchmarks. Actual application trace export was verified with the updated backend on temporary ports; restart the normal backend to activate the new exporter. See [phase 26](README.md#phase-26) for the current observability checks.

Before the next release, repeat the relevant checklist sections for changed functionality. Record results and clean up disposable fixtures after testing. UI warnings or performance improvements should be tracked separately from functional failures.
