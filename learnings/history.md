# Prompt2App commit ledger

[Return to the learning guide](README.md) · 165 commits through `b9df71f` in Git traversal order. Dates are author dates. Subjects are preserved as written, including shorthand and typos. The guide describes the code changes where a subject is ambiguous. Frontend changes outside this repository are described separately in the guide.

To inspect one change locally, run `git show --stat 4f34b79` or `git show 4f34b79 -- src/main/java`.

## Phase 1 · [API foundations](README.md#phase-1)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 1 | `88cc08c` | 2026-03-13 | Initialising the Spring Project |
| 2 | `da51aa3` | 2026-03-13 | Adding Core Entities and States |
| 3 | `20bcd9f` | 2026-03-15 | Adding Controllers and DTO's for API endpoints |
| 4 | `52ea8b9` | 2026-05-11 | Renaming entities package to singular |
| 5 | `c9a0534` | 2026-06-17 | Minor Corrections: RequestBody Annotation added to AuthController and syntax issue in path variable |
| 6 | `c8b727f` | 2026-06-17 | Using FieldDefaults Annotation to remove minor boilerplate |
| 7 | `0a0863a` | 2026-06-17 | Adding DB connection settings for the project |
| 8 | `508f10e` | 2026-06-17 | Adding Implementation Skeletons for services |
| 9 | `d8aff69` | 2026-06-17 | Adding Mapstruct dependencies |
| 10 | `747c4a3` | 2026-06-17 | fixing pattern matching syntax |
| 11 | `d226a9a` | 2026-06-17 | Adding repository,mapper,service implementation of Project and User |
| 12 | `3b9d835` | 2026-06-18 | Reformatting Files |

## Phase 2 · [Membership](README.md#phase-2)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 13 | `84aa4fb` | 2026-06-19 | Service Level Transactional Importance |
| 14 | `81e98dc` | 2026-06-19 | Updating ProjectMembership Join Table Entity |
| 15 | `99b19c8` | 2026-06-19 | Adding Repository, some business logic and mapper for ProjectMemberService |
| 16 | `8c376b6` | 2026-06-19 | Updating Project Creation Logic to update ProjectMember join table |
| 17 | `9847088` | 2026-06-19 | reformatting mapper and ProjectMemberId |
| 18 | `b6a9446` | 2026-06-19 | Adding Project Member Service Implementations |
| 19 | `21b5539` | 2026-06-19 | Adding explicit invitedAt to maintain consistency with accepted At for owner |
| 20 | `d1c05e6` | 2026-06-29 | Adding AuthController, ProjectMember Controller with Service Code |
| 21 | `5f52df9` | 2026-06-29 | Updating Properties for debugging |
| 22 | `d25aec2` | 2026-06-29 | Updating Request DTO's, Adding input validation and error handling |
| 23 | `58ea2ba` | 2026-06-29 | Adding an Owner Project Role |
| 24 | `41ee66b` | 2026-06-29 | Updating field name: email to username in User Entity along with its usages |
| 25 | `3b5e49b` | 2026-06-29 | Removing Redundant User[owner] mapping from Project Entity and adding Indexes |
| 26 | `b3295c0` | 2026-06-29 | Adding Index for User Project Lookup |
| 27 | `eebaca7` | 2026-06-29 | Minor Refactor in ProjectMemberServiceImpl and ProjectServiceImpl |
| 28 | `a023469` | 2026-06-29 | Removing Unused Imports |

## Phase 3 · [Authorization](README.md#phase-3)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 29 | `1e1a32a` | 2026-07-19 | Added security dependency along with some setup skeleton |
| 30 | `d053975` | 2026-07-19 | Adding Login and Authorisation Flow: JWTFilter, Exception Handling |
| 31 | `a2153fb` | 2026-07-19 | small change in fetching token from Authorization Header |
| 32 | `a7bdf49` | 2026-07-19 | Limiting JWT filter to catch JWT exceptions only to restore normal propagation for other exceptions |
| 33 | `cf9b5f0` | 2026-07-19 | Simplifying code to inject current user from security context, updating queries |
| 34 | `98c07d2` | 2026-07-20 | Adding SecurityMethods for RBAC(Role->Permission) to limit access to operations. |

