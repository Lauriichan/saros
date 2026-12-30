# Concept: Unified Cross-IDE UI & Parity Contract (Eclipse, IntelliJ & VS Code / VSCodium)

> Authoritative architecture and UX specification for **all three IDE clients** in this fork (**Eclipse 2026-12**, **IntelliJ IDEA 2026.3**, and **VS Code / VSCodium** via `saros.lsp`). Documents shared behavior across all IDEs as well as intentional IDE-specific differences.
>
> *Core foundation details live in [CORE_CONCEPT.md](CORE_CONCEPT.md); the planned 3-way offline divergence sync workflow lives in [SYNC_CONCEPT.md](SYNC_CONCEPT.md); the planned standalone host server lives in [../server/CONCEPT.md](../server/CONCEPT.md).*

## Contents
1. [Goal & 1:1 Cross-IDE Parity Contract](#1-goal--11-cross-ide-parity-contract)
2. [Workbench Layout, Toolbar & Views](#2-workbench-layout-toolbar--views)
3. [Session & Contacts Tree (`Saros` View)](#3-session--contacts-tree-saros-view)
4. [Collaborative Editor Rendering, Colors & Follow Mode](#4-collaborative-editor-rendering-colors--follow-mode)
5. [Project Sharing, Incoming Dialogs & Explorer Integration](#5-project-sharing-incoming-dialogs--explorer-integration)
6. [Unified Settings & Custom Notification Sounds](#6-unified-settings--custom-notification-sounds)
7. [Intentional IDE-Specific Differences (Compact Matrix)](#7-intentional-ide-specific-differences-compact-matrix)
8. [Related Specifications](#8-related-specifications)

---

## 1. Goal & 1:1 Cross-IDE Parity Contract

All three clients run on the same **`saros.core`** (Java 25, Gradle `9.9.4`, relay-only XMPP) and maintain **1:1 functional consistency** from the user's perspective:

| IDE Client | Packaging & Runtime | Version / Compatibility |
|---|---|---|
| **Eclipse 2026-12** (`Platform 4.42`) | OSGi Drop-in (`build/distribution/eclipse/saros-eclipse-dropin.zip`), timestamped versioned bundle JAR (`saros.eclipse_17.1.0.<timestamp>.jar`) | Source `MANIFEST.MF`: `17.1.0` |
| **IntelliJ IDEA 2026.3** | Dynamic Plugin (`build/distribution/intellij/saros-intellij.zip`, `saros.private:17.1.0`) | `<idea-version since-build="263" until-build="263.*" />`, Dynamic Plugin Eligible |
| **VS Code / VSCodium** | Extension (`build/distribution/vscode/saros-vscode.vsix`, `17.1.0`) + bundled Java 25 language server `saros.lsp.jar` over `--stdio` | `vscode >= 1.85.0`, `extensionDependencies: ["redhat.java"]`, 100% VSCodium-compatible |

Core rules shared across all three clients:
- **Zero telemetry & 100% open source:** no proprietary Microsoft or Marketplace-only APIs; the VS Code extension uses strictly open APIs and works identically in VSCodium.
- **Clean transport separation in `saros.lsp`:** in `--stdio` mode, `System.out` is redirected to `System.err` before the first logger call (`SarosLauncher`), keeping `stdout` strictly JSON-RPC.
- **Shared account store:** all three IDEs share `~/.saros/config.dat` while managing their **own active default account** independently in per-IDE preferences (`PreferenceConstants.DEFAULT_ACCOUNT_JID`).

---

## 2. Workbench Layout, Toolbar & Views

### 2.1 Separate Main Views & Default Right-Stacked Layout
- **`Saros`** *(Session & Contacts)*: compact tree view **without** an embedded chat panel, featuring clear online/offline status indicators, participants, and contacts.
  - Eclipse: `SarosView` — docked by default via `org.eclipse.ui.perspectiveExtensions` (`targetID="*"`) to the **right** of `org.eclipse.ui.editorss` (`ratio="0.75"`). Dynamically synchronizes its toolbar background with the enclosing `CTabFolder` header (reusing the CSS-owned `tabBg`/`tabFg` colors without allocating SWT `Color` handles).
  - IntelliJ: `SarosMainPanelView` + `SessionAndContactsTreeView` — docked at **Right-Top** (`anchor="right" secondary="false"` in `META-INF/plugin.xml`).
  - VS Code: `saros.sessionContactsView` inside the **`activitybar`** container `saros` *(users can drag it into the Secondary Side Bar freely; avoids unsupported `secondarySideBar` Runtime Status warnings)*.
- **`Saros Chat`**: dedicated standalone view with a **tab folder** (one `Session Chat` tab plus one tab per 1-on-1 direct chat):
  - Eclipse: `SarosChatView` + `ChatRoomsComposite` + `IRCStyleChatDisplay` — docked by default directly **below** `saros.ui.views.SarosView` (`relationship="bottom"`, `ratio="0.35"`), with a theme-aware **`3px` chat separator** (`IRCStyleChatDisplay.applySeparatorTheme(SashForm)`) painted over the `Sash` so dark/light themes keep crisp contrast.
  - IntelliJ: `SarosChatToolWindowFactory` + `SarosChatPanel` — docked directly **below** `Saros` at **Right-Bottom** (`anchor="right" secondary="true"`, `canCloseContents="false"`).
  - VS Code: `saros.chatView` (`ChatViewProvider`).
  - Shared chat behavior: **multiline input** (`Enter` sends, `Shift+Enter` inserts a newline), automatic **word wrapping**, colored sender name with optional dimmed `#1`/`#2` disambiguation suffix, live refresh on nickname and color changes, and suppression of local MUC self-echoes for sound events.

### 2.2 Eclipse-Style Connect + Account Switcher Split Button
All three IDEs expose an Eclipse-style split button for XMPP connections:
- **Primary click (`Connect` / `Disconnect`):**
  - Disconnected -> connects **immediately** with this IDE's default account (prompts to create an account if the store is empty).
  - Connected or connecting -> disconnects immediately.
  - Tooltip displays the exact JID (`Connect (<defaultBareJid>)` or `Disconnect (<connectedBareJid>)`).
- **Adjacent dropdown chevron (`Switch Account / Manage Accounts`):**
  - Lists every account from `~/.saros/config.dat`, tagging **`(connected)`** and **`(default)`**.
  - Clicking any account switches cleanly (disconnecting an existing connection first if needed).
  - Provides instant access to **`Manage Accounts...`** (CRUD management) and **`Disconnect`** (enabled only when connected or connecting).
  - Implementation: Eclipse `ConnectDisconnectAction`, IntelliJ `ConnectButton` + `ArrowDown` action in `SarosMainPanelView`/`SarosToolbar`, VS Code `saros.accountDropdown` (`$(chevron-down)`) at `navigation@2`.

---

## 3. Session & Contacts Tree (`Saros` View)

### 3.1 `Shared Projects` / `Shared Root Directories`
- Whenever an active session contains shared projects/folders, a **`Shared Projects`** (Eclipse/VS Code) or **`Shared Root Directories`** (IntelliJ) group node appears as the **first child under `Session`**, sorted alphabetically and pinned above participants:
  - Eclipse: `SharedProjectsHeaderElement` + `SharedProjectElement` (adapts cleanly to `IProject`/`IResource`, never `User.class`, keeping participant menus unaffected; refreshes and auto-expands on `resourcesAdded`).
  - IntelliJ: `SessionInfo` (`ModuleGroup`) + `ReferencePointInfo` (`Module`).
  - VS Code: `sharedFolders` group in `SessionContactsProvider`.

### 3.2 Participant Nodes & Native File-Type Icons
- **Local user (`Me`):** displays `preferences.getLocalDisplayName()` (`LOCAL_NICKNAME`, fallback **`"Me"`**), configured color, and `Host` badge. **No active-file or `non-shared file open` child node is shown on the local user** in any of the three IDEs (matching Eclipse `UserElement`).
- **Remote participants:** display the resolved name (`local override` -> `roster nickname` -> `bare JID`), optional muted gray **`#1` / `#2`** disambiguation suffix (`NicknameDisambiguator`), `(following)` label in Follow Mode, and `Read-Only` status.
- **Active file child node (remote participants only):**
  - Shows either the **relative path** with the IDE's **native file-type icon** (e.g., Java, `pom.xml`, Markdown, JSON) or **`non-shared file open`** when the peer has no shared editor focused:
    - Eclipse: `AwarenessInformationTreeElement` via `IWorkbenchAdapter` / `EditorRegistry.getImageDescriptor(fileName)` with a leak-free `IMAGE_CACHE` (`display.disposeExec`) and `IMG_OBJ_FILE` fallback.
    - IntelliJ: `SessionTreeRootNode` resolves Project-Explorer icons asynchronously on a pooled thread inside `ReadAction.compute(...)` via `IconUtil.getIcon(vf, Iconable.ICON_FLAG_VISIBILITY, project)` (updating the tree node on EDT if still matching the same `ActiveEditorInfo`), with `AllIcons.FileTypes.Text` fallback instead of `?` when a non-binary file type is unknown.
    - VS Code: `item.resourceUri = vscode.Uri.parse(element.uri)` + `item.iconPath = vscode.ThemeIcon.File` (preserving the relative path in `item.label`).
  - Clicking / double-clicking (or **`Jump to Editing Position`**) opens the file and jumps straight to the peer's cursor/viewport position.

### 3.3 Contacts Tree, Subscriptions & File Transfer
- **Online/offline status** and clear **subscription states**:
  - `(subscription canceled)` for `SUBSCRIPTION_CANCELED` (`ItemType.none`/`from`)
  - `(request pending)` for `SUBSCRIPTION_PENDING`
  - Context action **`Send Contact Request`** (`requestSubscription`) to re-request authorization.
- **Incoming contact request:** dialog offering **Accept** (with optional immediate local nickname) / **Decline** (race-free against roster pushes).
- **`Change Nickname...`:** persists local per-JID overrides (`REMOTE_NICKNAMES`) — works even for non-roster session participants **without** sending a friend request.
- **Remove contact** (guarded against removing participants in an active session).
- **Open 1-on-1 chat** (opens a dedicated tab in `Saros Chat`).
- **XMPP file transfer (`Send File...` / incoming prompt):** available from contact and participant menus **both inside and outside sessions**, with path-traversal-safe filename sanitization (`sanitizeFileName`).

### 3.4 Host Moderation
Available **only to the host** and never on the local user:
- **`Grant Write Access`** / **`Restrict to Read-Only`** (`changePermission` on a background thread).
- **`Remove from Session`** (`kickUser`).

---

## 4. Collaborative Editor Rendering, Colors & Follow Mode

### 4.1 Modern Color Picker & Live `color_hex` Sync
All three IDEs provide an equivalent modern color dialog (Eclipse `ChangeColorAction`, IntelliJ `ChangeColorDialog`, VS Code `ColorPickerPanel`):
- **12 curated preset colors**, free **RGB/Hex input** (`#RRGGBB`), **highlight tint slider (`10..100%`)**, **live preview**, and **`Always use Saros color for editor selections`** toggle.
- Changes to `FAVORITE_SESSION_COLOR_HEX` sync **live** across IDEs via `InfoManager` (`color_hex`) — including **non-roster session participants** (`InfoManager.JidInfoListener` + `SessionInfoExchange`) and outside active sessions.
- **Always-on local selection color (native per IDE):**
  - Renders natively rather than painting a semi-transparent overlay on top of the IDE's default selection color, with **clean backup and restore** on disable, session end, switching to unshared files, and plugin deactivation/unload.

### 4.2 Remote Selections, Contribution Highlights & Inline Cursor Nickname Pills
- **Contribution highlights** can be toggled on/off live in Settings without discarding recorded edit offsets.
- **Remote selections** render in each peer's live color (falling back to the shared 5-color palette).
- **Inline cursor nickname pills** draw a **2px vertical caret bar** plus a rounded, high-contrast **nickname pill** (including `#1`/`#2` suffix) **strictly above** selection fills:
  - Eclipse: `RemoteCursorStrategy` directly inside `AnnotationPainter` (highest layer, folded widget offset, 2-line redraw when clearing, `gc` clip expansion, cached per-widget bold `Font` disposed via `DisposeListener`, smart end-of-line vs. above-line placement).
  - IntelliJ: `SelectionAnnotation` + `RemoteCaretRenderer` (with disposed and bounds guards, clean line splitting on `\n`).
  - VS Code: `CollabEditorManager` decorations (flicker-free refresh on `colorChanged`/`sessionChanged`, muted `.disambig` suffix styling, clean decoration disposal on `markResourceExcluded`).

### 4.3 Follow Mode, Active-Editor Awareness & `Jump to Editing Position`
- **Consistent bare-JID normalization** (eliminates mismatches between `user@domain/Saros` and `user@domain`; case-insensitive comparisons across `saros.lsp`, Eclipse, IntelliJ, and VS Code).
- **Immediate jump** on follow activation: opens the peer's active file **and** scrolls to their cursor/viewport (falling back to **`UserEditorStateManager`** if no live activity event arrived yet).
- **Unified Saros event parity contract (Eclipse, IntelliJ & VS Code / `saros.lsp`):**
  - **Producers:**
    - Explicit tab/window focus emits `EditorActivity(ACTIVATED, file)` for shared files or `ACTIVATED(null)` for non-shared / non-text / unfocused editors — including IntelliJ's per-project `WindowFocusListener` in `EditorStatusChangeActivityDispatcher` across multi-window sessions.
    - Selection and edit safety net: before firing `TextSelectionActivity` or `TextEditActivity` for a shared file that differs from the last locally activated editor, all three IDEs emit `EditorActivity(ACTIVATED, file)` first (Eclipse `EditorManager.generateSelection` / `textAboutToBeChanged`, IntelliJ `EditorManager.ensureLocallyActivated`, `saros.lsp` / VS Code).
    - Background document opens (`openLocalDocument` / `onDidOpenTextDocument` from `redhat.java` or Git) and background viewport scrolls **never** hijack `locallyActiveEditor`.
    - Closing an editor emits `EditorActivity(CLOSED, file)`.
  - **Consumers:** Active remote file tracking in all three IDEs strictly follows `EditorActivity(ACTIVATED, file)` / `ACTIVATED(null)` / `CLOSED(file)` (`UserEditorState` semantics) — `TextSelectionActivity` and `ViewportActivity` **never** override a remote user's active file.
  - `saros.lsp` registers an `ISessionListener` in `LspEditorManager` that re-broadcasts open editors, cached viewports, cached selections, and the active editor (shared `IFile` or `null` non-shared) on **`userFinishedResourceNegotiation`**.
  - When a VS Code session starts or new shared folders appear, **`syncSessionFolders`** synchronizes already-open `file:` editors and activates the currently focused tab (or sends `null` for non-`file:` editors / no visible editors).
- **Live following** on editor switches, viewports, selections, and edits (`saros/sessionChanged` pushed asynchronously via `onRemoteEditorStateChanged`).
- **Clear follow feedback:** `(following)` in the session tree, `Follow User` <-> `Stop Following` menu entries, VS Code status bar item (`$(eye) Saros: Following <name>`, click to stop), toast feedback on start/stop, and **automatic reset** when the followed user leaves (`userLeft`) or the session ends (`sessionEnded`).

---

## 5. Project Sharing, Incoming Dialogs & Explorer Integration

### 5.1 Outgoing Share (File-Ignore Tree & Invitation Description)
- **Collapsible checkbox tree** (Eclipse, IntelliJ, VS Code `SharePickerPanel`):
  - **Smart initial state:** ignored/excluded directories (e.g., `target/`, `build/`, `node_modules/`) start **collapsed** (`▸`); included top-level directories start **expanded** (`▾`).
  - Toolbar buttons: **`Expand All`**, **`Collapse All`**, **`Select All`**, **`Deselect All`**.
  - `indeterminate` checkbox state for partially deselected folders; `.git/` is never shown or shared.
  - Confirming persists **`.sarosignore`** and ensures `.sarosignore` is listed unanchored in **`.gitignore`**.
- **Invitation description** (identical format from Eclipse, IntelliJ, and VS Code/`saros.lsp`): lists each shared reference point with its name, file count, and decimal size (`< 1 KB`, `%.2f KB`, `%.2f MB`, `%.2f GB` — excluding `.gitignore`, `.sarosignore`, and `.git/`).
- **Immediate cancel notification:** canceling or closing any share/incoming dialog immediately sends `localCancel(..., CancelOption.NOTIFY_PEER)` and cleans up empty solo sessions.

### 5.2 Incoming Projects, Pre-Sync Resolution & Manual `MERGE`
- Identical table layout for **1 or N** incoming projects (`Project | Mode | Target`):
  - Project type detection (`GRADLE`, `MAVEN`, `JAVA`, `GENERIC`).
  - Workspace auto-matching: existing projects with the same name default cleanly to *Existing*.
  - **Clean project names:** `Target` in Eclipse (`LocalRepresentationSelectionPage`) never starts with `/` or `\`.
  - Collapsible **`Files to Synchronize`** tree for selective acceptance (persists `.sarosignore` on accept; pre-existing `.sarosignore` is loaded automatically, and missing files clear stale registry filters).
- **Pre-Sync conflict/divergence resolution & manual `MERGE` (`17.1.0`):**
  - When local and remote files diverge, all three IDEs open the Pre-Sync dialog (`PreSyncPlan`: `PULL`, `PUSH`, `EXCLUDE_LOCAL`, and `MERGE` — `PUSH`/`MERGE` available only with write access; `MERGE` restricted to non-binary files present on both sides; remote-open warning banner covers both `PUSH` and `MERGE`).
  - After negotiation succeeds with differing `MERGE` snapshots (`AbstractIncomingResourceNegotiation.getPendingMergeItems()`), each IDE opens its native manual merge workflow:
    - **IntelliJ:** native 3-way `DiffManager.showMerge(...)` via `PreSyncMergeRunner` (using `PreSyncMergeHelper.computeCommonBaseBytes`).
    - **Eclipse:** pure-SWT `PreSyncMergeDialog` (`TitleAreaDialog` + `SashForm`, zero `org.eclipse.compare` / zero new OSGi deps) with per-hunk `Local`/`Remote`/`Both` buttons and editable merged pane.
    - **VS Code / VSCodium:** CSP-safe `PreSyncMergePanel` (`0` inline `style="`, `textContent`-only, `saros/preSyncMergePrompt` / `saros/session/preSyncMergeApply`).
  - **Apply** writes and saves the merged content, resets Jupiter, broadcasts `FileActivity.created(...)`, and updates `LocalSyncStateStore`. **Cancel** (or closing the panel) keeps the transferred remote file and writes the unsynced local snapshot to `<filename>.backup` via `LocalBackupUtil.createLocalBackup(...)` (recorded in `.sarosignore` before disk write). Host-side `FileActivity.CREATED` overwrites cleanly without prompting when content differs (reloading open tabs/documents and resetting Jupiter).

### 5.3 Explorer Badges, Context Menus & Real-Time Filesystem Sync
- **Authoritative Explorer decorations** (no false `S` badge on ignored files; Eclipse/IntelliJ decorators, VS Code `SarosFileDecorationProvider` driven by `saros/session/resourceStates` & `saros/resourceStatesChanged` plus `.sarosignore`/`.gitignore` watchers and dual-case Windows drive-letter paths).
- **Unified context menu & session-wide `ShareSelectionActivity`:**
  - **`Add to Session`** and **`Remove from Session`** are **both visible** inside shared projects during an active session (hidden on `.sarosignore` itself, requiring write access to change).
  - The inapplicable action is **grayed out** (`enablement` / `<enabledWhen>` / `setEnabled`) rather than jumping in and out.
  - Changes propagate session-wide via `ShareSelectionActivity` / `ShareSelectionManager` (constructor-injected into platform filesystem consumers so `start()` never receives `null` while `SarosSession.starting == true`). When an included file already exists locally with different content, the user gets a modal **`Ok` / `Ok & Backup`** prompt (saving the displaced local file as an unsynced `<filename>.backup` via `LocalBackupUtil`).
- **Live filesystem sync with typed echo suppression & LF/CRLF normalization:**
  - File/folder create, delete (children recursively before `FolderDeletedActivity`), and rename (`MOVED` within the same reference point) propagate live (`saros/filesystem/files{Created,Deleted,Renamed}` in `saros.lsp`).
  - **2-second echo suppression** prevents ping-pong loops after incoming remote filesystem activities; `saros.lsp` tracks echoes per **`FsEchoKind`** (`CREATE`, `DELETE`, `WRITE`) in `LspEditorManager` so a remote `CREATED` echo never suppresses an immediate local delete.
  - **Internal LF normalization** in `DocumentBuffer` / `LocalDocumentModificationActivityDispatcher` (disk saves in VS Code restore original `\r\n` via `getDiskContent()`).

---

## 6. Unified Settings & Custom Notification Sounds

All three IDEs consolidate settings into **one single, frameless settings page** using clean section headings/separators (no bordered boxes; **no** custom MUC server controls):

| Group | Setting | Default | Live Effect |
|---|---|---|---|
| **Accounts** | Shared `~/.saros/config.dat` + per-IDE default | — | Add/edit/delete/default, automatic `mtime` reload |
| **Connection & Network** | Auto-Connect | `false` / IDE default | Connects default account on startup |
| | Force IBB Relay Transport | `true` (`lsp`) / configurable | Forces XMPP In-Band Bytestreams |
| **Personalization & Appearance** | Display Nickname (`LOCAL_NICKNAME`) | `""` -> `"Me"` | Immediate live refresh in session tree, chat & editors |
| | User Color (`#RRGGBB`) + Highlight Tint (`10..100%`) | Palette / `60%` | Broadcast via `color_hex`, live refresh |
| | Always use Saros color for editor selections | `false` | Enables/restores native selection coloring |
| | Show contribution highlights | `true` | Shows/hides remote edit tints live |
| **Session Behavior** | Instant session start preferred | `true` | Prefers instant session start when sharing |
| | Auto-stop empty session | **`prompt`** (`prompt` \| `always` \| `never`) | Controls behavior when the last remote peer leaves a hosted session |
| **Notifications & Sounds** | Enable popup notifications | `true` | Suppresses non-critical info popups *(errors and invites always show)* |
| | Enable sounds (Master) | `true` | Dynamically enables/mutes all 4 event rows |
| | **4 event toggles + custom sound files:** `Message sent`, `Message received`, `Contact online`, `Contact offline` | each `true`, file `""` (built-in `.wav`) | Pick `.wav`/`.aiff`/`.au` via **Browse...**, **Test/Preview** *(ignores mute!)*, **Reset**, safe fallback to built-in `.wav` |

- **Custom sound UI per IDE:**
  - Eclipse (`GeneralPreferencePage` + `SoundPlayer`): inline rows `[Text] [Browse...] [Test] [Reset]`.
  - IntelliJ (`SarosConfigurable` + `SoundPlayer`): inline rows `[JBTextField] [Browse...] [Test] [Reset]` using `FileChooser`.
  - VS Code (`package.json` + `saros.chooseCustomSound` + `saros/sound/preview` + `LspSoundPlayer`): 4 `saros.sound.file.*` settings with clickable `Browse & Preview...` links; `LspSoundPlayer` bundles the 4 built-in `.wav` files inside `saros.lsp.jar`, runs headless-safe on a daemon thread, and closes `Clip` handles safely.
- **Live UI refresh on nickname/color changes:**
  - Eclipse: `SessionContentProvider`, `SarosView`, and `ChatRoomsComposite` listen for `LOCAL_NICKNAME`, `REMOTE_NICKNAMES`, and `FAVORITE_SESSION_COLOR_HEX`.
  - IntelliJ: `SarosConfigurable.apply()` calls `SessionAndContactsTreeView.refreshAllOpenViews()` and `SarosChatToolWindowFactory.refreshAllOpenChatPanels()`.
  - VS Code: `onDidChangeConfiguration` + `saros/colorChanged` + `saros/sessionChanged` update `SessionContactsProvider` (`updateLocalAppearance`), `ChatViewProvider`, and `CollabEditorManager`.

---

## 7. Intentional IDE-Specific Differences (Compact Matrix)

| Aspect | Eclipse 2026-12 | IntelliJ IDEA 2026.3 | VS Code / VSCodium + `saros.lsp` |
|---|---|---|---|
| **Default view layout** | `SarosView` right (`ratio="0.75"`), `SarosChatView` bottom (`ratio="0.35"`), dynamic `CTabFolder` toolbar tint, `3px` themed chat separator | `Saros` `anchor="right" secondary="false"`, `Saros Chat` `anchor="right" secondary="true"` | `activitybar` container `saros` holding `saros.sessionContactsView` & `saros.chatView` |
| **Local selection color** | `AlwaysUseSarosSelectionColorManager` (`SelectionFillUp` + optional **`Override syntax highlighting`** for SWT readability) | `LocalSelectionHighlighterManager` via `EditorColorSchemeDelegate` (`INHERITED_COLOR_MARKER` restore) | `workbench.colorCustomizations` (`editor.selectionBackground` / `inactiveSelectionBackground`) with `globalState` backup & serialized queue |
| **Remote cursor pill** | `RemoteCursorStrategy` in `AnnotationPainter` (top layer, folded offset) | `SelectionAnnotation` + `RemoteCaretRenderer` | `CollabEditorManager` `TextEditorDecorationType` |
| **Remote file icons** | `IWorkbenchAdapter` / `EditorRegistry` + `IMAGE_CACHE` (`disposeExec`) | Async pooled `ReadAction` -> `IconUtil.getIcon(vf, Iconable.ICON_FLAG_VISIBILITY, project)` with `AllIcons.FileTypes.Text` fallback | `resourceUri` + `ThemeIcon.File` (uses active File Icon Theme) |
| **Multi-project / rebind** | Multiple Eclipse `IProject`s in workspace | `IntellijReferencePoint.rebindProject(...)` on project switch, `ProjectClosedHandler` | Multiple root folders in `LspWorkspace` (deduplicated by normalized path) |
| **Installation / hot-reload** | Versioned OSGi drop-in (`saros.eclipse_17.1.0.<ts>.jar`, reloads cleanly on restart) | **Dynamic Plugin Eligible** (typically toggles without IDE restart) | `.vsix` + `redhat.java`, Java 25 `saros.lsp.jar` over `--stdio` |
| **UI / safety model** | SWT thread dispatch via `SWTUtils.runSafeSWTAsync(log, ...)` | EDT vs. `FilesystemRunner.runReadAction(...)` (never call `dispatchActivity` under read lock) | Webview CSP: **`0` inline `style="`** attributes, `retainContextWhenHidden: true` on panels, `activitybar` container, `escapeHtml` on every `innerHTML`, `runAsync` in `SarosRpcService` (never blocks `saros-lsp-ui` / Smack) |
| **Custom sound picker** | SWT `FileDialog` inline in Preferences | IntelliJ `FileChooser` inline in Settings | `saros.chooseCustomSound` QuickPick + OS file picker + `saros/sound/preview` RPC |

---

## 8. Related Specifications

- [**CORE_CONCEPT.md**](CORE_CONCEPT.md) — Platform-neutral `saros.core` architecture (relay-only XMPP, `InfoManager`, `SessionInfoExchange`, `ShareSelectionFilter`, `ShareSelectionManager`, `NicknameDisambiguator`, `Negotiation`, `UserInformationHandler`)
- [**SYNC_CONCEPT.md**](SYNC_CONCEPT.md) — Unified 3-way Pre-Sync & manual `MERGE` workflow (implemented in `17.1.0` for P2P; server offline sync planned)
- [**../server/CONCEPT.md**](../server/CONCEPT.md) — Planned headless Standalone Saros Host Server (roles, ACLs, audit log with `BigInteger` `(eventId, auditGeneration)`, snapshots/rollback, Pterodactyl CLI)
