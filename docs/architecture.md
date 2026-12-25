# Architecture

The `:app` module contains the Android client. Paths below are relative to [the Kotlin source root](../app/src/main/java/vn/tuivoz/app/). The same package structure is used under `app/src/test` and `app/src/androidTest`.

## From launch to the reader

1. [TuiVozApplication](../app/src/main/java/vn/tuivoz/app/TuiVozApplication.kt) observes the selected server and creates `EndpointServices` for an activation. [MainActivity](../app/src/main/java/vn/tuivoz/app/MainActivity.kt) hosts setup, receives browser and share results, and provides `LocalEndpointServices` to Compose.
2. [TuiVozApp](../app/src/main/java/vn/tuivoz/app/ui/TuiVozApp.kt) owns the `NavHost` and shared forum directory. Home, two configurable board slots, Latest and Inbox are saved sections of `forums`. Section state is keyed by account generation and section so a previous viewer's state cannot carry over.
3. [AppNavHost](../app/src/main/java/vn/tuivoz/app/ui/navigation/AppNavHost.kt) coordinates adaptive destinations. [AdaptiveLayoutPolicy](../app/src/main/java/vn/tuivoz/app/ui/AdaptiveLayoutPolicy.kt) switches to a navigation rail at 600 dp of window width. The forum list adds a detail pane at 720 dp of available width; other supported destinations use 840 dp.
4. The forum and reader screens load through [TuiVozRepository](../app/src/main/java/vn/tuivoz/app/data/api/TuiVozRepository.kt). `ui/components/` contains paging, post cards, BBCode rendering and media controls. `navigation/` parses deep links and Android `text/plain` shares.

Predictive Back can compose a destination before it becomes current. Render the preview, but gate read marks, reading history updates and consumption of navigation results on `LocalEntryActive`. It requires a current, resumed entry.

## Endpoint and account boundaries

Use `endpointRepository()` and `endpointSessions()` inside Compose. Application-level fixture accessors serve loopback tests. Retiring an activation prevents work from a former server from updating the current UI.

- `data/api/TuiVozApi.kt` validates v1 paths and unwraps response envelopes. JSON calls use `/api/v1/*`. Binary downloads use `/api/attachment-download` and `/api/image-download`.
- `data/auth/OAuthCoordinator.kt` builds an AppAuth request. AppAuth receives `vozma26://oauth`; `MainActivity` passes the code and PKCE verifier to `SessionRepository.exchange` for exchange at the active server's `/api/v1/auth/exchange`.
- `SessionTokenStore` persists session tokens in encrypted preferences. Scope bearer credentials to the active API origin, including protected attachment downloads. Keep image requests credential-free.
- A null `viewerCacheScope()` means account verification is pending. Bypass viewer caching until the identity is known. Guest data has its own scope.

## Local state and recovery

| State | Owner | Lifetime and isolation |
| --- | --- | --- |
| Forum list and scroll restoration | `ui/screens/ForumSnapshotStore.kt` | Up to six in-memory snapshots keyed by endpoint, account generation, entry, section, list mode and forum |
| Read cache | `data/cache/`, `data/local/ReadCacheDao.kt` | Room snapshots scoped by origin, audience and resource; lists and pages are fresh for a minute, the directory for a day |
| Reading history | `data/preferences/ReadingHistory.kt` | Up to 50 recent threads and their positions in private preferences per server and account, including guests |
| Reading activity | `data/api/ReadingSignals.kt` | In-memory queue for [optional activity reports](configuration.md#reading-activity-on-the-server); independent of local positions and server read marks |
| Drafts | `data/local/DraftRepository.kt` | Room rows scoped to server, account and destination, including pending operations |
| Settings and forum choices | `data/preferences/` | DataStore; [export](configuration.md#what-can-leave-the-device) includes only selected settings |

`AppDatabase` holds both `read_cache` and `drafts`. Clear or migrate one without deleting the other. Keep private inbox content and write operations out of the read cache.

`ui/screens/ComposerScreen.kt` and `ui/screens/AttachmentJournal.kt` persist a pending marker **before** dispatching writes. An interrupted response can leave the server ahead of local state. Preserve the marker and let the user [check the destination](configuration.md#recover-a-draft-or-attachment) before another attempt. Never automatically replay a pending write.