## Phase 4 · [Billing](README.md#phase-4)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 35 | `299e0d0` | 2026-09-11 | Adding Stripe SDK dependency |
| 36 | `100854c` | 2026-09-11 | Updating controllers to controller |
| 37 | `57197a3` | 2026-09-11 | Making payment gateways agnostic to payment provider |
| 38 | `82c0073` | 2026-09-11 | Removing UserID Param: Handled by authUtil |
| 39 | `cd0f31b` | 2026-09-11 | Abstracting out Payment logic from SubscriptionService |
| 40 | `178029a` | 2026-09-11 | Making Plan a entity |
| 41 | `fb8758b` | 2026-09-11 | Adding Service annotation to StripePaymentProcessor |
| 42 | `c19777a` | 2026-09-11 | making StripePriceId(produc unique |
| 43 | `c75302b` | 2026-09-12 | Create Stripe Checkout Session |
| 44 | `4b324b2` | 2026-09-13 | Renaming env variable stripe api secret |
| 45 | `c6c8c7c` | 2026-09-13 | Moving stripe customer id check to entity and fixing checks |
| 46 | `8703dd6` | 2026-09-13 | Updating stripe sdk version to match webhook events |
| 47 | `6906fd6` | 2026-09-13 | Adding webhook handler method in interface |
| 48 | `a25ac6a` | 2026-09-13 | Adding @email in Login and Signup Request |
| 49 | `b584959` | 2026-09-14 | Adding a plan resolver in repository by stripe price Id |
| 50 | `c3d8d71` | 2026-09-14 | Avoiding tight coupling between payment processor and controller |
| 51 | `cb751a0` | 2026-09-14 | Permitting all webhook events |
| 52 | `7ca8a8c` | 2026-09-14 | Adding event listening methods for Stripe. |
| 53 | `4d8a55e` | 2026-09-14 | method to handle payment webhooks from payment provider |
| 54 | `fac1246` | 2026-09-14 | Adding skeleton methods for subscription workflow |
| 55 | `67560b8` | 2026-09-14 | Updating Subscription Entity |
| 56 | `2a08c52` | 2026-09-14 | Created Subscription Repository |
| 57 | `30eb92c` | 2026-09-14 | Adding Mappers for Subscription and Plan dto conversion |
| 58 | `4b17b9b` | 2026-09-14 | adding a number conversion check |
| 59 | `65889dc` | 2026-09-15 | feat: (Draft) Create Subscription Workflow |
| 60 | `7ce1841` | 2026-09-15 | Enforcing Plan Existence for Subscription |
| 61 | `743d8e7` | 2026-09-15 | Enforcing Single Subscription per user |
| 62 | `4600f18` | 2026-09-15 | Renaming Get Subscription Service Method |
| 63 | `b6ec75c` | 2026-09-15 | Updating property name in SubscriptionResponse DTO for mapper conversion |
| 64 | `b5e6720` | 2026-09-15 | Moved PlanResponse mapper definition to subscription mapper |
| 65 | `7c60826` | 2026-09-15 | Updating CancelAt field evaluation for user cancellation events |
| 66 | `46b1fb2` | 2026-09-15 | feat: Stripe Payments and Subscription Flow complete. |
| 67 | `4792646` | 2026-11-21 | Adding helper methods to verify project limits based on plan. |

## Phase 5 · [Streaming](README.md#phase-5)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 68 | `0c05659` | 2026-12-14 | ADDING CHAT RELATED DTO'S AND starter code for ai generation |
| 69 | `d338a96` | 2026-12-15 | Adding AI Prompt and regex matchers for SSE response |
| 70 | `7b16ca1` | 2026-12-15 | Rename FileService to ProjectFileService |
| 71 | `7386974` | 2026-12-15 | Updating Entity(Auditing change pushed) and create repository |
| 72 | `f826da3` | 2026-12-15 | Fixed JPA mappings |
| 73 | `a05e2b6` | 2026-12-15 | AI related config moved to a dedicated directory |
| 74 | `ac2fc7c` | 2026-12-15 | Removing Unnecessary @Component from AIPromptConfig.java |
| 75 | `6560d07` | 2026-12-15 | Enabling Async Dispatch in OncePerRequest Auth Filter |
| 76 | `30cad03` | 2026-12-15 | previous renaming commit for FileService caused this |
| 77 | `2eb3fb6` | 2026-12-15 | Adding Chat and AI Generation Utility |
| 78 | `0656e8f` | 2026-12-15 | Adding Learnings and docker compose for minio |

## Phase 6 · [Storage](README.md#phase-6)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 79 | `4c1e3ef` | 2026-12-15 | Adding MinIO SDK |
| 80 | `c55384f` | 2026-12-15 | Removed FileServiceImpl.java |
| 81 | `bf1e9b5` | 2026-12-15 | AIGenerationInterface |
| 82 | `9acd27c` | 2026-12-15 | todo: Check Auditing |
| 83 | `c44c963` | 2026-12-15 | Adding MinIO client |
| 84 | `f4875d2` | 2026-12-15 | Adding code to persist file metadata into db and content to MinIO |
| 85 | `42aab87` | 2026-12-15 | Updating FileNodeResponse DTO |
| 86 | `6404050` | 2026-12-15 | diff Entity graph and normal loading |
| 87 | `945d09e` | 2026-12-15 | Adding Mapper for file tree rendering |
| 88 | `1abd7c3` | 2026-12-15 | reformat |
| 89 | `9ff8743` | 2026-12-17 | removed auditing config. handling updated by manually |
| 90 | `9acb21f` | 2026-12-17 | using minio community edition |
| 91 | `9dc4430` | 2026-12-17 | adding okhttp3 for minio sdk |
| 92 | `8bd8b9d` | 2026-12-17 | MinIO File Uploads Successful |

## Phase 7 · [Project initialization](README.md#phase-7)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 93 | `90a0958` | 2026-12-18 | moving AIPromptConfig to its dedicated folder |
| 94 | `d5edf45` | 2026-12-18 | Renaming ChatConfig to AIChatConfig |
| 95 | `a8bd8e7` | 2026-12-18 | Removing userId - spring security improvement |
| 96 | `c69f24d` | 2026-12-18 | Removed MinIO bucket config from yaml |
| 97 | `bd793d0` | 2026-12-18 | Removed MinIO bucket config from yaml |
| 98 | `16ab3bb` | 2026-12-18 | updated prompt to ignore npm lock files |
| 99 | `470fad9` | 2026-12-18 | feat(ai): inject project file tree into LLM context using FileTreeAdvisor |
| 100 | `d64b209` | 2026-12-18 | exclude soft-deleted projects from quotas, authorization and file operations |
| 101 | `e08426e` | 2026-12-18 | initialize new projects from MinIO React starter template |

## Phase 8 · [File tools](README.md#phase-8)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 102 | `f724d86` | 2026-12-18 | making sure path goes to llm without class identifier |
| 103 | `d7def0f` | 2026-12-18 | small change in getting path of project files |
| 104 | `1214a3b` | 2026-12-18 | moving to dedicated advisors package |
| 105 | `fd0fb2e` | 2026-12-18 | adding preauthorize check to controller layer |
| 106 | `3c246c4` | 2026-12-18 | Added GetFileContent Toolcall |
| 107 | `dd67d4d` | 2026-12-18 | Added code to get file content from MinIO |
| 108 | `cba18ed` | 2026-12-18 | Added necessary error handling for nonexistent path |
| 109 | `563b577` | 2026-12-18 | fix: integrated tool to AI generation service |

## Phase 9 · [Tool loop](README.md#phase-9)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 110 | `993bf1c` | 2026-12-19 | BUMP spring ai version to support toolcalls with reasoning |
| 111 | `2928a6f` | 2026-12-19 | exception handling for llm stream |
| 112 | `5427260` | 2026-12-19 | reformat |
| 113 | `4f34b79` | 2026-12-19 | fixed toolcalling loop bug |

## Phase 10 · [Prompt engineering and chat events](README.md#phase-10)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 114 | `d76c43e` | 2026-12-19 | docs: document Prompt2App development journey, architectural decisions and debugging lessons |
| 115 | `95ea829` | 2026-12-19 | Prompt update for capturing chat_events |
| 116 | `e25bae9` | 2026-12-19 | Adding ChatEvent Entities and updating mappings |

## Phase 11

[Advisor order, caching and chat persistence](README.md#phase-11)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 117 | `b2f8674` | 2026-12-19 | Update Learnings with PromptEngineering |
| 118 | `b06a9f9` | 2026-12-19 | Adding builder pattern to chat message and session |
| 119 | `c767ffa` | 2026-12-20 | Fixing Path Generation Logic for files in MinIO |
| 120 | `5bd7959` | 2026-12-20 | Moved LLM Response capturing expressions to parser |
| 121 | `ee00504` | 2026-12-20 | updating Method for removing redundant check |
| 122 | `1bc93f0` | 2026-12-20 | Updating Message Role for chat message |
| 123 | `7b79a48` | 2026-12-20 | perf(ai): improve prompt caching by separating reusable instructions from dynamic file tree context |

## Phase 12

[Streaming and database diagnostics](README.md#phase-12)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 124 | `3852947` | 2026-12-20 | updating learnings |
| 125 | `93894c0` | 2026-12-20 | Updated the prompt to reduce code flakiness |
| 126 | `aa4e175` | 2026-12-20 | perf(chat): batch chat event inserts and remove redundant queries |

## Phase 13

[Personal chat history](README.md#phase-13)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 127 | `f883c4d` | 2026-12-20 | Updating Learnings |
| 128 | `786d536` | 2026-12-20 | Implementing ChatService for getting chats |

## Phase 14

[Time to first text](README.md#phase-14)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 129 | `5c064a3` | 2026-12-20 | Implementing: timer to first Response and populating THOUGHT event |
| 130 | `b7fc8bf` | 2026-12-20 | Updating README.md |

## Phase 15 · [Following concurrent requests](README.md#phase-15)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 131 | `c68b415` | 2026-12-20 | Adding Micrometer tracing and logging |
| 132 | `572271d` | 2026-12-20 | Updating learnings |
| 133 | `9614f63` | 2026-12-22 | Updating learnings and pom.xml |

## Phase 16 · [Telemetry and token usage](README.md#phase-16)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 134 | `0e3589d` | 2026-12-24 | Updating Todo for Code Generation |
| 135 | `3b6bedb` | 2026-12-24 | Adding AuthUtil to AuthController |
| 136 | `791438d` | 2026-12-24 | fix: return application DTOs for chat history |
| 137 | `9a4e4ae` | 2026-12-24 | feat: estimate token counts for chat events |
| 138 | `764655c` | 2026-12-24 | feat: persist model usage and aggregate daily token counts |
| 139 | `6f0aa94` | 2026-12-24 | feat: track token usage across streaming tool calls |
| 140 | `a3579b2` | 2026-12-24 | feat: expose daily usage and plan limits for the signed-in user |
| 141 | `8178acd` | 2026-12-24 | updating field names |
| 142 | `18dfac3` | 2026-12-24 | removing redundant access modifier |

## Phase 17 · [Kubernetes preview infrastructure](README.md#phase-17)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 143 | `bcc4e0e` | 2026-12-26 | Adding Reverse Proxy Implementation for previews |
| 144 | `7ee1d36` | 2026-12-26 | K8s deployments for preview service |
| 145 | `e5dc03d` | 2026-12-27 | Moving bucket specific info to StorageConfig |

[Phase 18](README.md#phase-18) details the deployment-service changes committed later at entry 148.

## Phase 19 · [Frontend requests and CORS](README.md#phase-19)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 146 | `06459ca` | 2026-12-27 | Adding Cors Config for frontend. |

## Phase 20 · [Stream completion and preview](README.md#phase-20)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 147 | `bc1c5e0` | 2026-12-27 | fix(ai): preserve generation context and await file persistence before ending stream |

## Preview and repair follow-up commits

These commits cover [file tools](README.md#phase-8), [repair event types](README.md#phase-16), [preview infrastructure](README.md#phase-17), [deployment reliability](README.md#phase-18), [runtime error reporting](README.md#phase-21) and [dependency refresh](README.md#phase-22). They appear here in commit order because several learning phases were developed together.

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 148 | `6321650` | 2026-12-27 | feat: add Kubernetes previews and automatic dependency refresh |
| 149 | `6e58f3b` | 2026-12-27 | reverse proxy changes for capturing runtime erros during preview |
| 150 | `b68ed54` | 2026-12-27 | path parsing moved to a private method |
| 151 | `57585f5` | 2026-12-27 | reverse proxy code |
| 152 | `9179b5e` | 2026-12-27 | added fabric8 and redis |
| 153 | `24a6c3d` | 2026-12-27 | fix(ai): ensure HTTP preview compatibility |
| 154 | `0a06c53` | 2026-12-27 | removed path cleaning as its handled already in File Service |
| 155 | `d5ba52f` | 2026-12-27 | Updating ChatEvent type with a new event type |
| 156 | `e3c6393` | 2026-12-27 | Updating ChatEvent entityand dto |
| 157 | `0206cba` | 2026-12-28 | updating usage log variable name[ made explicit] |

## Phase 23 · [Automatic build and repair](README.md#phase-23)

| # | Commit | Date | Original subject |
| ---: | --- | --- | --- |
| 158 | `198c5ba` | 2026-12-29 | feat: configure preview domains and deployment authorization |
| 159 | `7184295` | 2026-12-29 | feat(ai): add build error context and diagnostic tags |
| 160 | `8c22411` | 2026-12-29 | feat(ai): automatically build and repair generated applications |
| 161 | `c240dad` | 2026-12-29 | test: verify frontend CORS requests |
| 162 | `e8242a9` | 2026-12-29 | docs: update learnings on preview and automatic repair |
| 163 | `0a1e518` | 2026-12-29 | refactor(ai): clarify generation and repair flow |
| 164 | `b98cb57` | 2026-12-29 | docs: explain preview domain constructor injection |
| 165 | `b9df71f` | 2026-12-29 | docs: explain generation and repair lifecycle |

The frontend's multiple-error alert, single history refresh, automatic preview and live Thought timing are documented in the guide. The frontend project lives outside this Git repository.
