# Konzept: Standalone Saros Host Server

> Abgestimmtes Soll-Konzept für den Headless Standalone Saros Host Server (inkl. konsistentem `SERVER_*`- / `PROJECT_*`-Rollensystem, 1-Session-pro-Projekt-Isolation, Visibility, ACLs, `.gitignore`-Generierung & Git-Zusammenspiel, Audit Log, Snapshots & Rollback, XMPP-Protokoll, Pterodactyl-Betrieb und Client-UX für Eclipse, IntelliJ & VS Code / VSCodium).

## Inhalt
1. [Grundarchitektur & Funktionsweise](#1-grundarchitektur--funktionsweise)
2. [Zwei-Ebenen-Rollensystem](#2-zwei-ebenen-rollensystem)
3. [Projekt-Sichtbarkeit (`visibility`), `defaultAccess` & Ban-Verhalten](#3-projekt-sichtbarkeit-visibility-defaultaccess--ban-verhalten)
4. [Kern-Workflows im Detail](#4-kern-workflows-im-detail) *(inkl. [4.5 `.gitignore`-Generierung & Git-Zusammenspiel](#45-gitignore-generierung--git-zusammenspiel), [4.6 Audit Log, Snapshots & Rollback](#46-audit-log-snapshots--rollback) & [4.7 Offline-Änderungen & Nachsynchronisation (Server-Anteil)](#47-offline-änderungen--nachsynchronisation-server-anteil))*
5. [UI-Überblick (einheitlich in Eclipse, IntelliJ & VS Code)](#5-ui-überblick-einheitlich-in-eclipse-intellij--vs-code)
6. [Datenformat & Persistenz auf dem Server](#6-datenformat--persistenz-auf-dem-server)
7. [XMPP-Steuerprotokoll (`saros:server:admin:1`) & Sicherheit](#7-xmpp-steuerprotokoll-sarosserveradmin1--sicherheit)
8. [Pterodactyl-Betrieb & Interaktive Server-Konsole (CLI)](#8-pterodactyl-betrieb--interaktive-server-konsole-cli)
9. [Betrieb & Umsetzungsphasen](#9-betrieb--umsetzungsphasen)

---

## 1. Grundarchitektur & Funktionsweise

- **Eigenständiger Headless-Server (`saros-server.jar`):** Läuft dauerhaft (z. B. in **Pterodactyl**, als Docker-Container oder `systemd`-Service) auf einem eigenen XMPP-Account (z. B. `saros-host@example.org`). Erstinbetriebnahme und Festlegung von Server-JID & `SERVER_OWNER`-JID(s) erfolgen explizit über den vorgeschalteten **CLI-Setup-Prozess** ([8.1.1](#811-interaktiver-cli-setup-prozess)) — kein impliziter First-Contact-`SERVER_OWNER`.
- **Kanonischer Session-Host:** Der Server ist technisch **immer** der Saros-Session-Host (besitzt die Jupiter/OT-Konfliktauflösung) und speichert alle gehosteten Projekte dauerhaft auf seiner Festplatte. Gehen alle Nutzer offline, bleiben Projekte & Änderungen erhalten und sind sofort wieder betretbar.
- **UUID-basierte Projekte statt Namens-Kollisionen:**
  - Jedes Projekt erhält eine eindeutige **Server-Projekt-ID (UUID)** (z. B. `7f3c9a2e-...`).
  - Der lesbare Projektname (`displayName`, z. B. `my-app`) ist reines Metadatum. Mehrere Nutzer können problemlos unabhängig voneinander Projekte mit demselben Namen hosten, Projekte lassen sich später gefahrlos umbenennen, und Clients können beim Join jeden beliebigen lokalen Ordnernamen wählen.
- **1-Session-pro-Projekt-Architektur auf dem Server (`Map<UUID, ProjectSession>`):**
  - Der Server hostet beliebig viele Projekte gleichzeitig, indem er **pro aktiver Projekt-UUID eine isolierte `ProjectSession` (`sessionID = projectId`)** über seine einzelne XMPP-Verbindung multiplext.
  - Jede `ProjectSession` besitzt eine eigene Teilnehmerliste, einen eigenen Session-Chat und einen eigenen Jupiter/OT-Kontext — strikte Isolation ohne Vermischung von Dateien, Editor-Events oder Aktivitäten zwischen Projekten.
- **1-aktive-Session-Regel in den IDEs:**
  - Eclipse, IntelliJ und VS Code behalten unverändert **höchstens eine aktive Saros-Session gleichzeitig**. Möchte ein Nutzer einem anderen Server-Projekt beitreten, während bereits eine Session läuft, fragt die IDE kurz nach, ob die aktuelle Session verlassen und gewechselt werden soll.
- **Explizites Non-Goal (vorerst keine direkte Git-Remote-Integration):** Der Server führt bewusst **kein** direktes `git pull`, `git push` oder `git clone` gegen externe Remotes (z. B. GitHub/GitLab) aus. Versionierung und Rollback auf dem Server erfolgen stattdessen über ein leichtgewichtiges **Audit Log + interne Snapshots** ([4.6](#46-audit-log-snapshots--rollback)); Clients nutzen weiter ihr eigenes lokales `.git/` ([4.5](#45-gitignore-generierung--git-zusammenspiel)).

---

## 2. Zwei-Ebenen-Rollensystem

### 2.1 Ebene 1 – Server-Rollen (`server-acl.json`)

Bestimmen, was ein XMPP-Nutzer **auf diesem Server grundsätzlich** darf. Alle Server-Rollen tragen durchgängig das Präfix **`SERVER_`**.

| Server-Rolle | Neue Projekte anlegen | Server-Rollen vergeben | Fremde Projekte moderieren / löschen | `defaultServerRole` ändern | `PUBLIC`-Projekte im Browser sehen & joinen/anfragen |
|---|---|---|---|---|---|
| **`SERVER_OWNER`** *(mehrere nur per Konsole)* | Ja | **Nur Rollen `< SERVER_OWNER`** *(kein `SERVER_OWNER` vergeben/ändern)* | Ja | **Ja** (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`) | Ja |
| **`SERVER_ADMIN`** | Ja | **Nur Rollen `< SERVER_ADMIN`** (`SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED` — kein `SERVER_ADMIN`/`SERVER_OWNER`) | Ja | Nein | Ja |
| **`SERVER_USER`** | **Ja** *(wird `PROJECT_OWNER`)* | Nein | Nein | Nein | Ja |
| **`SERVER_GUEST`** *(Initial-Default)* | Nein | Nein | Nein | Nein | Ja |
| **`SERVER_BANNED`** | Nein | Nein | Nein | Nein | **Nein** *(komplett gesperrt)* |

- **Owner-Einrichtung über CLI-Setup (kein First-Claim!):**
  - Es gibt ausdrücklich **keine** implizite „erster Kontakt wird `SERVER_OWNER`“-Regel (verhindert First-Contact-Hijacking-Race-Conditions vollständig).
  - Stattdessen prüft der Server **bei jedem Start**, ob das Setup abgeschlossen ist (`server-config.json` mit `setupComplete: true`, gültiger Server-XMPP-JID + Credentials sowie mindestens einem `SERVER_OWNER` in `server-acl.json`). Ist das nicht der Fall, startet automatisch der **CLI-Setup-Prozess** ([8.1.1](#811-interaktiver-cli-setup-prozess)) — bzw. der Auto-Bootstrap über ENV/CLI (`SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD`, `SAROS_SERVER_OWNER`, auch kommagetrennt für mehrere `SERVER_OWNER`) — bevor überhaupt eine XMPP-Verbindung aufgebaut wird.
- **Mehrere `SERVER_OWNER` — ausschließlich per Konsole verwaltbar:**
  - `server-acl.json` unterstützt **mehrere** `SERVER_OWNER`-JIDs (über `SAROS_SERVER_OWNER=a@x,b@x` oder per Konsole `role set <jid> SERVER_OWNER`).
  - Beim Entfernen/Herabstufen eines `SERVER_OWNER` über die Konsole muss stets **mindestens ein `SERVER_OWNER`** übrig bleiben (andernfalls lehnt die Konsole die Änderung mit Warnung ab).
  - **Universelle `< R`-Hierarchie-Invariante (XMPP / IDE):** Jeder Akteur mit Rolle `R` darf ausschließlich Zielrollen **`targetRole < R`** vergeben und ausschließlich Nutzer mit **`targetCurrentRole < R`** ändern, herabstufen oder bannen:
    - **`CONSOLE`:** verwaltet alle Server-Rollen (`SERVER_OWNER`, `SERVER_ADMIN`, `SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`; mindestens ein `SERVER_OWNER` muss verbleiben).
    - **`SERVER_OWNER` (via XMPP/IDE):** darf nur Rollen **`< SERVER_OWNER`** (`SERVER_ADMIN`, `SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`) auf Nutzern mit Rolle **`< SERVER_OWNER`** setzen — niemals `SERVER_OWNER` vergeben oder andere `SERVER_OWNER` ändern.
    - **`SERVER_ADMIN` (via XMPP/IDE):** darf nur Rollen **`< SERVER_ADMIN`** (`SERVER_USER`, `SERVER_GUEST`, `SERVER_BANNED`) auf Nutzern mit Rolle **`< SERVER_ADMIN`** setzen — kann also **kein** `SERVER_ADMIN` (und kein `SERVER_OWNER`) vergeben und andere `SERVER_ADMIN` oder `SERVER_OWNER` weder herabstufen noch bannen.
- **Standard-Serverrolle (`defaultServerRole`):**
  - Ein **`SERVER_OWNER`** kann jederzeit (und über Config/ENV/Konsole) festlegen, welche Rolle unbekannte / neu hinzukommende Nutzer automatisch erhalten:
    - **`SERVER_USER`** (jeder darf eigene Projekte anlegen),
    - **`SERVER_GUEST`** *(Initial-Standard: darf nur teilnehmen/anfragen, keine eigenen Projekte anlegen)*,
    - **`SERVER_BANNED`** *(strikter Server-Whitelist-Modus: neue Nutzer werden abgelehnt, bis `SERVER_OWNER`/`SERVER_ADMIN` sie freischalten)*.
- **Verwaltung über Kontakte:** `SERVER_OWNER` und `SERVER_ADMIN` können Server-Rollen strikt unterhalb ihrer eigenen Rolle sowohl im Dialog ***Manage Server Roles…*** (auf dem Server-Knoten) als auch direkt per Rechtsklick auf einen Kontakt in **`Contacts`** vergeben/ändern (`SERVER_OWNER` erscheint nie als Auswahl; `SERVER_ADMIN` sieht nur `SERVER_USER`/`SERVER_GUEST`/`SERVER_BANNED` und kann keine `SERVER_OWNER`- oder anderen `SERVER_ADMIN`-Einträge ändern).

---

### 2.2 Ebene 2 – Projekt-Rollen (`projects/<uuid>/acl.json`)

Gelten jeweils **pro einzelnem Projekt (UUID)** und bestimmen den Zugriff auf dieses Projekt. Alle Projekt-Rollen tragen durchgängig das Präfix **`PROJECT_`**.

| Projekt-Rolle | Lesen & Follow | Bearbeiten *(serverseitig geprüft)* | Einladen / Kicken (`PROJECT_MEMBER`/`PROJECT_VIEWER`) & **Pending Requests (`Approve`/`Deny`)** | **Bannen / Entbannen** (`< callerRole`) | Audit Log, Snapshots & Rollback | Projekt-Settings (`displayName`, `visibility`, `defaultAccess`) & Rollen `< callerRole` | *Transfer Ownership* & **Projekt löschen** |
|---|---|---|---|---|---|---|---|
| **`PROJECT_OWNER`** *(genau 1)* | Ja | Ja | Ja | Ja *(`< PROJECT_OWNER`)* | **Voll** *(Einzeldatei & Komplett-Rollback)* | Ja *(`< PROJECT_OWNER`)* | **Ja** *(alleiniger Eigentümer)* |
| **`PROJECT_ADMIN`** | Ja | Ja | Ja | Ja *(`< PROJECT_ADMIN`)* | **Voll** *(Einzeldatei & Komplett-Rollback)* | **Ja** *(`< PROJECT_ADMIN`)* | **Nein** |
| **`PROJECT_MAINTAINER`** | Ja | Ja | **Ja** *(nur `Approve`/`Deny`)* | **Nein** *(ab `PROJECT_ADMIN`)* | Lesen, Manueller Snapshot & **Einzeldatei-Rollback** | Nein *(Rollen `< PROJECT_MAINTAINER` ohne Ban)* | Nein |
| **`PROJECT_MEMBER`** | Ja | **Ja** | Nein | Nein | Nein | Nein | Nein |
| **`PROJECT_VIEWER`** | **Ja** | Nein *(serverseitig blockiert)* | Nein | Nein | Nein | Nein | Nein |
| **`PROJECT_BANNED`** | Nein | Nein | Nein | Nein | Nein | Nein | **Gesperrt** *(überschreibt auch `PUBLIC` + `defaultAccess`!)* |

- **Genau ein `PROJECT_OWNER` & Ownership-Transfer:**
  - Jedes Projekt hat zu jedem Zeitpunkt **genau einen `PROJECT_OWNER`**.
  - Der **`PROJECT_OWNER`** kann das Eigentum direkt in der IDE über eine explizite Aktion ***Transfer Ownership…*** (mit Bestätigungs-Dialog; XMPP-Befehl `TRANSFER_PROJECT_OWNERSHIP`) übertragen: das Ziel wird der alleinige **`PROJECT_OWNER`**, und der bisherige **`PROJECT_OWNER`** wird automatisch auf **`PROJECT_ADMIN`** herabgestuft.
  - Auch die lokale Server-Konsole (`projects role <projectId> <jid> PROJECT_OWNER`) führt denselben atomaren Ownership-Transfer durch (alter `PROJECT_OWNER` → `PROJECT_ADMIN`), sodass niemals `0` oder `> 1` `PROJECT_OWNER` entstehen.
- **Schutzregeln (universelle `< R`-Invariante):**
  - Für normale Rollenänderungen (`SET_PROJECT_ROLE` / `REMOVE_PROJECT_MEMBER` / `BAN_PROJECT_MEMBER`) gilt über XMPP / in der IDE strikt **`targetRole < callerRole && targetCurrentRole < callerRole`**:
    - **`PROJECT_OWNER`:** vergibt/ändert/bannt nur Rollen **`< PROJECT_OWNER`** (`PROJECT_ADMIN`, `PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`, `PROJECT_BANNED`). Eigentümerwechsel läuft ausschließlich über `TRANSFER_PROJECT_OWNERSHIP` (oder Konsole).
    - **`PROJECT_ADMIN`:** vergibt/ändert/bannt nur Rollen **`< PROJECT_ADMIN`** (`PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`, `PROJECT_BANNED`); kann kein `PROJECT_ADMIN` oder `PROJECT_OWNER` vergeben/bannen/ändern und das Projekt nicht löschen.
    - **`PROJECT_MAINTAINER`:** kann nur `PROJECT_MEMBER`/`PROJECT_VIEWER` einladen, kicken, zuweisen und Pending Requests annehmen (`Approve`) oder ablehnen (`Deny`). **Kein Bannen/Entbannen** (`BAN_PROJECT_MEMBER` erfordert `PROJECT_ADMIN`+).
  - **`SERVER_OWNER` / `SERVER_ADMIN`** behalten serverweite Moderationsrechte (Notfall-Verwaltung/Löschen verwaister Projekte).

---

## 3. Projekt-Sichtbarkeit (`visibility`), `defaultAccess` & Ban-Verhalten

Jedes Projekt besitzt zwei sauber getrennte Einstellungen, die beim Erstellen gewählt und später von `PROJECT_OWNER` / `PROJECT_ADMIN` geändert werden können:

### 3.1 `visibility`
- **`PRIVATE` *(Standard)*:**
  - Für Nicht-Mitglieder komplett unsichtbar (weder im Baum noch im Projekt-Browser).
  - Beitritt ausschließlich über direkte Einladung durch `PROJECT_MAINTAINER` / `PROJECT_ADMIN` / `PROJECT_OWNER`.
  - Ausnahmen: `SERVER_OWNER` / `SERVER_ADMIN` können im Projekt-Browser optional einen Admin-Filter (*„Show all projects“*) einschalten.
- **`PUBLIC`:**
  - Für alle nicht server-gebannten Nutzer im Dialog **„Browse Server Projects…“** sichtbar — **nicht** im Saros-Baum (solange man noch kein Mitglied ist).

### 3.2 `defaultAccess` (Zugriff für Nicht-Mitglieder auf ein `PUBLIC`-Projekt)
Beim Erstellen (und im ACL-Dialog) wählt der Ersteller / `PROJECT_ADMIN` / `PROJECT_OWNER`:
1. **`DENIED` *(Standard bei `PRIVATE`, optional bei `PUBLIC`)*:** Im Browser bei `PUBLIC` zwar sichtbar, aber nur per Einladung betretbar (*Invite-only*).
2. **`REQUEST`:** Im Browser sichtbar mit Button ***Request Access…***. Der Anfragende wählt gezielt die gewünschte Rolle (**`PROJECT_VIEWER`** oder **`PROJECT_MEMBER`**) und kann eine optionale **Nachricht (`note`)** hinterlassen.
3. **`PROJECT_VIEWER` (Default-Rolle):** Jeder nicht gebannte Server-Nutzer kann im Browser direkt per 1 Klick als **`PROJECT_VIEWER`** beitreten (wird damit Mitglied als `PROJECT_VIEWER`).
4. **`PROJECT_MEMBER` (Default-Rolle):** Jeder nicht gebannte Server-Nutzer kann im Browser direkt per 1 Klick als **`PROJECT_MEMBER`** (Schreibrechte) beitreten.

*(Bei `PRIVATE`-Projekten ist `defaultAccess` automatisch `DENIED`.)*

### 3.3 Verhalten bei `PROJECT_BANNED` & Pending-Request-Bereinigung
- Ist ein Nutzer in einem **`PUBLIC`**-Projekt als **`PROJECT_BANNED`** eingetragen (optional mit kurzer Begründung `reason`):
  - Das Projekt erscheint **nicht** in seinem `Servers`-Baum (falls er gerade in der `ProjectSession` war, wird er sofort daraus entfernt).
  - **Im Dialog „Browse Server Projects…“ bleibt das Projekt weiterhin sichtbar**, trägt jedoch einen deutlichen Status-Hinweis **`Banned`** *(inkl. optionalem Grund im Tooltip/Detail)* — die Aktionen *Join* und *Request Access* sind deaktiviert.
  - Wird der Ban später von **`PROJECT_ADMIN`** oder **`PROJECT_OWNER`** aufgehoben (`targetCurrentRole < callerRole`), verschwindet der Status sofort wieder.
- **Automatische Bereinigung & serverseitiger Ban-Guard:**
  - Wird ein Nutzer gebannt oder direkt zu `members` hinzugefügt, entfernt der Server automatisch jeden offenen `pendingRequest`-Eintrag für diese JID.
  - `REQUEST_PROJECT_ACCESS` lehnt Anfragen von `PROJECT_BANNED`- und `SERVER_BANNED`-Nutzern serverseitig strikt mit **`FORBIDDEN`** ab.
- Ist ein Nutzer in einem **`PRIVATE`**-Projekt `PROJECT_BANNED`: Projekt verschwindet aus dem Baum und bleibt unsichtbar; jeder Join-Versuch wird abgelehnt.
- Ist ein Nutzer **serverweit `SERVER_BANNED`**: Kompletter Zugriff auf Server-Browser, Projekt-Listen und Sessions wird abgelehnt.

---

## 4. Kern-Workflows im Detail

### 4.1 Server hinzufügen & verbinden
1. Nutzer fügt den Server-Account ganz normal über **Add Contact** hinzu.
2. Der Server akzeptiert die Anfrage (sofern Absender nicht `SERVER_BANNED` ist bzw. gemäß `defaultServerRole`). Jeder im CLI-Setup festgelegte `SERVER_OWNER` besitzt seine **`SERVER_OWNER`**-Rolle bereits ab dem ersten Kontakt; alle anderen unbekannten Kontakte erhalten `defaultServerRole` (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`).
3. Der Server meldet über `InfoManager` seine Fähigkeiten (`server_role=standalone_host`, `server_proto_version=1`).
4. Saros erkennt ihn automatisch als Standalone Server, zeigt ihn im eigenen **`Servers`**-Bereich (statt unter normalen Kontakten) und ruft beim Verbinden automatisch **`LIST_MY_PROJECTS`** ab.

### 4.2 Neues Projekt auf dem Server hosten (*Host New Project…*)
Verfügbar für Server-Rollen `SERVER_USER`, `SERVER_ADMIN`, `SERVER_OWNER`:
1. Rechtsklick auf den Server-Knoten → ***Host New Project…***.
2. Dialog (einheitlich in Eclipse, IntelliJ & VS Code):
   - **Lokales Projekt** auswählen + **Anzeigename** (`displayName`, vorbelegt mit Ordnername)
   - **Dateifilter / File-Ignore-Dialog** (Checkbox-Baum inkl. bestehender Root- & Unterordner-`.gitignore` sowie `.sarosignore`; Standard-IDE-/Build-Artefakte vorab erkannt und abgewählt)
   - **Checkbox *(Standard: aktiviert)*:** *„Ausgeschlossene Einträge in `.gitignore` speichern (empfohlen)“* — Details & Git-Tracked-Schutz siehe [4.5 `.gitignore`-Generierung & Git-Zusammenspiel](#45-gitignore-generierung--git-zusammenspiel)
   - **Visibility:** `Private` *(Standard)* oder `Public`
   - **Default Access (bei `Public`):** `REQUEST`, `PROJECT_VIEWER`, `PROJECT_MEMBER` oder `DENIED` (Invite-Only)
   - **Start-Mitglieder (optional):** Kontakte aus der eigenen Liste direkt mit Rolle (`PROJECT_ADMIN`, `PROJECT_MAINTAINER`, `PROJECT_MEMBER`, `PROJECT_VIEWER`) hinzufügen
3. Client erzeugt/aktualisiert bei aktivierter Option die `.gitignore` (non-destruktiv mit verwaltetem Block + unanchoriertem `.sarosignore`) und sendet `CREATE_PROJECT` → Server prüft Server-Rolle (`>= SERVER_USER`), generiert neue **UUID**, legt `projects/<uuid>/` (`state=UPLOADING`, Ersteller = alleiniger `PROJECT_OWNER`, Start-ACL) sowie die isolierte `ProjectSession` (`sessionID = projectId`) an, lädt den Ersteller ein → Client lädt Dateien inkl. `.gitignore` hoch (serverseitig über `GitIgnoreMatcher` sowie gegen Größen-/Dateilimits geprüft) → Server setzt `state=ACTIVE` und lädt ggf. ausgewählte Start-Mitglieder ein.

### 4.3 Fremde Projekte entdecken & Zugriff anfragen (*Browse Server Projects…*)
1. Rechtsklick auf den Server-Knoten → ***Browse Server Projects…***.
2. Zeigt eine durchsuchbare, paginierte Tabelle (`limit`/`cursor`) aller sichtbaren `PUBLIC`-Projekte (fremde Projekte erscheinen **nie** direkt im Baum):
   - Spalten: **Projektname**, **Owner**, **Online / Mitglieder**, **Zugriff** (`Open (Member)` / `Open (Viewer)` / `Request Access` / `Invite Only` / **`Banned`**) und **Aktion**.
   - Bei `defaultAccess = PROJECT_VIEWER` oder `PROJECT_MEMBER`: Button ***Join*** → tritt direkt bei (ggf. Rückfrage bei aktiver anderer IDE-Session) und fügt das Projekt ab sofort in den eigenen `Servers`-Baum hinzu.
   - Bei `defaultAccess = REQUEST`: Button ***Request Access…*** → Unterdialog mit:
     - **Gewünschte Rolle:** **`PROJECT_VIEWER`** oder **`PROJECT_MEMBER`**
     - **Nachricht (optional):** Freitext-Feld
     - Server prüft, dass der Aufrufer weder `SERVER_BANNED` noch `PROJECT_BANNED` ist (sonst `FORBIDDEN`), speichert den Request in `pendingRequests[]` und pusht live eine Benachrichtigung an alle online `PROJECT_MAINTAINER`, `PROJECT_ADMIN` und `PROJECT_OWNER` dieses Projekts.
   - Bei `PROJECT_BANNED`: klarer **`Banned`**-Status (ggf. mit Grund), keine *Join*-/*Request*-Buttons.
   - Bei bereits gestellter Anfrage: Status **`Request pending (Member/Viewer)`** (+ Button *Cancel Request*).

### 4.4 Anfragen bearbeiten & Rechte verwalten (`PROJECT_MAINTAINER`+)
Erreichbar über:
- Rechtsklick auf das Projekt im **`Servers`**-Baum → ***Manage Project Access (ACL)…***, **oder**
- während einer laufenden Session: Rechtsklick auf den **Server-Kontakt in der Session** → ***Manage Project Access (ACL)…*** / ***Pending Requests (N)…***.

Der einheitliche Dialog zeigt (entsprechend der eigenen Rolle freigeschaltet):
- **Header:** Projekt-Dropdown (falls man bei mehreren Projekten `PROJECT_MAINTAINER`+ ist) + Projekt-Einstellungen (`Display Name`, `Visibility`, `Default Access` — editierbar für `PROJECT_ADMIN` & `PROJECT_OWNER`) + Button ***Transfer Ownership…*** (nur **`PROJECT_OWNER`**, mit Bestätigungs-Dialog: Ziel wird einziger `PROJECT_OWNER`, bisheriger `PROJECT_OWNER` wird automatisch `PROJECT_ADMIN`).
- **Tab „Members“:**
  - Paginierte Liste aller eingetragenen Nutzer (`JID`, `Rolle`-Dropdown, `Hinzugefügt von/am`, Aktionen `Invite Now` / `Kick` / `Remove`, sowie **`Ban` / `Unban` ausschließlich für `PROJECT_ADMIN`+**, nie für `PROJECT_MAINTAINER`!).
  - Inline-Zeile zum Hinzufügen eines Kontakts/einer JID mit Wunschrolle (bereinigt etwaige offene `pendingRequests` derselben JID automatisch).
  - Dropdown zeigt jeweils nur Rollen **strikt unterhalb** der eigenen Rolle (`targetRole < callerRole`; `PROJECT_MAINTAINER`: `PROJECT_MEMBER`/`PROJECT_VIEWER`; `PROJECT_ADMIN`: `PROJECT_MAINTAINER`/`PROJECT_MEMBER`/`PROJECT_VIEWER`; `PROJECT_OWNER`: `PROJECT_ADMIN`/`PROJECT_MAINTAINER`/`PROJECT_MEMBER`/`PROJECT_VIEWER` — kein `PROJECT_OWNER` im Dropdown, Ownership-Wechsel nur über ***Transfer Ownership…*** oder Konsole). Zeilen mit `targetCurrentRole >= callerRole` sind schreibgeschützt.
- **Tab „Pending Requests“** *(für `PROJECT_MAINTAINER`, `PROJECT_ADMIN`, `PROJECT_OWNER`)*:
  - Zeigt je Anfrage: **JID**, **gewünschte Rolle (`PROJECT_MEMBER` / `PROJECT_VIEWER`)**, **Nachricht (`note`)**, **Zeitstempel**.
  - Aktionen pro Zeile: **`Approve (Requested)`**, **`Approve as Member`**, **`Approve as Viewer`**, **`Deny`** *(und **`Ban`** ausschließlich für `PROJECT_ADMIN` / `PROJECT_OWNER`, niemals für `PROJECT_MAINTAINER`!)*.
  - Bei Genehmigung oder Ban wird der `pendingRequest` automatisch entfernt; bei Genehmigung wird der Nutzer sofort in `members` aufgenommen, erhält eine Benachrichtigung (und optional eine direkte Session-Einladung), und das Projekt erscheint in seinem `Servers`-Baum.
- **Sofortige Live-Wirkung in laufenden Sessions:**
  - `PROJECT_MEMBER → PROJECT_VIEWER`: Server entzieht sofort `WRITE_ACCESS` und verwirft weitere Edits.
  - `Remove` / `PROJECT_BANNED`: Server kickt den Nutzer sofort aus der `ProjectSession` und entfernt das Projekt aus seinem `Servers`-Baum.

### 4.5 `.gitignore`-Generierung & Git-Zusammenspiel

> **Abgrenzung:** Eine direkte serverseitige Git-Remote-Integration (`git pull` / `git push` / `git clone` gegen GitHub, GitLab usw.) ist **bewusst vorerst nicht Teil des Konzepts**. Clients arbeiten weiter unabhängig mit ihrem lokalen `.git/`, während `.gitignore` projektweit geteilt und serverseitig durchgesetzt wird; nachvollziehbare Historie und Rollbacks auf dem Server übernimmt das interne Audit-Log- & Snapshot-System ([4.6](#46-audit-log-snapshots--rollback)).

Damit Eclipse, IntelliJ und VS Code beim ersten Share und späteren Joins dieselbe Ignore-Basis nutzen — ohne bestehende Git-Repositories zu beschädigen — trennt Saros projektweite Regeln (`.gitignore`) sauber von lokalen/persönlichen Regeln (`.sarosignore`):

#### Vergleich: `.gitignore` vs. `.sarosignore` vs. `.git/`
| Artefakt | Geltungsbereich | Mit Server & Peers synchronisiert? | Von Git berücksichtigt? | Zweck |
|---|---|---|---|---|
| **`.gitignore`** *(Root & Unterordner)* | Projektweit | **Ja** | **Ja** | Gemeinsame Basis für Build-/IDE-Artefakte & vom Ersteller beim Initial-Share abgewählte Pfade |
| **`.sarosignore`** *(Root & Unterordner)* | Strikt lokal pro IDE | **Nein** *(hart ausgeschlossen)* | Immer selbst über `.gitignore` ignoriert | Persönliche/lokale Ausschlüsse (z. B. lokal getrackte Dateien, individuelle Overrides) |
| **`.git/`** | Strikt lokal pro Workspace | **Nein** *(hart blockiert)* | Git-Interna | Unabhängige Branches, Commits, Staging-Areas & Credentials ohne Repo-Korruption |

#### 1. Initial-Share File-Ignore-Dialog → `.gitignore` erstellen / zusammenführen
- Beim Anlegen eines Projekts auf dem Server erkennt der File-Ignore-Dialog typische IDE- und Build-Artefakte automatisch (z. B. `.idea/`, `.classpath`, `.project`, `.settings/`, `.vscode/`, `target/`, `build/`, `node_modules/`, `.gradle/`) und startet diese — ebenso wie bereits durch Git ignorierte Pfade — abgewählt.
- **Standardmäßig aktivierte Option:** *„Ausgeschlossene Einträge in `.gitignore` speichern (empfohlen)“*.
  - Bei Bestätigung schreibt/ergänzt der Client die Root-`.gitignore` und synchronisiert sie als reguläre Projektdatei auf den Server. Dadurch erben alle später beitretenden IDEs (Eclipse, IntelliJ, VS Code) sofort dieselbe Ignore-Konfiguration und können keine ausgeschlossenen Ordner versehentlich hochladen.
- **Lokale Alternative:** Einzelne abgewählte Pfade lassen sich explizit als *„Nur lokal ausschließen (`.sarosignore`)“* markieren, wenn sie nicht in `.gitignore` landen sollen (z. B. bei bereits Git-getrackten Dateien).

#### 2. Non-destruktives Merging & verwalteter Block
- Eine bestehende `.gitignore` wird **niemals überschrieben**. Alle vorhandenen Kommentare, Regeln, Reihenfolgen und Zeilenenden (`LF` vs. `CRLF`) bleiben erhalten.
- Vor dem Schreiben prüft `GitIgnoreMatcher`, welche vom Nutzer abgewählten Pfade bereits durch existierende Regeln (inkl. verschachtelter `.gitignore`-Dateien) abgedeckt sind — redundante Duplikate werden übersprungen.
- Neue Einträge werden ausschließlich innerhalb eines klar markierten, idempotent aktualisierbaren Blocks angehängt/gepflegt (zuzüglich des unanchorierten Eintrags `.sarosignore`, sodass auch verschachtelte `.sarosignore`-Dateien in Git ignoriert bleiben):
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
- Die resultierenden Git-Diffs bleiben minimal, deterministisch und leicht reviewbar.

#### 3. Bewusstsein für verschachtelte `.gitignore`-Dateien
- Beim Aufbau des initialen File-Ignore-Baums wertet der Client sowohl die Root-`.gitignore` als auch verschachtelte `<subDir>/.gitignore`-Dateien aus.
- Dateien, die bereits über eine verschachtelte `.gitignore` ausgeschlossen sind, starten im Dialog direkt abgewählt und erzeugen keine unnötigen Doppeleinträge in der Root-`.gitignore`.

#### 4. Sicherer Umgang mit bereits Git-getrackten Dateien
- Git ignoriert **keine** Dateien, die bereits im Repository committet/getrackt sind, solange kein `git rm --cached <pfad>` ausgeführt wird.
- Wählt der Nutzer im Initial-Share-Dialog eine Datei ab, die bereits von Git getrackt wird, warnt die UI kurz und bietet standardmäßig *„Nur lokal ausschließen (`.sarosignore`)“* an (statt die `.gitignore` wirkungslos aufzublähen oder überraschende Git-Diffs zu erzeugen).

#### 5. Git-Operationen während einer laufenden Session
- Da `.git/` hart ausgeschlossen bleibt, laufen `git pull`, `git checkout`, `git switch` oder `git stash` lokal vollständig isoliert ohne Gefahr für Branch-Zustand, Index oder Credentials anderer Teilnehmer.
- Die durch solche Git-Operationen geänderten Arbeitsdateien propagieren wie normale Saros-Aktivitäten (`FileActivity` / `FolderActivity`); `.gitignore` verhindert dabei, dass neu erzeugter Build-/IDE-Müll auf den Server abfließt.

#### 6. Serverseitige Durchsetzung (`GitIgnoreMatcher`)
- Der Standalone Host Server wertet die projektweite `.gitignore` (Root & Unterordner über das gemeinsame `core`-Modul `GitIgnoreMatcher`) sowohl beim initialen Upload/Archive-Import als auch bei allen laufenden eingehenden `FileActivity`-/`Folder*Activity`-Nachrichten aus.
- Ignorierte Pfade (sowie `.git/` und `.sarosignore`) werden **auf dem Server hart verworfen**, sodass selbst fehlkonfigurierte oder veraltete Clients (Eclipse, IntelliJ oder VS Code) keine unerwünschten Dateien oder IDE-Metadaten hochladen können.

### 4.6 Audit Log, Snapshots & Rollback

Statt einer komplexen direkten Git-Remote-Integration protokolliert der Standalone Server alle relevanten Aktionen in einem durchsuchbaren **Audit Log** und erstellt automatisch **Snapshots**, sodass fehlerhafte Änderungen jederzeit eingesehen, verglichen (Diff) und zurückgerollt werden können.

#### 1. Server-Konfiguration (`<SAROS_DATA_DIR>/server-config.json` — strikt lokal!)
Steuert Aufbewahrungsdauer, Rotationslimits, Snapshot-Intervalle und Ressourcen-Limits. **`server-config.json` wird ausschließlich lokal über Konfigurationsdatei, ENV/CLI-Flags und die lokale Server-Konsole (`config get` / `config set` / `reload`) verwaltet — niemals über XMPP oder die IDEs!**

| Setting | Default | Bedeutung |
|---|---|---|
| `auditLogRetentionDays` | `30` | Aufbewahrungsdauer von Audit-Einträgen in Tagen (`0` = unbegrenzt) |
| `auditLogMaxEntriesPerProject` | `10000` | Maximale Anzahl Einträge pro Projekt-Audit-Log (älteste werden rotiert) |
| `snapshotsEnabled` | `true` | Automatische Snapshots aktivieren/deaktivieren |
| `snapshotIdleTimeoutSeconds` | `300` *(5 Min.)* | Inaktivitätszeit nach der letzten Änderung, bevor bei `pendingChanges == true` ein Snapshot erstellt wird |
| `snapshotOnAllClientsDisconnected` | `true` | Sofortiger Snapshot beim Verlassen des letzten Clients, falls `pendingChanges == true` (bricht laufenden Idle-Timer ab) |
| `snapshotMaxCountPerProject` | `50` | Maximale Anzahl automatischer Snapshots pro Projekt (`pinned`/manuelle Snapshots optional ausgenommen) |
| `snapshotRetentionDays` | `30` | Aufbewahrungsdauer automatischer Snapshots in Tagen (`0` = unbegrenzt) |
| `maxFileSizeBytes` | `10485760` *(10 MB)* | Maximale Dateigröße pro einzelner hochgeladener/synchronisierter Datei |
| `maxProjectSizeBytes` | `262144000` *(250 MB)* | Maximale Gesamtgröße pro gehostetem Projekt (`content/`) |
| `maxFilesPerProject` | `20000` | Maximale Dateianzahl pro gehostetem Projekt |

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
*(Das XMPP-Passwort liegt separat in `server-credentials.json` mit Dateirechten `600` bzw. kommt über `SAROS_XMPP_PASSWORD`.)*

#### 2. Fortlaufendes Audit Log (`projects/<uuid>/audit.jsonl`, `audit-meta.json` & `server-audit.jsonl`)
- **Format & unbegrenzte aufsteigende IDs (`BigInteger`):** Append-only **JSON-Lines**. **Jeder Eintrag** im Projekt-Audit-Log besitzt eine **unbegrenzt aufsteigende vorzeichenlose Ganzzahl (`eventId`, `java.math.BigInteger`, ab `1`, `0` = leer vor dem ersten Eintrag)** sowie eine **`auditGeneration`** (Timeline-Generationszähler, `java.math.BigInteger`, ab `1`, persistiert in `projects/<uuid>/audit-meta.json` — ausdrücklich **kein** Unix-Timestamp!). Beide werden im JSON **als Dezimal-String** gespeichert (verhindert Präzisionsverlust in JavaScript / VS Code über `Number.MAX_SAFE_INTEGER = 2^53 - 1`), und in UI/CLI übersichtlich als **`#1`, `#2`, `#42`, …** angezeigt:
  ```json
  { "eventId": "42", "auditGeneration": "1", "timestamp": "2026-12-30T15:21:04Z", "actorJid": "alice@example.org", "actorName": "Alice", "action": "FILE_EDITED", "targetPath": "src/App.java", "details": { "linesChanged": 4 } }
  ```
- **Fortlaufend über Snapshots hinweg:** Bei normalen Änderungen bleibt `currentGeneration` gleich und `eventId` steigt monoton (`lastEventId + 1`). Das Erstellen eines Snapshots teilt oder leert `audit.jsonl` **niemals**.
- **Projekt-Audit-Log (`projects/<uuid>/audit.jsonl`):**
  - Datei-/Ordner-Ereignisse: **`FILE_EDITED`** *(debounced/aggregiert pro User+Datei-Zeitfenster, sodass einzelne Tastenanschläge das Log nicht fluten)*, `FILE_CREATED`, `FILE_DELETED`, `FILE_MOVED`, `FOLDER_CREATED`, `FOLDER_DELETED`.
  - Session-, ACL- & Snapshot-Ereignisse: `SESSION_JOINED`, `SESSION_LEFT`, `ROLE_CHANGED`, `USER_BANNED`, `ACCESS_REQUEST_APPROVED`, `ACCESS_REQUEST_DENIED`, `VISIBILITY_CHANGED`, `OWNERSHIP_TRANSFERRED`, `SNAPSHOT_CREATED`, `SNAPSHOT_RESTORED` *(bei Einzeldatei-Rollback)*.
- **Server-Audit-Log (`server-audit.jsonl`):** Serverweite Rollen-, Ban-, `defaultServerRole`-, Config- (`CONSOLE`), sowie Projekt-Create-/Delete-Aktionen; protokolliert außerdem weiterhin unveränderlich jedes `SNAPSHOT_RESTORED` (inkl. `rewound` / `resetToSnapshotId`, Ziel-`eventId`/`auditGeneration` und `PRE_ROLLBACK`-ID).
- **Zeitstempel-Format (ISO-8601 UTC, keine Unix-Timestamps):** Alle Datums- und Zeitfelder (`timestamp`, `createdAt`, `updatedAt`, `requestedAt`, `grantedAt` usw.) werden server- und protokollweit ausschließlich als **ISO-8601-UTC-DateTime-Strings** (`java.time.Instant`, z. B. `"2026-12-30T14:25:00Z"`) gespeichert — niemals als numerische Unix-Epoch-Integer, sodass 32-/64-Bit-Overflows und JavaScript-Präzisionsprobleme ausgeschlossen sind.
- **Rotation & Retention:** Periodisches Pruning entfernt automatisch Einträge, die älter als `auditLogRetentionDays` sind oder `auditLogMaxEntriesPerProject` überschreiten.

#### 3. Snapshot-Store (`projects/<uuid>/snapshots.git` via JGit) & `(auditEventId, auditGeneration)`-Verknüpfung
- **Rein Java-basiert & unsichtbar für Clients:** Pro Projekt verwaltet der Server einen internen **JGit**-Store mit separatem `gitDir` (`projects/<uuid>/snapshots.git`), der gegen `projects/<uuid>/content/` arbeitet.
  - Es liegt **niemals** ein `.git/`-Ordner innerhalb von `content/` (nichts wird an Clients synchronisiert und lokale Client-Repos bleiben unberührt).
  - Keine externe `git`-Binary-Abhängigkeit; automatische Delta-Kompression, Content-Integrität, schnelle Diffs und selektiver Datei-Rollback out-of-the-box.
- **Kollisionssichere Verknüpfung Snapshot ↔ Audit Log (`auditEventId` + `auditGeneration`):**
  - Jeder Snapshot speichert in seinen Metadaten (Commit-Trailer + `snapshots.json`-Index) **sowohl `auditEventId`** (Dezimal-String, z. B. `"42"`) **als auch `auditGeneration`** (z. B. `"1"`) des zuletzt geschriebenen Eintrags in `audit.jsonl` zum Erstellungszeitpunkt:
    ```json
    { "snapshotId": "snap-7", "trigger": "IDLE_TIMEOUT", "auditEventId": "42", "auditGeneration": "1", "pinned": false }
    ```
  - Durch `auditGeneration` sind später wiederverwendete Nummern (`#43, #44, …` nach einem Rewind oder nach einem Reset auf `snapshot.auditEventId`) garantiert eindeutig von verworfenen Einträgen getrennt — falsche Matches sind ausgeschlossen.
  - In der UI lassen sich Snapshot-Marker direkt in der Audit-Log-Zeitleiste hervorheben und Snapshots ↔ exakte Audit-Einträge in beide Richtungen anspringen.
- **Zweistufiges Diff (XMPP-Stanza-Sicherheit):**
  - `diffSnapshot` / `previewRollback` liefert zuerst nur die **geänderte Dateiliste + Statistiken** (`added` / `modified` / `deleted`, `linesAdded` / `linesRemoved`, `binary: boolean`) sowie die Audit-Metadaten (`auditEventId`, `auditGeneration`, `auditMatchFound`, `auditLogWillReset`, `entriesToRewind`).
  - Einzelne Text-Diffs werden erst bei Klick auf eine Datei über `path` nachgeladen — **gekappt auf 32 KB pro IQ** (mit `truncated: true`-Flag bei sehr großen Dateien), sodass alle gängigen XMPP-Server (Prosody/ejabberd/Openfire) Stanza-Limits zuverlässig einhalten.
- **Snapshot-Trigger:**
  1. **`INITIAL_SHARE`:** Basis-Snapshot unmittelbar nach Abschluss des initialen Projekt-Uploads.
  2. **`IDLE_TIMEOUT`:** Wenn `pendingChanges == true` und für `snapshotIdleTimeoutSeconds` keine Edits/Dateisystem-Änderungen eingegangen sind (listet alle seit dem letzten Snapshot beteiligten Saros-User als Autoren auf).
  3. **`ALL_CLIENTS_DISCONNECTED`:** Sofort, wenn der letzte Client die `ProjectSession` verlässt **und** `pendingChanges == true` (setzt `pendingChanges = false` und bricht einen laufenden Idle-Timer ab).
  4. **`PRE_ROLLBACK`:** Automatischer Sicherheits-Snapshot unmittelbar vor jedem Rollback (speichert seine eigene `(auditEventId, auditGeneration)` vor dem Rollback) — so lässt sich sogar ein versehentlicher Rollback selbst wieder rückgängig machen.
  5. **`PRE_LOCAL_SYNC`:** Automatischer Sicherheits-Snapshot unmittelbar vor dem Anwenden eines Offline-Sync-`PUSH`-Batches eines Clients ([4.7](#47-offline-änderungen--nachsynchronisation-server-anteil)), sodass auch versehentliche Offline-Pushes mit 1 Klick rückgängig gemacht werden können.
  6. **`MANUAL`:** Auf Anfrage durch `PROJECT_MAINTAINER`+ mit optionaler Notiz (`note`) und optionalem `pinned`-Flag (vom automatischen Retention-Pruning ausgenommen).
- **Retention:** Periodisches Pruning entfernt alte nicht-gepinnte Snapshots gemäß `snapshotMaxCountPerProject` und `snapshotRetentionDays`.

#### 4. Live-Session-sicheres Rollback, Per-Project-Lock, Audit-Log-Rewind & Warnung bei Reset
- **Berechtigungen:**
  - Audit Log, Snapshots & Diffs ansehen: **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - Manuellen Snapshot erstellen: **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - **Einzeldatei-Rollback:** **`PROJECT_MAINTAINER`**, **`PROJECT_ADMIN`**, **`PROJECT_OWNER`**.
  - **Komplett-Projekt-Rollback:** **`PROJECT_ADMIN`**, **`PROJECT_OWNER`** (sowie `SERVER_OWNER`/`SERVER_ADMIN` im Notfall).
  - **`server-config.json` ändern:** **Ausschließlich lokal** über Datei, ENV/CLI oder Server-Konsole (`config set` / `reload`) — **nicht** über XMPP!
- **Verhalten des Audit Logs beim Rollback:**
  - **Einzeldatei-Rollback (`paths[]` gesetzt):** Das übrige Projekt behält seine Historie — `audit.jsonl` wird **nicht** zurückgedreht, sondern es wird ganz normal ein neuer `SNAPSHOT_RESTORED`-Eintrag (mit `lastEventId + 1` in `currentGeneration`) angehängt.
  - **Komplett-Projekt-Rollback:** Der Server prüft vorab, ob in `projects/<uuid>/audit.jsonl` ein Eintrag mit **`entry.eventId == snapshot.auditEventId && entry.auditGeneration == snapshot.auditGeneration`** existiert:
    - **Fall A – `(auditEventId, auditGeneration)` gefunden *(Rewind)*:**
      - `audit.jsonl` wird atomar nach diesem Eintrag trunkiert (behalten bleiben `#1..#N` mit ihrer ursprünglichen `auditGeneration`).
      - `lastEventId` wird auf `snapshot.auditEventId` gesetzt, und **`currentGeneration = currentGeneration + 1`** wird in `audit-meta.json` gespeichert — **zukünftige** Einträge (`#N+1, #N+2, …`) erhalten die neue Generation!
      - Vorteil: Ältere Snapshots (`<= #N`, ursprüngliche Generation) matchen weiterhin exakt, während verworfene Snapshots *nach* `#N` (alte Generation) niemals fälschlich auf neu vergebene Nummern `#N+1, …` matchen können.
      - *(Hinweis: Der zuvor erstellte `PRE_ROLLBACK`-Snapshot behält seine eigene Prä-Rollback-`(auditEventId, auditGeneration)`; wird dieser später erneut wiederhergestellt, greift automatisch Fall B mit Reset-Warnung.)*
    - **Fall B – kein `(auditEventId, auditGeneration)`-Match vorhanden *(Audit Log leeren & auf Snapshot-ID setzen, mit Pflicht-Warnung)*:** z. B. weil der Eintrag bereits durch `auditLogRetentionDays` / `auditLogMaxEntriesPerProject` entfernt oder durch einen früheren Rollback trunkiert wurde.
      1. Der Server meldet über `diffSnapshot` / `previewRollback` **`auditLogWillReset: true`** (bzw. lehnt `rollbackSnapshot` ohne `confirmAuditReset: true` mit dem Fehlercode **`AUDIT_RESET_CONFIRMATION_REQUIRED`** ab).
      2. Die IDE zeigt einen deutlichen **Bestätigungs-Dialog**, der warnt: *„Das `(auditEventId, auditGeneration)`-Paar des Snapshots ist nicht mehr im Audit Log vorhanden. Beim Fortfahren wird das Projekt-Audit-Log geleert (0 Einträge) und der aktuelle Stand auf die Snapshot-ID `#<auditEventId>` zurückgesetzt.“*
      3. Erst nach expliziter Bestätigung (`confirmAuditReset: true`) führt der Server den Rollback aus, leert `projects/<uuid>/audit.jsonl` auf **0 Einträge**, setzt **`lastEventId = snapshot.auditEventId`** (ausdrücklich **nicht** `"0"` — z. B. `#42`, sodass die nächste Änderung bei **`#43`** = `snapshot.auditEventId + 1` weiterläuft!) und erhöht **`currentGeneration = currentGeneration + 1`**, damit verworfene Snapshots der alten Timeline mit IDs `> snapshot.auditEventId` niemals fälschlich gegen neue `#43, #44, …` matchen können.
- **Ablauf eines Live-Rollbacks (mit Per-Project-Rollback-Lock):**
  1. *(Bei Komplett-Rollback)* `previewRollback` / `(auditEventId, auditGeneration)`-Prüfung — im Fall B Pflicht-Bestätigung (`confirmAuditReset: true`) einholen.
  2. Kurzen **Per-Project-Rollback-Lock** erwerben: eingehende parallele Edits/Datei-Activities für dieses Projekt werden während des Rollbacks blockiert/verworfen (verhindert inkonsistente halb-zurückgerollte Zustände; andere Projekte bleiben unberührt!).
  3. Automatischen Sicherheits-Snapshot **`PRE_ROLLBACK`** erstellen.
  4. Diff zwischen aktuellem `content/` und Ziel-Snapshot (bzw. einzelner Datei) berechnen.
  5. Änderungen atomar auf `projects/<uuid>/content/` anwenden (`.gitignore`/`.sarosignore`/`.git/`-Schutz bleibt erhalten).
  6. Resultierende `FileActivity`-/`Folder*Activity`- bzw. Text-Updates an alle aktiven Clients der `ProjectSession` broadcasten (Full-Sync) und einen kurzen Systemhinweis im Session-Chat posten.
  7. Projekt-`audit.jsonl` & `audit-meta.json` entsprechend aktualisieren (Einzeldatei: `SNAPSHOT_RESTORED` anhängen; Komplett-Rollback Fall A: Rewind + `currentGeneration + 1`; Fall B: `audit.jsonl` leeren auf `0` Einträge + **`lastEventId = snapshot.auditEventId`** + `currentGeneration + 1`), unveränderlich in `server-audit.jsonl` protokollieren und den **Per-Project-Rollback-Lock** freigeben.

### 4.7 Offline-Änderungen & Nachsynchronisation (Server-Anteil)

> **Gemeinsames Core- & IDE-Konzept:** Die clientseitige inkrementelle 3-Wege-Abweichungserkennung (`localCurrent` / `localBase` / `remoteCurrent` unter Berücksichtigung von `.gitignore`/`.sarosignore`), der einheitliche Pre-Sync-Dialog (`PULL` / `PUSH` / `EXCLUDE_LOCAL`, Read-Only-Behandlung, Warnungen) sowie der Ablauf in normalen P2P-Sessions sind vollständig ausgelagert in **[core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md)**. Hier stehen ausschließlich die **serverseitigen** Verantwortlichkeiten:

1. **Inkrementelles `checksums.dat` auf dem Server (`remoteCurrent`):**
   - Der Server pflegt `projects/<uuid>/checksums.dat` **inkrementell pro geänderter Datei** (direkt bei `FileActivity` bzw. debounced Edit-Flush — kein Full-Scan beim Client-Disconnect!).
   - **Saubere Arbeitsteilung:** Die eigentliche **3-Wege-Dateientscheidung** (`IDENTICAL` / `REMOTE_ONLY_CHANGED` / `LOCAL_ONLY_CHANGED` / `CONFLICT`) erfolgt über `localCurrent` / `localBase` / `remoteCurrent` ([core/SYNC_CONCEPT.md § 2](../core/SYNC_CONCEPT.md#2-inkrementeller-3-wege-baseline-vergleich-localcurrent--localbase--remotecurrent)) und funktioniert daher selbst dann exakt, wenn ein Client tagelang offline war und `lastSyncedEventId` längst aus `audit.jsonl` geprunt wurde.
2. **O(1)-Timeline-Kontext über `(lastSyncedEventId, lastSyncedAuditGeneration)`:**
   - **Warum keine `snapshotId`?** Snapshots entstehen nur verzögert (`IDLE_TIMEOUT` / `ALL_CLIENTS_DISCONNECTED`) oder können via `snapshotsEnabled: false` abgeschaltet sein — `(eventId, auditGeneration)` aktualisiert sich hingegen sofort bei **jeder** Änderung, jedem Rewind und jedem Reset.
   - Beim `JOIN_PROJECT` übergibt der Client optional `(lastSyncedEventId, lastSyncedAuditGeneration)` (Dezimal-Strings). Der Server vergleicht gegen `projects/<uuid>/audit-meta.json` (`lastEventId`, `currentGeneration`) und liefert **`syncBaselineState`**, **`serverLastEventId`**, **`currentGeneration`**, **`timelineChanged`**, optional **`serverChangesSince`** sowie **`activeOpenFiles[]`** zurück:
     1. **`lastSyncedAuditGeneration == currentGeneration && lastSyncedEventId == serverLastEventId`:** Keine serverseitigen Änderungen seit dem letzten Sync → **`UP_TO_DATE`** (bei gleichen lokalen Checksums) bzw. **`FAST_FORWARD_LOCAL_AHEAD`** (bei lokalen Offline-Edits → sicherer 1-Klick-`PUSH` empfohlen).
     2. **`lastSyncedAuditGeneration == currentGeneration && lastSyncedEventId < serverLastEventId`:** Server hat neuere Änderungen (`#lastSyncedEventId+1 .. #serverLastEventId`) → **`REMOTE_AHEAD`** bzw. **`DIVERGED`** (inkl. Anzeige *„N Server-Änderungen seit #lastSyncedEventId“*, solange die Einträge noch in `audit.jsonl` liegen).
     3. **`lastSyncedAuditGeneration != currentGeneration`** *(Server wurde zurückgerollt/zurückgedreht oder Audit Log geleert & auf Snapshot-ID gesetzt)* **oder fehlende Baseline:** immer sicher als **`DIVERGED`** (`timelineChanged: true`, Rollback/Timeline-Wechsel erkannt) klassifiziert — veraltete lokale Dateien werden **niemals** blind über einen Server-Rollback gepusht!
3. **`PRE_LOCAL_SYNC`-Sicherheits-Snapshot & Per-Project-Lock:**
   - Vor dem Anwenden eines Offline-Sync-`PUSH`-Batches (`PUSH_OFFLINE_SYNC`) erwirbt der Server den **Per-Project-Lock** (blockiert parallele konkurrierende Edits während des Batches) und erstellt automatisch einen **`PRE_LOCAL_SYNC`**-Snapshot ([4.6.3](#3-snapshot-store-projectsuuidsnapshotsgit-via-jgit--auditeventid-auditgeneration-verknüpfung)), **sofern `snapshotsEnabled == true`**. So lässt sich selbst ein versehentlich gepushter Offline-Stand mit 1 Klick wieder zurückrollen.
4. **Serverseitige Durchsetzung, Audit Log & Broadcast:**
   - **Berechtigung:** Lehnt `PUSH_OFFLINE_SYNC` von `PROJECT_VIEWER` und `PROJECT_BANNED` strikt mit **`FORBIDDEN`** ab (erfordert mindestens `PROJECT_MEMBER`).
   - **Dateischutz & Limits:** Prüft jede gepushte Datei hart gegen `GitIgnoreMatcher` (Root- & verschachtelte `.gitignore`), `.git/`, `.sarosignore` sowie `maxFileSizeBytes`, `maxProjectSizeBytes` und `maxFilesPerProject` aus `server-config.json`.
   - **Audit Log, Checksums & Live-Broadcast:** Aktualisiert `checksums.dat` inkrementell für alle gepushten Dateien, protokolliert jede Änderung mit aufsteigender `BigInteger`-`(eventId, auditGeneration)` in `projects/<uuid>/audit.jsonl`, aktualisiert `pendingChanges` (für Snapshot-Trigger), broadcastet die resultierenden `FileActivity`-/`Folder*Activity`-Updates an alle aktiven Clients der `ProjectSession`, gibt den Lock frei und liefert dem Client das neue Paar **`(serverLastEventId, currentGeneration)`** als aktualisierte lokale Baseline zurück.

---

## 5. UI-Überblick (einheitlich in Eclipse, IntelliJ & VS Code)

```text
▼ Session
  ▼ Shared Root Directories
    └─ gameaccesswidener
  ├─ [Server] saros-host@example.org        ← Rechtsklick: Manage Project Access (ACL)…,
  │                                            History & Audit Log…, Invite Contact…,
  │                                            Pending Requests (2)…,
  │                                            Manage Server Roles… (SERVER_OWNER/SERVER_ADMIN)
  ├─ Host / Me [PROJECT_OWNER]
  └─ Alice [PROJECT_MEMBER]
▼ Servers
  ▼ saros-host@example.org (online)         ← Rechtsklick: Host New Project…,
    │                                          Browse Server Projects…,
    │                                          Manage Server Roles… (SERVER_OWNER/SERVER_ADMIN), Refresh
    ├─ gameaccesswidener [PROJECT_OWNER] (2 online, 1 pending)   ← Doppelklick: Join
    │                                                              Rechtsklick: Join, Invite…,
    │                                                              Manage Access (ACL)…,
    │                                                              History & Audit Log…,
    │                                                              Transfer Ownership…, Rename…, Delete…
    └─ team-docs         [PROJECT_VIEWER] (1 online)             ← Doppelklick: Join
                                                                   Rechtsklick: Join, Leave Membership
▼ Contacts
  ├─ Alice (online)                         ← Rechtsklick (für SERVER_OWNER/SERVER_ADMIN):
  │                                            … + Server Role (saros-host) → für SERVER_OWNER: SERVER_ADMIN/SERVER_USER/SERVER_GUEST/SERVER_BANNED;
  │                                            für SERVER_ADMIN: nur SERVER_USER/SERVER_GUEST/SERVER_BANNED
  │                                            (SERVER_OWNER & SERVER_ADMIN schreibgeschützt!)
  └─ Bob (offline)
```

*(Die Server-Konfiguration `server-config.json` hat bewusst **keine** IDE-UI — sie wird ausschließlich lokal über Datei, ENV/CLI oder Server-Konsole gepflegt.)*

- **Dialog „History & Audit Log…“** *(für `PROJECT_MAINTAINER`+, einheitlich in Eclipse, IntelliJ & VS Code)*:
  - **Tab „Snapshots“:** Paginierte chronologische Liste (`Zeit`, `Trigger`-Badge, `Notiz`, `Beteiligte User`, `#auditEventId`-Link + `auditGeneration`, `Pin`), Button ***Create Snapshot…***, zweistufige Diff-Ansicht (Dateiliste + Stats → Text-Diff auf Klick, 32-KB-Cap) sowie ***Restore File…*** (`PROJECT_MAINTAINER`+) und ***Restore Full Project…*** (`PROJECT_ADMIN`/`PROJECT_OWNER`, zeigt automatisch `entriesToRewind` bzw. bei **`auditLogWillReset: true`** eine deutliche Pflicht-Warnung, dass das Audit Log geleert (0 Einträge) und der aktuelle Stand auf die Snapshot-ID `#<auditEventId>` zurückgesetzt wird, inkl. Verweis auf den automatischen `PRE_ROLLBACK`-Snapshot).
  - **Tab „Audit Log“:** Fortlaufende, paginierte, filterbare Liste (`#eventId`, `User`, `Aktion`, `Pfad`, `Zeitraum`) aller `audit.jsonl`-Einträge mit sichtbaren **Snapshot-Markern** direkt in der Zeitleiste (am verknüpften `(auditEventId, auditGeneration)`-Paar) und Sprung zum zugehörigen Snapshot/Diff.
- **Follow / Jump to Editing Position** werden beim Server-Teilnehmer ausgeblendet (da der Server keinen eigenen Editor-Cursor hat).
- Ein normaler Kontakt kann wie bisher direkt Ad-hoc-Sessions ohne Server starten.

---

## 6. Datenformat & Persistenz auf dem Server

> **Datums- & Zeitformat:** Alle Zeitstempel in sämtlichen JSON-/JSONL-Dateien (`timestamp`, `createdAt`, `updatedAt`, `grantedAt`, `requestedAt` usw.) nutzen ausschließlich **ISO-8601-UTC-DateTime-Strings** (`java.time.Instant`, z. B. `"2026-12-30T14:25:00Z"`) — niemals numerische Unix-Epoch-Zahlen.

```text
<SAROS_DATA_DIR>/
├── server-config.json          # setupComplete, XMPP-Optionen, Audit-Log-Retention, Snapshot- & Ressourcen-Limits (strikt lokal!)
├── server-credentials.json     # XMPP-Passwort (Dateirechte 600; optional vollständig per ENV SAROS_XMPP_PASSWORD)
├── server-acl.json             # owners, defaultServerRole (SERVER_USER|SERVER_GUEST|SERVER_BANNED), users{}
├── server-audit.jsonl          # Append-only JSON-Lines für serverweite Rollen-, Config-, Create- & Delete-Aktionen
└── projects/
    └── <uuid>/
        ├── meta.json           # projectId, displayName, createdBy, createdAt, state, refPointId
        ├── acl.json            # visibility, defaultAccess, members{}, pendingRequests[]
        ├── audit.jsonl         # Fortlaufende JSON-Lines mit (eventId, auditGeneration) als BigInteger-Strings (inkl. debounced FILE_EDITED)
        ├── audit-meta.json     # Persistierter Zählerzustand: lastEventId & currentGeneration (jeweils BigInteger als String)
        ├── snapshots.git/      # Interner JGit-Store (separates gitDir gegen content/ — niemals an Clients gesynct!)
        ├── snapshots.json      # Snapshot-Index inkl. (auditEventId, auditGeneration)-Verknüpfung, Trigger, Notiz & Pin-Flag
        ├── checksums.dat       # Inkrementell gepflegter Checksum-Cache (remoteCurrent — pro geänderter Datei, kein Full-Scan beim Disconnect!)
        └── content/            # Tatsächliche Projektdateien inkl. .gitignore (strikt getrennt von Metadaten; ohne .git/ und .sarosignore!)
```

### Beispiel `server-acl.json`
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

### Beispiel `projects/<uuid>/acl.json`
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
      "note": "Möchte beim Parser mithelfen",
      "requestedAt": "2026-12-30T15:20:00Z"
    }
  ]
}
```

---

## 7. XMPP-Steuerprotokoll (`saros:server:admin:1`) & Sicherheit

Alle Steuerbefehle laufen als authentifizierte **XMPP-IQ-Requests** (mit JSON-Payload) über eine gemeinsame `ServerAdminClient`-Komponente in `saros.core`. Alle Datums-/Zeitfelder im Protokoll sind **ISO-8601-UTC-DateTime-Strings** (`java.time.Instant`, z. B. `"2026-12-30T14:25:00Z"`), niemals numerische Unix-Timestamps; `eventId`, `auditEventId` und `auditGeneration` sind unbegrenzte `BigInteger`-Dezimal-Strings.

> **XMPP-Stanza-Größenschutz:** Listen-Endpunkte (`listAuditLog`, `listSnapshots`, `BROWSE_PUBLIC_PROJECTS`, `GET_PROJECT_ACL`) nutzen durchgängig **Cursor-Pagination (`limit` / `cursor`, Default `50–100`)**. Text-Diffs werden zweistufig geladen (erst Dateiliste + Stats, dann Einzeldatei per `path`, **gekappt auf 32 KB pro IQ**). **`server-config.json` ist absichtlich nicht über XMPP erreichbar/änderbar.**

- **Server-Ebene:**
  - `GET_SERVER_INFO` *(eigene Server-Rolle, `defaultServerRole`, ob man `SERVER_OWNER`/`SERVER_ADMIN` ist)*
  - `GET_SERVER_ROLES`, `SET_SERVER_ROLE` *(nur `SERVER_OWNER`/`SERVER_ADMIN` — erzwingt strikt `targetRole < callerRole && targetCurrentRole < callerRole`, sonst **`FORBIDDEN`**! `SERVER_OWNER` nie über XMPP vergeb-/änderbar; `SERVER_ADMIN` nie durch `SERVER_ADMIN` vergeb-/änderbar.)*, `SET_DEFAULT_SERVER_ROLE` *(nur `SERVER_OWNER`)*
- **Projekt-Discovery & Lifecycle:**
  - `LIST_MY_PROJECTS` *(nur eigene Mitglieds-Projekte → füllt den `Servers`-Baum)*
  - `BROWSE_PUBLIC_PROJECTS` *(paginiert `limit`/`cursor`; alle `PUBLIC`-Projekte inkl. eigenem Status `JOINABLE` / `REQUESTABLE` / `PENDING` / `BANNED` + Grund; optional `includeAll=true` für `SERVER_OWNER`/`SERVER_ADMIN`)*
  - `CREATE_PROJECT` *(legt UUID + Settings an, startet Upload)*
  - `JOIN_PROJECT` *(`projectId`, optional `lastSyncedEventId`, `lastSyncedAuditGeneration` — lädt User gezielt für diese `ProjectSession` ein und liefert `syncBaselineState` (`UP_TO_DATE` | `FAST_FORWARD_LOCAL_AHEAD` | `REMOTE_AHEAD` | `DIVERGED`), `serverLastEventId`, `currentGeneration`, `timelineChanged` sowie `activeOpenFiles[]`; Details: [4.7](#47-offline-änderungen--nachsynchronisation-server-anteil) & [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md))*
  - `PUSH_OFFLINE_SYNC` *(`projectId`, Batch geänderter/gelöschter/neuer Dateien — erfordert `PROJECT_MEMBER`+, erwirbt Per-Project-Lock, erstellt bei `snapshotsEnabled == true` automatisch `PRE_LOCAL_SYNC`-Snapshot, prüft `GitIgnoreMatcher` & Ressourcen-Limits, protokolliert in `audit.jsonl`, broadcastet an aktive Peers und liefert neues `(serverLastEventId, currentGeneration)`)*
  - `UPDATE_PROJECT_SETTINGS` *(`displayName`, `visibility`, `defaultAccess` — `PROJECT_ADMIN`/`PROJECT_OWNER`)*
  - `TRANSFER_PROJECT_OWNERSHIP` *(`projectId`, `targetJid` — **nur alleiniger `PROJECT_OWNER`**, setzt Ziel als einzigen `PROJECT_OWNER` und stuft bisherigen `PROJECT_OWNER` atomar auf `PROJECT_ADMIN` herab; protokolliert `OWNERSHIP_TRANSFERRED`)*
  - `DELETE_PROJECT` *(nur `PROJECT_OWNER` bzw. `SERVER_OWNER`/`SERVER_ADMIN`)*
- **Projekt-ACL & Anfragen:**
  - `GET_PROJECT_ACL` *(paginiert `limit`/`cursor`; Members + Pending Requests — `PROJECT_MAINTAINER`+)*
  - `SET_PROJECT_ROLE` / `REMOVE_PROJECT_MEMBER` / `INVITE_TO_PROJECT` *(erzwingt universell `targetRole < callerRole && targetCurrentRole < callerRole`, sonst `FORBIDDEN`; bereinigt offene `pendingRequests` beim Hinzufügen)*
  - `BAN_PROJECT_MEMBER` / `UNBAN_PROJECT_MEMBER` *(**nur `PROJECT_ADMIN` / `PROJECT_OWNER`** mit `targetCurrentRole < callerRole`; `PROJECT_MAINTAINER` erhält **`FORBIDDEN`**! Entfernt offene `pendingRequests` derselben JID automatisch.)*
  - `REQUEST_PROJECT_ACCESS` *(`projectId`, `requestedRole: PROJECT_VIEWER|PROJECT_MEMBER`, `note` — lehnt `PROJECT_BANNED` & `SERVER_BANNED` strikt mit **`FORBIDDEN`** ab)* / `CANCEL_ACCESS_REQUEST`
  - `RESOLVE_ACCESS_REQUEST` *(`projectId`, `targetJid`, `decision: APPROVE_MEMBER|APPROVE_VIEWER|DENY|BAN` — `APPROVE_*`/`DENY` ab `PROJECT_MAINTAINER`+, `BAN` ausschließlich ab `PROJECT_ADMIN`+; entfernt den Request atomar)*
- **Audit Log, Snapshots & Rollback ([4.6](#46-audit-log-snapshots--rollback)):**
  - `listAuditLog` *(`projectId`, `limit`/`cursor`, optional Filter `actorJid`/`action`/`path`/`since` — liefert Einträge inkl. `eventId` & `auditGeneration` als Dezimal-Strings sowie verknüpfte Snapshot-Marker; `PROJECT_MAINTAINER`+)*
  - `listSnapshots` *(`projectId`, `limit`/`cursor` — liefert Snapshots inkl. `auditEventId` & `auditGeneration`, Trigger, Notiz, `pinned`; `PROJECT_MAINTAINER`+)*
  - `createSnapshot` *(`projectId`, optional `note`, `pinned` — speichert aktuelles `(auditEventId, auditGeneration)`; `PROJECT_MAINTAINER`+)*
  - `diffSnapshot` / `previewRollback` *(`projectId`, `snapshotId`, optional `compareToSnapshotId`, optional `path` — ohne `path`: Dateiliste + Stats `added`/`modified`/`deleted`, `linesAdded`/`linesRemoved`, `binary` sowie **`auditEventId`**, **`auditGeneration`**, **`auditMatchFound`**, **`auditLogWillReset`**, **`entriesToRewind`**; mit `path`: Text-Diff gekappt auf **32 KB/IQ** + `truncated`; `PROJECT_MAINTAINER`+)*
  - `rollbackSnapshot` *(`projectId`, `snapshotId`, optional `paths[]`, **`confirmAuditReset: boolean`** — Einzeldatei ab `PROJECT_MAINTAINER`+, Komplett-Projekt ab `PROJECT_ADMIN`/`PROJECT_OWNER`; nutzt **Per-Project-Rollback-Lock** + automatisches `PRE_ROLLBACK`; bei `auditLogWillReset == true` ohne `confirmAuditReset == true` → **`AUDIT_RESET_CONFIRMATION_REQUIRED`**; nach Bestätigung wird `audit.jsonl` geleert, `lastEventId = snapshot.auditEventId` — nicht `"0"` — und `currentGeneration + 1`)*
- **Asynchrone Server-Push-Events:** `PROJECTS_CHANGED`, `ACCESS_REQUEST_RECEIVED`, `ACCESS_REQUEST_RESOLVED`, `ROLE_CHANGED`, `SERVER_ROLES_CHANGED`, `OWNERSHIP_TRANSFERRED`, `SNAPSHOT_CREATED`, `SNAPSHOT_RESTORED`.

### Sicherheitsgarantien
1. **Unfälschbare Identität, kein First-Contact-`SERVER_OWNER` & strikte `< R`-Hierarchie:** Absender-JID wird ausschließlich aus `packet.getFrom()` (vom XMPP-Server verifiziert) gelesen, niemals aus dem Payload. `SERVER_OWNER` wird ausschließlich über den CLI-Setup-Prozess, `SAROS_SERVER_OWNER` oder die lokale Konsole verwaltet — eine First-Contact-Übernahme ist ausgeschlossen. `SET_SERVER_ROLE` sowie `SET_PROJECT_ROLE` / `REMOVE_*` / `BAN_*` erzwingen über XMPP universell **`targetRole < callerRole && targetCurrentRole < callerRole`** (sonst `FORBIDDEN`); `BAN_PROJECT_MEMBER`/`UNBAN_PROJECT_MEMBER` erfordern zusätzlich mindestens `PROJECT_ADMIN`, und `server-config.json` ist über XMPP komplett gesperrt.
2. **Serverseitige Schreibkontrolle:** `ActivityHandler` verwirft alle mutierenden Activities (`TextEditActivity`, `FileActivity`, `Folder*Activity`, `JupiterActivity`) von Nutzern ohne `PROJECT_MEMBER`+-Rolle für die betroffene `ProjectSession` (und während eines aktiven **Per-Project-Rollback-Locks**).
3. **Dateisystem-Schutz & serverseitige Ignore-Prüfung:** Projektordner liegen ausschließlich unter `projects/<uuid>/content/`, alle Pfade werden kanonisch gegen Path-Traversal & ausbrechende Symlinks geprüft; `acl.json`/`meta.json` liegen außerhalb von `content/`. Der Server prüft sowohl beim Initial-Upload als auch bei laufenden `FileActivity`-/`Folder*Activity`-Nachrichten hart gegen `core`'s `GitIgnoreMatcher` (Root- & verschachtelte `.gitignore`) sowie gegen `.git/` und `.sarosignore`, sodass kein Client ignorierte Dateien oder IDE-Metadaten hochladen kann (Details: [4.5](#45-gitignore-generierung--git-zusammenspiel)).
4. **Missbrauchsschutz & Ressourcen-Limits:** Rate-Limits pro Bare-JID (z. B. für `REQUEST_PROJECT_ACCESS`, `CREATE_PROJECT`), konfigurierbare Limits aus `server-config.json` (`maxFileSizeBytes` = 10 MB, `maxProjectSizeBytes` = 250 MB, `maxFilesPerProject` = 20.000), XMPP-Pagination & 32-KB-Diff-Cap, atomare Datei-Writes + debounced Auto-Save + Crash-Recovery beim Neustart.

---

## 8. Pterodactyl-Betrieb & Interaktive Server-Konsole (CLI)

Der Server ist als **First-Class-Container-Anwendung** für das **Pterodactyl Panel** ausgelegt — vollständig steuerbar über die Web-Konsole, ohne externe OS-Abhängigkeiten.

### 8.1 Pterodactyl-Panel-Kompatibilität
- **Self-Contained Java-25-Fat-JAR (`saros-server.jar`):** Läuft direkt auf dem Standard-Pterodactyl-Image `ghcr.io/pterodactyl/yolks:java_25` (reines Java: Smack + JGit, keine `git`-Binary oder native Pakete nötig).
- **Beispiel-Startup-Command:**
  ```bash
  java -Xms128M -Xmx{{SERVER_MEMORY}}M -jar saros-server.jar --data-dir /home/container/data
  ```
- **Strikte Konfigurations-Rangfolge:** `CLI-Flags > Umgebungsvariablen (SAROS_*) > server-config.json > Defaults`

| ENV-Variable | Beschreibung |
|---|---|
| `SAROS_XMPP_JID` | XMPP-Account des Servers (z. B. `saros-host@example.org`) |
| `SAROS_XMPP_PASSWORD` | Passwort des XMPP-Accounts |
| `SAROS_XMPP_HOST` | Optionaler XMPP-Server-Hostname (falls abweichend von Domain) |
| `SAROS_XMPP_PORT` | Optionaler XMPP-Port (Default `5222`) |
| `SAROS_FORCE_IBB` | Relay-Modus erzwingen (`true`/`false`, Default `false`) |
| `SAROS_DATA_DIR` | Persistentes Datenverzeichnis (z. B. `/home/container/data`) |
| `SAROS_SERVER_OWNER` | Pflicht-`SERVER_OWNER`-JID(s) für nicht-interaktiven Auto-Bootstrap (kommagetrennt für mehrere `SERVER_OWNER` erlaubt) |
| `SAROS_DEFAULT_SERVER_ROLE` | Initiale Rolle für unbekannte Nutzer (`SERVER_USER` / `SERVER_GUEST` / `SERVER_BANNED`) |
| `SAROS_AUDIT_RETENTION_DAYS` | Überschreibt `auditLogRetentionDays` (`0` = unbegrenzt) |
| `SAROS_SNAPSHOT_IDLE_SECONDS` | Überschreibt `snapshotIdleTimeoutSeconds` |
| `SAROS_NO_ANSI` | Farb-/ANSI-Sequenzen in Console-Logs deaktivieren (`true`/`false`) |

- **Pterodactyl-Lifecycle-Hooks & Reconnect:**
  - **Deterministisches `startup.done`-Signal auf `stdout`:**
    ```text
    [15:25:00 INFO] Saros Standalone Server ready! Connected as saros-host@example.org (3 projects loaded)
    ```
    Das Pterodactyl-Pattern `Saros Standalone Server ready!` schaltet den Server-Status zuverlässig von *Starting* auf *Running*.
  - **Automatisches XMPP-Reconnect (Exponential Backoff):** Bei temporären XMPP-Server- oder Netzwerkausfällen snapshottet der Server sofort alle Projekte mit `pendingChanges == true`, schließt aktive In-Memory-`ProjectSession`s sauber und verbindet sich automatisch mit **exponentiellem Backoff (`5s → 10s → 30s → max. 60s`)** neu, ohne abzustürzen.
  - **Graceful Shutdown (`stop` über `stdin` sowie `SIGTERM` / `SIGINT`):** Erstellt sofort Snapshots für alle Projekte mit `pendingChanges == true`, flusht `audit.jsonl`, `audit-meta.json`, `acl.json`, `server-acl.json` und `server-config.json`, beendet aktive Sessions sauber, trennt XMPP und beendet sich mit Exit-Code **`0`** (damit Pterodactyl *Offline* statt *Crashed* anzeigt).
  - **Non-TTY `stdin` & sauberes `stdout`-Logging:** Zeilenbasierter `BufferedReader` auf `System.in` (blockiert oder crasht niemals bei gepipetem `stdin` oder EOF in Headless-Containern); kompakte einzeilige Logs auf `stdout` (`--no-ansi` bzw. automatische ANSI-Deaktivierung ohne TTY) für die Pterodactyl-Live-Konsole.
- **Pterodactyl Egg Blueprint (`server/pterodactyl/egg-saros-server.json`, geplantes Lieferartefakt):**
  - `docker_images`: `ghcr.io/pterodactyl/yolks:java_25`
  - `config.stop`: `stop`
  - `config.startup`: `{ "done": "Saros Standalone Server ready!" }`
  - `startup`: `java -Xms128M -Xmx{{SERVER_MEMORY}}M -jar saros-server.jar --data-dir /home/container/data`
  - Egg-Variablen für die oben genannten `SAROS_*`-ENVs (inkl. `SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD` als *masked/secret*, `SAROS_DATA_DIR`, `SAROS_SERVER_OWNER`, `SAROS_DEFAULT_SERVER_ROLE`, `SAROS_AUDIT_RETENTION_DAYS`, `SAROS_SNAPSHOT_IDLE_SECONDS`, `SAROS_FORCE_IBB`, `SAROS_NO_ANSI`).

#### 8.1.1 Interaktiver CLI-Setup-Prozess (Startup-Setup-Gate)

Bei **jedem** Serverstart prüft der Server **vor** dem Aufbau einer XMPP-Verbindung, ob das Setup vollständig abgeschlossen ist:
- `server-config.json` enthält **`setupComplete: true`**,
- gültige **Server-XMPP-JID** und **Passwort** (aus ENV/CLI oder `server-credentials.json`) liegen vor, **und**
- `server-acl.json` enthält mindestens einen gültigen **`SERVER_OWNER`**.

Solange eine dieser Bedingungen nicht erfüllt ist, verbindet sich der Server **nicht** mit XMPP, sondern durchläuft einen der beiden Pfade:

1. **Auto-Bootstrap über ENV/CLI (Pterodactyl-Egg-Komfort):**
   - Sind alle Pflichtwerte (`SAROS_XMPP_JID`, `SAROS_XMPP_PASSWORD`, `SAROS_SERVER_OWNER`) bereits per ENV/CLI gesetzt, validiert der Server sie, schreibt `server-config.json` (`setupComplete: true`), `server-credentials.json` (Dateirechte `600`, falls nicht rein über ENV genutzt) sowie `server-acl.json` (mit dem/den angegebenen `SERVER_OWNER`) und startet direkt in den Normalbetrieb.
2. **Interaktiver CLI-Setup-Wizard (Standard, sobald ein Pflichtwert fehlt):**
   - Startet automatisch auf `stdin` / `stdout` (zeilenbasierter `BufferedReader`, voll kompatibel mit der Pterodactyl-Web-Konsole; nutzt `System.console().readPassword()` bei echtem TTY und fällt andernfalls sauber auf `stdin` zurück — mit Hinweis, Secrets in Web-Konsolen bevorzugt per ENV oder `server-credentials.json` zu setzen).
   - Bereits per ENV/CLI übergebene Werte werden vorbelegt bzw. übersprungen. Abgefragte Schritte:
     1. **Server XMPP JID** *(Pflichtfeld, validierte Bare-JID, z. B. `saros-host@example.org`)*
     2. **Server XMPP Password** *(Pflichtfeld)*
     3. **XMPP Host / Port / Force-IBB** *(optional — `Enter` behält Defaults: aus JID-Domain abgeleitet / `5222` / `false`)*
     4. **Owner JID(s)** *(Pflichtfeld, validierte Bare-JID(s), kommagetrennt erlaubt → als `SERVER_OWNER` in `server-acl.json` eingetragen)*
     5. **Default Server Role** *(`SERVER_USER` / `SERVER_GUEST` [Default] / `SERVER_BANNED`)*
     6. **Audit Log Retention & Snapshot Idle Timeout** *(optional — `Enter` behält Defaults `30` Tage / `300` Sekunden)*
   - Nach Validierung speichert der Server `server-config.json` (`setupComplete: true`), `server-credentials.json` (Dateirechte `600`) und `server-acl.json`, verbindet sich anschließend mit XMPP und gibt `Saros Standalone Server ready!` aus.
   - **EOF-Schutz in Headless-Containern:** Erreicht `stdin` EOF, während Pflichtfelder fehlen (z. B. nicht-interaktiver Container ohne ENV), beendet sich der Server sofort mit einer klaren Fehlermeldung und Exit-Code `≠ 0` statt zu hängen.

### 8.2 Interaktive Server-Konsole (CLI-Befehle)

Alle Konsolen-Befehle laufen mit voller lokaler Server-Admin-Berechtigung (einziger Weg, `SERVER_OWNER` zu verwalten und `server-config.json` zur Laufzeit zu ändern) und werden in `server-audit.jsonl` bzw. `projects/<uuid>/audit.jsonl` mit **`actorJid: "CONSOLE"`** protokolliert.

| Kategorie | Befehl | Funktion |
|---|---|---|
| **Lifecycle & Status** | `help [cmd]` | Zeigt Befehlsübersicht oder Detailhilfe |
| | `status` | XMPP-Verbindung, Uptime, aktive `ProjectSession`s, geladene Projekte, offene `pendingChanges` |
| | `reload` | Lädt `server-config.json` und ACL-Dateien neu |
| | `setup` | Startet den interaktiven CLI-Setup-Prozess ([8.1.1](#811-interaktiver-cli-setup-prozess)) erneut (`SERVER_OWNER`, Server-JID, Credentials, Defaults) |
| | `stop` | Graceful Shutdown (Snapshots für `pendingChanges`, Flush, XMPP-Disconnect, Exit `0`) |
| **Server-Rollen & Nutzer** | `users list` | Listet bekannte Nutzer inkl. Server-Rolle (`SERVER_*`) und Online-Status |
| | `role set <jid> <SERVER_OWNER\|SERVER_ADMIN\|SERVER_USER\|SERVER_GUEST\|SERVER_BANNED>` | Setzt die Server-Rolle (einziger Weg, weitere `SERVER_OWNER` hinzuzufügen oder zu ändern; verweigert das Entfernen/Herabstufen des letzten verbleibenden `SERVER_OWNER`) |
| | `role default [SERVER_USER\|SERVER_GUEST\|SERVER_BANNED]` | Zeigt oder ändert `defaultServerRole` |
| | `ban <jid> [reason]` | Sperrt Nutzer serverweit (`SERVER_BANNED`, optional mit Grund) |
| | `unban <jid>` | Hebt einen serverweiten Ban auf |
| | `kick <jid> [projectId]` | Entfernt Nutzer aus einer `ProjectSession` (oder allen) |
| **Projekte & Requests** | `projects list` | Listet alle Projekte (`UUID`, `displayName`, `visibility`, `defaultAccess`, `PROJECT_OWNER`, Online) |
| | `projects info <projectId\|name>` | Zeigt Metadaten, ACL-Zusammenfassung, Pending Requests & letzten Snapshot |
| | `projects role <projectId> <jid> <PROJECT_OWNER\|PROJECT_ADMIN\|PROJECT_MAINTAINER\|PROJECT_MEMBER\|PROJECT_VIEWER\|PROJECT_BANNED\|REMOVE>` | Setzt, ändert oder entfernt eine Projekt-Rolle (`PROJECT_OWNER` überträgt Eigentum atomar und stuft bisherigen `PROJECT_OWNER` auf `PROJECT_ADMIN` herab; Ban entfernt offene `pendingRequests`) |
| | `projects visibility <projectId> <PRIVATE\|PUBLIC> [DENIED\|REQUEST\|PROJECT_VIEWER\|PROJECT_MEMBER]` | Ändert Projekt-Sichtbarkeit und optional `defaultAccess` |
| | `projects requests <projectId>` | Listet offene Zugriffsanfragen (`jid`, Wunschrolle, `note`) |
| | `projects approve <projectId> <jid> [PROJECT_VIEWER\|PROJECT_MEMBER]` | Genehmigt eine Zugriffsanfrage (Default: angefragte Rolle) |
| | `projects deny <projectId> <jid>` | Lehnt eine Zugriffsanfrage ab |
| | `projects delete <projectId> --confirm` | Löscht ein Projekt dauerhaft nach explizitem `--confirm` |
| **Snapshots & Audit Log** | `snapshots list <projectId>` | Listet Snapshots inkl. `snapshotId`, Trigger, `#auditEventId` (`gen`), Notiz & `pinned` |
| | `snapshots create <projectId> [note]` | Erstellt einen manuellen Snapshot (mit aktuellem `(auditEventId, auditGeneration)`) |
| | `snapshots rollback <projectId> <snapshotId> [--file <path>] [--confirm-audit-reset]` | Rollt Datei oder Gesamtprojekt zurück (mit Per-Project-Rollback-Lock); erzwingt exakt dieselbe `(auditEventId, auditGeneration)`-Prüfung & Warnung (*„Audit Log wird geleert, Stand wird `#<auditEventId>`“*) ohne `--confirm-audit-reset` ([4.6](#46-audit-log-snapshots--rollback)) |
| | `audit list <projectId\|server> [limit]` | Zeigt die neuesten Einträge inkl. `#eventId` (`gen`) & Snapshot-Markern |
| | `audit prune` | Führt Retention-/Rotations-Pruning sofort manuell aus |
| **Konfiguration (nur lokal)** | `config get [key]` | Zeigt alle oder einen einzelnen Wert aus `server-config.json` |
| | `config set <key> <value>` | Validiert und speichert die Einstellung live in `server-config.json` *(inkl. Ressourcen-Limits)* |

---

## 9. Betrieb & Umsetzungsphasen

- **Artefakt & Deployment:** Eigenständiges Java-25-Fat-JAR (`build/distribution/server/saros-server.jar`) für **Pterodactyl** (`server/pterodactyl/egg-saros-server.json`, [8.1](#81-pterodactyl-panel-kompatibilität)), optionales Dockerfile (`eclipse-temurin:25-jre-alpine`, Non-Root, Volume für Datenverzeichnis) & `systemd`-Unit.
- **Umsetzungsphasen:**
  1. **Phase 1 – Core-Protokoll & Standalone-Server (`core/` + `server/`):** Startup-Setup-Gate & interaktiver CLI-Setup-Wizard inkl. ENV/CLI-Auto-Bootstrap ([8.1.1](#811-interaktiver-cli-setup-prozess)), `server-credentials.json` (`chmod 600`), **1-Session-pro-Projekt-Multiplexing** (`Map<UUID, ProjectSession>`, `sessionID = projectId`), automatischer **XMPP-Exponential-Backoff-Reconnect** (`5s → 10s → 30s → max. 60s`), `SERVER_*`-/`PROJECT_*`-Rollen- & ACL-Engine (`server-acl.json` mit `owners[]`, genau 1 `PROJECT_OWNER` + atomares `TRANSFER_PROJECT_OWNERSHIP`, universelle `< R`-Invariante, Ban erst ab `PROJECT_ADMIN`, automatische `pendingRequests`-Bereinigung), `server-config.json` (strikt lokal inkl. Retention, Snapshot-Trigger & Ressourcen-Limits `maxFileSizeBytes`/`maxProjectSizeBytes`/`maxFilesPerProject`, Rangfolge `CLI > ENV > Datei > Default`), sichere Persistenz & Auto-Save, Audit Log (`server-audit.jsonl` + fortlaufendes `projects/<uuid>/audit.jsonl` + `audit-meta.json` mit `BigInteger` `(eventId, auditGeneration)`, debounced `FILE_EDITED` & Pruning), JGit-Snapshot-Store (`projects/<uuid>/snapshots.git` + `snapshots.json` inkl. `(auditEventId, auditGeneration)`, zweistufiges 32-KB-Diff, Trigger `INITIAL_SHARE`/`IDLE_TIMEOUT`/`ALL_CLIENTS_DISCONNECTED`/`PRE_ROLLBACK`/`PRE_LOCAL_SYNC`/`MANUAL` & live-session-sicheres Rollback mit **Per-Project-Rollback-Lock** + Rewind/Reset-Warnung), serverseitiger **Offline-Sync-Anteil** (`(lastSyncedEventId, lastSyncedAuditGeneration)` -> `syncBaselineState`, `timelineChanged`, `activeOpenFiles[]`, `PUSH_OFFLINE_SYNC` gemäß [4.7](#47-offline-änderungen--nachsynchronisation-server-anteil) & [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md)), `stdin`-Console-Command-Dispatcher (`actorJid: "CONSOLE"`, inkl. `setup` & `config get/set`), Graceful Shutdown (`stop`/`SIGTERM`/`SIGINT` mit Snapshots für `pendingChanges` & Exit `0`), `startup.done`-Signal, `server/pterodactyl/egg-saros-server.json` Blueprint, serverseitige Write-Prüfung, serverseitige `GitIgnoreMatcher`-Durchsetzung (Initial-Upload + laufende Activities; `.git/` & `.sarosignore` hart blockiert), XMPP-IQ-Protokoll (`saros:server:admin:1` inkl. Cursor-Pagination) + `ServerAdminClient`, `saros-server.jar` + vollständige JUnit-Tests.
  2. **Phase 2 – Client-UI (Eclipse, IntelliJ & VS Code / LSP):** `Servers`-Knoten im Baum (inkl. Session-Wechsel-Rückfrage bei aktiver anderer IDE-Session), *Browse Server Projects…* (paginiert, inkl. `Banned`-Hinweis & *Request Access* mit Rolle + Nachricht), *Host New Project…* (inkl. File-Ignore-Dialog mit `.gitignore`-Managed-Block-Generator, Checkbox *„Ausgeschlossene Einträge in `.gitignore` speichern“* und Warnung/Option `.sarosignore` für Git-getrackte Dateien gemäß [4.5](#45-gitignore-generierung--git-zusammenspiel)), gemeinsamer **Pre-Sync-Abweichungs-Dialog** für P2P & Server gemäß [core/SYNC_CONCEPT.md](../core/SYNC_CONCEPT.md), *Manage Project Access (ACL & Pending Requests)…* (inkl. *Transfer Ownership…* für `PROJECT_OWNER` und Ban/Unban ausschließlich ab `PROJECT_ADMIN`+), *History & Audit Log…* (paginierte Tabs *Snapshots* mit zweistufigem Diff/Create/Restore & *Audit Log* mit Filtern, Snapshot-Markern & Reset-Warnung gemäß [4.6](#46-audit-log-snapshots--rollback)), *Manage Server Roles…* (auch direkt über Kontakte, `< R`-gefiltert) sowie In-Session-Kontextmenü auf dem Server-Kontakt.
