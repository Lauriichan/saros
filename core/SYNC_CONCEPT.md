# Concept: Core Pre-Sync & Offline Divergence Synchronization

> Shared target specification for `saros.core` and the local IDEs (**Eclipse**, **IntelliJ**, and **VS Code / VSCodium** via `saros.lsp`) for safely detecting and resolving local divergences when joining **standard P2P sessions** and **Standalone Server sessions**.
>
> *The server-side component (incremental `checksums.dat`, `(eventId, auditGeneration)` timeline context, `PRE_LOCAL_SYNC` safety snapshot, per-project lock, audit-log recording, and broadcast) is intentionally separated into [server/CONCEPT.md](../server/CONCEPT.md) (§ 4.7).*

## Contents
1. [Goal & Problem Statement](#1-goal--problem-statement)
2. [Incremental 3-Way Baseline Comparison (`localCurrent` / `localBase` / `remoteCurrent`)](#2-incremental-3-way-baseline-comparison-localcurrent--localbase--remotecurrent)
3. [Unified Pre-Sync Divergence Dialog (Eclipse, IntelliJ & VS Code)](#3-unified-pre-sync-divergence-dialog-eclipse-intellij--vs-code)
4. [Workflow: Standard P2P Sessions vs. Standalone Server](#4-workflow-standard-p2p-sessions-vs-standalone-server)
5. [Interaction with `.gitignore` & `.sarosignore`](#5-interaction-with-gitignore--sarosignore)
6. [Core Architecture & Implementation Plan](#6-core-architecture--implementation-plan)
7. [Related Specifications](#7-related-specifications)

---

## 1. Goal & Problem Statement

When a user maps an incoming project onto an **already existing local folder** during a Saros `AbstractIncomingResourceNegotiation`, the default flow overwrites or deletes local files based on the remote `FileList` **without** first asking transparently:
- Files edited offline or created locally are silently lost.
- Team sessions (both classic P2P and Standalone Server) lack a clear comparison view, the ability to selectively **push** individual files, and an option to **protect** local files via `.sarosignore`.

This document defines **one unified `saros.core` pre-sync mechanism** that behaves identically across Eclipse, IntelliJ, and VS Code:
- **Zero overhead in the common case:** If the local folder matches the remote `FileList` (or is a new empty target folder), **no dialog** appears — the join proceeds immediately.
- **No silent data loss:** When real divergences exist in an existing target folder, the user decides explicitly per file or globally.
- **P2P- and server-ready:** Standard P2P sessions operate purely on checksums; Standalone Server sessions enrich the same workflow with snapshot/timeline context through a lightweight hook (`SyncBaseline`).

---

## 2. Incremental 3-Way Baseline Comparison (`localCurrent` / `localBase` / `remoteCurrent`)

Before starting the actual archive/recovery transfer, `saros.core` computes a **true per-file 3-way comparison** — regardless of whether the session is a classic P2P session or a Standalone Server session (and completely independent of audit-log retention!).

### 2.1 Local Incremental Checksum Cache (`localBase`)
- Each local Saros client (Eclipse, IntelliJ, VS Code) maintains a lightweight, **strictly local** state file per project under `~/.saros/sync-state/<key>.json` (keyed by peer/server bare JID + project ID + local path — **never** synchronized!):
  - **`lastSyncedChecksums: Map<relativePath, checksum>`** (`localBase`, portable `/`-separated path).
  - Optional (server sessions only): **`(lastSyncedEventId, lastSyncedAuditGeneration)`** as O(1) timeline context ([2.4](#24-extension-hook-syncbaseline)).
- **No full-scan overhead & crash-safe:**
  - `lastSyncedChecksums` is initialized once on join from the negotiated `FileList`.
  - Thereafter, it is updated **incrementally per individual file** whenever a file is synchronized, created, deleted, moved, or flushed (debounced alongside normal edit flushes — microseconds per file, **no** full project re-hash on disconnect).
  - Even after an abrupt IDE crash or dropped connection, the baseline remains intact up to the last confirmed change.

### 2.2 Ignore Rules During Comparison
All three sources apply ignore rules strictly identically during comparison:
1. **Hard-excluded (never compared, never transferred, never deleted):** `.git/` and `.sarosignore` (at any directory level).
2. **`GitIgnoreMatcher`:** Root and nested `.gitignore` files.
3. **`ShareSelectionFilter` / `ShareSelectionRegistry`:** Root and nested `.sarosignore` files (including `excludeUnlistedRootFiles` and `excludeUnlistedDirs`).

### 2.3 Exact 3-Way Classification (with 2-Way Fallback)
For every non-ignored file, three values are compared:
- **`localCurrent`**: current live checksum on the local disk (after line-ending normalization; `null` if absent locally).
- **`localBase`**: stored checksum from `lastSyncedChecksums` (`null` if never previously synchronized / deleted).
- **`remoteCurrent`**: incoming checksum from the remote `FileList` (P2P host or server `checksums.dat`; `null` if absent remotely).

| Condition (`localBase` present) | Status | Meaning | Default Action |
|---|---|---|---|
| `localCurrent == remoteCurrent` *(including both `null`)* | **`IDENTICAL`** | No divergence | No-op — not listed in dialog |
| `localCurrent == localBase && localCurrent != remoteCurrent` | **`REMOTE_ONLY_CHANGED`** | **No** local offline edit — only remote changed/deleted/created | Safe automatic **`PULL`** *(no conflict popup needed!)* |
| `localCurrent != localBase && remoteCurrent == localBase` | **`LOCAL_ONLY_CHANGED`** | Changed/created/deleted locally only — remote unchanged | Safe **`PUSH`** candidate *(with write access; no remote collision)* |
| `localCurrent != localBase && remoteCurrent != localBase && localCurrent != remoteCurrent` | **`CONFLICT`** | Both sides modified the same file differently | **Prominently flagged** in the Pre-Sync dialog -> explicit per-file choice (`PULL` default) |

- **2-way fallback without `localBase` (first join into an existing local folder):**
  - Exists on both sides with different checksum -> **`MODIFIED`** (treated as conflict -> dialog).
  - Exists locally only -> **`LOCAL_ONLY`** (`PUSH` / `EXCLUDE_LOCAL` / `PULL`).
  - Exists remotely only -> **`REMOTE_ONLY`** (`PULL`).

If there are neither `LOCAL_ONLY_CHANGED` nor `CONFLICT` entries (nor `MODIFIED`/`LOCAL_ONLY` in the 2-way fallback) — meaning only `IDENTICAL` and/or `REMOTE_ONLY_CHANGED` exist — the join proceeds immediately via automatic `PULL` with **no conflict popup**!

### 2.4 Extension Hook `SyncBaseline`
To keep P2P sessions lean while enabling timeline context for the Standalone Server, `saros.core` defines the optional **`SyncBaseline`** interface:
- **Standard P2P session:** no `SyncBaseline` present -> the 3-way comparison (`localCurrent` / `localBase` / `remoteCurrent`) still works **completely**.
- **Standalone Server session:** additionally provides O(1) timeline context via `(serverLastEventId, currentGeneration)`, `timelineChanged` (detects server rollbacks/resets!), optional *"N server changes since #lastSyncedEventId"*, and `activeOpenFiles[]` (see [server/CONCEPT.md](../server/CONCEPT.md), § 4.7).

---

## 3. Unified Pre-Sync Divergence Dialog (Eclipse, IntelliJ & VS Code)

The dialog is displayed **only** when `CONFLICT` or `LOCAL_ONLY_CHANGED` (or `MODIFIED` / `LOCAL_ONLY` in the 2-way fallback) — or a server rollback (`timelineChanged: true`) — is detected. Pure `REMOTE_ONLY_CHANGED` updates are safely pulled automatically.

### 3.1 Layout & Information Display
- **Summary header:** Counters for `Conflict`, `Local only changed`, `Remote only changed` (or `Modified`, `Local only`, `Remote only` in the 2-way fallback), plus on server sessions an optional timeline badge (*"N server changes since #lastSyncedEventId"* or a warning banner for *"Server rollback detected (`timelineChanged`)"*).
- **Filterable file table:**
  - Columns: **`Path`**, **`Status`** (badge: `Conflict` / `Local only changed` / `Remote only changed` or `Modified` / `Local only` / `Remote only`), **`Action`** (per-file dropdown), optional **`Diff`** (inline preview for text files).
  - Search field and status filter chips.
- **Warning banner for active remote editors:** If a file marked `PUSH` is currently open in an active remote participant's editor, the dialog flags the row with a warning badge (*"Currently open by Alice"*) so ongoing work is not overwritten accidentally.

### 3.2 Per-File Actions (`FileSyncResolution`)
| Action | Effect | Availability |
|---|---|---|
| **`PULL`** | Accept the remote/host version *(default on conflict; removes `LOCAL_ONLY` or replaces `MODIFIED`)* | Always |
| **`PUSH`** | Upload the local version to the host/server *(replaces `MODIFIED` or creates `LOCAL_ONLY` remotely)* | Only with write access (`WRITE_ACCESS` / `PROJECT_MEMBER`+) |
| **`EXCLUDE_LOCAL`** | Keep the local file untouched **and** record it in the local `.sarosignore` *(prevents overwriting without altering remote)* | Always |
| **`MERGE`** | Snapshot the local bytes, download the remote version normally, and open the IDE's manual hunk-by-hunk merge dialog after negotiation finishes (applying the chosen merged result locally and syncing it to peers) | Only with write access, non-binary files present on both sides |

### 3.3 Global Actions
- ***Accept All Remote*** — sets every entry to `PULL`.
- ***Push All to Host/Server*** *(write access only)* — sets `LOCAL_ONLY_CHANGED` / `CONFLICT` (or `MODIFIED` / `LOCAL_ONLY`) to `PUSH` (leaves `REMOTE_ONLY_CHANGED` / `REMOTE_ONLY` at `PULL`).
- ***Check Out to New Folder*** — cancels mapping onto the existing folder and lets the user choose a fresh empty target folder.
- ***Cancel*** — cleanly cancels the resource negotiation (`CancelOption.NOTIFY_PEER`); local files remain completely untouched.

### 3.4 Read-Only Behavior (`READONLY_ACCESS` / `PROJECT_VIEWER`)
- `PUSH` options (per-file and global) are **disabled or hidden**.
- A clear notice explains that local changes cannot be uploaded with the current read-only permission.
- The user can instead choose **`PULL`**, **`EXCLUDE_LOCAL`** (protect local work via `.sarosignore`), ***Check Out to New Folder***, or ***Cancel***.

---

## 4. Workflow: Standard P2P Sessions vs. Standalone Server

### 4.1 Standard P2P Sessions (Host <-> Clients)
1. **Detection:** During `AbstractIncomingResourceNegotiation`, the client builds the `FileListDiff` against the selected local folder (without a `SyncBaseline`).
2. **Decision:** If divergences exist, the IDE opens the Pre-Sync dialog and builds the **`PreSyncPlan`** (`Map<Path, FileSyncResolution>`).
3. **`EXCLUDE_LOCAL` first:** Every path marked `EXCLUDE_LOCAL` is registered **before** transfer via `ShareSelectionRegistry.excludeResource(...)` and saved in the local `.sarosignore` — guaranteeing the transfer never overwrites or deletes it.
4. **`PUSH` protection during incoming transfer:** Every path marked `PUSH` is temporarily excluded from incoming overwrite/deletion (local bytes remain intact). Paths marked `MERGE` have their pre-transfer local bytes snapshotted and are intentionally left unprotected so the remote bytes arrive normally.
5. **`PULL` / `MERGE` transfer:** All `PULL` and `MERGE` files proceed normally through the existing Saros archive/recovery transfer.
6. **Follow-up `PUSH` & manual `MERGE`:** Immediately after the negotiation finishes successfully (provided `WRITE_ACCESS` is held), the client sends all `PUSH` files as standard Saros activities (`FileActivity.created(...)` with LF normalization for text files, and `FolderCreatedActivity` for new folders; optionally with a brief host-side confirmation). For any `MERGE` file whose local snapshot differs from the transferred remote bytes (`PreSyncMergeItem`), the IDE opens its post-negotiation manual merge workflow (hunk choices `LOCAL` / `REMOTE` / `BOTH`), writes the merged content, and synchronizes it to peers.

### 4.2 Standalone Server Sessions
The local IDEs use the **exact same Pre-Sync dialog and `PreSyncPlan`**. In addition, the client persists the last synchronized **`(lastSyncedEventId, lastSyncedAuditGeneration)`** per server project (not `snapshotId`, because snapshots may run lazily or be disabled!). The server compares this pair against `audit-meta.json`, reports `UP_TO_DATE` / `FAST_FORWARD_LOCAL_AHEAD` / `REMOTE_AHEAD` / `DIVERGED` (including rollback/timeline-switch detection when `auditGeneration` differs) plus `activeOpenFiles[]`, automatically creates a **`PRE_LOCAL_SYNC`** safety snapshot before any offline push (if `snapshotsEnabled == true`) under the per-project lock, and records all pushed changes in the project audit log.

> **Server-side details:** See [server/CONCEPT.md](../server/CONCEPT.md) (§ 4.7).

---

## 5. Interaction with `.gitignore` & `.sarosignore`

- **Consistent core foundation:** All IDEs share `core`'s `GitIgnoreMatcher` (root + nested `.gitignore`) and `ShareSelectionFilter` / `ShareSelectionRegistry` (root + nested `.sarosignore`).
- **`.sarosignore` stays strictly local:** Marking a file **`EXCLUDE_LOCAL`** in the Pre-Sync dialog writes only to the local `.sarosignore` (which itself is listed unanchored in `.gitignore` and is never synchronized). Users keep experimental local files without conflicting with the team or Git.
- **No bypassing server/project-wide ignores:** Even on `PUSH`, `.git/`, `.sarosignore`, and paths matched by `.gitignore` are never uploaded.
- **Line-ending normalization:** Text comparisons and `PUSH` payloads reuse the existing LF normalization (`LineSeparatorNormalizationUtil`), so Windows CRLF and Unix LF never trigger spurious conflicts (`MODIFIED`).

---

## 6. Core Architecture & Implementation Plan

### 6.1 Shared `saros.core` Types (`saros.negotiation.presync`)
- **`FileSyncStatus` (enum):** `IDENTICAL`, `REMOTE_ONLY_CHANGED`, `LOCAL_ONLY_CHANGED`, `CONFLICT` *(3-way)*, plus `MODIFIED`, `LOCAL_ONLY`, `REMOTE_ONLY` *(2-way fallback without `localBase`)*.
- **`FileSyncResolution` (enum):** `PULL`, `PUSH`, `EXCLUDE_LOCAL`, `MERGE`.
- **`SyncBaseline` (optional interface/record):** `state` (`NONE` / `UP_TO_DATE` / `FAST_FORWARD_LOCAL_AHEAD` / `REMOTE_AHEAD` / `DIVERGED`), `serverLastEventId` (`BigInteger` decimal string), `currentGeneration` (`BigInteger` decimal string), `timelineChanged` (`boolean`), `serverChangesSince` (optional, if still retained in `audit.jsonl`), `activeOpenFiles` (`Set<Path>`).
- **`PreSyncFileEntry`:** `relativePath` (portable `/`-separated string), `status`, `localSize`, `remoteSize`, `openByRemoteUsers`, `binary`, `defaultResolution`.
- **`PreSyncPlan`:** `Map<Path, FileSyncResolution>` plus helpers `getPullPaths()`, `getPushPaths()`, `getExcludeLocalPaths()`, `getMergePaths()`, `hasInteractiveChanges()`, `withWriteAccess(boolean)`.
- **`PreSyncMergeItem` & `PreSyncMergeHelper`:** Immutable pre/post-transfer byte snapshot and pure-Java line-based hunk/LCS merge helper (`canMerge`, `computeHunks` with 2,000,000-cell fallback, `computeCommonBaseText`/`Bytes`, `buildMergedText` supporting `LOCAL` / `REMOTE` / `BOTH`).
- **Integration in `AbstractIncomingResourceNegotiation`:**
  - Optional pre-sync hook after `FileListDiff` / 3-way computation (`localCurrent` / `localBase` / `remoteCurrent`) and before archive / missing-files requests.
  - Applies `EXCLUDE_LOCAL` via `ShareSelectionRegistry`, captures pre-transfer snapshots for `MERGE` paths, skips `PUSH` paths during overwrite/deletion, exposes differing `MERGE` snapshots via `getPendingMergeItems()` after transfer, updates `lastSyncedChecksums` incrementally per confirmed file, and passes `plan.getPushPaths()` to a post-negotiation callback (P2P: standard `FileActivity` dispatches; server: `PUSH_OFFLINE_SYNC` batch).
- **Locally stored client baseline (`~/.saros/sync-state/<key>.json`, never synchronized):**
  - Stores per `(peerOrServerBareJid, projectIdOrRefPointId, localPath)` incrementally **`lastSyncedChecksums: Map<relativePath, checksum>`** (`localBase`, identical for P2P and server!) and, for server sessions, additionally **`(lastSyncedEventId, lastSyncedAuditGeneration)`** (decimal strings).

### 6.2 Module Breakdown & Phases
| Module | Responsibility |
|---|---|
| **`core/`** | `FileSyncStatus`, `FileSyncResolution`, `SyncBaseline`, `PreSyncFileEntry`, `PreSyncPlan`, `LocalSyncStateStore` (incremental `lastSyncedChecksums`), `PreSyncPlanner` (3-way + 2-way fallback built on `FileListDiff`, `GitIgnoreMatcher`, `ShareSelectionFilter`), hook in `AbstractIncomingResourceNegotiation`, and JUnit tests |
| **`eclipse/`** | SWT Pre-Sync dialog (`PreSyncResolutionDialog`) in `AddReferencePointsToSessionWizard`, read-only enforcement, inline diff, incremental cache updates, and post-sync `PUSH` via `SharedResourcesManager` |
| **`intellij/`** | Swing Pre-Sync dialog in `AddReferencePointToSessionWizard`, read-only enforcement, inline diff, incremental cache updates, and post-sync `PUSH` via `LocalFilesystemModificationHandler` |
| **`lsp/` + `vscode/`** | JSON-RPC contract (`saros/preSyncPrompt` + `saros/preSyncResolve` / `PreSyncPlan`), CSP-compliant Webview modal in VS Code / VSCodium (matching `IncomingResourcesPanel`), local `~/.saros/sync-state/` |
| **`server/`** | See [server/CONCEPT.md](../server/CONCEPT.md) (§ 4.7) (incremental `checksums.dat`, `(lastSyncedEventId, lastSyncedAuditGeneration)` timeline context, `PRE_LOCAL_SYNC` snapshot, per-project lock, audit log, and broadcast) |

---

## 7. Related Specifications
- [`CORE_CONCEPT.md`](CORE_CONCEPT.md) — Current `saros.core` architecture and cross-IDE foundation.
- [`IDE_CONCEPT.md`](IDE_CONCEPT.md) — Unified UX and behavior contract across Eclipse, IntelliJ, and VS Code / VSCodium.
- [`../server/CONCEPT.md`](../server/CONCEPT.md) — Headless Standalone Saros Host Server specification (incl. § 4.7 offline sync & snapshots).
