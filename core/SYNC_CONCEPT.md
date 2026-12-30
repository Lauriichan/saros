# Konzept: Core Pre-Sync & Offline-Abweichungssynchronisation

> Gemeinsames Soll-Konzept für `saros.core` sowie die lokalen IDEs (**Eclipse**, **IntelliJ** und **VS Code / VSCodium** via `saros.lsp`) zur sicheren Erkennung und Auflösung lokaler Abweichungen beim Beitreten zu **normalen P2P-Sessions** und **Standalone-Server-Sessions**.
>
> *Der rein serverseitige Teil (inkrementelles `checksums.dat`, `(eventId, auditGeneration)`-Timeline-Kontext, `PRE_LOCAL_SYNC`-Sicherheits-Snapshot, Per-Project-Lock, Audit-Log-Protokollierung und Broadcast) ist bewusst ausgelagert in [server/CONCEPT.md § 4.7](../server/CONCEPT.md#47-offline-änderungen--nachsynchronisation-server-anteil).*

## Inhalt
1. [Ziel & Problemstellung](#1-ziel--problemstellung)
2. [Inkrementeller 3-Wege-Baseline-Vergleich (`localCurrent` / `localBase` / `remoteCurrent`)](#2-inkrementeller-3-wege-baseline-vergleich-localcurrent--localbase--remotecurrent)
3. [Einheitlicher Pre-Sync-Abweichungs-Dialog (Eclipse, IntelliJ & VS Code)](#3-einheitlicher-pre-sync-abweichungs-dialog-eclipse-intellij--vs-code)
4. [Ablauf: Normale P2P-Sessions vs. Standalone-Server](#4-ablauf-normale-p2p-sessions-vs-standalone-server)
5. [Zusammenspiel mit `.gitignore` & `.sarosignore`](#5-zusammenspiel-mit-gitignore--sarosignore)
6. [Core-Architektur & Umsetzungsplan](#6-core-architektur--umsetzungsplan)

---

## 1. Ziel & Problemstellung

Wenn ein Nutzer in einer bestehenden Saros-`AbstractIncomingResourceNegotiation` ein eingehendes Projekt auf einen **bereits vorhandenen lokalen Ordner** mappt, überschreibt oder löscht der Standard-Ablauf lokale Dateien auf Basis der Remote-`FileList`, **ohne** vorher transparent nachzufragen:
- Offline bearbeitete oder lokal neu angelegte Dateien gehen stillschweigend verloren.
- In Team-Sessions (sowohl klassisches P2P als auch Standalone-Server) fehlen ein klarer Vergleich, die Möglichkeit einzelne Dateien gezielt zu **pushen**, und eine Option, lokale Dateien einfach per `.sarosignore` zu **schützen**.

Dieses Dokument definiert **einen einheitlichen `saros.core`-Pre-Sync-Mechanismus**, der über Eclipse, IntelliJ und VS Code hinweg identisch funktioniert:
- **Zero-Overhead im Normalfall:** Ist der lokale Ordner identisch zur Remote-`FileList` (oder ein neuer leerer Zielordner), erscheint **kein Dialog** — der Join läuft sofort durch.
- **Kein stiller Datenverlust:** Bestehen echte Abweichungen auf einem vorhandenen Zielordner, entscheidet der Nutzer explizit pro Datei oder global.
- **P2P- und Server-tauglich:** Normale P2P-Sessions arbeiten rein checksum-basiert; Standalone-Server-Sessions reichern denselben Workflow über einen schlanken Hook (`SyncBaseline`) mit Snapshot-Wissen an.

---

## 2. Inkrementeller 3-Wege-Baseline-Vergleich (`localCurrent` / `localBase` / `remoteCurrent`)

Vor Beginn des eigentlichen Archiv-/Recovery-Transfers berechnet `saros.core` einen **echten 3-Wege-Vergleich pro Datei** — unabhängig davon, ob es sich um eine klassische P2P-Session oder eine Standalone-Server-Session handelt (und völlig unabhängig von der Audit-Log-Retention!).

### 2.1 Lokaler inkrementeller Checksum-Cache (`localBase`)
- Jeder lokale Saros-Client (Eclipse, IntelliJ, VS Code) pflegt eine leichtgewichtige, **strikt lokale** Zustandsdatei pro Projekt unter `~/.saros/sync-state/<key>.json` (geschlüsselt nach Peer-/Server-Bare-JID + Projekt-ID + lokalem Pfad — **niemals** synchronisiert!):
  - **`lastSyncedChecksums: Map<relativePath, checksum>`** (`localBase`, portabler `/`-Pfad).
  - Optional (nur für Server-Sessions): **`(lastSyncedEventId, lastSyncedAuditGeneration)`** als O(1)-Timeline-Kontext ([2.4](#24-erweiterungs-hook-syncbaseline)).
- **Kein Full-Scan-Overhead & crash-sicher:**
  - `lastSyncedChecksums` wird beim Join einmalig aus der ausgehandelten `FileList` initialisiert.
  - Danach wird es **inkrementell pro einzelner Datei** aktualisiert, sobald eine Datei synchronisiert, angelegt, gelöscht, verschoben oder geflusht wird (debounced zusammen mit normalen Edit-Flushes — Mikrosekunden pro Datei, **kein** vollständiges Projekt-Re-Hashing beim Trennen).
  - Selbst bei abruptem IDE-Absturz oder Verbindungsabbruch bleibt die Baseline bis zur letzten bestätigten Änderung intakt.

### 2.2 Ignore-Regeln beim Vergleich
Alle drei Quellen werden beim Vergleich strikt identisch ausgewertet:
1. **Hart ausgeschlossen (nie verglichen, nie übertragen, nie gelöscht):** `.git/` und `.sarosignore` (auf jeder Ebene).
2. **`GitIgnoreMatcher`:** Root- und verschachtelte `.gitignore`-Dateien.
3. **`ShareSelectionFilter` / `ShareSelectionRegistry`:** Root- und verschachtelte `.sarosignore`-Dateien (inkl. `excludeUnlistedRootFiles` und `excludeUnlistedDirs`).

### 2.3 Exakte 3-Wege-Klassifikation (mit 2-Wege-Fallback)
Für jede nicht ignorierte Datei werden verglichen:
- **`localCurrent`**: aktuelle Live-Checksum auf der lokalen Festplatte (nach Zeilenenden-Normalisierung; `null`, wenn lokal nicht vorhanden).
- **`localBase`**: gespeicherte Checksum aus `lastSyncedChecksums` (`null`, wenn nie zuvor synchronisiert / gelöscht).
- **`remoteCurrent`**: eingehende Checksum aus der Remote-`FileList` (P2P-Host bzw. Server-`checksums.dat`; `null`, wenn remote nicht vorhanden).

| Bedingung (`localBase` vorhanden) | Status | Bedeutung | Standard-Aktion |
|---|---|---|---|
| `localCurrent == remoteCurrent` *(inkl. beide `null`)* | **`IDENTICAL`** | Keine Abweichung | No-op — wird nicht im Dialog gelistet |
| `localCurrent == localBase && localCurrent != remoteCurrent` | **`REMOTE_ONLY_CHANGED`** | Lokal **keine** Offline-Änderung — nur Remote geändert/gelöscht/angelegt | Sicheres automatisches **`PULL`** *(kein Konflikt-Popup nötig!)* |
| `localCurrent != localBase && remoteCurrent == localBase` | **`LOCAL_ONLY_CHANGED`** | Nur lokal geändert/angelegt/gelöscht — Remote unverändert | Sicherer **`PUSH`**-Kandidat *(mit Schreibrecht; keine Remote-Kollision)* |
| `localCurrent != localBase && remoteCurrent != localBase && localCurrent != remoteCurrent` | **`CONFLICT`** | Beide Seiten haben dieselbe Datei unterschiedlich geändert | Im Pre-Sync-Dialog **prominent markiert** → explizite Einzelentscheidung (`PULL` default) |

- **2-Wege-Fallback ohne `localBase` (erstmaliger Join in bestehenden lokalen Ordner):**
  - Existiert eine Datei beidseitig mit unterschiedlicher Checksum → **`MODIFIED`** (wie Konflikt behandelt → Dialog).
  - Existiert sie nur lokal → **`LOCAL_ONLY`** (`PUSH` / `EXCLUDE_LOCAL` / `PULL`).
  - Existiert sie nur remote → **`REMOTE_ONLY`** (`PULL`).

Gibt es weder `LOCAL_ONLY_CHANGED` noch `CONFLICT` (noch `MODIFIED`/`LOCAL_ONLY` im 2-Wege-Fallback) — liegen also ausschließlich `IDENTICAL` und/oder `REMOTE_ONLY_CHANGED` vor — läuft der Join **komplett ohne Konflikt-Popup** direkt per automatischem `PULL` durch!

### 2.4 Erweiterungs-Hook `SyncBaseline`
Um P2P-Sessions schlank zu halten und gleichzeitig dem Standalone-Server Timeline-Kontext zu ermöglichen, definiert `saros.core` das optionale Interface **`SyncBaseline`**:
- **Standard-P2P-Session:** keine `SyncBaseline` vorhanden → der 3-Wege-Vergleich (`localCurrent` / `localBase` / `remoteCurrent`) funktioniert dennoch **vollständig**.
- **Standalone-Server-Session:** liefert zusätzlich O(1)-Timeline-Kontext über `(serverLastEventId, currentGeneration)`, `timelineChanged` (erkennt Server-Rollbacks/Resets!), optional *„N Server-Änderungen seit #lastSyncedEventId“* sowie `activeOpenFiles[]` (siehe [server/CONCEPT.md § 4.7](../server/CONCEPT.md#47-offline-änderungen--nachsynchronisation-server-anteil)).

---

## 3. Einheitlicher Pre-Sync-Abweichungs-Dialog (Eclipse, IntelliJ & VS Code)

Der Dialog wird **ausschließlich** angezeigt, wenn `CONFLICT` oder `LOCAL_ONLY_CHANGED` (bzw. im 2-Wege-Fallback `MODIFIED` / `LOCAL_ONLY`) — oder ein Server-Rollback (`timelineChanged: true`) — erkannt wurde. Reine `REMOTE_ONLY_CHANGED`-Updates werden sicher automatisch gepullt.

### 3.1 Aufbau & Informationsanzeige
- **Zusammenfassungs-Kopfzeile:** Zähler für `Konflikt`, `Nur lokal geändert`, `Nur Remote geändert` (bzw. im 2-Wege-Fallback `Geändert`, `Nur lokal`, `Nur Remote`) sowie bei Server-Sessions optional das Timeline-Badge (*„N Server-Änderungen seit #lastSyncedEventId“* bzw. Warnbanner bei *„Server-Rollback erkannt (`timelineChanged`)“*).
- **Filterbare Dateitabelle:**
  - Spalten: **`Pfad`**, **`Status`** (Badge: `Konflikt` / `Nur lokal geändert` / `Nur Remote geändert` bzw. `Geändert` / `Nur lokal` / `Nur Remote`), **`Aktion`** (Dropdown pro Datei), optional **`Diff`** (Inline-Vorschau für Textdateien).
  - Suchfeld & Status-Filter-Chips.
- **Warnbanner bei aktiven Remote-Editoren:** Ist eine auf `PUSH` gestellte Datei aktuell im Editor eines aktiven Remote-Teilnehmers geöffnet, markiert der Dialog die Zeile mit einem Warn-Badge (*„Gerade offen bei Alice“*), damit keine laufende Arbeit versehentlich überschrieben wird.

### 3.2 Pro-Datei-Aktionen (`FileSyncResolution`)
| Aktion | Wirkung | Verfügbarkeit |
|---|---|---|
| **`PULL`** | Remote-/Host-Version übernehmen *(Default bei Konflikt; entfernt `LOCAL_ONLY` oder ersetzt `MODIFIED`)* | Immer |
| **`PUSH`** | Lokale Version an Host/Server hochladen *(ersetzt `MODIFIED` oder legt `LOCAL_ONLY` remote an)* | Nur mit Schreibrecht (`WRITE_ACCESS` / `PROJECT_MEMBER`+) |
| **`EXCLUDE_LOCAL`** | Lokale Datei unangetastet behalten **und** in der lokalen `.sarosignore` eintragen *(verhindert Überschreiben, ohne Remote zu verändern)* | Immer |

### 3.3 Globale Aktionen
- ***Alle Remote übernehmen*** — setzt alle Einträge auf `PULL`.
- ***Alle zum Host/Server pushen*** *(nur mit Schreibrecht)* — setzt `LOCAL_ONLY_CHANGED` / `CONFLICT` (bzw. `MODIFIED` / `LOCAL_ONLY`) auf `PUSH` (lässt `REMOTE_ONLY_CHANGED` / `REMOTE_ONLY` auf `PULL`).
- ***In neuen Ordner auschecken*** — bricht das Mapping auf den bestehenden Ordner ab und lässt einen frischen leeren Zielordner wählen.
- ***Abbrechen*** — bricht die Resource-Negotiation sauber ab (`CancelOption.NOTIFY_PEER`), lokale Dateien bleiben vollständig unberührt.

### 3.4 Verhalten bei Read-Only (`READONLY_ACCESS` / `PROJECT_VIEWER`)
- `PUSH`-Optionen (pro Datei und global) sind **deaktiviert bzw. ausgeblendet**.
- Ein deutlicher Hinweis erklärt, dass lokale Änderungen mit aktuellem Leserecht nicht hochgeladen werden können.
- Der Nutzer kann stattdessen gezielt **`PULL`**, **`EXCLUDE_LOCAL`** (lokale Arbeit per `.sarosignore` schützen), ***In neuen Ordner auschecken*** oder ***Abbrechen*** wählen.

---

## 4. Ablauf: Normale P2P-Sessions vs. Standalone-Server

### 4.1 Normale P2P-Sessions (Host ↔ Clients)
1. **Erkennung:** Während `AbstractIncomingResourceNegotiation` erstellt der Client auf dem gewählten lokalen Ordner den `FileListDiff` (ohne `SyncBaseline`).
2. **Entscheidung:** Bei Abweichungen öffnet die IDE den Pre-Sync-Dialog und baut den **`PreSyncPlan`** (`Map<Path, FileSyncResolution>`).
3. **`EXCLUDE_LOCAL` zuerst:** Alle als `EXCLUDE_LOCAL` markierten Pfade werden **vor** dem Transfer über `ShareSelectionRegistry.excludeResource(...)` registriert und in der lokalen `.sarosignore` gespeichert — damit überschreibt oder löscht der Transfer sie garantiert nicht.
4. **`PUSH`-Schutz während des Incoming-Transfers:** Alle als `PUSH` markierten Pfade werden temporär von der eingehenden Überschreibung/Löschung ausgenommen (die lokalen Bytes bleiben erhalten).
5. **`PULL`-Transfer:** Alle übrigen (`PULL`-)Dateien laufen ganz normal über den bestehenden Saros-Archiv-/Recovery-Transfer.
6. **Anschließender `PUSH`:** Unmittelbar nach erfolgreichem Abschluss der Negotiation (sofern `WRITE_ACCESS` besteht) versendet der Client alle `PUSH`-Dateien als reguläre Saros-Aktivitäten (`FileActivity.created(...)` mit LF-Normalisierung für Textdateien bzw. `FolderCreatedActivity` für neue Ordner; optional mit kurzer Bestätigung auf Host-Seite).

### 4.2 Standalone-Server-Sessions
Die lokalen IDEs verwenden **exakt denselben Pre-Sync-Dialog und `PreSyncPlan`**. Zusätzlich merkt sich der Client pro Server-Projekt die zuletzt synchronisierte **`(lastSyncedEventId, lastSyncedAuditGeneration)`** (nicht `snapshotId`, da Snapshots nur verzögert oder deaktiviert laufen!). Der Server vergleicht dieses Paar gegen `audit-meta.json`, meldet `UP_TO_DATE` / `FAST_FORWARD_LOCAL_AHEAD` / `REMOTE_AHEAD` / `DIVERGED` (inkl. Rollback-/Timeline-Wechsel-Erkennung bei abweichender `auditGeneration`) sowie `activeOpenFiles[]`, erstellt vor jedem Offline-Push automatisch einen **`PRE_LOCAL_SYNC`**-Sicherheits-Snapshot (sofern `snapshotsEnabled == true`) unter dem Per-Project-Lock und protokolliert alle gepushten Änderungen im Projekt-Audit-Log.

> **Details zum Server-Anteil:** Siehe [server/CONCEPT.md § 4.7](../server/CONCEPT.md#47-offline-änderungen--nachsynchronisation-server-anteil).

---

## 5. Zusammenspiel mit `.gitignore` & `.sarosignore`

- **Konsistente core-Basis:** Alle IDEs nutzen `core`'s `GitIgnoreMatcher` (`Root` + verschachtelte `.gitignore`) sowie `ShareSelectionFilter` / `ShareSelectionRegistry` (`Root` + verschachtelte `.sarosignore`).
- **`.sarosignore` bleibt strikt lokal:** Wird eine Datei im Pre-Sync-Dialog auf **`EXCLUDE_LOCAL`** gesetzt, landet sie ausschließlich in der lokalen `.sarosignore` (die selbst unanchoriert in `.gitignore` steht und niemals synchronisiert wird). So behalten Nutzer experimentelle lokale Dateien ohne Konflikt mit dem Team oder Git.
- **Kein Umgehen server-/projektweiter Ignores:** Selbst bei `PUSH` werden `.git/`, `.sarosignore` und von `.gitignore` erfasste Pfade nicht hochgeladen.
- **Zeilenenden-Normalisierung:** Textvergleiche und `PUSH`-Inhalte nutzen die bestehende LF-Normalisierung (`LineSeparatorNormalizationUtil`), sodass Windows-CRLF und Unix-LF keine Schein-Konflikte (`MODIFIED`) auslösen.

---

## 6. Core-Architektur & Umsetzungsplan

### 6.1 Gemeinsame `saros.core`-Typen (`saros.negotiation.presync`)
- **`FileSyncStatus` (Enum):** `IDENTICAL`, `REMOTE_ONLY_CHANGED`, `LOCAL_ONLY_CHANGED`, `CONFLICT` *(3-Wege)* sowie `MODIFIED`, `LOCAL_ONLY`, `REMOTE_ONLY` *(2-Wege-Fallback ohne `localBase`)*.
- **`FileSyncResolution` (Enum):** `PULL`, `PUSH`, `EXCLUDE_LOCAL`.
- **`SyncBaseline` (optionales Interface/Record):** `state` (`NONE` / `UP_TO_DATE` / `FAST_FORWARD_LOCAL_AHEAD` / `REMOTE_AHEAD` / `DIVERGED`), `serverLastEventId` (`BigInteger`-Dezimal-String), `currentGeneration` (`BigInteger`-Dezimal-String), `timelineChanged` (`boolean`), `serverChangesSince` (optional, falls noch in `audit.jsonl`), `activeOpenFiles` (`Set<Path>`).
- **`PreSyncFileEntry`:** `relativePath` (portabler `/`-String), `status`, `localSize`, `remoteSize`, `openByRemoteUsers`, `binary`, `defaultResolution`.
- **`PreSyncPlan`:** `Map<Path, FileSyncResolution>` + Hilfsmethoden `getPullPaths()`, `getPushPaths()`, `getExcludeLocalPaths()`, `hasInteractiveChanges()`.
- **Integration in `AbstractIncomingResourceNegotiation`:**
  - Optionaler Pre-Sync-Hook nach `FileListDiff`- / 3-Wege-Erstellung (`localCurrent` / `localBase` / `remoteCurrent`) und vor Archiv-/Missing-Files-Anforderung.
  - Wendet `EXCLUDE_LOCAL` über `ShareSelectionRegistry` an, spart `PUSH`-Pfade beim Überschreiben/Löschen aus, aktualisiert `lastSyncedChecksums` inkrementell pro bestätigter Datei und übergibt `plan.getPushPaths()` an einen Post-Negotiation-Callback (in P2P: reguläre `FileActivity`-Dispatches; beim Server: `PUSH_OFFLINE_SYNC`-Batch).
- **Lokal gespeicherte Client-Baseline (`~/.saros/sync-state/<key>.json`, nie synchronisiert):**
  - Speichert pro `(peerOrServerBareJid, projectIdOrRefPointId, localPath)` inkrementell **`lastSyncedChecksums: Map<relativePath, checksum>`** (`localBase`, funktioniert identisch für P2P und Server!) sowie für Server-Sessions zusätzlich **`(lastSyncedEventId, lastSyncedAuditGeneration)`** (Dezimal-Strings).

### 6.2 Modul-Aufteilung & Phasen
| Modul | Aufgabe |
|---|---|
| **`core/`** | `FileSyncStatus`, `FileSyncResolution`, `SyncBaseline`, `PreSyncFileEntry`, `PreSyncPlan`, `LocalSyncStateStore` (inkrementelles `lastSyncedChecksums`), `PreSyncPlanner` (3-Wege + 2-Wege-Fallback auf Basis von `FileListDiff`, `GitIgnoreMatcher`, `ShareSelectionFilter`), Hook in `AbstractIncomingResourceNegotiation` + JUnit-Tests |
| **`eclipse/`** | SWT-Pre-Sync-Dialog (`PreSyncResolutionDialog`) in `AddReferencePointsToSessionWizard`, Read-Only-Sperre, Inline-Diff, inkrementelle Cache-Updates & Post-Sync-`PUSH` über `SharedResourcesManager` |
| **`intellij/`** | Swing-Pre-Sync-Dialog in `AddReferencePointToSessionWizard`, Read-Only-Sperre, Inline-Diff, inkrementelle Cache-Updates & Post-Sync-`PUSH` über `LocalFilesystemModificationHandler` |
| **`lsp/` + `vscode/`** | JSON-RPC-Vertrag (`saros/preSyncPrompt` + `saros/preSyncResolve` / `PreSyncPlan`), CSP-freies Webview-Modal in VS Code / VSCodium (analog `IncomingResourcesPanel`), lokales `~/.saros/sync-state/` |
| **`server/`** | Siehe [server/CONCEPT.md § 4.7](../server/CONCEPT.md#47-offline-änderungen--nachsynchronisation-server-anteil) (inkrementelles `checksums.dat`, `(lastSyncedEventId, lastSyncedAuditGeneration)`-Timeline-Kontext, `PRE_LOCAL_SYNC`-Snapshot, Per-Project-Lock, Audit Log & Broadcast) |
