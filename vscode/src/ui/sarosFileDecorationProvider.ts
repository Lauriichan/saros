import * as path from 'path';
import * as vscode from 'vscode';
import { SessionInfo } from '../protocol';
import { CollabEditorManager } from '../editor/collabEditorManager';
import { formatDisplayName } from '../util/timestamp';

export interface ResourceStatesPayload {
  sharedPaths: string[];
  excludedPaths: string[];
  configPaths: string[];
}

/**
 * Native VS Code Explorer `FileDecorationProvider` driven by authoritative
 * `saros/session/resourceStates` data from `saros.lsp` (respecting `.gitignore`,
 * root/nested `.sarosignore`, and `ShareSelectionRegistry`):
 * - Shared root folders: `S` (blue)
 * - Files currently open by remote participants: `●` (green)
 * - Synchronized files/folders in `sharedPaths`: `S` (blue)
 * - Excluded / `.sarosignore` items in `excludedPaths` / `configPaths`: `−` (muted)
 */
export class SarosFileDecorationProvider
  implements vscode.FileDecorationProvider, vscode.Disposable
{
  private readonly onDidChangeEmitter = new vscode.EventEmitter<
    vscode.Uri | vscode.Uri[] | undefined
  >();
  public readonly onDidChangeFileDecorations = this.onDidChangeEmitter.event;

  private readonly disposables: vscode.Disposable[] = [];
  private sharedRootKeys = new Set<string>();
  private sharedKeys = new Set<string>();
  private excludedKeys = new Set<string>();
  private configKeys = new Set<string>();
  private remoteOpenFiles = new Map<string, string[]>(); // uriKey -> displayNames[]
  private hasAuthoritativeStates = false;
  private sessionActive = false;

  constructor(private readonly onNeedsStateRefresh?: () => void) {
    const sarosIgnoreWatcher = vscode.workspace.createFileSystemWatcher('**/.sarosignore');
    const gitIgnoreWatcher = vscode.workspace.createFileSystemWatcher('**/.gitignore');
    const triggerRefresh = () => {
      if (this.sessionActive) {
        this.onNeedsStateRefresh?.();
      }
    };
    this.disposables.push(
      sarosIgnoreWatcher,
      sarosIgnoreWatcher.onDidCreate(triggerRefresh),
      sarosIgnoreWatcher.onDidChange(triggerRefresh),
      sarosIgnoreWatcher.onDidDelete(triggerRefresh),
      gitIgnoreWatcher,
      gitIgnoreWatcher.onDidCreate(triggerRefresh),
      gitIgnoreWatcher.onDidChange(triggerRefresh),
      gitIgnoreWatcher.onDidDelete(triggerRefresh)
    );
  }

  private static pathOrUriKey(raw: string): string {
    return raw.startsWith('file:')
      ? CollabEditorManager.uriKey(raw)
      : CollabEditorManager.uriKey(vscode.Uri.file(path.resolve(raw)));
  }

  /**
   * Builds a `{ [uriPath]: true }` map for VS Code's `resourcePath in <contextKey>` checks.
   * On Windows, inserts both lowercase and uppercase drive-letter variants (`/c:/...` and `/C:/...`).
   */
  public static buildResourcePathContextMap(absPaths: string[]): Record<string, true> {
    const map: Record<string, true> = {};
    for (const absPath of absPaths) {
      if (!absPath) {
        continue;
      }
      const uriPath = absPath.startsWith('file:')
        ? vscode.Uri.parse(absPath).path
        : vscode.Uri.file(path.resolve(absPath)).path;
      map[uriPath] = true;
      if (process.platform === 'win32') {
        const match = /^\/([a-zA-Z]):(\/.*)$/.exec(uriPath);
        if (match) {
          const drive = match[1];
          const rest = match[2];
          map[`/${drive.toLowerCase()}:${rest}`] = true;
          map[`/${drive.toUpperCase()}:${rest}`] = true;
        }
      }
    }
    return map;
  }

  public updateSession(session: SessionInfo | null): void {
    this.sessionActive = session !== null;
    this.remoteOpenFiles.clear();

    if (!session) {
      this.sharedRootKeys.clear();
      this.sharedKeys.clear();
      this.excludedKeys.clear();
      this.configKeys.clear();
      this.hasAuthoritativeStates = false;
      this.onDidChangeEmitter.fire(undefined);
      return;
    }

    this.sharedRootKeys = new Set(
      session.sharedFolders.map((folder) =>
        CollabEditorManager.uriKey(vscode.Uri.file(path.resolve(folder.path)))
      )
    );

    for (const p of session.participants) {
      if (p.isLocal || !p.activeFile) {
        continue;
      }
      const key = CollabEditorManager.uriKey(p.activeFile);
      const name = formatDisplayName(p.bareJid, p.nickname ?? p.displayName, false);
      const list = this.remoteOpenFiles.get(key) ?? [];
      if (!list.includes(name)) {
        list.push(name);
      }
      this.remoteOpenFiles.set(key, list);
    }

    this.onDidChangeEmitter.fire(undefined);
  }

  public applyResourceStates(states: ResourceStatesPayload): void {
    this.sharedKeys = new Set(
      (states.sharedPaths ?? []).map((p) => SarosFileDecorationProvider.pathOrUriKey(p))
    );
    this.excludedKeys = new Set(
      (states.excludedPaths ?? []).map((p) => SarosFileDecorationProvider.pathOrUriKey(p))
    );
    this.configKeys = new Set(
      (states.configPaths ?? []).map((p) => SarosFileDecorationProvider.pathOrUriKey(p))
    );
    this.hasAuthoritativeStates = true;
    this.onDidChangeEmitter.fire(undefined);
  }

  public updateRemoteEditorActivity(
    displayName: string,
    uri: string | null,
    action: 'OPENED' | 'ACTIVATED' | 'CLOSED'
  ): void {
    if (!this.sessionActive) {
      return;
    }
    if (action === 'ACTIVATED' || action === 'CLOSED') {
      for (const [k, names] of this.remoteOpenFiles) {
        const filtered = names.filter((n) => n !== displayName);
        if (filtered.length === 0) {
          this.remoteOpenFiles.delete(k);
        } else {
          this.remoteOpenFiles.set(k, filtered);
        }
      }
    }
    if (uri && (action === 'OPENED' || action === 'ACTIVATED')) {
      const key = CollabEditorManager.uriKey(uri);
      const list = this.remoteOpenFiles.get(key) ?? [];
      if (!list.includes(displayName)) {
        list.push(displayName);
      }
      this.remoteOpenFiles.set(key, list);
    }
    this.onDidChangeEmitter.fire(undefined);
  }

  public provideFileDecoration(uri: vscode.Uri): vscode.FileDecoration | undefined {
    if (!this.sessionActive || uri.scheme !== 'file') {
      return undefined;
    }

    const targetKey = CollabEditorManager.uriKey(uri);

    if (this.sharedRootKeys.has(targetKey)) {
      return {
        badge: 'S',
        color: new vscode.ThemeColor('charts.blue'),
        tooltip: 'Saros: Shared root directory',
        propagate: false,
      };
    }

    if (!this.hasAuthoritativeStates) {
      const remotePeers = this.remoteOpenFiles.get(targetKey);
      if (remotePeers && remotePeers.length > 0) {
        return {
          badge: '●',
          color: new vscode.ThemeColor('charts.green'),
          tooltip: `Saros: Synchronized — currently open by ${remotePeers.join(', ')}`,
          propagate: false,
        };
      }
      return undefined;
    }

    if (this.configKeys.has(targetKey)) {
      return {
        badge: '−',
        color: new vscode.ThemeColor('disabledForeground'),
        tooltip: 'Saros: Not synchronized (.sarosignore)',
        propagate: false,
      };
    }

    if (this.excludedKeys.has(targetKey)) {
      return {
        badge: '−',
        color: new vscode.ThemeColor('disabledForeground'),
        tooltip: 'Saros: Not synchronized (excluded)',
        propagate: false,
      };
    }

    if (this.sharedKeys.has(targetKey)) {
      const remotePeers = this.remoteOpenFiles.get(targetKey);
      if (remotePeers && remotePeers.length > 0) {
        return {
          badge: '●',
          color: new vscode.ThemeColor('charts.green'),
          tooltip: `Saros: Synchronized — currently open by ${remotePeers.join(', ')}`,
          propagate: false,
        };
      }
      return {
        badge: 'S',
        color: new vscode.ThemeColor('charts.blue'),
        tooltip: 'Saros: Synchronized',
        propagate: false,
      };
    }

    return undefined;
  }

  public dispose(): void {
    this.onDidChangeEmitter.dispose();
    for (const d of this.disposables) {
      d.dispose();
    }
  }
}
