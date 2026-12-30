# Konzept: Einheitliches Cross-IDE-UI & Parity-Contract (Eclipse, IntelliJ & VS Code / VSCodium)

> Verbindliche Architektur- und UX-Spezifikation für **alle drei IDE-Clients** dieses Forks (**Eclipse 2026-12**, **IntelliJ IDEA 2026.3** und **VS Code / VSCodium** über `saros.lsp`). Beschreibt das gemeinsame Verhalten über alle IDEs hinweg sowie bewusst abgegrenzte IDE-spezifische Unterschiede.
>
> *Grundlagen im Kern stehen in [CORE_CONCEPT.md](CORE_CONCEPT.md); die geplante 3-Wege-Offline-Nachsynchronisation steht in [SYNC_CONCEPT.md](SYNC_CONCEPT.md); der geplante Standalone-Server steht in [../server/CONCEPT.md](../server/CONCEPT.md).*

## Inhalt
1. [Ziel & 1:1 Cross-IDE Parity Contract](#1-ziel--11-cross-ide-parity-contract)
2. [Workbench-Layout, Toolbar & Views](#2-workbench-layout-toolbar--views)
3. [Session- & Kontakte-Baum (`Saros` View)](#3-session---kontakte-baum-saros-view)
4. [Kollaboratives Editor-Rendering, Farben & Follow Mode](#4-kollaboratives-editor-rendering-farben--follow-mode)
5. [Projekt-Sharing, Incoming-Dialoge & Explorer-Integration](#5-projekt-sharing-incoming-dialoge--explorer-integration)
6. [Einheitliche Settings & Custom Notification Sounds](#6-einheitliche-settings--custom-notification-sounds)
7. [Bewusste IDE-spezifische Unterschiede (Kompakt-Matrix)](#7-bewusste-ide-spezifische-unterschiede-kompakt-matrix)
8. [Verweise auf verwandte Spezifikationen](#8-verweise-auf-verwandte-spezifikationen)

---

## 1. Ziel & 1:1 Cross-IDE Parity Contract

Alle drei Clients basieren auf demselben **`saros.core`** (Java 25, Gradle `9.9.4`, Relay-Only-XMPP) und verhalten sich gegenüber dem Nutzer funktional **1:1 konsistent**:

| IDE-Client | Paketierung & Laufzeit | Version / Kompatibilität |
|---|---|---|
| **Eclipse 2026-12** (`Platform 4.42`) | OSGi Drop-in (`build/distribution/eclipse/saros-eclipse-dropin.zip`), versioniertes Bundle-JAR (`saros.eclipse_16.0.1.<timestamp>.jar`) | Quell-`MANIFEST.MF`: `16.0.1` |
| **IntelliJ IDEA 2026.3** | Dynamic Plugin (`build/distribution/intellij/saros-intellij.zip`, `saros.private:0.3.0`) | `<idea-version since-build="263" until-build="263.*" />`, Dynamic Plugin Eligible |
| **VS Code / VSCodium** | Extension (`build/distribution/vscode/saros-vscode.vsix`, `0.1.0`) + gebündelter Java-25-Language-Server `saros.lsp.jar` über `--stdio` | `vscode >= 1.85.0`, `extensionDependencies: ["redhat.java"]`, 100 % VSCodium-kompatibel |

Verbindliche Grundsätze für alle drei Clients:
- **Zero-Telemetry & 100 % Open Source:** keine proprietären Microsoft- oder Marketplace-only-APIs; VS Code nutzt ausschließlich offene APIs (funktioniert identisch in VSCodium).
- **Saubere Transport-Trennung in `saros.lsp`:** Im `--stdio`-Modus wird `System.out` vor dem ersten Logger-Aufruf auf `System.err` umgeleitet (`SarosLauncher`), sodass `stdout` strikt JSON-RPC bleibt.
- **Gemeinsamer Account-Store:** Alle drei IDEs teilen `~/.saros/config.dat`, verwalten ihren **eigenen aktiven Default-Account** jedoch unabhängig in den jeweiligen IDE-Präferenzen (`PreferenceConstants.DEFAULT_ACCOUNT_JID`).

---

## 2. Workbench-Layout, Toolbar & Views

### 2.1 Getrennte Haupt-Views
- **`Saros`** *(Session & Kontakte)*: schlanke Tree-View **ohne** eingebetteten Chat mit klarer Online-/Offline-Statusanzeige, Teilnehmer- und Kontaktbaum.
  - Eclipse: `SarosView`
  - IntelliJ: `SarosMainPanelView` + `SessionAndContactsTreeView`
  - VS Code: `saros.sessionContactsView` im **`activitybar`**-Container `saros` *(vom Nutzer frei in die Secondary Side Bar verschiebbar; keine `secondarySideBar`-Warnung im Runtime Status)*
- **`Saros Chat`**: dedizierte, eigenständige View mit **Tab-Folder** (ein `Session Chat`-Tab sowie ein Tab pro 1-on-1-Direktchat):
  - Eclipse: `SarosChatView` + `ChatRoomsComposite` + `IRCStyleChatDisplay`
  - IntelliJ: `SarosChatToolWindowFactory` + `SarosChatPanel`
  - VS Code: `saros.chatView` (`ChatViewProvider`)
  - Gemeinsames Chat-Verhalten: **Multiline-Input** (`Enter` sendet, `Shift+Enter` fügt Zeilenumbruch ein), automatischer **Text-Umbruch**, farbiger Absender-Name mit optionalem gedimmtem `#1`/`#2`-Disambiguierungs-Suffix, Live-Aktualisierung bei Nickname- und Farbwechseln sowie konsistente Unterdrückung eigener MUC-Echoes bei Sound-Ereignissen.

### 2.2 Eclipse-artiger Connect + Account-Dropdown
In allen drei IDEs arbeitet der Verbindungs-Button als **Split-Button** nach Eclipse-Vorbild:
- **Hauptklick (`Connect` / `Disconnect`):**
  - Getrennt → verbindet **sofort** mit dem Default-Account dieser IDE (bei leerem Account-Store wird der Account-Anlage-Dialog geöffnet).
  - Verbunden oder verbindend → trennt sofort.
  - Tooltip zeigt die konkrete JID (`Connect (<defaultBareJid>)` bzw. `Disconnect (<connectedBareJid>)`).
- **Benachbarter Dropdown-Pfeil (`Switch Account / Manage Accounts`):**
  - Listet alle Accounts aus `~/.saros/config.dat` mit Kennzeichnung **`(connected)`** und **`(default)`**.
  - Ein Klick auf einen Account wechselt direkt (trennt ggf. laufende Verbindung sauber zuerst).
  - Bietet direkten Zugriff auf **`Manage Accounts…`** (CRUD-Verwaltung) und **`Disconnect`** (aktiv nur bei aktiver Verbindung).
  - Umsetzung: Eclipse `ConnectDisconnectAction`, IntelliJ `ConnectButton` + `ArrowDown`-Action in `SarosMainPanelView`/`SarosToolbar`, VS Code `saros.accountDropdown` (`$(chevron-down)`) auf `navigation@2`.

---

## 3. Session- & Kontakte-Baum (`Saros` View)

### 3.1 `Shared Projects` / `Shared Root Directories`
- Sobald eine Session laufende geteilte Projekte/Ordner enthält, erscheint ein **`Shared Projects`**- (Eclipse/VS Code) bzw. **`Shared Root Directories`**-Gruppenknoten **als erstes Kind unter `Session`**, alphabetisch sortiert und über den Teilnehmern gepinnt:
  - Eclipse: `SharedProjectsHeaderElement` + `SharedProjectElement` (adaptiert sauber auf `IProject`/`IResource`, nie auf `User.class`, damit Teilnehmer-Menüs unberührt bleiben; aktualisiert und auto-expandiert auf `resourcesAdded`).
  - IntelliJ: `SessionInfo` (`ModuleGroup`) + `ReferencePointInfo` (`Module`).
  - VS Code: `sharedFolders`-Gruppe in `SessionContactsProvider`.

### 3.2 Teilnehmer-Knoten & native Dateityp-Icons
- **Lokaler Nutzer:** zeigt `preferences.getLocalDisplayName()` (`LOCAL_NICKNAME`, Fallback **`"Me"`**), konfigurierte Farbe und `Host`-Kennung.
- **Remote-Teilnehmer:** zeigt aufgelösten Namen (`lokaler Override` → `Roster-Nickname` → `Bare-JID`), optional gedimmtes graues **`#1` / `#2`**-Suffix (`NicknameDisambiguator`), `(following)`-Hinweis im Follow Mode und `Read-Only`-Status.
- **Geöffnete Datei als Kindknoten:**
  - Zeigt den **relativen Pfad** mit dem **echten nativen Dateityp-Icon** der jeweiligen IDE (z. B. Java-, `pom.xml`-, Markdown-, JSON-Icon):
    - Eclipse: `AwarenessInformationTreeElement` via `IWorkbenchAdapter` / `EditorRegistry.getImageDescriptor(fileName)` mit handle-sicherem `IMAGE_CACHE` (`display.disposeExec`) und `IMG_OBJ_FILE`-Fallback.
    - IntelliJ: `SessionAndContactsTreeView.resolveFileIcon(...)` via `FileTypeManager.getInstance().getFileTypeByFileName(...)` (thread-safe, ohne VFS-/Read-Lock-Blockade auf dem EDT), Fallback `AllIcons.FileTypes.Any_type`.
    - VS Code: `item.resourceUri = vscode.Uri.parse(element.uri)` + `item.iconPath = vscode.ThemeIcon.File` (behält den relativen Pfad als `item.label` bei).
  - Klick / Doppelklick (bzw. Kontextmenü **`Jump to Editing Position`**) öffnet die Datei und springt exakt zur aktuellen Cursor-/Viewport-Position.

### 3.3 Kontakte-Baum, Subscriptions & File Transfer
- **Online-/Offline-Status** und eindeutige **Subscription-Zustände**:
  - `(subscription canceled)` bei `SUBSCRIPTION_CANCELED` (`ItemType.none`/`from`)
  - `(request pending)` bei `SUBSCRIPTION_PENDING`
  - Kontextaktion **`Send Contact Request`** (`requestSubscription`) zum erneuten Anfragen.
- **Eingehende Kontaktanfrage:** Dialog mit **Accept** (optional sofort mit lokalem Nickname) / **Decline** (ohne Race Condition auf Roster-Push).
- **`Change Nickname…`:** speichert lokale per-JID-Overrides (`REMOTE_NICKNAMES`) — funktioniert auch für Nicht-Kontakte in einer Session **ohne** Freundschaftsanfrage.
- **Kontakt entfernen** (mit Schutz gegen Entfernen aktiver Session-Teilnehmer).
- **1-on-1-Chat öffnen** (öffnet eigenen Tab in `Saros Chat`).
- **XMPP File Transfer (`Send File…` / eingehende Annahme):** direkt aus dem Kontakt- und Teilnehmer-Kontextmenü **innerhalb und außerhalb von Sessions**, mit sicherer Dateinamen-Sanitierung (`sanitizeFileName` gegen Path Traversal).

### 3.4 Host-Moderation
Nur für den **Host** und niemals für den lokalen Nutzer selbst:
- **`Grant Write Access`** / **`Restrict to Read-Only`** (`changePermission` auf Hintergrund-Thread).
- **`Remove from Session`** (`kickUser`).

---

## 4. Kollaboratives Editor-Rendering, Farben & Follow Mode

### 4.1 Moderner Color-Picker & Live-`color_hex`-Sync
Alle drei IDEs bieten einen identischen modernen Color-Dialog (Eclipse `ChangeColorAction`, IntelliJ `ChangeColorDialog`, VS Code `ColorPickerPanel`):
- **12 kuratierte Preset-Farben**, freie **RGB/Hex-Eingabe** (`#RRGGBB`), **Highlight-Tint-Slider (`10..100 %`)**, **Live-Preview** und Checkbox **`Always use Saros color for editor selections`**.
- Änderungen an `FAVORITE_SESSION_COLOR_HEX` werden über `InfoManager` (`color_hex`) **live** zwischen allen IDEs synchronisiert (auch außerhalb aktiver Sessions).
- **Eigene Selektion immer in Saros-Farbe (nativ pro IDE):**
  - Kein halbtransparentes Doppel-Overlay über fremder Selektionsfarbe, sondern native Selektionsfärbung pro IDE mit **sauberem Backup & Restore** beim Deaktivieren, beim Session-Ende, beim Wechsel auf ungeteilte Dateien und beim Deaktivieren/Schließen des Plugins.

### 4.2 Remote-Selektionen, Contribution-Highlights & Inline-Cursor-Nickname-Pills
- **Contribution-Highlights** lassen sich global über Settings live ein- und ausschalten (ohne gespeicherte Beitragsoffsets zu verlieren).
- **Remote-Selektionen** erscheinen in der Live-Farbe des Nutzers (mit einheitlicher 5-Farben-Fallback-Palette).
- **Inline-Cursor-Nickname-Pills** zeigen an jedem Remote-Cursor einen **2px-Cursor-Balken** + abgerundete, kontrastreiche **Nickname-Pill** (inkl. `#1`/`#2`-Suffix) **strikt oberhalb** von Selection-Fills:
  - Eclipse: `RemoteCursorStrategy` direkt im `AnnotationPainter` (folded Widget-Offset, 2-Zeilen-Redraw beim Löschen, `gc`-Clip-Erweiterung, gecachte pro-Widget `Font`s mit `DisposeListener`, intelligente End-of-Line- vs. Above-Line-Platzierung).
  - IntelliJ: `SelectionAnnotation` + `RemoteCaretRenderer` (mit Disposed- und Bounds-Guards, sauberem Line-Split bei `\n`).
  - VS Code: `CollabEditorManager` Decorations (Live-Refresh bei `colorChanged`/`sessionChanged` ohne Flackern, disambiguierte `.disambig`-Anzeige, saubere Disposal-Logik bei `markResourceExcluded`).

### 4.3 Follow Mode & `Jump to Editing Position`
- **Durchgehende Bare-JID-Normalisierung** (verhindert Mismatches zwischen `user@domain/Saros` und `user@domain`, case-insensitive Vergleiche in `saros.lsp`, Eclipse, IntelliJ und VS Code).
- **Sofortiger Sprung** auf Aktivierung: öffnet die aktive Datei des Nutzers **und** scrollt zur aktuellen Cursor-/Viewport-Position (mit Fallback auf **`UserEditorStateManager`**, falls noch kein Live-Activity-Event vorlag).
- **Live-Mitfolgen** bei Editor-Wechsel, Viewport-, Selection- und Edit-Events (`saros/sessionChanged` wird in `saros.lsp` über `onRemoteEditorStateChanged` asynchron nachgezogen).
- **Unmissverständliches Feedback:** `(following)` im Session-Tree, `Follow User` ↔ `Stop Following` im Kontextmenü, sichtbares Statusbar-Item in VS Code (`$(eye) Saros: Following <name>`, Klick stoppt Follow), Toast-Rückmeldung beim Starten/Stoppen und **automatischer Reset**, sobald der verfolgte Teilnehmer die Session verlässt (`userLeft`) oder die Session endet (`sessionEnded`).

---

## 5. Projekt-Sharing, Incoming-Dialoge & Explorer-Integration

### 5.1 Outgoing Share (File-Ignore-Tree & Einladungs-Beschreibung)
- **Auf-/zuklappbarer Checkbox-Baum** (Eclipse, IntelliJ, VS Code `SharePickerPanel`):
  - **Smart-Initialzustand:** ignorierte/ausgeschlossene Ordner (z. B. `target/`, `build/`, `node_modules/`) starten **zugeklappt** (`▸`), geteilte Top-Level-Ordner starten **aufgeklappt** (`▾`).
  - Werkzeugleiste: **`Expand All`**, **`Collapse All`**, **`Select All`**, **`Deselect All`**.
  - `indeterminate`-Status für teilweise abgewählte Ordner; `.git/` wird niemals angezeigt oder geteilt.
  - Bestätigen speichert **`.sarosignore`** und trägt `.sarosignore` unanchoriert in **`.gitignore`** ein.
- **Einladungs-Beschreibung** (einheitlich aus Eclipse, IntelliJ und VS Code/`saros.lsp`): enthält pro geteiltem Projekt Name, Dateianzahl und dezimale Größe (`< 1 KB`, `%.2f KB`, `%.2f MB`, `%.2f GB` — unter Ausschluss von `.gitignore`, `.sarosignore` und `.git/`).
- **Sofortiges Cancel-Feedback:** Abbrechen oder Schließen eines Sharing-/Incoming-Dialogs ruft sofort `localCancel(..., CancelOption.NOTIFY_PEER)` auf und bereinigt leere Solo-Sessions.

### 5.2 Incoming Projects (Einheitlicher Bulk-Tabellen-Dialog)
- Identische Tabellen-Ansicht für **1 und N** eingehende Projekte (`Project | Mode | Target`):
  - Erkennung des Projekttyps (`GRADLE`, `MAVEN`, `JAVA`, `GENERIC`).
  - Workspace-Auto-Matching: existierende gleichnamige Projekte werden sauber auf *Existing* vorbelegt.
  - **Saubere Projektnamen:** `Target` zeigt in Eclipse (`LocalRepresentationSelectionPage`) niemals führende `/` oder `\`.
  - Aufklappbarer **`Files to Synchronize`**-Baum zur selektiven Annahme (persistiert `.sarosignore` beim Annehmen; pre-existing `.sarosignore` wird automatisch geladen, fehlende Datei räumt veraltete Registry-Filter ab).

### 5.3 Explorer-Marker, Kontextmenü & Echtzeit-Dateisystem-Sync
- **Autoritative Explorer-Dekorationen** (kein falsches `S`-Badge auf ignorierten Dateien; Eclipse/IntelliJ Decorators, VS Code `SarosFileDecorationProvider` getrieben durch `saros/session/resourceStates` & `saros/resourceStatesChanged` + `.sarosignore`/`.gitignore`-Watcher, dual-case Windows-Pfade).
- **Einheitliches Kontextmenü** in allen drei IDEs:
  - **`Add to Session`** und **`Remove from Session`** sind innerhalb geteilter Projekte während einer aktiven Session **beide sichtbar** (versteckt auf `.sarosignore` selbst).
  - Die jeweils unpassende Aktion ist **ausgegraut** (`enablement` / `<enabledWhen>` / `setEnabled`), niemals springend ein-/ausgeblendet.
- **Live-Dateisystem-Sync mit Echo-Schutz & LF/CRLF-Normalisierung:**
  - Datei-/Ordner-Create, Delete (rekursiv Kinder vor `FolderDeletedActivity`) und Rename (`MOVED` innerhalb desselben Reference Points) werden live synchronisiert (`saros/filesystem/files{Created,Deleted,Renamed}` in `saros.lsp`).
  - **2-Sekunden-Echo-Suppression** verhindert Endlosschleifen nach eingehenden Remote-FS-Aktivitäten.
  - **Interne LF-Normalisierung** in `DocumentBuffer` / `LocalDocumentModificationActivityDispatcher` (Disk-Saves in VS Code stellen ursprüngliches `\r\n` über `getDiskContent()` wieder her).

---

## 6. Einheitliche Settings & Custom Notification Sounds

Alle drei IDEs konsolidieren ihre Einstellungen in **einer einzigen, rahmenlosen Settings-Ansicht** mit sauberen Section-Überschriften/Trennlinien (keine Box-Rahmen; **keine** Custom-MUC-Server-Einstellung):

| Gruppe | Einstellung | Default | Live-Wirkung |
|---|---|---|---|
| **Accounts** | Shared `~/.saros/config.dat` + per-IDE Default | — | Hinzufügen/Bearbeiten/Löschen/Default, automatischer `mtime`-Reload |
| **Connection & Network** | Auto-Connect | `false` / IDE-Standard | Verbindet Default-Account beim Start |
| | Force IBB Relay Transport | `true` (`lsp`) / konfigurierbar | Erzwingt XMPP In-Band Bytestreams |
| **Personalization & Appearance** | Display Nickname (`LOCAL_NICKNAME`) | `""` → `"Me"` | Sofortiger Live-Refresh in Session-Tree, Chat & Editoren |
| | User Color (`#RRGGBB`) + Highlight Tint (`10..100 %`) | Palette / `60 %` | Broadcast via `color_hex`, Live-Refresh |
| | Always use Saros color for editor selections | `false` | Aktiviert/restauriert native Selektionsfarbe |
| | Show contribution highlights | `true` | Blendet Remote-Edit-Tints live ein/aus |
| **Session Behavior** | Instant session start preferred | `true` | Bevorzugt direkten Session-Start beim Teilen |
| | Auto-stop empty session | **`prompt`** (`prompt` \| `always` \| `never`) | Reagiert, wenn der letzte Remote-Teilnehmer die Host-Session verlässt |
| **Notifications & Sounds** | Enable popup notifications | `true` | Unterdrückt unkritische Info-Popups *(Fehler & Einladungen bleiben immer sichtbar)* |
| | Enable sounds (Master) | `true` | Schaltet alle 4 Event-Zeilen dynamisch frei/stumm |
| | **4 Event-Toggles + Custom Sound Files:** `Message sent`, `Message received`, `Contact online`, `Contact offline` | jeweils `true`, Datei `""` (built-in `.wav`) | Auswahl von `.wav`/`.aiff`/`.au` via **Browse…**, **Test/Preview** *(ignoriert Mute!)*, **Reset**, sicherer Fallback auf eingebaute `.wav`s |

- **Umsetzung Custom Sounds:**
  - Eclipse (`GeneralPreferencePage` + `SoundPlayer`): Inline-Zeilen `[Text] [Browse…] [▶ Test] [Reset]`.
  - IntelliJ (`SarosConfigurable` + `SoundPlayer`): Inline-Zeilen `[JBTextField] [Browse…] [Test] [Reset]` mit `FileChooser`.
  - VS Code (`package.json` + `saros.chooseCustomSound` + `saros/sound/preview` + `LspSoundPlayer`): 4 `saros.sound.file.*`-Einstellungen mit anklickbarem `Browse & Preview…`-Link; `LspSoundPlayer` bündelt die 4 eingebauten `.wav`s in `saros.lsp.jar`, arbeitet headless-sicher auf einem Daemon-Thread und schließt `Clip`s sauber.
- **Live-UI-Refresh bei Nickname-/Farbänderungen:**
  - Eclipse: `SessionContentProvider`, `SarosView`, `ChatRoomsComposite` lauschen auf `LOCAL_NICKNAME`, `REMOTE_NICKNAMES`, `FAVORITE_SESSION_COLOR_HEX`.
  - IntelliJ: `SarosConfigurable.apply()` ruft `SessionAndContactsTreeView.refreshAllOpenViews()` und `SarosChatToolWindowFactory.refreshAllOpenChatPanels()` auf.
  - VS Code: `onDidChangeConfiguration` + `saros/colorChanged` + `saros/sessionChanged` aktualisieren `SessionContactsProvider` (`updateLocalAppearance`), `ChatViewProvider` und `CollabEditorManager`.

---

## 7. Bewusste IDE-spezifische Unterschiede (Kompakt-Matrix)

| Aspekt | Eclipse 2026-12 | IntelliJ IDEA 2026.3 | VS Code / VSCodium + `saros.lsp` |
|---|---|---|---|
| **Eigene Selektionsfarbe** | `AlwaysUseSarosSelectionColorManager` (`SelectionFillUp` + optional **`Override syntax highlighting`** für SWT-Lesbarkeit) | `LocalSelectionHighlighterManager` via `EditorColorSchemeDelegate` (`INHERITED_COLOR_MARKER`-Restore) | `workbench.colorCustomizations` (`editor.selectionBackground` / `inactiveSelectionBackground`) mit `globalState`-Backup & serialisierter Queue |
| **Remote-Cursor-Pill** | `RemoteCursorStrategy` im `AnnotationPainter` (höchstes Layer, folded Offset) | `SelectionAnnotation` + `RemoteCaretRenderer` | `CollabEditorManager` `TextEditorDecorationType` |
| **Multi-Projekt / Rebind** | Mehrere Eclipse-`IProject`s im Workspace | `IntellijReferencePoint.rebindProject(...)` bei Projektwechsel, `ProjectClosedHandler` | Mehrere Root-Ordner in `LspWorkspace` (Deduplizierung nach normalisiertem Pfad) |
| **Installation / Hot-Reload** | Versioniertes OSGi-Drop-in (`saros.eclipse_16.0.1.<ts>.jar`, lädt beim Neustart sauber neu) | **Dynamic Plugin Eligible** (i. d. R. ohne IDE-Neustart aktivierbar) | `.vsix` + `redhat.java`, Java-25-`saros.lsp.jar` über `--stdio` |
| **UI-Spezifika / Sicherheit** | SWT-Thread-Dispatch via `SWTUtils.runSafeSWTAsync(log, ...)` | EDT vs. `FilesystemRunner.runReadAction(...)` (kein `dispatchActivity` im Read-Lock!) | Webview CSP: **`0` Inline-`style="`**-Attribute, `retainContextWhenHidden: true` auf allen Panels, `activitybar`-Container, `escapeHtml` auf jedem `innerHTML`, `runAsync` in `SarosRpcService` (blockiert `saros-lsp-ui` / Smack nie) |
| **Custom-Sound-UI** | SWT `FileDialog` inline in Preferences | IntelliJ `FileChooser` inline in Settings | `saros.chooseCustomSound` QuickPick + OS-File-Picker + `saros/sound/preview`-RPC |

---

## 8. Verweise auf verwandte Spezifikationen

- [**CORE_CONCEPT.md**](CORE_CONCEPT.md) — Plattformneutrale `saros.core`-Architektur (Relay-Only-XMPP, `InfoManager`, `ShareSelectionFilter`, `NicknameDisambiguator`, `Negotiation`, `UserInformationHandler`)
- [**SYNC_CONCEPT.md**](SYNC_CONCEPT.md) — Einheitlicher 3-Wege-Pre-Sync- & Offline-Abweichungs-Workflow (`localCurrent` / `localBase` / `remoteCurrent`) über alle IDEs
- [**../server/CONCEPT.md**](../server/CONCEPT.md) — Geplanter Headless Standalone Saros Host Server (Rollen, ACLs, Audit-Log mit `BigInteger` `(eventId, auditGeneration)`, Snapshots/Rollback, Pterodactyl-CLI)
