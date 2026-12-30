# Saros for VS Code & VSCodium

Real-time collaborative editing for VS Code and VSCodium powered by the Saros Java 25 Language Server (`saros.lsp.jar`).

100% VSCodium-compatible: uses only standard open-source VS Code Extension APIs (zero Microsoft proprietary APIs, zero Live Share, zero telemetry, zero external CDNs).

## Requirements

- **Java 25** (automatically resolved from Red Hat Java's `java.jdt.ls.java.home`, `java.configuration.runtimes` preferring JDK 25, `redhat.java`'s bundled JRE, `JAVA_HOME`, or `PATH`)
- **Node.js 20+** and **npm** (for building the extension from source)
- **Built LSP server JAR** (`./gradlew sarosLsp` -> `build/distribution/lsp/saros.lsp.jar`)

## Build & Package

1. Build the LSP server fat JAR from the repository root:
   ```bash
   ./gradlew :saros.lsp:shadowJar sarosLsp --no-daemon
   cp build/distribution/lsp/saros.lsp.jar vscode/server/saros.lsp.jar
   ```
2. Install dependencies, compile, and package the `.vsix` inside `vscode/`:
   ```bash
   cd vscode
   npm install
   npm run package
   npm run vsix
   ```
3. Install locally in **VSCodium** (or VS Code):
   ```bash
   codium --install-extension saros-vscode.vsix
   ```
   Or use **Extensions → `...` → Install from VSIX...** in the UI.

## Settings

| Setting | Default | Description |
|---|---|---|
| `saros.nickname` | `""` | Local display nickname (defaults to `"Me"` when empty). |
| `saros.colorHex` | `"#4A90E2"` | Highlight color in `#RRGGBB` format. |
| `saros.highlightTintPercent` | `60` | Selection highlight opacity (`10..100`). Contribution tint scales proportionally. |
| `saros.forceIbb` | `false` | Force XMPP In-Band Bytestreams (relay-only). |
| `saros.lspJarPath` | `""` | Optional override path to `saros.lsp.jar` (defaults to bundled `server/saros.lsp.jar`). |

## Security

XMPP account passwords are stored in VS Code / VSCodium `SecretStorage` (OS keyring), never in `settings.json`.
