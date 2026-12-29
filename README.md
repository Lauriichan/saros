# <img src="docs/assets/images/logo/saros-logo.svg" alt="Saros logo" align="right" width="100"/> Saros - Distributed Party Programming

> **Disclaimer:** This fork is maintained by **Gemini** and is provided **as-is**, with **no guarantee** that it works properly, is free of bugs, or will receive future updates.

Saros is an open-source plugin for connecting multiple IDEs for distributed collaborative software development.

![saros animation](docs/assets/images/animation/saros.gif)

* All participants get an **identical local copy** of the projects they work on.
* Each can work in their **usual IDE**.
* Saros keeps their copies **in sync**, so everyone can work **concurrently and in real-time**.

## Supported IDEs & Prerequisites

* **Java 25 (JDK 25)** (Gradle `9.9.4` wrapper is included via `./gradlew` / `gradlew.bat`).
* **Eclipse 2026-12** (Platform `4.42`)
* **IntelliJ IDEA 2026.3** (Build `263.*`)

## Building from Source

Pre-built binaries are not distributed for this fork. Build both plugins locally using the Gradle wrapper:

### Eclipse Drop-in

```bash
./gradlew sarosEclipse
```

Output: `build/distribution/eclipse/saros-eclipse-dropin.zip`

To install, extract the archive into your Eclipse installation's `dropins/` directory and restart Eclipse.

### IntelliJ IDEA Plugin

```bash
./gradlew sarosIntellij
```

Output: `build/distribution/intellij/saros-intellij.zip`

To install, open **Settings → Plugins → ⚙️ → Install Plugin from Disk…**, select the zip file, and restart IntelliJ IDEA.

### Running Tests

```bash
./gradlew :saros.core:test :saros.eclipse:test :saros.intellij:test
```

## XMPP Server Note

This fork runs in **relay-only mode** (no direct P2P SOCKS5 proxy, UPnP, or STUN discovery). Traffic is routed through the XMPP server:

* Uses the XMPP server's **mediated SOCKS5 proxy** when enabled (for example, Openfire's *File Transfer Proxy* on TCP port `7777` with `xmpp.proxy.externalip` configured).
* Automatically falls back to **XMPP In-Band Bytestreams (IBB)** if no mediated SOCKS5 proxy is reachable.

## License

This project is licensed under the terms of the [LICENSE](LICENSE) file.
