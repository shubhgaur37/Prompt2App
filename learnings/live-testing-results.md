# Live testing results — 30 December 2026

Tested the current Spring Boot application and `Prompt2AppFrontend` with Playwright using the Brave browser binary. The owner and collaborator had independent browser sessions. Two disposable accounts and two disposable projects were created. Both projects were soft-deleted, and the assigned preview pods were cleaned up.

**Initial result:** 52 of 55 recorded checks passed. All three UI issues were fixed and passed the follow-up regression described below. The complete regression checklist is in [testing-plan.md](testing-plan.md).

## Functional results

| Flow | Verified result |
| --- | --- |
| Authentication | Both accounts could sign up, an expired ten-minute JWT redirected to login and removed the saved session, and signing back in restored the project. |
| Project creation and quota | A starter project could be opened. Deleting it released the Free-plan project slot, permitting creation and deletion of another project. |
| First-time viewer | A fresh viewer session discovered the existing preview URL and rendered the generated app. Deploy and direct DELETE permissions were denied. |
| Sharing | Owner could invite, promote to co-owner, change to editor and remove the collaborator. Editor Delete was hidden in both workspace and dashboard, and direct DELETE returned 403. |
| AI generation and stream rendering | Thinking, live assistant text, read/file events and saving/building feedback appeared. The counter rendered and Increment and Reset worked. A reload restored the persisted chat. |
| Stop | Clicking Stop during model output cancelled before saving. Persisted chat message count remained six. The next edit worked. |
| Runtime repair | A synchronous error and unhandled promise rejection appeared as two distinct errors. Repeating the synchronous error produced ×2. Fix issues submitted both errors in one new turn, and the repaired counter remained interactive. |
| Build repair and dependencies | A disposable TypeScript error was introduced in `src/pages/NotFound.tsx`. A prompt added `dayjs` to the main page. The original assistant turn included BUILD_ERROR and REPAIR, and automatic repair fixed the build. `dayjs` resolved inside the runner. |
| Ordinary edit | The next heading-only edit appeared in the preview, reused the assigned pod and kept the installed package manifest hash unchanged. |
| Preview inactivity | With a configured TTL of 90 seconds, an unattended tab removed its iframe after approximately 100 seconds including polling. The reaper removed the assigned pod and published `INACTIVITY`. |
| Concurrent deployment and deletion | A second deployment and owner DELETE both returned 409 while another deployment held the lock. The owner saw the friendly retry message. Redeployment after reaping succeeded, and the original owner tab discovered it automatically. |
| Vite crash | Stopping only Vite left the pod in phase Running. While editor activity continued, the reaper detected the crash, published `UNAVAILABLE`, removed the pod and route, and the replacement preview worked. |
| Project deletion | Owner DELETE returned 204. The direct preview returned 404 immediately, the viewer's next status poll returned 403 and closed its iframe, Redis `EXISTS` returned 0, and the assigned pod was reaped. |
| ZIP download | The authorized viewer downloaded a ZIP containing 16 starter files. `unzip -t` found no archive errors. |
| Welcome animation | The live slideshow advanced to the next message. Reduced-motion mode started paused with the full title visible. |

## Initial bugs and improvements (fixed in follow-up)

### 1. The issues dialog covers generated application controls

After the first runtime error, the bottom-left error box covered the generated Throw sync error button. A second normal click was blocked by the overlay. Keyboard activation allowed the duplicate-count test to continue.

We made the dialog draggable within the preview area, preserving the collected errors. Opening the application separately is a useful way to interact with covered controls, but the error reporter deliberately returns when the preview is running in a top-level window, so that tab cannot report errors to the editor's iframe dialog.

[Evidence](testing-evidence/runtime-alert-overlap.png)

### 2. Access denial closes the preview but leaves stale workspace controls

After an owner removed an editor, the editor received 403 from the preview-status API and the iframe closed. The workspace still displayed the EDITOR badge, editable chat input, project menu and Download button. The protected file API returned 403, so access was correctly denied by the backend.

The fix propagates access denial from the preview panel to the workspace. It clears loaded chat, code drafts, cached preview and the old role, removes project controls, and displays Access unavailable with a Back to projects button. The same path handles membership removal and project deletion. The database retains each user's existing chat session and messages after soft deletion, while the active-project authorization check blocks subsequent access. The initial test inferred the effect on an existing chat from state handling. The follow-up below verified it with a real persisted editor conversation.

[Evidence](testing-evidence/revoked-editor-controls.png)

### 3. Share dialog accessibility warning

