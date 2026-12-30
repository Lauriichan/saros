# Architecture & Specification: `saros.core`

> As-built specification of the platform-neutral core module **`saros.core`** (`Bundle-SymbolicName: saros.core`, `Bundle-Version: 17.1.0`), shared by **Eclipse 2026-12**, **IntelliJ IDEA 2026.3**, **VS Code / VSCodium** (via `saros.lsp`), and the planned **Standalone Server**.
>
> *Planned extensions and cross-cutting concepts are documented separately in [`IDE_CONCEPT.md`](IDE_CONCEPT.md), [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md), and [`../server/CONCEPT.md`](../server/CONCEPT.md).*

## Table of Contents
1. [Overview & Platform Architecture](#1-overview--platform-architecture)
2. [XMPP Networking & Relay-Only Transport](#2-xmpp-networking--relay-only-transport)
3. [Accounts, Contacts & Subscriptions](#3-accounts-contacts--subscriptions)
4. [Session, Jupiter/OT, Negotiation & Consistency Engine](#4-session-jupiterot-negotiation--consistency-engine)
5. [Filesystem Abstraction & Selective Synchronization](#5-filesystem-abstraction--selective-synchronization)
6. [Preferences, Identity, Colors, Disambiguation & Sounds](#6-preferences-identity-colors-disambiguation--sounds)
7. [Chat & File Transfer](#7-chat--file-transfer)
8. [Related Specifications](#8-related-specifications)

---

## 1. Overview & Platform Architecture

### 1.1 Runtime & Build Foundations
- **Runtime environment:** Java 25 (`Bundle-RequiredExecutionEnvironment: JavaSE-25`, `sourceCompatibility = targetCompatibility = JavaVersion.VERSION_25`).
- **Build system:** Gradle **`9.9.4`** (multi-project build configured in `settings.gradle.kts` with prefix `saros.*`: `:saros.core`, `:saros.eclipse`, `:saros.intellij`, `:saros.lsp`, `:saros.server`, `:saros.stf`, `:saros.stf.test`).
- **Core artifact & version:** `saros.core` (`core_version = "17.1.0"` in `core/META-INF/MANIFEST.MF`). `core/build.gradle.kts` applies `java-library` and the OSGi bundle plugin (`saros.gradle.eclipse.plugin`), exposing both the OSGi bundle JAR (with bundled `releaseDep` libraries under `lib/`) and `:saros.core:plainJar`.
- **Key bundled dependencies:** Smack `3.4.1` / `smackx-3.4.1` (with local patches under `core/patches/`), relocated PicoContainer `2.11.2`, XStream `1.4.19`, Log4j2 `2.18.0` (including the Log4j 1.2 bridge), Commons IO/Lang3/Codec, `jmdns`, `xpp3`, `libidn`, and `weupnp`.

### 1.2 Dependency Injection (PicoContainer) & Context Separation
The core architecture strictly separates the long-lived **application context** from the per-session **session context**:

| Layer | Central Class | Responsibility |
|---|---|---|
| Container lifecycle | `ContainerContext` | Initializes PicoContainer (caching + lifecycle, `ConstructorInjection` + `AnnotatedFieldInjection`), registers packet extension providers (`installPacketExtensionProviders()`), initializes `XMPPAccountStore` (`~/.saros/config.dat` + optional `IPreferenceStore`), and creates child containers for sessions. |
| Global core context | `CoreContextFactory` | Registers platform-neutral singletons: `ConnectionHandler`, `InfoManager`, `VersionManager`, `MultiUserChatService`, `SingleUserChatService`, `SarosSessionManager`, `XMPPAccountStore`, `ColorIDSetStorage`, `SessionNegotiationFactory`, `AdditionalResourceDataFactory`, negotiation hooks (`SessionNegotiationHookManager`, `ColorNegotiationHook`, `ResourceNegotiationTypeHook`), networking layer (`XMPPConnectionService`, `DataTransferManager`, `IBBStreamService`, `Socks5StreamService`, `XMPPReceiver`, `XMPPTransmitter`, `SubscriptionHandler`, `XMPPContactsService`, `XMPPFileTransferManager`), `RemoteProgressManager`, `DispatchThreadContext`, and observables (`FileReplacementInProgressObservable`, `IsInconsistentObservable`). |
| Session context | `SarosCoreSessionContextFactory` | Creates session-scoped components for each active session (partially role-specific for host vs. client): `ResourceNegotiationFactory`, `ConcurrentDocumentServer` (host) / `ConcurrentDocumentClient`, `HeartbeatDispatcher`, `ServerSessionTimeoutHandler` / `ClientSessionTimeoutHandler`, `ConsistencyWatchdogServer` + `ConsistencyWatchdogHandler` (host) / `ConsistencyWatchdogClient`, XStream converters (`ResourceTransportWrapperConverter`, `UserConverter`), `ActivityHandler`, `ActivitySequencer`, `ChangeColorManager`, `DeletionAcknowledgmentDispatcher`, `FollowModeManager`, `FollowModeBroadcaster`, `LeaveAndKickHandler`, `PermissionManager`, `SessionInfoExchange`, `ShareSelectionManager`, `StopManager`, `SyncStateTracker`, `UserEditorStateManager`, and `UserInformationHandler`. Platform-specific components are added by subclasses via `createNonCoreComponents(...)`. Session components that collaborate with `ShareSelectionManager` during startup receive it via **constructor injection** (rather than calling `SarosSession.getComponent(...)` inside `start()`, which intentionally returns `null` while `SarosSession.starting == true`). |

### 1.3 Threading & UI Abstraction (`UISynchronizer`)
`saros.core` has zero dependency on SWT, Swing, or VS Code APIs. All UI-thread hops go through the **`UISynchronizer`** interface:
- `asyncExec(Runnable)` — schedules execution asynchronously on the platform UI thread (SWT Display, Swing EDT, or `saros-lsp-ui`).
- `syncExec(Runnable)` — blocks until execution completes on the platform UI thread.
- `isUIThread()` — checks whether the caller is currently running on the UI thread.

---

## 2. XMPP Networking & Relay-Only Transport

### 2.1 XMPP Stack & Connection Facade
- **Smack foundation:** `XMPPConnectionService` manages connection lifecycle, login, manual roster subscription mode (`manual`), `EntityCapsManager` (`XMPP_CLIENT_IDENTIFIER = "https://saros-project.org"`), packet reply timeout (`30000 ms` default via `saros.net.smack.PACKET_REPLAY_TIMEOUT`), and listener notifications (`ConnectionState`: `NOT_CONNECTED`, `CONNECTING`, `CONNECTED`, `DISCONNECTING`, `ERROR`).
- **`ConnectionHandler`:** The recommended facade for UI and client layers. Encapsulates `connect(account, failSilently)` / `disconnect()`, mutual connect/disconnect guards, `IConnectingFailureCallback` error formatting, `IConnectionStateListener` dispatch, and active transport selection (`IBB_SERVICE` vs. all enabled relay services).

### 2.2 Strict Relay-Only Architecture
This fork routes all data transfers **exclusively through the XMPP server (relay-only)** — without direct peer-to-peer connections:
- **Hard-disabled in `XMPPConnectionService.configure(...)`:**
  - `isProxyEnabled = false` (**no local SOCKS5 proxy**)
  - `gatewayDeviceID = null`, `useExternalGatewayDeviceAddress = false` (**no UPnP port mapping / no external gateway IP**)
  - `stunServer = null` (**no STUN discovery**)
  - *Note:* The legacy `IStunService`/`IUPnPService` bindings remain registered in `CoreContextFactory` for DI/API compatibility, but `configure(...)` never activates them.
- **Active transports (`DataTransferManager` / `IConnectionManager`):**
  1. **Mediated SOCKS5 Proxy (`Socks5StreamService`):** Uses the SOCKS5 relay proxy provided by the XMPP server (e.g., Openfire *File Transfer Proxy*, TCP `7777`) symmetrically in **both** `establishBinaryChannel` and `acceptNewRequest` — accepting the mediated session directly without initiating a reverse P2P response connection or sending the legacy `0x1A` bidirectional test byte.
  2. **In-Band Bytestreams (`IBBStreamService`):** Automatic fallback when no mediated SOCKS5 proxy is reachable.
  3. **Forced IBB (`PreferenceConstants.FORCE_IBB_CONNECTIONS`):** In `ConnectionHandler.connectXMPPInternal(...)`, sets both `FileTransferNegotiator.IBB_ONLY = true` and `connectionManager.setServices(IConnectionManager.IBB_SERVICE)`.

### 2.3 Metadata Exchange (`InfoManager` & `SessionInfoExchange`)
`InfoManager` exchanges key-value metadata (such as `PreferenceConstants.USER_COLOR_HEX_KEY = "color_hex"`) both inside and **outside active sessions** using `InfoExchangeExtension` IQs (`IQ.Type.SET`):
- **Eager initialization before connect:** The 4-arg constructor (`IReceiver`, `ITransmitter`, `XMPPContactsService`, `Preferences` — automatically selected by PicoContainer; the 3-arg constructor remains for backward compatibility) loads `preferences.getFavoriteColorHex()` into `localInfo` before the first XMPP connect.
- **Immediate broadcast & `UpdateType.ADDED`:** `setLocalInfo(key, value)` deduplicates target full JIDs (lowercased) across `remoteInfo.keySet()`, all online contacts from `contactsService.getAllContacts()`, and all registered session peers (`sessionPeerJids`). `contactsUpdateListener` sends on both `UpdateType.STATUS` (online) and `UpdateType.ADDED` (online), and clears `remoteInfo`, `remoteInfoByBareJid`, and `sessionPeerJids` on `UpdateType.NOT_CONNECTED` (and per-contact entries on offline / `UpdateType.REMOVED`).
- **Non-roster session peer support (`SessionInfoExchange`):**
  - `InfoManager` maintains `sessionPeerJids` (`ConcurrentHashMap.newKeySet()`) with `registerSessionPeer(JID)` (adds non-null resource-qualified JID and immediately calls `sendInfo(fullJid)`), `unregisterSessionPeer(JID)`, and `clearSessionPeers()`, plus `public void sendInfo(JID fullJid)` (`sendInfo(XMPPContact)` delegates to `contact.getSarosJid().ifPresent(this::sendInfo)`).
  - **`SessionInfoExchange`** (`core/src/saros/session/internal/SessionInfoExchange.java`, `@Component(module = "core")`, `Startable`, registered in `SarosCoreSessionContextFactory`) listens to `ISessionListener.userJoined` / `userLeft` for remote users, registers all existing `session.getRemoteUsers()` on `start()`, and removes the listener plus calls `infoManager.clearSessionPeers()` on `stop()`.
  - `remoteInfoByBareJid` indexes received metadata by lowercased bare JID, so **`getRemoteInfo(JID, String)`** works for both roster contacts and non-roster session participants (`getRemoteInfo(XMPPContact, String)` falls back to it).
  - When `handleInfo(Packet)` receives a peer's first packet (`previousByJid == null && !localInfo.isEmpty()`), it echoes `localInfo` back via `sendInfo(sender)` if on the roster or `sendInfo(fromJid)` for non-roster full JIDs.
- **Change listeners:**
  - `InfoListener` (`addInfoListener` / `removeInfoListener`) remains intact for roster-contact listeners.
  - **`JidInfoListener`** (`infoChanged(JID, String, String)`, `addJidInfoListener` / `removeJidInfoListener`) notifies listeners with `fromJid.getBareJID()` via shared `notifyInfoDiff(...)` even when `contactsService.getContact(from)` is empty, ensuring live custom-color updates for non-roster session participants. Both listener types fire only on actual value changes (including removed keys with `null`), fault-isolated per listener.

---

## 3. Accounts, Contacts & Subscriptions

### 3.1 Shared Account Store & Per-IDE Default (`XMPPAccountStore`)
- **Storage path:** Encrypted file `~/.saros/config.dat` (Windows: `%USERPROFILE%\.saros\config.dat`), shared across Eclipse, IntelliJ, and `saros.lsp`.
- **Per-IDE default account (`PreferenceConstants.DEFAULT_ACCOUNT_JID`):**
  - Via `setPreferenceStore(IPreferenceStore)` in `ContainerContext.initAccountStore(...)`, each IDE keeps its **own** active default account without overwriting `activeAccountIndex` in the shared `config.dat` for other IDEs.
  - **One-time migration:** When `DEFAULT_ACCOUNT_JID` is empty but `config.dat` has a valid `activeAccountIndex`, the store migrates it once and persists it to the local `IPreferenceStore`.
  - Calling `setDefaultAccount(...)` writes only to the local preference store when configured; `createAccount(...)` (when empty), `deleteAccount(...)`, and `changeAccountData(...)` keep `DEFAULT_ACCOUNT_JID` consistent.

### 3.2 Contacts & Subscription State Machine (`XMPPContactsService`, `SubscriptionHandler`, `XMPPContact`)
- **Thread safety:** `XMPPContactsService` executes all state mutations on a single-threaded executor (`XMPPContactService-ContactsThread`); all public methods are non-blocking and thread-safe.
- **Subscription state transitions:**
  - `XMPPContact.from(RosterEntry)` and `XMPPContactsService.handleSubscriptionUpdate(XMPPContact, RosterEntry)` map `ItemStatus.SUBSCRIPTION_PENDING` to `SUBSCRIPTION_PENDING`, `ItemType.none` / `ItemType.from` to `removeResources()` + `SUBSCRIPTION_CANCELED`, and all other states via `setSubscribed()` to `OFFLINE`.
  - `XMPPContact.removeResources()` returns `boolean` so resource cleanup reliably emits `UpdateType.STATUS`.
  - `contactCanceledSubscription(JID)` looks up contacts by `jid.getBase()`, working even when incoming stanzas carry a full JID.
- **Re-request API & auto-accept:**
  - `XMPPContactsService.requestSubscription(XMPPContact)` delegates to `public synchronized boolean SubscriptionHandler.requestSubscription(JID)` (safely returning `false` when `connection` or `Roster` is `null`) and transitions status to `SUBSCRIPTION_PENDING` only on success.
  - `SubscriptionHandler` tracks outgoing requests in `pendingOutgoingSubscriptions` (lowercased bare JID) and auto-accepts reciprocal `subscribe` packets via `isReciprocalSubscription(...)` / `shouldAutoAcceptSubscription(...)` (`SUBSCRIPTION_PENDING`, `ItemType.to`, `ItemType.both`).
- **Robustness & null safety:**
  - `SubscriptionHandler.disposeConnection()` nulls `connection` after removing the packet listener so post-disconnect calls never hit a stale Smack `Connection`.
  - `XMPPContactsService.getContact(String)` returns `Optional.empty()` for `null` or empty strings.

---

## 4. Session, Jupiter/OT, Negotiation & Consistency Engine

### 4.1 Session Lifecycle, Keep-Alive Fast-Path & Timeouts
- **`ISarosSessionManager` / `SarosSessionManager`:** Starts (`startSession`), joins (`joinSession`), stops (`stopSession`), invites (`invite`), shares reference points (`startSharingReferencePoints`, `addReferencePointsToSession`), and notifies `ISessionLifecycleListener`.
  - **`terminateNegotiations(SessionEndReason)`:** Cancels active session and resource negotiations using reason-specific messages and peer-notification options: `LOCAL_USER_LEFT` -> `(null, CancelOption.NOTIFY_PEER)`, `HOST_LEFT` / `KICKED` -> `(null, CancelOption.DO_NOT_NOTIFY_PEER)`, and `CONNECTION_LOST` (or any other non-manual reason) -> `("Connection lost", CancelOption.NOTIFY_PEER)`.
  - **Departed-peer cleanup:** An `ISessionListener` attached in `startSession` (and removed in `stopSession`) listens to `userLeft(User)` and cancels any active `ResourceNegotiation` whose `getPeer()` strictly matches the departed full JID via `localCancel(null, CancelOption.DO_NOT_NOTIFY_PEER)`.
- **`SarosSession`:** Holds participants (`ConcurrentHashMap<JID, User>`), `SharedReferencePointMapper`, `ActivityQueuer`, `ActivityHandler`, `ActivitySequencer`, `SessionListenerDispatch`, and `StopManager`. When host user-list synchronization fails inside `addUser(User)`, rollback runs `activitySequencer.unregisterUser(user)`, `participants.remove(jid)`, **and `user.setInSession(false)`**.
  - **`stop(SessionEndReason)` notification & fallback:** Calls `notifyParticipants()` on both `SessionEndReason.LOCAL_USER_LEFT` and `SessionEndReason.CONNECTION_LOST` (skipping `HOST_LEFT` and `KICKED`), attempting `transmitter.send(SESSION_CONNECTION_ID, user.getJID(), leaveExtension)` (`LeaveSessionExtension`) and falling back to XMPP `<message>` delivery (`transmitter.sendPacketExtension(user.getJID(), leaveExtension)`) on `IOException`.
- **`XMPPReceiver` keep-alive fast-path:** Implements `Disposable` and runs a dedicated single-threaded daemon executor (`saros-KeepAliveDispatch`) with its own `MXParser` instance (`keepAliveParser`, never shared with `parser`). `PingExtension` and `PongExtension` packets and `BinaryXMPPExtension` payloads bypass `DispatchThreadContext` so heavy activity/transfer processing cannot starve session keep-alives.
- **`SessionTimeoutHandler`, `ClientSessionTimeoutHandler` & `ServerSessionTimeoutHandler`:**
  - Defaults: **`PING_PONG_TIMEOUT = 60_000L`** (60 s), **`PING_PONG_UPDATE_DELAY = 10_000L`** (10 s), and **`PRESENCE_OFFLINE_GRACE_MS = 2_000L`** (2 s grace after an `unavailable` presence matching the peer's exact full JID, canceled by a ping, pong, or `available` presence).
  - `ServerSessionTimeoutHandler` wakes its watchdog immediately on non-local `userJoined` (no missed wakeup) and dispatches per-user `PingExtension` sends asynchronously on a daemon cached executor (`saros-server-ping-sender-*`, guarded by `inFlightPings` and shut down on `stop()`) so one stalled client never starves pings to other participants.
- **`UserInformationHandler`:**
  - **`USER_LIST_SYNCHRONIZE_TIMEOUT = 30000L`** (30 s, sized for relay/IBB latency and 3+ participant joins).
  - **Fault-isolated update loop:** In `handleUserListUpdate(Packet)`, both `session.addUser(user)` and `session.removeUser(user)` are wrapped in `try { ... } catch (RuntimeException e)` with error logging so one listener error never aborts the loop before `sendUserListConfirmation(fromJID)`.
  - **Null guard:** Confirmation packets missing a sender JID (`result.getFrom() == null || empty`) are skipped in `synchronizeUserList(...)` instead of throwing `NullPointerException`.

### 4.2 Negotiations & Immediate Deduplicated Cancellation (`Negotiation`)
- Session and resource negotiations (`SessionNegotiation`, `IncomingSessionNegotiation`, `OutgoingSessionNegotiation`, `ResourceNegotiation`, etc.) extend the abstract base class **`Negotiation`**.
- **Immediate deduplication:** `AtomicBoolean peerNotifiedOfCancellation` guards `notifyCancellationOnce(SarosCancellationException)` — the peer is notified exactly once when the cause is a `LocalCancellationException` with `CancelOption.NOTIFY_PEER`. Calls from `localCancel(...)` (even before `accept()`) and `terminate(...)` never send duplicate cancel packets; `CancelOption.DO_NOT_NOTIFY_PEER` suppresses notification.
- **Lock-free callbacks & network I/O:** Both `terminate(Exception)` and `checkCancellation(CancelOption)` mutate internal state under `synchronized (this)` only, and invoke `notifyCancellationListeners(...)`, `notifyTerminated(currentListener)`, and `notifyCancellationOnce(...)` (network send) **outside** the monitor. `removeCancelListener(...)` removes listeners from the `CopyOnWriteArrayList`.
- **Session-end / peer-departure coordination:** Combined with `SarosSessionManager.terminateNegotiations(SessionEndReason)` and `userLeft` cancellation (see § 4.1), spurious `"canceled the resource sharing"` popups during connection loss, host exit, kicks, or peer departure are avoided.

### 4.3 Real-Time Text Synchronization (Jupiter / OT) & Remote Editor State
- **Jupiter / Operational Transformation (`saros.concurrent.jupiter`):** `Algorithm`, `Jupiter`, `JupiterDocumentServer`, `JupiterVectorTime`, `GOTOInclusionTransformation`, and text operations (`InsertOperation`, `DeleteOperation`, `SplitOperation`, `TimestampOperation`, `NoOperation`) enable conflict-free concurrent editing.
- **`UserEditorStateManager` & unified Saros editor event contract:** Passive `IActivityConsumer` tracking each remote participant's (`User`) open files, text selections, and viewports (`UserEditorState` / `EditorState`) — backing *Follow Mode*, *Jump to Editing Position*, and active-file entries in the session tree.
  - **Authoritative state transitions:** Only `EditorActivity(ACTIVATED, file)` (or `ACTIVATED(null)` for non-shared / unfocused editors) and `EditorActivity(CLOSED, file)` mutate a remote user's active file; `TextSelectionActivity` and `ViewportActivity` never override `activeEditor`.
  - **Producer safety net:** Explicit tab/window focus changes emit `ACTIVATED(file)` or `ACTIVATED(null)`, and producers emit `ACTIVATED(file)` before `TextSelectionActivity` / `TextEditActivity` when the active file differs. Background document opens and background viewport scrolls never hijack `locallyActiveEditor`.

### 4.4 Consistency Watchdog & Line-Ending Normalization
- **`ConsistencyWatchdogServer`:** Periodically (10 s) checksums (`DocumentChecksum`) all locally and remotely open files on the host (`calculateChecksums()` is package-private for tests). Beyond `exists -> !exists`, `updateChecksum(...)` also detects the inverse case (`length == NOT_AVAILABLE && hash == NOT_AVAILABLE && file.exists()`), marking the entry dirty and recomputing it.
- **`LineSeparatorNormalizationUtil`:** `normalize(text, usedLineSeparator)` replaces custom separators and **always** normalizes remaining `\r\n` and `\r` to `\n` (zero-allocation fast path for LF-only text without `\r`, avoiding double newlines when `usedLineSeparator` is `"\r"`).

---

## 5. Filesystem Abstraction & Selective Synchronization

### 5.1 Platform-Neutral Resource Interfaces
All IDE adapters and `saros.lsp` implement the interfaces under `saros.filesystem`:
- `IWorkspace`, `IWorkspaceRunnable`
- `IReferencePoint` (represents a shared project / root directory)
- `IResource`, `IContainer`, `IFolder`, `IFile`
- `checksum/`: `IChecksumCache`, `FileSystemChecksumCache`, `NullChecksumCache`, `IAbsolutePathResolver`

### 5.2 `GitIgnoreMatcher`
Lightweight `.gitignore` matcher with modification-time caching (`FileTime`): supports comments (`#`), negation (`!`), directory-only rules (`/`), anchored vs. unanchored paths, `*`/`?`/`**` globs, and parent-directory traversal for root and nested `.gitignore` files.

### 5.3 `ShareSelectionFilter`, `ShareSelectionRegistry`, `ShareSelectionActivity`, `LocalBackupUtil` & Pre-Sync (`17.1.0`)
- **Immutable, thread-safe override filter (`ShareSelectionFilter`):**
  - `.sarosignore` (`CONFIG_FILE_NAME`) at any directory level is **always** ignored (`isConfigFile(...) == true`) and never transferred or deleted.
  - Supports explicit `include:` and `exclude:` paths, `excludeUnlistedRootFiles` (root allowlist), and `excludeUnlistedDirs` (allowlists from nested `<subDir>/.sarosignore` files).
  - **Nested `.sarosignore` files:** `load(Path)` scans via `Files.walkFileTree` (skipping child symlinks as well as `.git`, `target`, `build`, `node_modules`, `.gradle`, `.idea`, `.settings`), sorts **depth-ascending** (root first, deeper rules override shallower ones), and rebases relative entries onto `subDir`.
  - **Error resilience & symlinked roots:** A symlinked `referencePointDir` is resolved via `toRealPath()` before walking (child symlinks remain skipped). `IllegalArgumentException` from malformed lines (e.g., `../escape.txt`) is caught and logged **per line** so remaining rules continue to load.
  - **`.gitignore` enforcement:** `save(Path, ShareSelectionFilter)` writes UTF-8 atomically with portable `/` separators and calls `ensureListedInGitIgnore(...)` to guarantee an **unanchored** `.sarosignore` entry (even if `/.sarosignore` already exists), ensuring Git ignores nested `.sarosignore` files too.
  - **Dynamic updates:** `withIncluded(Path)` and `withExcluded(Path)` produce updated filters and prune conflicting entries together with their descendants.
- **Registry (`ShareSelectionRegistry`):**
  - Maps each `IReferencePoint` to its active `ShareSelectionFilter` (`setFilter`, `getFilter`, `clearFilter`, `applyFilter`).
  - `includeResource(IReferencePoint, Path, Path)` and `excludeResource(IReferencePoint, Path, Path)` serialize read-modify-write-save under a private `UPDATE_LOCK`, lazily load any existing filter from disk, update the registry, and persist `.sarosignore`.
- **Session-wide include/exclude (`ShareSelectionActivity` & `ShareSelectionManager`):**
  - `ShareSelectionActivity` propagates `INCLUDE` / `EXCLUDE` changes across participants (registered in `IActivityReceiver` and `ActivitiesExtension`).
  - `ShareSelectionManager` (session-scoped, registered in `SarosCoreSessionContextFactory` and constructor-injected into platform filesystem consumers so `start()` never hits `SarosSession.starting == true`) tracks pending remote includes, coordinates `.sarosignore` persistence via `referencePointRootResolver`, and clears Jupiter / editor / watchdog / sync-state tracking on exclude/reset. (`ConsistencyWatchdogClient` is looked up optionally via `session.getComponent(...)` because it is absent on the host.)
- **Safe local backups (`LocalBackupUtil`):** Provides `contentDiffers(...)`, `nextAvailableBackupRelativePath(...)`, and `createLocalBackup(...)`, which registers the `<filename>.backup` path in `ShareSelectionRegistry` / `.sarosignore` **strictly before** writing bytes to disk so backups remain permanently unsynced and are never broadcast to peers.
- **3-way Pre-Sync engine (`saros.negotiation.presync`, implemented in `17.1.0`):** `PreSyncPlanner`, `PreSyncPlan` (`PULL`, `PUSH`, `EXCLUDE_LOCAL`, `MERGE`), `PreSyncMergeItem`, `PreSyncMergeHelper` (bounded LCS hunk diff/merge with 2,000,000-cell fallback), `LocalSyncStateStore`, and `SyncStateTracker` are live in `17.1.0` — see [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md) for the complete specification.

---

## 6. Preferences, Identity, Colors, Disambiguation & Sounds

### 6.1 `PreferenceConstants` & `Preferences`
All shared keys and validation/formatting helpers live in `saros.preferences`:

| Constant (`PreferenceConstants`) | Accessor (`Preferences`) | Purpose |
|---|---|---|
| `AUTO_CONNECT` | `isAutoConnecting()` | Auto-connect on IDE startup (default: `true`). |
| `FORCE_IBB_CONNECTIONS` | `forceIBBTransport()` | Force XMPP In-Band Bytestreams (relay-only, default: `false`). |
| `INSTANT_SESSION_START_PREFERRED` | `isInstantSessionStartPreferred()` | Instant session start preference (default: `false`). |
| `DEFAULT_ACCOUNT_JID` | accessed directly via `IPreferenceStore` in `XMPPAccountStore` | Per-IDE active default account (`username@domain`), separate from shared `config.dat`. |
| `LOCAL_NICKNAME` | `getLocalNickname()`, `setLocalNickname(String)`, `getLocalDisplayName()` | Local display nickname (fallback: `"Me"`). |
| `REMOTE_NICKNAMES` | `getRemoteNickname(JID)`, `setRemoteNickname(JID, String)`, `getDisplayName(JID, XMPPContactsService)` | Local per-JID nickname overrides (escaped `key=value` lines in a `TreeMap`, **without** sending XMPP friend requests). Precedence in `getDisplayName`: *local override -> XMPP roster nickname -> bare JID*. |
| `FAVORITE_SESSION_COLOR_HEX` / `USER_COLOR_HEX_KEY` | `getFavoriteColorHex()`, `setFavoriteColorHex(String)`, `normalizeHexColor(String)` | Custom hex color (accepts `#RGB`/`RGB`/`#RRGGBB`/`RRGGBB`, normalized to `#RRGGBB`), broadcast via `InfoManager` under key `"color_hex"`. |
| `FAVORITE_SESSION_COLOR_ID` | `getFavoriteColorID()` | Legacy 5-color palette ID fallback. |
| `HIGHLIGHT_TINT_PERCENT` | `getHighlightTintPercent()`, `setHighlightTintPercent(int)`, `getSelectionBlendRatio()`, `getContributionBlendRatio()` | Tint strength (`10..100 %`, default: `60 %`; contribution scaled proportionally). |
| `SOUND_FILE_MESSAGE_SENT` | `getSoundFileMessageSent()`, `setSoundFileMessageSent(String)` | Optional custom sound file path for outgoing chat messages (trimmed, empty = default). |
| `SOUND_FILE_MESSAGE_RECEIVED` | `getSoundFileMessageReceived()`, `setSoundFileMessageReceived(String)` | Optional custom sound file path for incoming chat messages. |
| `SOUND_FILE_CONTACT_ONLINE` | `getSoundFileContactOnline()`, `setSoundFileContactOnline(String)` | Optional custom sound file path for contact-online notifications. |
| `SOUND_FILE_CONTACT_OFFLINE` | `getSoundFileContactOffline()`, `setSoundFileContactOffline(String)` | Optional custom sound file path for contact-offline notifications. |

*Default initialization:* `PreferenceInitializer.initialize(IPreferenceStore)` sets all defaults, including `REMOTE_NICKNAMES = ""` and all four `SOUND_FILE_* = ""`.

### 6.2 Deterministic Nickname Disambiguation (`NicknameDisambiguator`)
Prevents ambiguity when multiple contacts or session participants share the same display name (case-insensitively):
- `computeSuffixes(Map<String, String>)` — deduplicates by lowercased bare JID in sorted `TreeMap` order and assigns `#1`, `#2`, ... only on collisions (`size >= 2`). Unique and blank names are omitted.
- `getSuffix(JID, Collection<JID>, Function<JID, String>)` — always includes `targetJid` in the candidate set and returns `#N` or `""`.
- `formatFull(String, String)` — formats `displayName` with an optional ` #N` suffix.

### 6.3 Audio Playback (`saros.misc.sound.SoundPlayer`)
Java 25-safe playback via `javax.sound.sampled` (`AudioSystem`, `AudioInputStream`, `SourceDataLine`):
- Pre-check `file == null || !file.isFile() || !file.canRead()`.
- Catches `UnsupportedAudioFileException`, `IOException`, `LineUnavailableException`, and general `Exception` when opening files or accessing the audio subsystem.
- Runs `audioLine.start()` inside the `try` block, calls `audioLine.drain()` **only** after normal EOF (`completed == true`) so error states do not hang or prevent closing, and isolates `audioLine.close()` and `IOUtils.closeQuietly(audioInputStream)` in nested `finally` blocks.

---

## 7. Chat & File Transfer

- **Session chat (`MultiUserChatService`, `MultiUserChat`, `MultiUserChatPreferences`, `MultiUserChatStateManager`):** Manages the active session's XMPP Multi-User Chat using automatic service discovery (no custom MUC server UI in clients).
- **1-on-1 chat (`SingleUserChatService`, `SingleUserChat`):** Direct XMPP chat between contacts inside or outside sessions; shared base classes `AbstractChat`, `AbstractChatService`, `ChatHistory`, `ChatElement`, `IChat`, `IChatService`.
- **Direct XMPP file transfer (`XMPPFileTransferManager`, `XMPPFileTransfer`, `XMPPFileTransferRequest`):** Supports outgoing files (`fileSendStart`) and streams (`streamSendStart`) as well as incoming transfers via expected request IDs (`addExpectedTransferRequest`) or a default handler (`setDefaultHandler`) — both inside and outside active sessions, always honoring the configured relay/IBB transport (`FileTransferNegotiator.IBB_ONLY`).

---

## 8. Related Specifications

- [`IDE_CONCEPT.md`](IDE_CONCEPT.md) — Shared UI, editor, dialog, and settings contract across Eclipse, IntelliJ, and VS Code / VSCodium (`saros.lsp`).
- [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md) — Unified 3-way Pre-Sync & manual `MERGE` workflow (implemented in `17.1.0` for P2P; server offline sync planned).
- [`../server/CONCEPT.md`](../server/CONCEPT.md) — Planned headless Standalone Saros Host Server (roles, ACLs, audit log, snapshots/rollback, Pterodactyl CLI).
