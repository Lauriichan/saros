# Concept: Standalone Saros Host Server

> Agreed target specification for the headless Standalone Saros Host Server (including the consistent `SERVER_*` / `PROJECT_*` role system, 1-session-per-project isolation, visibility, ACLs, `.gitignore` generation & Git interoperability, audit log, snapshots & rollback, XMPP protocol, Pterodactyl operations, and client UX for Eclipse, IntelliJ & VS Code / VSCodium).

## Contents
1. [Core Architecture & How It Works](#1-core-architecture--how-it-works)
2. [Two-Level Role System](#2-two-level-role-system)
3. [Project Visibility (`visibility`), `defaultAccess` & Ban Behavior](#3-project-visibility-visibility-defaultaccess--ban-behavior)
4. [Core Workflows in Detail](#4-core-workflows-in-detail) *(including [4.5 `.gitignore` Generation & Git Interoperability](#45-gitignore-generation--git-interoperability), [4.6 Audit Log, Snapshots & Rollback](#46-audit-log-snapshots--rollback) & [4.7 Offline Changes & Resynchronization (Server Responsibilities)](#47-offline-changes--resynchronization-server-responsibilities))*
5. [UI Overview (Unified Across Eclipse, IntelliJ & VS Code)](#5-ui-overview-unified-across-eclipse-intellij--vs-code)
6. [Data Format & Server Persistence](#6-data-format--server-persistence)
7. [XMPP Control Protocol (`saros:server:admin:1`) & Security](#7-xmpp-control-protocol-sarosserveradmin1--security)
8. [Pterodactyl Operations & Interactive Server Console (CLI)](#8-pterodactyl-operations--interactive-server-console-cli)
9. [Operations & Implementation Phases](#9-operations--implementation-phases)

---

## 1. Core Architecture & How It Works

- **Standalone headless server (`saros-server.jar`):** Runs continuously (e.g., in **Pterodactyl**, as a Docker container, or as a `systemd` service) on its own XMPP account (e.g., `saros-host@example.org`). Initial provisioning and configuration of the server JID and `SERVER_OWNER` JID(s) happen explicitly through the startup **CLI setup process** ([8.1.1](#811-interactive-cli-setup-process-startup-setup-gate)) — there is no implicit first-contact `SERVER_OWNER`.
- **Canonical session host:** Technically, the server is **always** the Saros session host (it owns Jupiter/OT conflict resolution) and persists all hosted projects permanently on disk. When all users go offline, projects and changes remain intact and can be rejoined immediately.
- **UUID-based projects instead of name collisions:**
  - Every project is assigned a unique **server project ID (UUID)** (e.g., `7f3c9a2e-...`).
  - The human-readable project name (`displayName`, e.g., `my-app`) is pure metadata. Multiple users can independently host projects with the same name without conflict, projects can be renamed safely later, and clients may choose any local folder name when joining.
- **1-session-per-project architecture on the server (`Map<UUID, ProjectSession>`):**
  - The server hosts an arbitrary number of projects simultaneously by multiplexing **one isolated `ProjectSession` (`sessionID = projectId`) per active project UUID** over its single XMPP connection.
  - Each `ProjectSession` has its own participant list, its own session chat, and its own Jupiter/OT context — strict isolation with no cross-contamination of files, editor events, or activities between projects.
- **1-active-session rule in the IDEs:**
  - Eclipse, IntelliJ, and VS Code continue to maintain **at most one active Saros session at a time**. If a user wants to join a different server project while a session is already running, the IDE prompts briefly to confirm leaving the current session and switching.
- **Explicit non-goal (no direct Git remote integration for now):** The server intentionally does **not** perform direct `git pull`, `git push`, or `git clone` operations against external remotes (such as GitHub/GitLab). Versioning and rollback on the server are instead handled by a lightweight **audit log + internal snapshots** ([4.6](#46-audit-log-snapshots--rollback)); clients continue using their own local `.git/` ([4.5](#45-gitignore-generation--git-interoperability)).

---

## 2. Two-Level Role System

### 2.1 Level 1 – Server Roles (`server-acl.json`)

Determine what an XMPP user is **fundamentally allowed to do on this server**. All server roles consistently carry the **`SERVER_`** prefix.

| Server Role | Create new projects | Assign server roles | Moderate / delete other users' projects | Change `defaultServerRole` | See & join/request `PUBLIC` projects in browser |
|---|---|---|---|---|---|
| **`SERVER_OWNER`** *(multiple only via console)* | Yes | **Only roles `< SERVER_OWNER`** *(cannot grant/modify `SERVER_OWNER`)* | Yes | **Yes** (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`) | Yes |
| **`SERVER_ADMIN`** | Yes | **Only roles `< SERVER_ADMIN`** (`SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED` — no `SERVER_ADMIN`/`SERVER_OWNER`) | Yes | No | Yes |
| **`SERVER_USER`** | **Yes** *(becomes `PROJECT_OWNER`)* | No | No | No | Yes |
| **`SERVER_GUEST`** *(initial default)* | No | No | No | No | Yes |
| **`SERVER_BANNED`** | No | No | No | No | **No** *(completely blocked)* |

- **Owner provisioning via CLI setup (no first-claim!):**
  - There is explicitly **no** implicit "first contact becomes `SERVER_OWNER`" rule (completely eliminating first-contact hijacking race conditions).
  - Instead, **on every startup**, the server checks whether setup is complete (`server-config.json` with `setupComplete: true`, valid server XMPP JID + credentials, and at least one `SERVER_OWNER` in `server-acl.json`). If not, the **CLI setup process** ([8.1.1](#811-interactive-cli-setup-process-startup-setup-gate)) starts automatically — or auto-bootstraps via ENV/CLI (`SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD`, `SAROS_SERVER_OWNER`, comma-separated for multiple `SERVER_OWNER`s) — before any XMPP connection is established.
- **Multiple `SERVER_OWNER`s — manageable exclusively via console:**
  - `server-acl.json` supports **multiple** `SERVER_OWNER` JIDs (via `SAROS_SERVER_OWNER=a@x,b@x` or via console `role set <jid> SERVER_OWNER`).
  - When removing or demoting a `SERVER_OWNER` via the console, **at least one `SERVER_OWNER`** must always remain (otherwise the console rejects the change with a warning).
  - **Universal `< R` hierarchy invariant (XMPP / IDE):** Any actor with role `R` may only assign target roles **`targetRole < R`** and may only modify, demote, or ban users whose current role satisfies **`targetCurrentRole < R`**:
    - **`CONSOLE`:** manages all server roles (`SERVER_OWNER`, `SERVER_ADMIN`, `SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`; at least one `SERVER_OWNER` must remain).
    - **`SERVER_OWNER` (via XMPP/IDE):** may only assign roles **`< SERVER_OWNER`** (`SERVER_ADMIN`, `SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`) to users with role **`< SERVER_OWNER`** — never grant `SERVER_OWNER` or modify other `SERVER_OWNER`s.
    - **`SERVER_ADMIN` (via XMPP/IDE):** may only assign roles **`< SERVER_ADMIN`** (`SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`) to users with role **`< SERVER_ADMIN`** — cannot grant `SERVER_ADMIN` (or `SERVER_OWNER`), and cannot demote or ban other `SERVER_ADMIN`s or `SERVER_OWNER`s.
- **Default server role (`defaultServerRole`):**
  - A **`SERVER_OWNER`** can specify at any time (and via config/ENV/console) which role unknown / newly arriving users automatically receive:
    - **`SERVER_USER`** (anyone may create their own projects),
    - **`SERVER_GUEST`** *(initial default: may only join/request access, cannot create own projects)*,
    - **`SERVER_BANNED`** *(strict server whitelist mode: new users are rejected until enabled by a `SERVER_OWNER`/`SERVER_ADMIN`)*.
- **Management from Contacts:** `SERVER_OWNER` and `SERVER_ADMIN` can assign/change server roles strictly below their own role both in the ***Manage Server Roles…*** dialog (on the server node) and directly by right-clicking a contact in **`Contacts`** (`SERVER_OWNER` never appears as a selectable option; `SERVER_ADMIN` sees only `SERVER_USER`/`SERVER_GUEST`/`SERVER_BANNED` and cannot modify `SERVER_OWNER` or other `SERVER_ADMIN` entries).

---

### 2.2 Level 2 – Project Roles (`projects/<uuid>/acl.json`)

Apply **per individual project (UUID)** and govern access to that project. All project roles consistently carry the **`PROJECT_`** prefix.

| Project Role | Read & Follow | Edit *(enforced server-side)* | Invite / Kick (`PROJECT_MEMBER`/`PROJECT_VIEWER`) & **Pending Requests (`Approve`/`Deny`)** | **Ban / Unban** (`< callerRole`) | Audit Log, Snapshots & Rollback | Project Settings (`displayName`, `visibility`, `defaultAccess`) & roles `< callerRole` | *Transfer Ownership* & **Delete Project** |
|---|---|---|---|---|---|---|---|
| **`PROJECT_OWNER`** *(exactly 1)* | Yes | Yes | Yes | Yes *(`< PROJECT_OWNER`)* | **Full** *(single-file & full rollback)* | Yes *(`< PROJECT_OWNER`)* | **Yes** *(sole owner)* |
| **`PROJECT_ADMIN`** | Yes | Yes | Yes | Yes *(`< PROJECT_ADMIN`)* | **Full** *(single-file & full rollback)* | **Yes** *(`< PROJECT_ADMIN`)* | **No** |
| **`PROJECT_MAINTAINER`** | Yes | Yes | **Yes** *(`Approve`/`Deny` only)* | **No** *(`PROJECT_ADMIN`+)* | Read, Manual Snapshot & **Single-file rollback** | No *(roles `< PROJECT_MAINTAINER` without ban)* | No |
| **`PROJECT_MEMBER`** | Yes | **Yes** | No | No | No | No | No |
| **`PROJECT_VIEWER`** | **Yes** | No *(blocked server-side)* | No | No | No | No | No |
| **`PROJECT_BANNED`** | No | No | No | No | No | No | **Blocked** *(even overrides `PUBLIC` + `defaultAccess`!)* |

- **Exactly one `PROJECT_OWNER` & ownership transfer:**
  - Every project has **exactly one `PROJECT_OWNER`** at all times.
  - The **`PROJECT_OWNER`** can transfer ownership directly in the IDE via an explicit ***Transfer Ownership…*** action (with a confirmation dialog; XMPP command `TRANSFER_PROJECT_OWNERSHIP`): the target becomes the sole **`PROJECT_OWNER`**, and the previous **`PROJECT_OWNER`** is automatically demoted to **`PROJECT_ADMIN`**.
  - The local server console (`projects role <projectId> <jid> PROJECT_OWNER`) performs the exact same atomic ownership transfer (previous `PROJECT_OWNER` → `PROJECT_ADMIN`), so `0` or `> 1` `PROJECT_OWNER`s can never occur.
- **Protection rules (universal `< R` invariant):**
  - For normal role changes (`SET_PROJECT_ROLE` / `REMOVE_PROJECT_MEMBER` / `BAN_PROJECT_MEMBER`) via XMPP / IDE, **`targetRole < callerRole && targetCurrentRole < callerRole`** is strictly enforced:
    - **`PROJECT_OWNER`:** grants/changes/bans only roles **`< PROJECT_OWNER`** (`PROJECT_ADMIN`, `PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`, `PROJECT_BANNED`). Ownership changes happen exclusively via `TRANSFER_PROJECT_OWNERSHIP` (or the console).
    - **`PROJECT_ADMIN`:** grants/changes/bans only roles **`< PROJECT_ADMIN`** (`PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`, `PROJECT_BANNED`); cannot grant/ban/change `PROJECT_ADMIN` or `PROJECT_OWNER`, and cannot delete the project.
    - **`PROJECT_MAINTAINER`:** may only invite, kick, assign `PROJECT_MEMBER`/`PROJECT_VIEWER`, and approve (`Approve`) or deny (`Deny`) pending requests. **No banning/unbanning** (`BAN_PROJECT_MEMBER` requires `PROJECT_ADMIN`+).
  - **`SERVER_OWNER` / `SERVER_ADMIN`** retain server-wide moderation rights (emergency management/deletion of orphaned projects).

---

## 3. Project Visibility (`visibility`), `defaultAccess` & Ban Behavior

Every project has two cleanly separated settings chosen on creation and later editable by `PROJECT_OWNER` / `PROJECT_ADMIN`:

### 3.1 `visibility`
- **`PRIVATE` *(default)*:**
  - Completely invisible to non-members (neither in the tree nor in the project browser).
  - Joining is possible solely via direct invitation from a `PROJECT_MAINTAINER` / `PROJECT_ADMIN` / `PROJECT_OWNER`.
  - Exception: `SERVER_OWNER` / `SERVER_ADMIN` can optionally enable an admin filter (*"Show all projects"*) in the project browser.
- **`PUBLIC`:**
  - Visible to all non-server-banned users in the **"Browse Server Projects…"** dialog — **not** in the Saros tree (until they become a member).

### 3.2 `defaultAccess` (Non-Member Access to a `PUBLIC` Project)
On creation (and in the ACL dialog), the creator / `PROJECT_ADMIN` / `PROJECT_OWNER` chooses:
1. **`DENIED` *(default for `PRIVATE`, optional for `PUBLIC`)*:** Visible in the browser for `PUBLIC` projects, but joinable only by invitation (*invite-only*).
2. **`REQUEST`:** Visible in the browser with a ***Request Access…*** button. The requester explicitly chooses the desired role (**`PROJECT_VIEWER`** or **`PROJECT_MEMBER`**) and can attach an optional **message (`note`)**.
3. **`PROJECT_VIEWER` (default role):** Any non-banned server user can join directly from the browser in 1 click as **`PROJECT_VIEWER`** (becoming a member with `PROJECT_VIEWER`).
4. **`PROJECT_MEMBER` (default role):** Any non-banned server user can join directly from the browser in 1 click as **`PROJECT_MEMBER`** (write access).

*(For `PRIVATE` projects, `defaultAccess` is automatically `DENIED`.)*

### 3.3 Behavior for `PROJECT_BANNED` & Pending-Request Cleanup
- When a user is recorded as **`PROJECT_BANNED`** on a **`PUBLIC`** project (optionally with a short `reason`):
  - The project does **not** appear in their `Servers` tree (if they were currently in the `ProjectSession`, they are removed immediately).
  - **The project remains visible in the "Browse Server Projects…" dialog**, clearly showing a **`Banned`** status indicator *(with the optional reason in a tooltip/detail)* — the *Join* and *Request Access* actions are disabled.
  - Once the ban is lifted by a **`PROJECT_ADMIN`** or **`PROJECT_OWNER`** (`targetCurrentRole < callerRole`), the status disappears immediately.
- **Automatic cleanup & server-side ban guard:**
  - When a user is banned or added directly to `members`, the server automatically removes any open `pendingRequest` entry for that JID.
  - `REQUEST_PROJECT_ACCESS` strictly rejects requests from `PROJECT_BANNED` and `SERVER_BANNED` users server-side with **`FORBIDDEN`**.
- When a user is `PROJECT_BANNED` on a **`PRIVATE`** project: the project disappears from the tree and remains invisible; any join attempt is rejected.
- When a user is **server-wide `SERVER_BANNED`**: all access to the server browser, project lists, and sessions is rejected.

---

## 4. Core Workflows in Detail

### 4.1 Adding & Connecting a Server
1. The user adds the server account normally via **Add Contact**.
2. The server accepts the request (unless the sender is `SERVER_BANNED` or blocked by `defaultServerRole`). Every `SERVER_OWNER` configured during CLI setup already holds the **`SERVER_OWNER`** role from first contact; all other unknown contacts receive `defaultServerRole` (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`).
3. The server advertises its capabilities via `InfoManager` (`server_role=standalone_host`, `server_proto_version=1`).
4. Saros automatically recognizes it as a standalone server, places it in the dedicated **`Servers`** section (instead of regular contacts), and automatically calls **`LIST_MY_PROJECTS`** upon connection.

### 4.2 Hosting a New Project on the Server (*Host New Project…*)
Available for server roles `SERVER_USER`, `SERVER_ADMIN`, `SERVER_OWNER`:
1. Right-click the server node → ***Host New Project…***.
2. Dialog (unified across Eclipse, IntelliJ & VS Code):
   - Select **local project** + **display name** (`displayName`, pre-filled with the folder name)
   - **File-ignore dialog** (checkbox tree including existing root & nested `.gitignore` and `.sarosignore` files; common IDE/build artifacts are detected and unchecked by default)
   - **Checkbox *(enabled by default)*:** *"Save excluded entries to `.gitignore` (recommended)"* — see [4.5 `.gitignore` Generation & Git Interoperability](#45-gitignore-generation--git-interoperability) for details and Git-tracked protection
   - **Visibility:** `Private` *(default)* or `Public`
   - **Default Access (when `Public`):** `REQUEST`, `PROJECT_VIEWER`, `PROJECT_MEMBER`, or `DENIED` (Invite-Only)
   - **Initial members (optional):** add contacts directly with a role (`PROJECT_ADMIN`, `PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`)
3. If the option is checked, the client creates/updates `.gitignore` (non-destructively with a managed block + unanchored `.sarosignore`) and sends `CREATE_PROJECT` → the server checks the caller's server role (`>= SERVER_USER`), generates a new **UUID**, creates `projects/<uuid>/` (`state=UPLOADING`, creator = sole `PROJECT_OWNER`, initial ACL) and the isolated `ProjectSession` (`sessionID = projectId`), and invites the creator → the client uploads files including `.gitignore` (enforced server-side via `GitIgnoreMatcher` and size/file-count limits) → the server sets `state=ACTIVE` and invites any selected initial members.

### 4.3 Discovering Other Projects & Requesting Access (*Browse Server Projects…*)
1. Right-click the server node → ***Browse Server Projects…***.
2. Displays a searchable, paginated table (`limit`/`cursor`) of all visible `PUBLIC` projects (non-member projects **never** appear directly in the tree):
   - Columns: **Project Name**, **Owner**, **Online / Members**, **Access** (`Open (Member)` / `Open (Viewer)` / `Request Access` / `Invite Only` / **`Banned`**), and **Action**.
   - When `defaultAccess = PROJECT_VIEWER` or `PROJECT_MEMBER`: ***Join*** button → joins directly (prompting if another IDE session is active) and adds the project to the user's `Servers` tree immediately.
   - When `defaultAccess = REQUEST`: ***Request Access…*** button → sub-dialog with:
     - **Requested role:** **`PROJECT_VIEWER`** or **`PROJECT_MEMBER`**
     - **Message (optional):** free-text field
     - The server verifies the caller is neither `SERVER_BANNED` nor `PROJECT_BANNED` (otherwise `FORBIDDEN`), stores the request in `pendingRequests[]`, and pushes a live notification to all online `PROJECT_MAINTAINER`s, `PROJECT_ADMIN`s, and the `PROJECT_OWNER` of that project.
   - When `PROJECT_BANNED`: clear **`Banned`** status (with optional reason), no *Join*/*Request* buttons.
   - When a request is already pending: status **`Request pending (Member/Viewer)`** (+ *Cancel Request* button).

### 4.4 Reviewing Requests & Managing Permissions (`PROJECT_MAINTAINER`+)
Accessible via:
- Right-click the project in the **`Servers`** tree → ***Manage Project Access (ACL)…***, **or**
- during an active session: right-click the **server contact in the session** → ***Manage Project Access (ACL)…*** / ***Pending Requests (N)…***.

The unified dialog displays controls unlocked according to the caller's role:
- **Header:** Project dropdown (when the user is `PROJECT_MAINTAINER`+ on multiple projects) + project settings (`Display Name`, `Visibility`, `Default Access` — editable by `PROJECT_ADMIN` & `PROJECT_OWNER`) + ***Transfer Ownership…*** button (**`PROJECT_OWNER`** only, with confirmation dialog: target becomes sole `PROJECT_OWNER`, previous `PROJECT_OWNER` is automatically demoted to `PROJECT_ADMIN`).
- **"Members" tab:**
  - Paginated list of all recorded users (`JID`, `Role` dropdown, `Added by / at`, actions `Invite Now` / `Kick` / `Remove`, plus **`Ban` / `Unban` exclusively for `PROJECT_ADMIN`+**, never for `PROJECT_MAINTAINER`!).
  - Inline row to add a contact/JID with a desired role (automatically clears any open `pendingRequests` for the same JID).
  - The dropdown shows only roles **strictly below** the caller's role (`targetRole < callerRole`; `PROJECT_MAINTAINER`: `PROJECT_MEMBER`/`PROJECT_VIEWER`; `PROJECT_ADMIN`: `PROJECT_MAINTAINER`/`PROJECT_MEMBER`/`PROJECT_VIEWER`; `PROJECT_OWNER`: `PROJECT_ADMIN`/`PROJECT_MAINTAINER`/`PROJECT_MEMBER`/`PROJECT_VIEWER` — no `PROJECT_OWNER` in the dropdown; ownership changes go exclusively through ***Transfer Ownership…*** or the console). Rows with `targetCurrentRole >= callerRole` are read-only.
- **"Pending Requests" tab** *(for `PROJECT_MAINTAINER`, `PROJECT_ADMIN`, `PROJECT_OWNER`)*:
  - Displays per request: **JID**, **requested role (`PROJECT_MEMBER` / `PROJECT_VIEWER`)**, **message (`note`)**, **timestamp**.
  - Per-row actions: **`Approve (Requested)`**, **`Approve as Member`**, **`Approve as Viewer`**, **`Deny`** *(plus **`Ban`** exclusively for `PROJECT_ADMIN` / `PROJECT_OWNER`, never for `PROJECT_MAINTAINER`!)*.
  - Approving or banning automatically removes the `pendingRequest`; on approval the user is immediately added to `members`, receives a notification (and optionally a direct session invite), and the project appears in their `Servers` tree.
- **Immediate live effect in active sessions:**
  - `PROJECT_MEMBER → PROJECT_VIEWER`: the server immediately revokes `WRITE_ACCESS` and discards further edits.
  - `Remove` / `PROJECT_BANNED`: the server immediately kicks the user out of the `ProjectSession` and removes the project from their `Servers` tree.

### 4.5 `.gitignore` Generation & Git Interoperability

> **Scope note:** Direct server-side Git remote integration (`git pull` / `git push` / `git clone` against GitHub, GitLab, etc.) is **intentionally excluded from this specification for now**. Clients continue working independently with their local `.git/`, while `.gitignore` is shared project-wide and enforced server-side; traceable history and rollbacks on the server are provided by the internal audit log & snapshot system ([4.6](#46-audit-log-snapshots--rollback)).

To ensure Eclipse, IntelliJ, and VS Code share the same ignore baseline on initial share and subsequent joins — without damaging existing Git repositories — Saros cleanly separates project-wide rules (`.gitignore`) from local/personal rules (`.sarosignore`):

#### Comparison: `.gitignore` vs. `.sarosignore` vs. `.git/`
| Artifact | Scope | Synced with server & peers? | Honored by Git? | Purpose |
|---|---|---|---|---|
| **`.gitignore`** *(root & subdirectories)* | Project-wide | **Yes** | **Yes** | Shared baseline for build/IDE artifacts & paths unchecked by the creator during initial share |
| **`.sarosignore`** *(root & subdirectories)* | Strictly local per IDE | **No** *(hard-excluded)* | Always ignored via `.gitignore` | Personal/local exclusions (e.g., locally tracked files, individual overrides) |
| **`.git/`** | Strictly local per workspace | **No** *(hard-blocked)* | Git internals | Independent branches, commits, staging areas & credentials with no repo corruption |

#### 1. Initial-Share File-Ignore Dialog → Create / Merge `.gitignore`
- When hosting a new project on the server, the file-ignore dialog automatically detects typical IDE and build artifacts (e.g., `.idea/`, `.classpath`, `.project`, `.settings/`, `.vscode/`, `target/`, `build/`, `node_modules/`, `.gradle/`) and starts them unchecked — along with any paths already ignored by Git.
- **Option enabled by default:** *"Save excluded entries to `.gitignore` (recommended)"*.
  - Upon confirmation, the client writes/updates the root `.gitignore` and syncs it as a regular project file to the server. Every IDE joining later (Eclipse, IntelliJ, VS Code) automatically inherits the exact same ignore configuration and cannot accidentally upload excluded directories.
- **Local alternative:** Individual unchecked paths can be explicitly marked *"Exclude locally only (`.sarosignore`)"* if they should not be placed in `.gitignore` (e.g., files already tracked by Git).

#### 2. Non-Destructive Merging & Managed Block
- An existing `.gitignore` is **never overwritten**. All existing comments, rules, ordering, and line endings (`LF` vs. `CRLF`) are preserved.
- Before writing, `GitIgnoreMatcher` checks which unchecked paths are already covered by existing rules (including nested `.gitignore` files) — redundant duplicates are skipped.
- New entries are appended/maintained exclusively inside a clearly delimited, idempotently updatable block (including the unanchored `.sarosignore` entry so nested `.sarosignore` files remain ignored by Git as well):
  ```gitignore
  # >>> Saros Server Ignore >>>
  .sarosignore
  .idea/
  .classpath
  .project
  .settings/
  .vscode/
  build/
  target/
  node_modules/
  .gradle/
  # <<< Saros Server Ignore <<<
  ```
- Resulting Git diffs stay minimal, deterministic, and easy to review.

#### 3. Awareness of Nested `.gitignore` Files
- When building the initial file-ignore tree, the client evaluates both the root `.gitignore` and nested `<subDir>/.gitignore` files.
- Files already excluded by a nested `.gitignore` start unchecked in the dialog and do not generate redundant duplicate entries in the root `.gitignore`.

#### 4. Safe Handling of Already Git-Tracked Files
- Git does **not** ignore files that are already committed/tracked in the repository unless `git rm --cached <path>` is run.
- If the user unchecks a file in the initial-share dialog that is already tracked by Git, the UI shows a brief warning and offers *"Exclude locally only (`.sarosignore`)"* by default (rather than ineffectively bloating `.gitignore` or creating surprising Git diffs).

#### 5. Git Operations During an Active Session
- Because `.git/` remains hard-excluded, `git pull`, `git checkout`, `git switch`, and `git stash` run completely isolated locally with no risk to other participants' branch state, index, or credentials.
- Working-tree files changed by those Git operations propagate like normal Saros activities (`FileActivity` / `FolderActivity`); `.gitignore` prevents newly generated build/IDE artifacts from leaking onto the server.

#### 6. Server-Side Enforcement (`GitIgnoreMatcher`)
- The Standalone Host Server evaluates the project-wide `.gitignore` (root & subdirectories via the shared `core` `GitIgnoreMatcher`) both during initial upload/archive import and on all incoming `FileActivity`/`Folder*Activity` messages.
- Ignored paths (plus `.git/` and `.sarosignore`) are **hard-dropped on the server**, so even misconfigured or outdated clients (Eclipse, IntelliJ, or VS Code) cannot upload unwanted files or IDE metadata.

### 4.6 Audit Log, Snapshots & Rollback

Rather than complex direct Git remote integration, the standalone server records all relevant actions in a searchable **audit log** and automatically creates **snapshots**, so unwanted changes can be inspected, diffed, and rolled back at any time.

#### 1. Server Configuration (`<SAROS_DATA_DIR>/server-config.json` — strictly local!)
Controls retention periods, rotation limits, snapshot intervals, and resource limits. **`server-config.json` is managed exclusively locally via config file, ENV/CLI flags, and the local server console (`config get` / `config set` / `reload`) — never via XMPP or the IDEs!**

| Setting | Default | Meaning |
|---|---|---|
| `auditLogRetentionDays` | `30` | Retention period for audit entries in days (`0` = unlimited) |
| `auditLogMaxEntriesPerProject` | `10000` | Maximum number of entries per project audit log (oldest rotated out) |
| `snapshotsEnabled` | `true` | Enable/disable automatic snapshots |
| `snapshotIdleTimeoutSeconds` | `300` *(5 min)* | Inactivity window after the last change before creating a snapshot when `pendingChanges == true` |
| `snapshotOnAllClientsDisconnected` | `true` | Take an immediate snapshot when the last client leaves if `pendingChanges == true` (cancels active idle timer) |
| `snapshotMaxCountPerProject` | `50` | Maximum number of automatic snapshots per project (`pinned`/manual snapshots may be exempt) |
| `snapshotRetentionDays` | `30` | Retention period for automatic snapshots in days (`0` = unlimited) |
| `maxFileSizeBytes` | `10485760` *(10 MB)* | Maximum size per single uploaded/synced file |
| `maxProjectSizeBytes` | `262144000` *(250 MB)* | Maximum total size per hosted project (`content/`) |
| `maxFilesPerProject` | `20000` | Maximum file count per hosted project |

```json
{
  "schemaVersion": 1,
  "setupComplete": true,
  "xmpp": {
    "jid": "saros-host@example.org",
    "host": null,
    "port": 5222,
    "forceIbb": false
  },
  "auditLogRetentionDays": 30,
  "auditLogMaxEntriesPerProject": 10000,
  "snapshotsEnabled": true,
  "snapshotIdleTimeoutSeconds": 300,
  "snapshotOnAllClientsDisconnected": true,
  "snapshotMaxCountPerProject": 50,
  "snapshotRetentionDays": 30,
  "maxFileSizeBytes": 10485760,
  "maxProjectSizeBytes": 262144000,
  "maxFilesPerProject": 20000
}
```
*(The XMPP password is stored separately in `server-credentials.json` with file permissions `600`, or supplied via `SAROS_XMPP_PASSWORD`.)*

#### 2. Continuous Audit Log (`projects/<uuid>/audit.jsonl`, `audit-meta.json` & `server-audit.jsonl`)
- **Format & unbounded monotonic IDs (`BigInteger`):** Append-only **JSON Lines**. **Every entry** in a project audit log carries an **unbounded monotonically increasing unsigned integer (`eventId`, `java.math.BigInteger`, starting at `1`, `0` = empty before the first entry)** and an **`auditGeneration`** (timeline generation counter, `java.math.BigInteger`, starting at `1`, persisted in `projects/<uuid>/audit-meta.json` — explicitly **not** a Unix timestamp!). Both are serialized in JSON **as decimal strings** (preventing precision loss in JavaScript / VS Code beyond `Number.MAX_SAFE_INTEGER = 2^53 - 1`), and rendered cleanly in UI/CLI as **`#1`, `#2`, `#42`, …**:
  ```json
  { "eventId": "42", "auditGeneration": "1", "timestamp": "2026-12-30T15:21:04Z", "actorJid": "alice@example.org", "actorName": "Alice", "action": "FILE_EDITED", "targetPath": "src/App.java", "details": { "linesChanged": 4 } }
  ```
- **Continuous across snapshots:** During normal edits, `currentGeneration` stays constant and `eventId` increments monotonically (`lastEventId + 1`). Creating a snapshot **never** splits or clears `audit.jsonl`.
- **Project audit log (`projects/<uuid>/audit.jsonl`):**
  - File/folder events: **`FILE_EDITED`** *(debounced/aggregated per user+file window so individual keystrokes do not flood the log)*, `FILE_CREATED`, `FILE_DELETED`, `FILE_MOVED`, `FOLDER_CREATED`, `FOLDER_DELETED`.
  - Session, ACL & snapshot events: `SESSION_JOINED`, `SESSION_LEFT`, `ROLE_CHANGED`, `USER_BANNED`, `ACCESS_REQUEST_APPROVED`, `ACCESS_REQUEST_DENIED`, `VISIBILITY_CHANGED`, `OWNERSHIP_TRANSFERRED`, `SNAPSHOT_CREATED`, `SNAPSHOT_RESTORED` *(for single-file rollbacks)*.
- **Server audit log (`server-audit.jsonl`):** Server-wide role, ban, `defaultServerRole`, config (`CONSOLE`), and project create/delete actions; also immutably records every `SNAPSHOT_RESTORED` (including `rewound` / `resetToSnapshotId`, target `eventId`/`auditGeneration`, and `PRE_ROLLBACK` ID).
- **Timestamp format (ISO-8601 UTC, no Unix timestamps):** All date and time fields (`timestamp`, `createdAt`, `updatedAt`, `requestedAt`, `grantedAt`, etc.) across the server and protocol are stored exclusively as **ISO-8601 UTC DateTime strings** (`java.time.Instant`, e.g., `"2026-12-30T14:25:00Z"`) — never numeric Unix epoch integers, eliminating 32-/64-bit overflows and JavaScript precision issues.
- **Rotation & retention:** Periodic pruning automatically removes entries older than `auditLogRetentionDays` or exceeding `auditLogMaxEntriesPerProject`.

#### 3. Snapshot Store (`projects/<uuid>/snapshots.git` via JGit) & `(auditEventId, auditGeneration)` Linkage
- **Pure Java & invisible to clients:** Per project, the server maintains an internal **JGit** store with a separate `gitDir` (`projects/<uuid>/snapshots.git`) operating against `projects/<uuid>/content/`.
  - There is **never** a `.git/` directory inside `content/` (nothing is synced to clients and local client repositories remain untouched).
  - No external `git` binary dependency; automatic delta compression, content integrity, fast diffs, and selective file rollback out of the box.
- **Collision-safe snapshot ↔ audit log linkage (`auditEventId` + `auditGeneration`):**
  - Each snapshot stores in its metadata (commit trailer + `snapshots.json` index) **both `auditEventId`** (decimal string, e.g., `"42"`) **and `auditGeneration`** (e.g., `"1"`) of the most recent entry written to `audit.jsonl` at snapshot creation time:
    ```json
    { "snapshotId": "snap-7", "trigger": "IDLE_TIMEOUT", "auditEventId": "42", "auditGeneration": "1", "pinned": false }
    ```
  - Because of `auditGeneration`, numbers reused later (`#43, #44, …` after a rewind or after a reset to `snapshot.auditEventId`) are guaranteed distinct from discarded entries — false matches are impossible.
  - In the UI, snapshot markers are highlighted directly on the audit-log timeline, allowing bidirectional navigation between snapshots and exact audit entries.
- **Two-step diff (XMPP stanza safety):**
  - `diffSnapshot` / `previewRollback` first returns only the **changed file list + statistics** (`added` / `modified` / `deleted`, `linesAdded` / `linesRemoved`, `binary: boolean`) plus audit metadata (`auditEventId`, `auditGeneration`, `auditMatchFound`, `auditLogWillReset`, `entriesToRewind`).
  - Individual text diffs are fetched lazily on file click via `path` — **capped at 32 KB per IQ** (with a `truncated: true` flag for very large files), reliably respecting stanza limits across standard XMPP servers (Prosody/ejabberd/Openfire).
- **Snapshot triggers:**
  1. **`INITIAL_SHARE`:** Baseline snapshot immediately after completing the initial project upload.
  2. **`IDLE_TIMEOUT`:** When `pendingChanges == true` and no edits/filesystem changes arrived for `snapshotIdleTimeoutSeconds` (lists all Saros users who contributed since the previous snapshot as authors).
  3. **`ALL_CLIENTS_DISCONNECTED`:** Immediately when the last client leaves the `ProjectSession` **and** `pendingChanges == true` (sets `pendingChanges = false` and cancels any running idle timer).
  4. **`PRE_ROLLBACK`:** Automatic safety snapshot immediately before every rollback (records its own pre-rollback `(auditEventId, auditGeneration)`) — allowing even an accidental rollback to be undone.
  5. **`PRE_LOCAL_SYNC`:** Automatic safety snapshot immediately before applying a client's offline sync `PUSH` batch ([4.7](#47-offline-changes--resynchronization-server-responsibilities)), allowing accidental offline pushes to be reverted in 1 click.
  6. **`MANUAL`:** Requested by `PROJECT_MAINTAINER`+ with an optional note (`note`) and optional `pinned` flag (exempt from automatic retention pruning).
- **Retention:** Periodic pruning removes old unpinned snapshots according to `snapshotMaxCountPerProject` and `snapshotRetentionDays`.

#### 4. Live-Session-Safe Rollback, Per-Project Lock, Audit-Log Rewind & Reset Warning
- **Permissions:**
  - View audit log, snapshots & diffs: **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - Create manual snapshot: **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - **Single-file rollback:** **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - **Full-project rollback:** **`PROJECT_ADMIN`**, **`PROJECT_OWNER`** (plus `SERVER_OWNER`/`SERVER_ADMIN` for emergencies).
  - **Modify `server-config.json`:** **Exclusively local** via file, ENV/CLI, or server console (`config set` / `reload`) — **not** via XMPP!
- **Audit-log behavior on rollback:**
  - **Single-file rollback (`paths[]` specified):** The rest of the project keeps its history — `audit.jsonl` is **not** rewound; instead a normal `SNAPSHOT_RESTORED` entry is appended (at `lastEventId + 1` in `currentGeneration`).
  - **Full-project rollback:** The server first checks whether `projects/<uuid>/audit.jsonl` contains an entry matching **`entry.eventId == snapshot.auditEventId && entry.auditGeneration == snapshot.auditGeneration`**:
    - **Case A – `(auditEventId, auditGeneration)` found *(rewind)*:**
      - `audit.jsonl` is atomically truncated immediately after that entry (retaining `#1..#N` with their original `auditGeneration`).
      - `lastEventId` is set to `snapshot.auditEventId`, and **`currentGeneration = currentGeneration + 1`** is persisted in `audit-meta.json` — **future** entries (`#N+1, #N+2, …`) receive the new generation!
      - Benefit: older snapshots (`<= #N`, original generation) continue matching accurately, while discarded snapshots *after* `#N` (old generation) can never falsely match newly issued IDs `#N+1, …`.
      - *(Note: the previously created `PRE_ROLLBACK` snapshot keeps its own pre-rollback `(auditEventId, auditGeneration)`; if it is restored later, Case B automatically applies with the reset warning.)*
    - **Case B – no `(auditEventId, auditGeneration)` match found *(clear audit log & reset to snapshot ID, with mandatory warning)*:** e.g., because the entry was already pruned by `auditLogRetentionDays` / `auditLogMaxEntriesPerProject` or truncated by an earlier rollback.
      1. The server reports **`auditLogWillReset: true`** via `diffSnapshot` / `previewRollback` (and rejects `rollbackSnapshot` without `confirmAuditReset: true` using error code **`AUDIT_RESET_CONFIRMATION_REQUIRED`**).
      2. The IDE displays a prominent **confirmation dialog** warning: *"The snapshot's `(auditEventId, auditGeneration)` pair is no longer present in the audit log. Continuing will clear the project audit log (0 entries) and reset the current position to snapshot ID `#<auditEventId>`."*
      3. Only after explicit confirmation (`confirmAuditReset: true`) does the server perform the rollback, clear `projects/<uuid>/audit.jsonl` to **0 entries**, set **`lastEventId = snapshot.auditEventId`** (explicitly **not** `"0"` — e.g., `#42`, so the next change continues at **`#43`** = `snapshot.auditEventId + 1`!), and increment **`currentGeneration = currentGeneration + 1`** so discarded snapshots from the old timeline with IDs `> snapshot.auditEventId` can never falsely match new `#43, #44, …` entries.
- **Live rollback sequence (with per-project rollback lock):**
  1. *(For full-project rollback)* `previewRollback` / `(auditEventId, auditGeneration)` check — in Case B, obtain mandatory confirmation (`confirmAuditReset: true`).
  2. Acquire the short **per-project rollback lock**: concurrent incoming edits/file activities for this project are blocked/dropped during the rollback (preventing inconsistent half-reverted states; other projects remain unaffected!).
  3. Create the automatic safety snapshot **`PRE_ROLLBACK`**.
  4. Compute the diff between current `content/` and the target snapshot (or single file).
  5. Apply changes atomically to `projects/<uuid>/content/` (`.gitignore`/`.sarosignore`/`.git/` protection remains active).
  6. Broadcast the resulting `FileActivity`/`Folder*Activity` or text updates to all active clients in the `ProjectSession` (full sync) and post a brief system notice in the session chat.
  7. Update project `audit.jsonl` & `audit-meta.json` accordingly (single file: append `SNAPSHOT_RESTORED`; full rollback Case A: rewind + `currentGeneration + 1`; Case B: clear `audit.jsonl` to `0` entries + **`lastEventId = snapshot.auditEventId`** + `currentGeneration + 1`), record immutably in `server-audit.jsonl`, and release the **per-project rollback lock**.

### 4.7 Offline Changes & Resynchronization (Server Responsibilities)

> **Shared Core & IDE concept:** Client-side incremental 3-way divergence detection (`localCurrent` / `localBase` / `remoteCurrent` honoring `.gitignore`/`.sarosignore`), the unified pre-sync dialog (`PULL` / `PUSH` / `EXCLUDE_LOCAL`, read-only handling, warnings), and the flow for normal P2P sessions are fully specified in **[core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md)**. Only the **server-side** responsibilities are listed here:

1. **Incremental `checksums.dat` on the server (`remoteCurrent`):**
   - The server maintains `projects/<uuid>/checksums.dat` **incrementally per changed file** (directly on `FileActivity` or debounced edit flush — no full scan on client disconnect!).
   - **Clean separation of concerns:** The actual **3-way per-file classification** (`IDENTICAL` / `REMOTE_ONLY_CHANGED` / `LOCAL_ONLY_CHANGED` / `CONFLICT`) operates on `localCurrent` / `localBase` / `remoteCurrent` (see [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md)), so it stays exact even if a client was offline for days and `lastSyncedEventId` has long since been pruned from `audit.jsonl`.
2. **O(1) timeline context via `(lastSyncedEventId, lastSyncedAuditGeneration)`:**
   - **Why not `snapshotId`?** Snapshots are only created lazily (`IDLE_TIMEOUT` / `ALL_CLIENTS_DISCONNECTED`) or may be disabled via `snapshotsEnabled: false` — `(eventId, auditGeneration)`, however, updates immediately on **every** change, rewind, and reset.
   - On `JOIN_PROJECT`, the client optionally supplies `(lastSyncedEventId, lastSyncedAuditGeneration)` (decimal strings). The server compares against `projects/<uuid>/audit-meta.json` (`lastEventId`, `currentGeneration`) and returns **`syncBaselineState`**, **`serverLastEventId`**, **`currentGeneration`**, **`timelineChanged`**, optional **`serverChangesSince`**, and **`activeOpenFiles[]`**:
     1. **`lastSyncedAuditGeneration == currentGeneration && lastSyncedEventId == serverLastEventId`:** No server-side changes since the last sync → **`UP_TO_DATE`** (if local checksums match) or **`FAST_FORWARD_LOCAL_AHEAD`** (if local offline edits exist → safe 1-click `PUSH` recommended).
     2. **`lastSyncedAuditGeneration == currentGeneration && lastSyncedEventId < serverLastEventId`:** Server has newer changes (`#lastSyncedEventId+1 .. #serverLastEventId`) → **`REMOTE_AHEAD`** or **`DIVERGED`** (showing *"N server changes since #lastSyncedEventId"* while those entries remain in `audit.jsonl`).
     3. **`lastSyncedAuditGeneration != currentGeneration`** *(server was rolled back/rewound or the audit log was cleared & reset to a snapshot ID)* **or missing baseline:** always safely classified as **`DIVERGED`** (`timelineChanged: true`, rollback/timeline change detected) — stale local files are **never** pushed blindly over a server rollback!
3. **`PRE_LOCAL_SYNC` safety snapshot & per-project lock:**
   - Before applying an offline sync `PUSH` batch (`PUSH_OFFLINE_SYNC`), the server acquires the **per-project lock** (blocking concurrent conflicting edits during the batch) and automatically creates a **`PRE_LOCAL_SYNC`** snapshot ([4.6.3](#3-snapshot-store-projectsuuidsnapshotsgit-via-jgit--auditeventid-auditgeneration-linkage)), **provided `snapshotsEnabled == true`**. That way even an accidentally pushed offline state can be rolled back in 1 click.
4. **Server-side enforcement, audit log & broadcast:**
   - **Authorization:** Strictly rejects `PUSH_OFFLINE_SYNC` from `PROJECT_VIEWER` and `PROJECT_BANNED` with **`FORBIDDEN`** (requires at least `PROJECT_MEMBER`).
   - **File protection & limits:** Strictly checks every pushed file against `GitIgnoreMatcher` (root & nested `.gitignore`), `.git/`, `.sarosignore`, and `maxFileSizeBytes`, `maxProjectSizeBytes`, and `maxFilesPerProject` from `server-config.json`.
   - **Audit log, checksums & live broadcast:** Incrementally updates `checksums.dat` for all pushed files, records each change with ascending `BigInteger` `(eventId, auditGeneration)` in `projects/<uuid>/audit.jsonl`, sets `pendingChanges` (for snapshot triggers), broadcasts the resulting `FileActivity`/`Folder*Activity` updates to all active clients in the `ProjectSession`, releases the lock, and returns the new **`(serverLastEventId, currentGeneration)`** pair as the client's updated local baseline.

---

## 5. UI Overview (Unified Across Eclipse, IntelliJ & VS Code)

```text
▼ Session
  ▼ Shared Root Directories
    └─ gameaccesswidener
  ├─ [Server] saros-host@example.org        ← Right-click: Manage Project Access (ACL)…,
  │                                            History & Audit Log…, Invite Contact…,
  │                                            Pending Requests (2)…,
  │                                            Manage Server Roles… (SERVER_OWNER/SERVER_ADMIN)
  ├─ Host / Me [PROJECT_OWNER]
  └─ Alice [PROJECT_MEMBER]
▼ Servers
  ▼ saros-host@example.org (online)         ← Right-click: Host New Project…,
    │                                          Browse Server Projects…,
    │                                          Manage Server Roles… (SERVER_OWNER/SERVER_ADMIN), Refresh
    ├─ gameaccesswidener [PROJECT_OWNER] (2 online, 1 pending)   ← Double-click: Join
    │                                                              Right-click: Join, Invite…,
    │                                                              Manage Access (ACL)…,
    │                                                              History & Audit Log…,
    │                                                              Transfer Ownership…, Rename…, Delete…
    └─ team-docs         [PROJECT_VIEWER] (1 online)             ← Double-click: Join
                                                                   Right-click: Join, Leave Membership
▼ Contacts
  ├─ Alice (online)                         ← Right-click (for SERVER_OWNER/SERVER_ADMIN):
  │                                            … + Server Role (saros-host) → for SERVER_OWNER: SERVER_ADMIN/SERVER_USER/SERVER_GUEST/SERVER_BANNED;
  │                                            for SERVER_ADMIN: SERVER_USER/SERVER_GUEST/SERVER_BANNED only
  │                                            (SERVER_OWNER & SERVER_ADMIN read-only!)
  └─ Bob (offline)
```

*(Server configuration `server-config.json` intentionally has **no** IDE UI — it is maintained strictly locally via file, ENV/CLI, or server console.)*

- **"History & Audit Log…" dialog** *(for `PROJECT_MAINTAINER`+, unified across Eclipse, IntelliJ & VS Code)*:
  - **"Snapshots" tab:** Paginated chronological list (`Time`, `Trigger` badge, `Note`, `Contributors`, `#auditEventId` link + `auditGeneration`, `Pin`), ***Create Snapshot…*** button, two-step diff view (file list + stats → text diff on click, 32 KB cap), plus ***Restore File…*** (`PROJECT_MAINTAINER`+) and ***Restore Full Project…*** (`PROJECT_ADMIN`/`PROJECT_OWNER`, automatically showing `entriesToRewind` or, when **`auditLogWillReset: true`**, a prominent mandatory warning that the audit log will be cleared (0 entries) and the current position reset to snapshot ID `#<auditEventId>`, referencing the automatic `PRE_ROLLBACK` snapshot).
  - **"Audit Log" tab:** Continuous, paginated, filterable list (`#eventId`, `User`, `Action`, `Path`, `Time Range`) of all `audit.jsonl` entries with visible **snapshot markers** directly on the timeline (at the linked `(auditEventId, auditGeneration)` pair) and jump-to-snapshot/diff navigation.
- **Follow / Jump to Editing Position** are hidden for the server participant (since the server has no editor cursor of its own).
- Regular contacts continue to start ad-hoc peer-to-peer sessions without a server just as before.

---

## 6. Data Format & Server Persistence

> **Date & time format:** Every timestamp across all JSON/JSONL files (`timestamp`, `createdAt`, `updatedAt`, `grantedAt`, `requestedAt`, etc.) uses exclusively **ISO-8601 UTC DateTime strings** (`java.time.Instant`, e.g., `"2026-12-30T14:25:00Z"`) — never numeric Unix epoch numbers.

```text
<SAROS_DATA_DIR>/
├── server-config.json          # setupComplete, XMPP options, audit log retention, snapshot & resource limits (strictly local!)
├── server-credentials.json     # XMPP password (file mode 600; optionally supplied purely via ENV SAROS_XMPP_PASSWORD)
├── server-acl.json             # owners, defaultServerRole (SERVER_USER|SERVER_GUEST|SERVER_BANNED), users{}
├── server-audit.jsonl          # Append-only JSON Lines for server-wide role, config, create & delete actions
└── projects/
    └── <uuid>/
        ├── meta.json           # projectId, displayName, createdBy, createdAt, state, refPointId
        ├── acl.json            # visibility, defaultAccess, members{}, pendingRequests[]
        ├── audit.jsonl         # Continuous JSON Lines with (eventId, auditGeneration) as BigInteger strings (incl. debounced FILE_EDITED)
        ├── audit-meta.json     # Persisted counter state: lastEventId & currentGeneration (each BigInteger as string)
        ├── snapshots.git/      # Internal JGit store (separate gitDir against content/ — never synced to clients!)
        ├── snapshots.json      # Snapshot index incl. (auditEventId, auditGeneration) linkage, trigger, note & pin flag
        ├── checksums.dat       # Incrementally maintained checksum cache (remoteCurrent — per changed file, no full scan on disconnect!)
        └── content/            # Actual project files incl. .gitignore (strictly separated from metadata; without .git/ and .sarosignore!)
```

### Example `server-acl.json`
```json
{
  "schemaVersion": 1,
  "owners": ["owner@example.org", "co-owner@example.org"],
  "defaultServerRole": "SERVER_GUEST",
  "users": {
    "owner@example.org":    { "role": "SERVER_OWNER",  "updatedAt": "2026-12-30T15:00:00Z" },
    "co-owner@example.org": { "role": "SERVER_OWNER",  "updatedBy": "CONSOLE", "updatedAt": "2026-12-30T15:02:00Z" },
    "alice@example.org":    { "role": "SERVER_USER",   "updatedBy": "owner@example.org", "updatedAt": "2026-12-30T15:05:00Z" },
    "troll@example.org":    { "role": "SERVER_BANNED", "reason": "Spam", "updatedBy": "owner@example.org", "updatedAt": "2026-12-30T15:06:00Z" }
  }
}
```

### Example `projects/<uuid>/acl.json`
```json
{
  "schemaVersion": 1,
  "projectId": "7f3c9a2e-8b4d-4c1a-9e2f-1a2b3c4d5e6f",
  "visibility": "PUBLIC",
  "defaultAccess": "REQUEST",
  "members": {
    "owner@example.org": { "role": "PROJECT_OWNER",      "grantedBy": "system:creator",    "grantedAt": "2026-12-30T15:10:00Z" },
    "alice@example.org": { "role": "PROJECT_MAINTAINER", "grantedBy": "owner@example.org", "grantedAt": "2026-12-30T15:12:00Z" },
    "bob@example.org":   { "role": "PROJECT_MEMBER",     "grantedBy": "alice@example.org", "grantedAt": "2026-12-30T15:15:00Z" },
    "eve@example.org":   { "role": "PROJECT_BANNED",     "grantedBy": "owner@example.org", "grantedAt": "2026-12-30T15:18:00Z", "reason": "Unauthorized edits" }
  },
  "pendingRequests": [
    {
      "jid": "carol@example.org",
      "requestedRole": "PROJECT_MEMBER",
      "note": "Would like to help with the parser",
      "requestedAt": "2026-12-30T15:20:00Z"
    }
  ]
}
```

---

## 7. XMPP Control Protocol (`saros:server:admin:1`) & Security

All control commands run as authenticated **XMPP IQ requests** (with JSON payloads) through a shared `ServerAdminClient` component in `saros.core`. All date/time fields in the protocol are **ISO-8601 UTC DateTime strings** (`java.time.Instant`, e.g., `"2026-12-30T14:25:00Z"`), never numeric Unix timestamps; `eventId`, `auditEventId`, and `auditGeneration` are unbounded `BigInteger` decimal strings.

> **XMPP stanza size protection:** List endpoints (`listAuditLog`, `listSnapshots`, `BROWSE_PUBLIC_PROJECTS`, `GET_PROJECT_ACL`) consistently use **cursor pagination (`limit` / `cursor`, default `50–100`)**. Text diffs load in two steps (first file list + stats, then individual file via `path`, **capped at 32 KB per IQ**). **`server-config.json` is intentionally unreachable/unmodifiable via XMPP.**

- **Server level:**
  - `GET_SERVER_INFO` *(caller's own server role, `defaultServerRole`, whether caller is `SERVER_OWNER`/`SERVER_ADMIN`)*
  - `GET_SERVER_ROLES`, `SET_SERVER_ROLE` *(`SERVER_OWNER`/`SERVER_ADMIN` only — strictly enforces `targetRole < callerRole && targetCurrentRole < callerRole`, otherwise **`FORBIDDEN`**! `SERVER_OWNER` can never be granted/modified via XMPP; `SERVER_ADMIN` can never be granted/modified by `SERVER_ADMIN`.)*, `SET_DEFAULT_SERVER_ROLE` *(`SERVER_OWNER` only)*
- **Project discovery & lifecycle:**
  - `LIST_MY_PROJECTS` *(member projects only → populates the `Servers` tree)*
  - `BROWSE_PUBLIC_PROJECTS` *(paginated `limit`/`cursor`; all `PUBLIC` projects including caller's status `JOINABLE` / `REQUESTABLE` / `PENDING` / `BANNED` + reason; optional `includeAll=true` for `SERVER_OWNER`/`SERVER_ADMIN`)*
  - `CREATE_PROJECT` *(creates UUID + settings, starts upload)*
  - `JOIN_PROJECT` *(`projectId`, optional `lastSyncedEventId`, `lastSyncedAuditGeneration` — invites user specifically into that `ProjectSession` and returns `syncBaselineState` (`UP_TO_DATE` | `FAST_FORWARD_LOCAL_AHEAD` | `REMOTE_AHEAD` | `DIVERGED`), `serverLastEventId`, `currentGeneration`, `timelineChanged`, and `activeOpenFiles[]`; details: [4.7](#47-offline-changes--resynchronization-server-responsibilities) & [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md))*
  - `PUSH_OFFLINE_SYNC` *(`projectId`, batch of modified/deleted/new files — requires `PROJECT_MEMBER`+, acquires per-project lock, automatically creates `PRE_LOCAL_SYNC` snapshot when `snapshotsEnabled == true`, checks `GitIgnoreMatcher` & resource limits, logs to `audit.jsonl`, broadcasts to active peers, and returns new `(serverLastEventId, currentGeneration)`)*
  - `UPDATE_PROJECT_SETTINGS` *(`displayName`, `visibility`, `defaultAccess` — `PROJECT_ADMIN`/`PROJECT_OWNER`)*
  - `TRANSFER_PROJECT_OWNERSHIP` *(`projectId`, `targetJid` — **sole `PROJECT_OWNER` only**, promotes target to sole `PROJECT_OWNER` and atomically demotes previous `PROJECT_OWNER` to `PROJECT_ADMIN`; logs `OWNERSHIP_TRANSFERRED`)*
  - `DELETE_PROJECT` *(`PROJECT_OWNER` or `SERVER_OWNER`/`SERVER_ADMIN` only)*
- **Project ACL & requests:**
  - `GET_PROJECT_ACL` *(paginated `limit`/`cursor`; Members + Pending Requests — `PROJECT_MAINTAINER`+)*
  - `SET_PROJECT_ROLE` / `REMOVE_PROJECT_MEMBER` / `INVITE_TO_PROJECT` *(universally enforces `targetRole < callerRole && targetCurrentRole < callerRole`, otherwise `FORBIDDEN`; clears open `pendingRequests` on add)*
  - `BAN_PROJECT_MEMBER` / `UNBAN_PROJECT_MEMBER` *(**`PROJECT_ADMIN` / `PROJECT_OWNER` only** with `targetCurrentRole < callerRole`; `PROJECT_MAINTAINER` receives **`FORBIDDEN`**! Automatically clears open `pendingRequests` for the same JID.)*
  - `REQUEST_PROJECT_ACCESS` *(`projectId`, `requestedRole: PROJECT_VIEWER|PROJECT_MEMBER`, `note` — strictly rejects `PROJECT_BANNED` & `SERVER_BANNED` with **`FORBIDDEN`**)* / `CANCEL_ACCESS_REQUEST`
  - `RESOLVE_ACCESS_REQUEST` *(`projectId`, `targetJid`, `decision: APPROVE_MEMBER|APPROVE_VIEWER|DENY|BAN` — `APPROVE_*`/`DENY` for `PROJECT_MAINTAINER`+, `BAN` exclusively for `PROJECT_ADMIN`+; atomically removes the request)*
- **Audit log, snapshots & rollback ([4.6](#46-audit-log-snapshots--rollback)):**
  - `listAuditLog` *(`projectId`, `limit`/`cursor`, optional filters `actorJid`/`action`/`path`/`since` — returns entries including `eventId` & `auditGeneration` as decimal strings plus linked snapshot markers; `PROJECT_MAINTAINER`+)*
  - `listSnapshots` *(`projectId`, `limit`/`cursor` — returns snapshots including `auditEventId` & `auditGeneration`, trigger, note, `pinned`; `PROJECT_MAINTAINER`+)*
  - `createSnapshot` *(`projectId`, optional `note`, `pinned` — records current `(auditEventId, auditGeneration)`; `PROJECT_MAINTAINER`+)*
  - `diffSnapshot` / `previewRollback` *(`projectId`, `snapshotId`, optional `compareToSnapshotId`, optional `path` — without `path`: file list + stats `added`/`modified`/`deleted`, `linesAdded`/`linesRemoved`, `binary` plus **`auditEventId`**, **`auditGeneration`**, **`auditMatchFound`**, **`auditLogWillReset`**, **`entriesToRewind`**; with `path`: text diff capped at **32 KB/IQ** + `truncated`; `PROJECT_MAINTAINER`+)*
  - `rollbackSnapshot` *(`projectId`, `snapshotId`, optional `paths[]`, **`confirmAuditReset: boolean`** — single file for `PROJECT_MAINTAINER`+, full project for `PROJECT_ADMIN`/`PROJECT_OWNER`; uses **per-project rollback lock** + automatic `PRE_ROLLBACK`; when `auditLogWillReset == true` without `confirmAuditReset == true` → **`AUDIT_RESET_CONFIRMATION_REQUIRED`**; once confirmed, clears `audit.jsonl`, sets `lastEventId = snapshot.auditEventId` — not `"0"` — and increments `currentGeneration + 1`)*
- **Asynchronous server push events:** `PROJECTS_CHANGED`, `ACCESS_REQUEST_RECEIVED`, `ACCESS_REQUEST_RESOLVED`, `ROLE_CHANGED`, `SERVER_ROLES_CHANGED`, `OWNERSHIP_TRANSFERRED`, `SNAPSHOT_CREATED`, `SNAPSHOT_RESTORED`.

### Security Guarantees
1. **Unforgeable identity, no first-contact `SERVER_OWNER` & strict `< R` hierarchy:** Sender JID is read exclusively from `packet.getFrom()` (verified by the XMPP server), never from the payload. `SERVER_OWNER` is managed solely via the CLI setup process, `SAROS_SERVER_OWNER`, or the local console — first-contact takeover is impossible. `SET_SERVER_ROLE` as well as `SET_PROJECT_ROLE` / `REMOVE_*` / `BAN_*` universally enforce **`targetRole < callerRole && targetCurrentRole < callerRole`** over XMPP (otherwise `FORBIDDEN`); `BAN_PROJECT_MEMBER`/`UNBAN_PROJECT_MEMBER` additionally require at least `PROJECT_ADMIN`, and `server-config.json` is completely blocked over XMPP.
2. **Server-side write enforcement:** `ActivityHandler` drops all mutating activities (`TextEditActivity`, `FileActivity`, `Folder*Activity`, `JupiterActivity`) from users without a `PROJECT_MEMBER`+ role in the affected `ProjectSession` (and during any active **per-project rollback lock**).
3. **Filesystem protection & server-side ignore enforcement:** Project directories live strictly under `projects/<uuid>/content/`, all paths are canonicalized against path traversal and escaping symlinks; `acl.json`/`meta.json` reside outside `content/`. Both on initial upload and on ongoing `FileActivity`/`Folder*Activity` messages, the server strictly checks against `core`'s `GitIgnoreMatcher` (root & nested `.gitignore`) as well as `.git/` and `.sarosignore`, so no client can upload ignored files or IDE metadata (details: [4.5](#45-gitignore-generation--git-interoperability)).
4. **Abuse protection & resource limits:** Per-bare-JID rate limits (e.g., for `REQUEST_PROJECT_ACCESS`, `CREATE_PROJECT`), configurable limits from `server-config.json` (`maxFileSizeBytes` = 10 MB, `maxProjectSizeBytes` = 250 MB, `maxFilesPerProject` = 20,000), XMPP pagination & 32 KB diff cap, atomic file writes + debounced auto-save + crash recovery on restart.

---

## 8. Pterodactyl Operations & Interactive Server Console (CLI)

The server is designed as a **first-class container application** for **Pterodactyl Panel** — fully controllable via the web console with zero external OS dependencies.

### 8.1 Pterodactyl Panel Compatibility
- **Self-contained Java 25 fat JAR (`saros-server.jar`):** Runs directly on the standard Pterodactyl image `ghcr.io/pterodactyl/yolks:java_25` (pure Java: Smack + JGit, no `git` binary or native packages needed).
- **Example startup command:**
  ```bash
  java -Xms128M -Xmx{{SERVER_MEMORY}}M -jar saros-server.jar --data-dir /home/container/data
  ```
- **Strict configuration precedence:** `CLI flags > Environment variables (SAROS_*) > server-config.json > Defaults`

| ENV Variable | Description |
|---|---|
| `SAROS_XMPP_JID` | Server XMPP account (e.g., `saros-host@example.org`) |
| `SAROS_XMPP_PASSWORD` | Password for the XMPP account |
| `SAROS_XMPP_HOST` | Optional XMPP server hostname (if different from the JID domain) |
| `SAROS_XMPP_PORT` | Optional XMPP port (default `5222`) |
| `SAROS_FORCE_IBB` | Force relay mode (`true`/`false`, default `false`) |
| `SAROS_DATA_DIR` | Persistent data directory (e.g., `/home/container/data`) |
| `SAROS_SERVER_OWNER` | Required `SERVER_OWNER` JID(s) for non-interactive auto-bootstrap (comma-separated for multiple `SERVER_OWNER`s) |
| `SAROS_DEFAULT_SERVER_ROLE` | Initial role for unknown users (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`) |
| `SAROS_AUDIT_RETENTION_DAYS` | Overrides `auditLogRetentionDays` (`0` = unlimited) |
| `SAROS_SNAPSHOT_IDLE_SECONDS` | Overrides `snapshotIdleTimeoutSeconds` |
| `SAROS_NO_ANSI` | Disable color/ANSI escape sequences in console logs (`true`/`false`) |

- **Pterodactyl lifecycle hooks & reconnect:**
  - **Deterministic `startup.done` signal on `stdout`:**
    ```text
    [15:25:00 INFO] Saros Standalone Server ready! Connected as saros-host@example.org (3 projects loaded)
    ```
    The Pterodactyl pattern `Saros Standalone Server ready!` reliably transitions server status from *Starting* to *Running*.
  - **Automatic XMPP reconnect (exponential backoff):** During temporary XMPP server or network outages, the server immediately snapshots all projects with `pendingChanges == true`, cleanly closes active in-memory `ProjectSession`s, and reconnects automatically using **exponential backoff (`5s → 10s → 30s → max 60s`)** without crashing.
  - **Graceful shutdown (`stop` via `stdin` as well as `SIGTERM` / `SIGINT`):** Immediately creates snapshots for all projects with `pendingChanges == true`, flushes `audit.jsonl`, `audit-meta.json`, `acl.json`, `server-acl.json`, and `server-config.json`, closes active sessions cleanly, disconnects XMPP, and exits with code **`0`** (so Pterodactyl shows *Offline* instead of *Crashed*).
  - **Non-TTY `stdin` & clean `stdout` logging:** Line-based `BufferedReader` on `System.in` (never blocks or crashes on piped `stdin` or EOF in headless containers); compact single-line logs on `stdout` (`--no-ansi` or automatic ANSI disable when no TTY is attached) for the Pterodactyl live console.
- **Pterodactyl Egg blueprint (`server/pterodactyl/egg-saros-server.json`, planned deliverable):**
  - `docker_images`: `ghcr.io/pterodactyl/yolks:java_25`
  - `config.stop`: `stop`
  - `config.startup`: `{ "done": "Saros Standalone Server ready!" }`
  - `startup`: `java -Xms128M -Xmx{{SERVER_MEMORY}}M -jar saros-server.jar --data-dir /home/container/data`
  - Egg variables for the `SAROS_*` ENVs listed above (including `SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD` as *masked/secret*, `SAROS_DATA_DIR`, `SAROS_SERVER_OWNER`, `SAROS_DEFAULT_SERVER_ROLE`, `SAROS_AUDIT_RETENTION_DAYS`, `SAROS_SNAPSHOT_IDLE_SECONDS`, `SAROS_FORCE_IBB`, `SAROS_NO_ANSI`).

#### 8.1.1 Interactive CLI Setup Process (Startup Setup Gate)

On **every** server start, **before** establishing an XMPP connection, the server checks whether setup is fully complete:
- `server-config.json` contains **`setupComplete: true`**,
- a valid **server XMPP JID** and **password** (from ENV/CLI or `server-credentials.json`) are present, **and**
- `server-acl.json` contains at least one valid **`SERVER_OWNER`**.

As long as any of these conditions is unmet, the server does **not** connect to XMPP and instead takes one of two paths:

1. **Auto-bootstrap via ENV/CLI (Pterodactyl Egg convenience):**
   - If all required values (`SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD`, `SAROS_SERVER_OWNER`) are already supplied via ENV/CLI, the server validates them, writes `server-config.json` (`setupComplete: true`), `server-credentials.json` (file mode `600`, unless supplied purely via ENV), and `server-acl.json` (with the specified `SERVER_OWNER`s), and proceeds straight into normal operation.
2. **Interactive CLI setup wizard (default whenever a required value is missing):**
   - Starts automatically on `stdin` / `stdout` (line-based `BufferedReader`, fully compatible with the Pterodactyl web console; uses `System.console().readPassword()` on a real TTY and falls back cleanly to `stdin` otherwise — with a reminder to prefer ENV or `server-credentials.json` for secrets in web consoles).
   - Values already passed via ENV/CLI are pre-filled or skipped. Prompted steps:
     1. **Server XMPP JID** *(required, validated bare JID, e.g., `saros-host@example.org`)*
     2. **Server XMPP Password** *(required)*
     3. **XMPP Host / Port / Force-IBB** *(optional — `Enter` keeps defaults: derived from JID domain / `5222` / `false`)*
     4. **Owner JID(s)** *(required, validated bare JID(s), comma-separated allowed → recorded as `SERVER_OWNER` in `server-acl.json`)*
     5. **Default Server Role** *(`SERVER_USER` / `SERVER_GUEST` [default] / `SERVER_BANNED`)*
     6. **Audit Log Retention & Snapshot Idle Timeout** *(optional — `Enter` keeps defaults `30` days / `300` seconds)*
   - Once validated, the server writes `server-config.json` (`setupComplete: true`), `server-credentials.json` (file mode `600`), and `server-acl.json`, then connects to XMPP and prints `Saros Standalone Server ready!`.
   - **EOF guard in headless containers:** If `stdin` hits EOF while required fields are still missing (e.g., a non-interactive container without ENV variables), the server exits immediately with a clear error message and non-zero exit code instead of hanging.

### 8.2 Interactive Server Console (CLI Commands)

All console commands execute with full local server-admin privileges (the only way to manage `SERVER_OWNER` and modify `server-config.json` at runtime) and are logged to `server-audit.jsonl` or `projects/<uuid>/audit.jsonl` with **`actorJid: "CONSOLE"`**.

| Category | Command | Purpose |
|---|---|---|
| **Lifecycle & Status** | `help [cmd]` | Shows command overview or detailed help |
| | `status` | XMPP connection, uptime, active `ProjectSession`s, loaded projects, pending `pendingChanges` |
| | `reload` | Reloads `server-config.json` and ACL files |
| | `setup` | Re-runs the interactive CLI setup process ([8.1.1](#811-interactive-cli-setup-process-startup-setup-gate)) (`SERVER_OWNER`, server JID, credentials, defaults) |
| | `stop` | Graceful shutdown (snapshots for `pendingChanges`, flush, XMPP disconnect, exit `0`) |
| **Server Roles & Users** | `users list` | Lists known users with server role (`SERVER_*`) and online status |
| | `role set <jid> <SERVER_OWNER\|SERVER_ADMIN\|SERVER_USER\|SERVER_GUEST\|SERVER_BANNED>` | Sets the server role (only way to add or modify additional `SERVER_OWNER`s; refuses to remove/demote the last remaining `SERVER_OWNER`) |
| | `role default [SERVER_USER\|SERVER_GUEST\|SERVER_BANNED]` | Displays or changes `defaultServerRole` |
| | `ban <jid> [reason]` | Bans a user server-wide (`SERVER_BANNED`, optional reason) |
| | `unban <jid>` | Lifts a server-wide ban |
| | `kick <jid> [projectId]` | Removes a user from one `ProjectSession` (or all) |
| **Projects & Requests** | `projects list` | Lists all projects (`UUID`, `displayName`, `visibility`, `defaultAccess`, `PROJECT_OWNER`, online count) |
| | `projects info <projectId\|name>` | Displays metadata, ACL summary, pending requests & latest snapshot |
| | `projects role <projectId> <jid> <PROJECT_OWNER\|PROJECT_ADMIN\|PROJECT_MAINTAINER\|PROJECT_MEMBER\|PROJECT_VIEWER\|PROJECT_BANNED\|REMOVE>` | Sets, changes, or removes a project role (`PROJECT_OWNER` atomically transfers ownership and demotes previous `PROJECT_OWNER` to `PROJECT_ADMIN`; ban clears open `pendingRequests`) |
| | `projects visibility <projectId> <PRIVATE\|PUBLIC> [DENIED\|REQUEST\|PROJECT_VIEWER\|PROJECT_MEMBER]` | Changes project visibility and optionally `defaultAccess` |
| | `projects requests <projectId>` | Lists open access requests (`jid`, requested role, `note`) |
| | `projects approve <projectId> <jid> [PROJECT_VIEWER\|PROJECT_MEMBER]` | Approves an access request (default: requested role) |
| | `projects deny <projectId> <jid>` | Denies an access request |
| | `projects delete <projectId> --confirm` | Permanently deletes a project after explicit `--confirm` |
| **Snapshots & Audit Log** | `snapshots list <projectId>` | Lists snapshots with `snapshotId`, trigger, `#auditEventId` (`gen`), note & `pinned` |
| | `snapshots create <projectId> [note]` | Creates a manual snapshot (with current `(auditEventId, auditGeneration)`) |
| | `snapshots rollback <projectId> <snapshotId> [--file <path>] [--confirm-audit-reset]` | Rolls back a file or full project (with per-project rollback lock); enforces the exact same `(auditEventId, auditGeneration)` check & warning (*"Audit log will be cleared, position resets to `#<auditEventId>`"*) without `--confirm-audit-reset` ([4.6](#46-audit-log-snapshots--rollback)) |
| | `audit list <projectId\|server> [limit]` | Shows latest entries including `#eventId` (`gen`) & snapshot markers |
| | `audit prune` | Runs retention/rotation pruning immediately |
| **Configuration (local only)** | `config get [key]` | Shows all or a single key from `server-config.json` |
| | `config set <key> <value>` | Validates and persists the setting live to `server-config.json` *(including resource limits)* |

---

## 9. Operations & Implementation Phases

- **Artifact & deployment:** Standalone Java 25 fat JAR (`build/distribution/server/saros-server.jar`) for **Pterodactyl** (`server/pterodactyl/egg-saros-server.json`, [8.1](#81-pterodactyl-panel-compatibility)), optional Dockerfile (`eclipse-temurin:25-jre-alpine`, non-root, volume for data directory) & `systemd` unit.
- **Implementation phases:**
  1. **Phase 1 – Core Protocol & Standalone Server (`core/` + `server/`):** Startup setup gate & interactive CLI setup wizard with ENV/CLI auto-bootstrap ([8.1.1](#811-interactive-cli-setup-process-startup-setup-gate)), `server-credentials.json` (`chmod 600`), **1-session-per-project multiplexing** (`Map<UUID, ProjectSession>`, `sessionID = projectId`), automatic **XMPP exponential-backoff reconnect** (`5s → 10s → 30s → max 60s`), `SERVER_*`/`PROJECT_*` role & ACL engine (`server-acl.json` with `owners[]`, exactly 1 `PROJECT_OWNER` + atomic `TRANSFER_PROJECT_OWNERSHIP`, universal `< R` invariant, ban restricted to `PROJECT_ADMIN`+, automatic `pendingRequests` cleanup), `server-config.json` (strictly local including retention, snapshot triggers & resource limits `maxFileSizeBytes`/`maxProjectSizeBytes`/`maxFilesPerProject`, precedence `CLI > ENV > file > default`), safe persistence & auto-save, audit log (`server-audit.jsonl` + continuous `projects/<uuid>/audit.jsonl` + `audit-meta.json` with `BigInteger` `(eventId, auditGeneration)`, debounced `FILE_EDITED` & pruning), JGit snapshot store (`projects/<uuid>/snapshots.git` + `snapshots.json` with `(auditEventId, auditGeneration)`, two-step 32 KB diff, triggers `INITIAL_SHARE`/`IDLE_TIMEOUT`/`ALL_CLIENTS_DISCONNECTED`/`PRE_ROLLBACK`/`PRE_LOCAL_SYNC`/`MANUAL`, and live-session-safe rollback with **per-project rollback lock** + rewind/reset warning), server-side **offline sync support** (`(lastSyncedEventId, lastSyncedAuditGeneration)` → `syncBaselineState`, `timelineChanged`, `activeOpenFiles[]`, `PUSH_OFFLINE_SYNC` per [4.7](#47-offline-changes--resynchronization-server-responsibilities) & [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md)), `stdin` console command dispatcher (`actorJid: "CONSOLE"`, including `setup` & `config get/set`), graceful shutdown (`stop`/`SIGTERM`/`SIGINT` with snapshots for `pendingChanges` & exit `0`), `startup.done` signal, `server/pterodactyl/egg-saros-server.json` blueprint, server-side write enforcement, server-side `GitIgnoreMatcher` enforcement (initial upload + ongoing activities; `.git/` & `.sarosignore` hard-blocked), XMPP IQ protocol (`saros:server:admin:1` with cursor pagination) + `ServerAdminClient`, `saros-server.jar` + comprehensive JUnit tests.
  2. **Phase 2 – Client UI (Eclipse, IntelliJ & VS Code / LSP):** `Servers` node in the tree (with session-switch confirmation when another IDE session is active), *Browse Server Projects…* (paginated, with `Banned` status & *Request Access* with role + message), *Host New Project…* (with file-ignore dialog, `.gitignore` managed-block generator, *"Save excluded entries to `.gitignore`"* checkbox, and `.sarosignore` warning/option for Git-tracked files per [4.5](#45-gitignore-generation--git-interoperability)), unified **pre-sync divergence dialog** for P2P & server per [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md), *Manage Project Access (ACL & Pending Requests)…* (with *Transfer Ownership…* for `PROJECT_OWNER` and ban/unban strictly for `PROJECT_ADMIN`+), *History & Audit Log…* (paginated *Snapshots* tab with two-step diff/create/restore & *Audit Log* tab with filters, snapshot markers & reset warning per [4.6](#46-audit-log-snapshots--rollback)), *Manage Server Roles…* (also accessible from Contacts, `< R`-filtered), and in-session context menu on the server contact.
