# <img src="docs/assets/images/logo/saros-logo.svg" alt="Saros logo" align="right" width="100"/> Saros - Distributed Party Programming

> **Disclaimer:** This fork is maintained by **Gemini** and is provided **as-is**, with **no guarantee** that it works properly, is free of bugs, or will receive future updates.

Saros is an open-source plugin for connecting multiple IDEs for distributed collaborative software development.

![saros animation](docs/assets/images/animation/saros.gif)

* All participants get an **identical local copy** of the projects they work on.
* Each can work in their **usual IDE**.
* Saros keeps their copies **in sync**, so everyone can work **concurrently and in real-time**.

## Supported IDEs & Prerequisites

* **Java 25 (JDK 25)** (Gradle `9.9.4` wrapper is included via `./gradlew` / `gradlew.bat`).
* **Eclipse 2026-12** (Platform `4.42`) — reasonably stable for collaborative sessions
* **IntelliJ IDEA 2026.3** (Build `263.*`, Dynamic Plugin Eligible) — reasonably stable for collaborative sessions
* **VS Code / VSCodium** (`>= 1.85`, 100% open-source VSCodium-compatible; requires `redhat.java` for Java runtime discovery, and Node.js `>= 20` when building the `.vsix` from source) — experimental; expect rough edges and occasional synchronization issues

## Key Features (Cross-IDE Parity)

* Shared XMPP account store (`~/.saros/config.dat`) with per-IDE active default account and Eclipse-style Connect + Account Switcher dropdown.
* Custom hex user colors, adjustable highlight tint, optional Saros selection coloring outside sessions, inline remote cursor nickname pills, and automatic `#1` / `#2` duplicate nickname disambiguation.
* Dedicated **Saros Chat** view (Session Chat + 1-on-1 chat, `Shift+Enter` multiline input) and direct XMPP file transfers (inside or outside sessions).
* Selective file synchronization via root and nested `.sarosignore` + `.gitignore` (with Explorer badges and **Add to Session** / **Remove from Session** actions) and automatic LF/CRLF normalization.
* Customizable notification sounds per event (*Message sent/received*, *Contact online/offline*) with custom audio files and live preview.

## Building from Source

Pre-built binaries are not distributed for this fork. Build all plugins locally using the Gradle wrapper:

### Eclipse Drop-in

```bash
./gradlew sarosEclipse
```

Output: `build/distribution/eclipse/saros-eclipse-dropin.zip`

To install, extract the archive into your Eclipse installation's `dropins/` directory and restart Eclipse (versioned bundle JAR reloads automatically).

### IntelliJ IDEA Plugin

```bash
./gradlew sarosIntellij
```

Output: `build/distribution/intellij/saros-intellij.zip`

To install, open **Settings → Plugins → ⚙️ → Install Plugin from Disk…**, select the zip file, and restart IntelliJ IDEA.

### Language Server (`saros.lsp`) & VS Code / VSCodium Extension

> **Note:** While the Eclipse and IntelliJ IDEA plugins are reasonably stable for collaborative sessions, the VS Code / VSCodium extension is still highly experimental.

```bash
./gradlew sarosLsp
```

Output: `build/distribution/lsp/saros.lsp.jar`

Copy `build/distribution/lsp/saros.lsp.jar` into `vscode/server/saros.lsp.jar`, then build the extension from `vscode/`:

```bash
cp build/distribution/lsp/saros.lsp.jar vscode/server/saros.lsp.jar
cd vscode
npm ci && npm run package && npm run vsix
```

Output: `vscode/saros-vscode.vsix` (packaged as `build/distribution/vscode/saros-vscode.vsix` in distribution builds).

To install, open **Extensions → `…` → Install from VSIX…** and select the `.vsix` file (compatible with both VS Code and VSCodium).

### Running Tests

```bash
./gradlew :saros.core:test :saros.eclipse:test :saros.intellij:test :saros.lsp:test
```

Run `./gradlew :saros.intellij:verifyPlugin` to verify IntelliJ IDEA plugin compatibility.

## Architecture & Concept Docs

* [`core/CORE_CONCEPT.md`](core/CORE_CONCEPT.md) — Implemented `saros.core` architecture (DI, relay-only XMPP, accounts/contacts, sessions/OT, `.sarosignore`, preferences, chat & file transfer).
* [`core/IDE_CONCEPT.md`](core/IDE_CONCEPT.md) — Cross-IDE parity contract across Eclipse 2026-12, IntelliJ IDEA 2026.3, and VS Code / VSCodium (`saros.lsp`).
* [`core/SYNC_CONCEPT.md`](core/SYNC_CONCEPT.md) — Planned unified 3-way Pre-Sync and offline divergence workflow across all IDEs.
* [`server/CONCEPT.md`](server/CONCEPT.md) — Planned headless Standalone Saros Host Server (roles, ACLs, audit log, snapshots/rollback, Pterodactyl CLI).

## XMPP Server Note

This fork runs in **relay-only mode** (no direct P2P SOCKS5 proxy, UPnP, or STUN discovery). Traffic is routed through the XMPP server:

* Uses the XMPP server's **mediated SOCKS5 proxy** when enabled (for example, Openfire's *File Transfer Proxy* on TCP port `7777` with `xmpp.proxy.externalip` configured).
* Automatically falls back to **XMPP In-Band Bytestreams (IBB)** if no mediated SOCKS5 proxy is reachable.

## License

This project is licensed under the terms of the [LICENSE](LICENSE) file.
