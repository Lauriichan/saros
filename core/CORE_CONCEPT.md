# Architektur & Spezifikation: `saros.core`

> Ist-Spezifikation des plattformneutralen Kernmoduls **`saros.core`** (`Bundle-SymbolicName: saros.core`, `Bundle-Version: 0.2.0`), das von **Eclipse 2026-12**, **IntelliJ IDEA 2026.3**, **VS Code / VSCodium** (über `saros.lsp`) sowie dem geplanten **Standalone-Server** gemeinsam genutzt wird.
>
> *Geplante Erweiterungen und übergreifende Konzepte sind getrennt dokumentiert in [`IDE_CONCEPT.md`](IDE_CONCEPT.md), [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md) und [`../server/CONCEPT.md`](../server/CONCEPT.md).*

## Inhalt
1. [Überblick & Plattform-Architektur](#1-überblick--plattform-architektur)
2. [XMPP-Netzwerk & Relay-Only-Transport](#2-xmpp-netzwerk--relay-only-transport)
3. [Accounts, Kontakte & Subscriptions](#3-accounts-kontakte--subscriptions)
4. [Session-, Jupiter/OT-, Verhandlungs- & Konsistenz-Engine](#4-session--jupiterot--verhandlungs---konsistenz-engine)
5. [Dateisystem-Abstraktion & Selektive Synchronisation](#5-dateisystem-abstraktion--selektive-synchronisation)
6. [Präferenzen, Identität, Farben, Disambiguierung & Sounds](#6-präferenzen-identität-farben-disambiguierung--sounds)
7. [Chat & Dateiübertragung](#7-chat--dateiübertragung)
8. [Verweise auf verwandte Spezifikationen](#8-verweise-auf-verwandte-spezifikationen)

---

## 1. Überblick & Plattform-Architektur

### 1.1 Laufzeit & Build-Grundlagen
- **Laufzeitumgebung:** Java 25 (`Bundle-RequiredExecutionEnvironment: JavaSE-25`, `sourceCompatibility = targetCompatibility = JavaVersion.VERSION_25`).
- **Build-System:** Gradle **`9.9.4`** (Multi-Project-Build über `settings.gradle.kts` mit Prefix `saros.*`: `:saros.core`, `:saros.eclipse`, `:saros.intellij`, `:saros.lsp`, `:saros.server`, `:saros.stf`, `:saros.stf.test`).
- **Kern-Artefakt & Version:** `saros.core` (`core_version = "0.2.0"` in `core/META-INF/MANIFEST.MF`). `core/build.gradle.kts` nutzt `java-library` sowie das OSGi-Bundle-Plugin (`saros.gradle.eclipse.plugin`) und stellt sowohl das OSGi-Bundle-JAR (inkl. eingebetteter `releaseDep`-Bibliotheken unter `lib/`) als auch `:saros.core:plainJar` bereit.
- **Zentrale eingebettete Abhängigkeiten:** Smack `3.4.1` / `smackx-3.4.1` (inkl. lokaler Patches unter `core/patches/`), reloziertes PicoContainer `2.11.2`, XStream `1.4.19`, Log4j2 `2.18.0` (inkl. Log4j-1.2-Bridge), Commons IO/Lang3/Codec, `jmdns`, `xpp3`, `libidn` und `weupnp`.

### 1.2 Dependency Injection (PicoContainer) & Context-Trennung
Die Kernarchitektur trennt strikt zwischen langlebigem **Anwendungs-Kontext** und sitzungsgebundenem **Session-Kontext**:

| Ebene | Zentrale Klasse | Aufgabe |
|---|---|---|
| Container-Verwaltung | `ContainerContext` | Initialisiert PicoContainer (Caching + Lifecycle, `ConstructorInjection` + `AnnotatedFieldInjection`), lädt Paket-Extension-Provider (`installPacketExtensionProviders()`), initialisiert `XMPPAccountStore` (`~/.saros/config.dat` + optionalen `IPreferenceStore`) und erstellt Kind-Container für Sessions. |
| Globaler Core-Kontext | `CoreContextFactory` | Registriert plattformneutrale Singletons: `ConnectionHandler`, `InfoManager`, `VersionManager`, `MultiUserChatService`, `SingleUserChatService`, `SarosSessionManager`, `XMPPAccountStore`, `ColorIDSetStorage`, `SessionNegotiationFactory`, `AdditionalResourceDataFactory`, Negotiation-Hooks (`SessionNegotiationHookManager`, `ColorNegotiationHook`, `ResourceNegotiationTypeHook`), Netzwerk-Layer (`XMPPConnectionService`, `DataTransferManager`, `IBBStreamService`, `Socks5StreamService`, `XMPPReceiver`, `XMPPTransmitter`, `SubscriptionHandler`, `XMPPContactsService`, `XMPPFileTransferManager`), `RemoteProgressManager`, `DispatchThreadContext` und Observables (`FileReplacementInProgressObservable`, `IsInconsistentObservable`). |
| Session-Kontext | `SarosCoreSessionContextFactory` | Erstellt je aktiver Session die sitzungsgebundenen Komponenten (teilweise rollenspezifisch für Host vs. Client): `ResourceNegotiationFactory`, `ConcurrentDocumentServer` (Host) / `ConcurrentDocumentClient`, `HeartbeatDispatcher`, `ServerSessionTimeoutHandler` / `ClientSessionTimeoutHandler`, `ConsistencyWatchdogServer` + `ConsistencyWatchdogHandler` (Host) / `ConsistencyWatchdogClient`, XStream-Converter (`ResourceTransportWrapperConverter`, `UserConverter`), `ActivityHandler`, `ActivitySequencer`, `ChangeColorManager`, `DeletionAcknowledgmentDispatcher`, `FollowModeManager`, `FollowModeBroadcaster`, `LeaveAndKickHandler`, `PermissionManager`, `StopManager`, `UserEditorStateManager` und `UserInformationHandler`. Plattform-spezifische Komponenten werden in Subklassen über `createNonCoreComponents(...)` ergänzt. |

### 1.3 Threading- & UI-Abstraktion (`UISynchronizer`)
`saros.core` besitzt keinerlei Abhängigkeit auf SWT, Swing oder VS-Code-APIs. Sämtliche UI-Thread-Übergänge erfolgen über das Interface **`UISynchronizer`**:
- `asyncExec(Runnable)` — asynchrones Ausführen auf dem jeweiligen Plattform-UI-Thread (SWT-Display, Swing-EDT bzw. `saros-lsp-ui`).
- `syncExec(Runnable)` — synchrones Blockieren bis zum Abschluss auf dem UI-Thread.
- `isUIThread()` — Prüfung, ob der aktuelle Thread der UI-Thread ist.

---

## 2. XMPP-Netzwerk & Relay-Only-Transport

### 2.1 XMPP-Grundlage & Verbindungs-Fassade
- **Smack-Basis:** `XMPPConnectionService` verwaltet Lebenszyklus, Login, Roster-Subscription-Modus (`manual`), `EntityCapsManager` (`XMPP_CLIENT_IDENTIFIER = "https://saros-project.org"`), Paket-Antworttimeout (`30000 ms` Default über `saros.net.smack.PACKET_REPLAY_TIMEOUT`) und Listener-Benachrichtigungen (`ConnectionState`: `NOT_CONNECTED`, `CONNECTING`, `CONNECTED`, `DISCONNECTING`, `ERROR`).
- **`ConnectionHandler`:** Die empfohlene Fassade für UI- und Client-Komponenten. Kapselt `connect(account, failSilently)` / `disconnect()`, parallele Connect/Disconnect-Sperren, `IConnectingFailureCallback`-Fehlermeldungen, `IConnectionStateListener` sowie die Auswahl des aktiven Transport-Dienstes (`IBB_SERVICE` vs. alle aktiven Relay-Dienste).

### 2.2 Strikte Relay-Only-Architektur
Dieser Fork betreibt sämtliche Datenübertragungen **ausschließlich über den XMPP-Server (relay-only)** — ohne direkte Peer-to-Peer-Verbindungen:
- **Hard-deaktiviert in `XMPPConnectionService.configure(...)`:**
  - `isProxyEnabled = false` (**kein lokaler SOCKS5-Proxy**)
  - `gatewayDeviceID = null`, `useExternalGatewayDeviceAddress = false` (**kein UPnP-Port-Mapping / keine externe Gateway-IP**)
  - `stunServer = null` (**keine STUN-Discovery**)
  - *Hinweis:* Die historischen Klassen `IStunService`/`IUPnPService` bleiben aus DI-/API-Kompatibilität in `CoreContextFactory` registriert, werden durch `configure(...)` aber nicht aktiviert.
- **Aktive Transportwege (`DataTransferManager` / `IConnectionManager`):**
  1. **Mediated SOCKS5 Proxy (`Socks5StreamService`):** Nutzt den vom XMPP-Server bereitgestellten SOCKS5-Relay-Proxy (z. B. Openfire *File Transfer Proxy*, TCP `7777`), inkl. Wrapper für unidirektionale Server-Bytestreams.
  2. **In-Band Bytestreams (`IBBStreamService`):** Automatischer Fallback, falls kein vermittelter SOCKS5-Proxy erreichbar ist.
  3. **Erzwungenes IBB (`PreferenceConstants.FORCE_IBB_CONNECTIONS`):** Setzt in `ConnectionHandler.connectXMPPInternal(...)` sowohl `FileTransferNegotiator.IBB_ONLY = true` als auch `connectionManager.setServices(IConnectionManager.IBB_SERVICE)`.

### 2.3 Metadaten-Austausch (`InfoManager`)
`InfoManager` tauscht beliebige Key-Value-Metadaten (z. B. `PreferenceConstants.USER_COLOR_HEX_KEY = "color_hex"`) auch **außerhalb aktiver Sessions** per `InfoExchangeExtension`-IQ (`IQ.Type.SET`) aus:
- **Eager-Initialisierung vor Connect:** Der 4-Arg-Konstruktor (`IReceiver`, `ITransmitter`, `XMPPContactsService`, `Preferences` — automatisch von PicoContainer gewählt; 3-Arg-Konstruktor bleibt erhalten) lädt `preferences.getFavoriteColorHex()` bereits vor dem ersten XMPP-Connect in `localInfo`.
- **Sofort-Broadcast & `UpdateType.ADDED`:** `setLocalInfo(key, value)` sendet an die Vereinigung aus `remoteInfo.keySet()` und allen online befindlichen Kontakten aus `contactsService.getAllContacts()`. `contactsUpdateListener` sendet zudem sowohl bei `UpdateType.STATUS` (online) als auch bei `UpdateType.ADDED` (online) und räumt bei Offline/`REMOVED`/`NOT_CONNECTED` sauber auf.
- **Non-Roster-Unterstützung:** `remoteInfoByBareJid` speichert empfangene Infos zusätzlich nach kleingeschriebener Bare-JID, sodass **`getRemoteInfo(JID, String)`** auch für Session-Teilnehmer funktioniert, die nicht im eigenen Roster stehen (`getRemoteInfo(XMPPContact, String)` nutzt diesen Lookup als Fallback).
- **Change-Listener:** `addInfoListener(InfoListener)` / `removeInfoListener(InfoListener)` feuern nur bei tatsächlichen Wertänderungen (inkl. Entfernen alter Keys mit `null`), fehlerisoliert je Listener.

---

## 3. Accounts, Kontakte & Subscriptions

### 3.1 Gemeinsamer Account-Store & Per-IDE-Default (`XMPPAccountStore`)
- **Speicherort:** Verschlüsselte Datei `~/.saros/config.dat` (Windows: `%USERPROFILE%\.saros\config.dat`), gemeinsam genutzt von Eclipse, IntelliJ und `saros.lsp`.
- **Per-IDE-Default-Account (`PreferenceConstants.DEFAULT_ACCOUNT_JID`):**
  - Über `setPreferenceStore(IPreferenceStore)` in `ContainerContext.initAccountStore(...)` erhält jede IDE ihren **eigenen** aktiven Default-Account, ohne `activeAccountIndex` in der geteilten `config.dat` für andere IDEs zu überschreiben.
  - **Einmalige Migration:** Ist `DEFAULT_ACCOUNT_JID` leer, aber `config.dat` enthält einen gültigen `activeAccountIndex`, übernimmt der Store diesen einmalig und persistiert ihn lokal im `IPreferenceStore`.
  - Änderungen über `setDefaultAccount(...)` schreiben bei gesetztem `preferenceStore` ausschließlich in den lokalen Store; `createAccount(...)` (bei leerem Store), `deleteAccount(...)` und `changeAccountData(...)` halten `DEFAULT_ACCOUNT_JID` konsistent.

### 3.2 Kontakte & Subscription-Zustände (`XMPPContactsService`, `SubscriptionHandler`, `XMPPContact`)
- **Thread-Sicherheit:** `XMPPContactsService` verarbeitet alle Zustandsmutationen über einen Single-Thread-Executor (`XMPPContactService-ContactsThread`), alle öffentlichen Methoden sind non-blocking und thread-safe.
- **Subscription-Status-Übergänge:**
  - `XMPPContact.from(RosterEntry)` und `XMPPContactsService.handleSubscriptionUpdate(XMPPContact, RosterEntry)` bilden `ItemStatus.SUBSCRIPTION_PENDING` auf `SUBSCRIPTION_PENDING`, `ItemType.none` / `ItemType.from` auf `removeResources()` + `SUBSCRIPTION_CANCELED` und sonstige Fälle über `setSubscribed()` auf `OFFLINE` ab.
  - `XMPPContact.removeResources()` gibt `boolean` zurück, damit Ressourcen-Bereinigungen zuverlässig `UpdateType.STATUS` auslösen.
  - `contactCanceledSubscription(JID)` schlägt konsequent über `jid.getBase()` nach (funktioniert auch bei eingehenden Full-JID-Stanzas).
- **Re-Request-API & Auto-Accept:**
  - `XMPPContactsService.requestSubscription(XMPPContact)` sendet über `public synchronized boolean SubscriptionHandler.requestSubscription(JID)` eine frische `subscribe`-Anfrage (bei fehlender `connection` oder fehlendem `Roster` gibt `SubscriptionHandler` sicher `false` zurück) und setzt den Kontaktstatus nur bei Erfolg auf `SUBSCRIPTION_PENDING`.
  - `SubscriptionHandler` merkt sich ausgehende Anfragen in `pendingOutgoingSubscriptions` (kleingeschriebene Bare-JID) und akzeptiert reziproke `subscribe`-Pakete über `isReciprocalSubscription(...)` / `shouldAutoAcceptSubscription(...)` automatisch (`SUBSCRIPTION_PENDING`, `ItemType.to`, `ItemType.both`).
- **Robustheit & Null-Sicherheit:**
  - `SubscriptionHandler.disposeConnection()` setzt `connection = null`, sodass nach einem Disconnect keine Aufrufe mehr an einer veralteten Smack-`Connection` landen.
  - `XMPPContactsService.getContact(String)` gibt bei `null` oder leerem String sicher `Optional.empty()` zurück.

---

## 4. Session-, Jupiter/OT-, Verhandlungs- & Konsistenz-Engine

### 4.1 Session-Lebenszyklus (`ISarosSessionManager`, `SarosSession`, `UserInformationHandler`)
- **`ISarosSessionManager` / `SarosSessionManager`:** Startet (`startSession`), tritt bei (`joinSession`), beendet (`stopSession`), lädt ein (`invite`), teilt Projekte (`startSharingReferencePoints`, `addReferencePointsToSession`) und informiert `ISessionLifecycleListener`.
- **`SarosSession`:** Hält Teilnehmer (`ConcurrentHashMap<JID, User>`), `SharedReferencePointMapper`, `ActivityQueuer`, `ActivityHandler`, `ActivitySequencer`, `SessionListenerDispatch` und `StopManager`. Schlägt beim Host die User-List-Synchronisation in `addUser(User)` fehl, werden `activitySequencer.unregisterUser(user)`, `participants.remove(jid)` **und `user.setInSession(false)`** sauber zurückgerollt.
- **`UserInformationHandler`:**
  - **`USER_LIST_SYNCHRONIZE_TIMEOUT = 30000L`** (30 s, abgestimmt auf Relay-/IBB-Latenzen und 3+-Nutzer-Joins).
  - **Fehlerisolierte Update-Schleife:** In `handleUserListUpdate(Packet)` sind sowohl `session.addUser(user)` als auch `session.removeUser(user)` in `try { ... } catch (RuntimeException e)` gekapselt und protokolliert, sodass ein einzelner Listener-Fehler niemals die Schleife abbricht, bevor `sendUserListConfirmation(fromJID)` gesendet wird.
  - **Null-Schutz:** Bestätigungspakete ohne Absender-JID (`result.getFrom() == null || empty`) werden in `synchronizeUserList(...)` verworfen statt eine `NullPointerException` auszulösen.

### 4.2 Verhandlungen & sofortige, deduplizierte Abbrüche (`Negotiation`)
- Session- und Ressourcen-Verhandlungen (`SessionNegotiation`, `IncomingSessionNegotiation`, `OutgoingSessionNegotiation`, `ResourceNegotiation` usw.) basieren auf der abstrakten Klasse **`Negotiation`**.
- **Sofortige Deduplizierung:** `AtomicBoolean peerNotifiedOfCancellation` schützt `notifyCancellationOnce(SarosCancellationException)` — das Paket wird genau dann einmalig versendet, wenn die Ursache `LocalCancellationException` mit `CancelOption.NOTIFY_PEER` ist. Aufrufe aus `localCancel(...)` (auch vor `accept()`) und `terminate(...)` senden niemals doppelt; `CancelOption.DO_NOT_NOTIFY_PEER` unterdrückt den Versand zuverlässig.
- **Monitor-freie Callbacks & Netzwerk-I/O:** Sowohl `terminate(Exception)` als auch `checkCancellation(CancelOption)` verändern nur den internen Zustand unter `synchronized (this)` und führen `notifyCancellationListeners(...)`, `notifyTerminated(currentListener)` sowie `notifyCancellationOnce(...)` (Netzwerk-Send!) **außerhalb** des Monitors aus. `removeCancelListener(...)` entfernt Listener korrekt aus der `CopyOnWriteArrayList`.

### 4.3 Echtzeit-Textsynchronisation (Jupiter / OT) & Remote-Editor-State
- **Jupiter / Operational Transformation (`saros.concurrent.jupiter`):** `Algorithm`, `Jupiter`, `JupiterDocumentServer`, `JupiterVectorTime`, `GOTOInclusionTransformation` sowie Text-Operationen (`InsertOperation`, `DeleteOperation`, `SplitOperation`, `TimestampOperation`, `NoOperation`) sorgen für konfliktfreies gleichzeitiges Editieren.
- **`UserEditorStateManager`:** Passiver `IActivityConsumer`, der pro Remote-Teilnehmer (`User`) die bekannten offenen Dateien, Textselektionen und Viewports (`UserEditorState` / `EditorState`) nachverfolgt — Grundlage für *Follow Mode*, *Jump to Editing Position* und die offenen Datei-Einträge im Session-Baum.

### 4.4 Konsistenz-Wächter & Zeilenenden-Normalisierung
- **`ConsistencyWatchdogServer`:** Prüft auf dem Host periodisch (10 s) die Prüfsummen (`DocumentChecksum`) aller lokal und remote geöffneten Dateien (`calculateChecksums()` ist package-private testbar). Neben `exists -> !exists` erkennt `updateChecksum(...)` auch den umgekehrten Fall (`length == NOT_AVAILABLE && hash == NOT_AVAILABLE && file.exists()`), markiert die Prüfsumme als `dirty` und berechnet sie neu.
- **`LineSeparatorNormalizationUtil`:** `normalize(text, usedLineSeparator)` normalisiert neben benutzerdefinierten Separatoren **immer** sämtliche verbleibenden `\r\n` und `\r` auf `\n` (Zero-Alloc-Fast-Path für reinen LF-Text ohne `\r`, kein doppelter Zeilenumbruch bei `usedLineSeparator = "\r"`).

---

## 5. Dateisystem-Abstraktion & Selektive Synchronisation

### 5.1 Plattformneutrale Ressourcen-Interfaces
Alle IDE-Adapter und `saros.lsp` implementieren die Interfaces unter `saros.filesystem`:
- `IWorkspace`, `IWorkspaceRunnable`
- `IReferencePoint` (entspricht einem geteilten Projekt / Root-Verzeichnis)
- `IResource`, `IContainer`, `IFolder`, `IFile`
- `checksum/`: `IChecksumCache`, `FileSystemChecksumCache`, `NullChecksumCache`, `IAbsolutePathResolver`

### 5.2 `GitIgnoreMatcher`
Leichtgewichtiger `.gitignore`-Matcher mit Modifikationszeit-Cache (`FileTime`): unterstützt Kommentare (`#`), Negierung (`!`), Verzeichnisregeln (`/`), verankerte vs. unverankerte Pfade, `*`/`?`/`**`-Globs und übergeordnete Verzeichnisprüfungen für Root- und verschachtelte `.gitignore`-Dateien.

### 5.3 `ShareSelectionFilter` & `ShareSelectionRegistry`
- **Unveränderlicher, thread-sicherer Override-Filter (`ShareSelectionFilter`):**
  - `.sarosignore` (`CONFIG_FILE_NAME`) auf jeder Ebene wird **immer** ignoriert (`isConfigFile(...) == true`) und niemals übertragen oder gelöscht.
  - Unterstützt explizite `include:`- und `exclude:`-Pfade, `excludeUnlistedRootFiles` (Root-Allowlist) sowie `excludeUnlistedDirs` (Allowlists aus verschachtelten `<subDir>/.sarosignore`-Dateien).
  - **Verschachtelte `.sarosignore`-Dateien:** `load(Path)` durchläuft per `Files.walkFileTree` alle Verzeichnisse (überspringt Kind-Symlinks sowie `.git`, `target`, `build`, `node_modules`, `.gradle`, `.idea`, `.settings`), sortiert **depth-ascending** (Root zuerst, tiefere Regeln überschreiben flachere) und rebast relative Einträge sauber auf `subDir`.
  - **Fehlertoleranz & Symlinked Root:** Ein symlinktes `referencePointDir` wird über `toRealPath()` aufgelöst (Kind-Symlinks bleiben ignoriert). `IllegalArgumentException` bei fehlerhaften Einzelzeilen (z. B. `../escape.txt`) wird **pro Zeile** abgefangen und geloggt, ohne die restlichen Regeln der Datei zu verwerfen.
  - **`.gitignore`-Absicherung:** `save(Path, ShareSelectionFilter)` schreibt atomar UTF-8 mit portablen `/`-Trennern und stellt über `ensureListedInGitIgnore(...)` einen **unverankerten** Eintrag `.sarosignore` sicher (selbst wenn bereits `/.sarosignore` vorhanden ist), damit Git auch verschachtelte `.sarosignore`-Dateien ignoriert.
  - **Dynamische Updates:** `withIncluded(Path)` und `withExcluded(Path)` erzeugen aktualisierte Filter und bereinigen jeweils gegensätzliche Einträge inklusive ihrer Unterpfade.
- **Registry (`ShareSelectionRegistry`):**
  - Ordnet jedem `IReferencePoint` seinen aktiven `ShareSelectionFilter` zu (`setFilter`, `getFilter`, `clearFilter`, `applyFilter`).
  - `includeResource(IReferencePoint, Path, Path)` und `excludeResource(IReferencePoint, Path, Path)` serialisieren Read-Modify-Write-Save über ein privates `UPDATE_LOCK`, laden bei Bedarf den bestehenden Filter von Disk, aktualisieren die Registry und persistieren `.sarosignore`.

> **Geplante Erweiterung (Pre-Sync):** Der einheitliche 3-Wege-Pre-Sync-Workflow (`localCurrent` / `localBase` / `remoteCurrent`, `SyncBaseline`, `PreSyncPlan`) ist in [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md) spezifiziert.

---

## 6. Präferenzen, Identität, Farben, Disambiguierung & Sounds

### 6.1 `PreferenceConstants` & `Preferences`
Alle gemeinsamen Schlüssel und Validierungs-/Formatierungshelfer liegen zentral in `saros.preferences`:

| Konstante (`PreferenceConstants`) | Zugriff (`Preferences`) | Funktion |
|---|---|---|
| `AUTO_CONNECT` | `isAutoConnecting()` | Automatisches Verbinden beim IDE-Start (Default: `true`). |
| `FORCE_IBB_CONNECTIONS` | `forceIBBTransport()` | Erzwingt XMPP In-Band Bytestreams (relay-only, Default: `false`). |
| `INSTANT_SESSION_START_PREFERRED` | `isInstantSessionStartPreferred()` | Sofortstart-Präferenz für Sessions (Default: `false`). |
| `DEFAULT_ACCOUNT_JID` | direkt über `IPreferenceStore` in `XMPPAccountStore` | Per-IDE aktiver Default-Account (`username@domain`), getrennt von der geteilten `config.dat`. |
| `LOCAL_NICKNAME` | `getLocalNickname()`, `setLocalNickname(String)`, `getLocalDisplayName()` | Lokaler Anzeigename (Fallback: `"Me"`). |
| `REMOTE_NICKNAMES` | `getRemoteNickname(JID)`, `setRemoteNickname(JID, String)`, `getDisplayName(JID, XMPPContactsService)` | Lokale pro-JID-Nickname-Overrides (escaped `key=value`-Zeilen in einer `TreeMap`, **ohne** XMPP-Freundschaftsanfrage). Präzedenz in `getDisplayName`: *lokaler Override → XMPP-Roster-Nickname → Bare-JID*. |
| `FAVORITE_SESSION_COLOR_HEX` / `USER_COLOR_HEX_KEY` | `getFavoriteColorHex()`, `setFavoriteColorHex(String)`, `normalizeHexColor(String)` | Custom-Hex-Farbe (akzeptiert `#RGB`/`RGB`/`#RRGGBB`/`RRGGBB`, normalisiert auf `#RRGGBB`), über `InfoManager` unter Key `"color_hex"` synchronisiert. |
| `FAVORITE_SESSION_COLOR_ID` | `getFavoriteColorID()` | Klassische 5-Farben-Paletten-ID als Fallback. |
| `HIGHLIGHT_TINT_PERCENT` | `getHighlightTintPercent()`, `setHighlightTintPercent(int)`, `getSelectionBlendRatio()`, `getContributionBlendRatio()` | Tint-Stärke (`10..100 %`, Default: `60 %`; Contribution proportional skaliert). |
| `SOUND_FILE_MESSAGE_SENT` | `getSoundFileMessageSent()`, `setSoundFileMessageSent(String)` | Optionaler benutzerdefinierter Sound-Pfad (getrimmt, leer = Default). |
| `SOUND_FILE_MESSAGE_RECEIVED` | `getSoundFileMessageReceived()`, `setSoundFileMessageReceived(String)` | Optionaler Sound-Pfad für eingehende Chat-Nachrichten. |
| `SOUND_FILE_CONTACT_ONLINE` | `getSoundFileContactOnline()`, `setSoundFileContactOnline(String)` | Optionaler Sound-Pfad für Online-Benachrichtigungen. |
| `SOUND_FILE_CONTACT_OFFLINE` | `getSoundFileContactOffline()`, `setSoundFileContactOffline(String)` | Optionaler Sound-Pfad für Offline-Benachrichtigungen. |

*Default-Initialisierung:* `PreferenceInitializer.initialize(IPreferenceStore)` setzt alle Standardwerte inkl. `REMOTE_NICKNAMES = ""` und aller 4 `SOUND_FILE_* = ""`.

### 6.2 Deterministische Nickname-Disambiguierung (`NicknameDisambiguator`)
Verhindert Verwechslungen, wenn mehrere Kontakte oder Session-Teilnehmer denselben Anzeigenamen tragen (case-insensitive):
- `computeSuffixes(Map<String, String>)` — dedupliziert per kleingeschriebener Bare-JID in sortierter `TreeMap`-Reihenfolge und vergibt `#1`, `#2`, … ausschließlich bei Kollisionen (`size >= 2`). Eindeutige und leere Namen erhalten keinen Eintrag.
- `getSuffix(JID, Collection<JID>, Function<JID, String>)` — bezieht `targetJid` stets in die Kandidatenmenge ein und gibt `#N` oder `""` zurück.
- `formatFull(String, String)` — formatiert `displayName` mit optionalem ` #N`-Suffix.

### 6.3 Audio-Wiedergabe (`saros.misc.sound.SoundPlayer`)
Java-25-sichere Wiedergabe über `javax.sound.sampled` (`AudioSystem`, `AudioInputStream`, `SourceDataLine`):
- Vorabprüfung `file == null || !file.isFile() || !file.canRead()`.
- Abfangen von `UnsupportedAudioFileException`, `IOException`, `LineUnavailableException` und allgemeiner `Exception` beim Öffnen/Zugriff auf das Audiosystem.
- `audioLine.start()` liegt innerhalb des `try`-Blocks; `audioLine.drain()` läuft **nur** bei regulärem EOF (`completed == true`), damit Fehlerzustände nicht hängen oder das Schließen verhindern; `audioLine.close()` und `IOUtils.closeQuietly(audioInputStream)` sind in verschachtelten `finally`-Blöcken voneinander isoliert.

---

## 7. Chat & Dateiübertragung

- **Session-Chat (`MultiUserChatService`, `MultiUserChat`, `MultiUserChatPreferences`, `MultiUserChatStateManager`):** Verwaltet den XMPP-Multi-User-Chat einer aktiven Session per automatischer Service-Discovery (kein benutzerdefiniertes MUC-Server-UI in den Clients).
- **1-on-1-Chat (`SingleUserChatService`, `SingleUserChat`):** Direkter XMPP-Chat zwischen Kontakten auch außerhalb von Sessions; gemeinsame Basis `AbstractChat`, `AbstractChatService`, `ChatHistory`, `ChatElement`, `IChat`, `IChatService`.
- **Direkte XMPP-Dateiübertragung (`XMPPFileTransferManager`, `XMPPFileTransfer`, `XMPPFileTransferRequest`):** Unterstützt ausgehende Dateien (`fileSendStart`) und Streams (`streamSendStart`) sowie eingehende Transfers über erwartete Request-IDs (`addExpectedTransferRequest`) oder einen globalen Default-Handler (`setDefaultHandler`) — sowohl innerhalb als auch außerhalb aktiver Sessions und stets unter Berücksichtigung des konfigurierten Relay-/IBB-Transports (`FileTransferNegotiator.IBB_ONLY`).

---

## 8. Verweise auf verwandte Spezifikationen

- [`IDE_CONCEPT.md`](IDE_CONCEPT.md) — Gemeinsames UI-, Editor-, Dialog- und Settings-Konzept über Eclipse, IntelliJ und VS Code / VSCodium (`saros.lsp`).
- [`SYNC_CONCEPT.md`](SYNC_CONCEPT.md) — Geplantes einheitliches 3-Wege-Pre-Sync- & Offline-Abweichungskonzept (P2P + Server).
- [`../server/CONCEPT.md`](../server/CONCEPT.md) — Geplanter headless Standalone Saros Host Server (Rollen, ACLs, Audit-Log, Snapshots/Rollback, Pterodactyl-CLI).