Opening Share generated the Radix warning `Missing Description or aria-describedby={undefined} for {DialogContent}`. We added a short dialog description for screen readers.

## Deployment setup observation

On the first manual deployment, Spring Boot successfully registered a route, but the local reverse proxy port-forward was absent and the iframe showed a browser connection error. Starting the port-forward to `reverse-proxy-service` on 8090 restored preview access. This is a local setup issue. The frontend could provide a clearer error when a registered preview is unreachable from the browser.

[Evidence of successful deletion contention](testing-evidence/deletion-conflict.png)

## Usage telemetry baseline

The current backend `/api/usage/today?projectId=1` returned the following values for the test owner before deletion.

| Metric | Value |
| --- | ---: |
| Total tokens | 42,306 |
| Prompt tokens | 37,352 |
| Completion tokens | 4,954 |
| Cached tokens | 26,475 |
| Cache-write tokens | 10,757 |
| Model calls | 11 |
| Calls reporting usage | 10 |
| Cache-read ratio | 70.88% |

The token limit, preview count and preview limit fields were null. The usage dashboard and Grafana work can use this baseline to test the presentation of known versus missing metrics.

## Remaining verification

- The existing `AIGenerationRepairTest` passed both its success and terminal-failure cases. The live browser exercised successful automatic repair; exhausting the repair limit was verified in the backend test, not forced in Brave.
- Live contention was tested against actual deployment. The specific case of a DELETE arriving while the reaper owns the project lock was covered by the targeted lock/cleanup tests, rather than by forcing the narrow race in Brave.
- Billing and usage dashboard UI remain pending. The live checks used local disposable data and did not invoke Stripe checkout.


## Follow-up — critical regression after the three fixes

**Result: 25 of 25 targeted live Brave checks passed.** The frontend is the `Prompt2AppFrontend` repository. The test used a fresh disposable project with independent owner and editor sessions; the project was deleted and its pod was reaped at the end.

| Area | Verified after the fix |
| --- | --- |
| Draggable error alert | Moving the title bar moved the panel from bottom-left to top-right. Dragging beyond either edge kept it within the preview. Resizing the browser kept it inside the pane. Clicking the previously covered button worked normally and preserved the ×2 error count plus the second distinct async error. |
| Runtime repair | Fix issues still sent both collected errors in one chat request. The repaired counter remained interactive. |
| Build repair | The new generated application initially failed TypeScript checks because of unsupported Button `variant` props. Autonomous repair appeared with BUILD_ERROR and REPAIR in the same assistant turn, corrected the file, and the preview successfully started. |
| Share accessibility | The rendered dialog had an `aria-describedby` reference with the invitation/permissions description. No missing-description warning was emitted during the test. |
| Viewer and editor permissions | A freshly invited viewer discovered the working preview without deployment permission. After promotion, the editor could generate and had two saved messages independently of the owner's four. Editor DELETE still returned HTTP 403 and its menu omitted Delete. |
| Editor access revocation | Removing the editor triggered the preview-status HTTP 403. The entire workspace was replaced with the access-unavailable screen and Back to projects button. The old role, chat input, saved messages, Download control and iframe disappeared. Chat and file APIs returned 403. Re-inviting and reopening the project restored authorized access. |
| Deployment and deletion | While a real deployment held the project lock, another deployment and deletion received 409. Deletion succeeded with 204 after the lock was released. The standalone preview returned 404 immediately, an activity POST returned 404 and did not recreate the route, the viewer lost the entire workspace, and the assigned pod was eventually reaped. |

[Dragged alert evidence](testing-evidence/runtime-alert-dragged.png) · [Revoked editor evidence after the fix](testing-evidence/revoked-editor-fixed.png)

### Automated critical-edge coverage

| Check | Result |
| --- | --- |
| Frontend behavior tests | 16 passed |
| Frontend Node API contracts | 14 passed |
| TypeScript and production Vite build | Passed |
| Backend authorization, preview lifecycle, deployment contention, reaper, project deletion and automatic repair tests | 26 passed |

The new frontend tests specifically verify that revocation during a stream aborts the request, clears loaded project state and removes controls; HTTP 503 preserves an existing preview; and a late deployment response cannot restore an inaccessible preview. The workspace regression also verifies that an in-progress download is aborted on access revocation. Terminal build-repair failure and reaper-lock contention are covered by the backend regression tests. They were not deliberately forced during this live follow-up.

The existing React Router v7 future-flag notices and Vite's large-bundle warning remain. Neither blocked the test or production build. Usage and billing screens and research dashboards remain pending. The subsequent observability checks are recorded in [phase 26](README.md#phase-26).
