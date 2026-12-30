import * as path from 'path';
import * as vscode from 'vscode';
import {
  LspRange,
  RemoteEditEvent,
  RemoteEditorActivityEvent,
  RemoteSelectionEvent,
  RemoteViewportEvent,
} from '../protocol';
import { SarosLspClient } from '../client/sarosClient';
import {
  DEFAULT_COLOR_HEX,
  DEFAULT_TINT_PERCENT,
  clampTintPercent,
  contrastTextColor,
  getContributionAlpha,
  getSelectionAlpha,
  hexToRgba,
  hexWithAlpha,
  normalizeHex,
} from '../util/color';
import { denormalizeFromLf, normalizeToLf } from '../util/eol';

interface RemoteSelectionState {
  uriKey: string;
  userJid: string;
  displayName: string;
  colorHex: string;
  range: LspRange;
}

interface ContributionRecord {
  uriKey: string;
  userJid: string;
  colorHex: string;
  range: vscode.Range;
}

interface SelectionColorPair {
  selectionBg: string;
  inactiveBg: string;
}

interface SelectionColorBackup {
  hadColorCustomizations: boolean;
  hadSelectionBackground: boolean;
  selectionBackground?: unknown;
  hadInactiveSelectionBackground: boolean;
  inactiveSelectionBackground?: unknown;
}

const SAVED_SELECTION_COLOR_BACKUP_KEY = 'saros.savedSelectionColorBackup';
const COLOR_CUSTOMIZATIONS_SECTION = 'workbench';
const COLOR_CUSTOMIZATIONS_KEY = 'colorCustomizations';
const SELECTION_BG_KEY = 'editor.selectionBackground';
const INACTIVE_SELECTION_BG_KEY = 'editor.inactiveSelectionBackground';

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/**
 * Manages collaborative editing, echo suppression, LF/CRLF normalization,
 * native `rgba()` 60%-tint decorations (remote selections, contributions,
 * remote caret border, inline nickname pill, overview ruler), native VS Code
 * `workbench.colorCustomizations` selection coloring for the local user
 * (avoiding double-blending and uncovered newline boxes), and Follow Mode.
 */
export class CollabEditorManager implements vscode.Disposable {
  private readonly disposables: vscode.Disposable[] = [];
  private readonly applyingRemoteUris = new Set<string>();
  private readonly sharedUris = new Set<string>();
  private readonly syncedSharedFolders = new Set<string>();

  private readonly remoteSelections = new Map<string, RemoteSelectionState>();
  private readonly contributions = new Map<string, ContributionRecord[]>();
  private readonly selectionDecorations = new Map<string, vscode.TextEditorDecorationType>();
  private readonly selectionDecorationSigs = new Map<string, string>();
  private readonly caretDecorations = new Map<string, vscode.TextEditorDecorationType>();
  private readonly caretDecorationSigs = new Map<string, string>();
  private readonly contributionDecorations = new Map<string, vscode.TextEditorDecorationType>();
  private readonly contributionDecorationSigs = new Map<string, string>();

  private localColorHex = DEFAULT_COLOR_HEX;
  private tintPercent = DEFAULT_TINT_PERCENT;
  private alwaysUseSarosColorForSelections = false;
  private showContributionHighlights = true;
  private sessionActive = false;
  private followTargetBareJid: string | null = null;
  private deactivating = false;
  private desiredSelectionPair: SelectionColorPair | null = null;
  private lastAppliedSelectionBg: string | null = null;
  private lastAppliedInactiveBg: string | null = null;
  private selectionSyncQueue: Promise<void> = Promise.resolve();

  constructor(
    private readonly client: SarosLspClient,
    private readonly globalState: vscode.Memento
  ) {
    this.disposables.push(
      vscode.workspace.onDidOpenTextDocument((doc) => this.handleDocOpen(doc)),
      vscode.workspace.onDidCloseTextDocument((doc) => this.handleDocClose(doc)),
      vscode.workspace.onDidChangeTextDocument((e) => this.handleDocChange(e)),
      vscode.window.onDidChangeActiveTextEditor((editor) => this.handleActiveEditor(editor)),
      vscode.window.onDidChangeTextEditorSelection((e) => this.handleSelectionChange(e)),
      vscode.window.onDidChangeTextEditorVisibleRanges((e) => this.handleViewportChange(e)),
      vscode.window.onDidChangeVisibleTextEditors(() => this.reapplyAllDecorations()),
      this.client.onRemoteEdit.event((e) => void this.handleRemoteEdit(e)),
      this.client.onRemoteSelection.event((e) => this.handleRemoteSelection(e)),
      this.client.onRemoteViewport.event((e) => void this.handleRemoteViewport(e)),
      this.client.onRemoteEditorActivity.event((e) => void this.handleRemoteEditorActivity(e))
    );
  }

  public setFollowTarget(bareJid: string | null): void {
    const trimmed = (bareJid ?? '').split('/')[0].trim();
    this.followTargetBareJid = trimmed.length > 0 ? trimmed.toLowerCase() : null;
  }

  private isFollowingUser(userJid: string): boolean {
    if (!this.followTargetBareJid) {
      return false;
    }
    return userJid.split('/')[0].trim().toLowerCase() === this.followTargetBareJid;
  }

  private async revealRemoteRange(
    uri: vscode.Uri,
    start: vscode.Position,
    end: vscode.Position
  ): Promise<void> {
    try {
      const doc = await vscode.workspace.openTextDocument(uri);
      const editor = await vscode.window.showTextDocument(doc, {
        preserveFocus: true,
        preview: false,
      });
      editor.revealRange(
        new vscode.Range(start, end),
        vscode.TextEditorRevealType.InCenterIfOutsideViewport
      );
    } catch (err) {
      this.client.log(`[Saros] Follow reveal failed for ${uri.toString()}: ${String(err)}`);
    }
  }

  public setSessionActive(active: boolean): void {
    const wasActive = this.sessionActive;
    this.sessionActive = active;
    if (!active) {
      this.followTargetBareJid = null;
      this.syncedSharedFolders.clear();
      this.sharedUris.clear();
      this.remoteSelections.clear();
      this.contributions.clear();
      this.disposeAllDecorations();
    } else if (!wasActive) {
      void this.syncOpenEditorsForSession();
    }
    this.syncNativeSelectionColor();
  }

  public syncSessionFolders(folderPaths: string[]): void {
    if (!this.sessionActive || !this.client.isRunning()) {
      return;
    }
    const keys = folderPaths
      .filter((p) => Boolean(p && p.trim().length > 0))
      .map((p) => CollabEditorManager.uriKey(vscode.Uri.file(p)));
    let hasNew = false;
    for (const k of keys) {
      if (!this.syncedSharedFolders.has(k)) {
        hasNew = true;
        break;
      }
    }
    if (!hasNew) {
      return;
    }
    for (const k of keys) {
      this.syncedSharedFolders.add(k);
    }
    void this.syncOpenEditorsForSession();
  }

  private async syncOpenEditorsForSession(): Promise<void> {
    if (!this.sessionActive || !this.client.isRunning()) {
      return;
    }
    const docs: vscode.TextDocument[] = [];
    const seen = new Set<string>();
    const addDoc = (doc: vscode.TextDocument | undefined) => {
      if (!doc || doc.uri.scheme !== 'file') {
        return;
      }
      const key = CollabEditorManager.uriKey(doc.uri);
      if (!seen.has(key)) {
        seen.add(key);
        docs.push(doc);
      }
    };
    for (const doc of vscode.workspace.textDocuments) {
      addDoc(doc);
    }
    addDoc(vscode.window.activeTextEditor?.document);

    await Promise.all(docs.map((d) => this.openDocumentInLsp(d).catch(() => false)));

    if (!this.sessionActive || !this.client.isRunning()) {
      return;
    }

    const active = vscode.window.activeTextEditor;
    if (active && active.document.uri.scheme === 'file') {
      const uri = active.document.uri.toString();
      await this.client.editorActivate(uri).catch(() => undefined);
      if (this.isFileShared(active.document.uri)) {
        const sel = active.selections[0];
        if (sel) {
          const range: LspRange = {
            start: { line: sel.start.line, character: sel.start.character },
            end: { line: sel.end.line, character: sel.end.character },
          };
          await this.client.editorSelection(uri, range).catch(() => undefined);
        }
        const visible = active.visibleRanges[0];
        if (visible) {
          await this.client
            .editorViewport(uri, visible.start.line, visible.end.line)
            .catch(() => undefined);
        }
        this.applyDecorationsForEditor(active);
      }
    } else if (active || vscode.window.visibleTextEditors.length === 0) {
      await this.client.editorActivate(null).catch(() => undefined);
    }

    this.syncNativeSelectionColor();
  }

  public setAppearance(
    localColorHex: string,
    tintPercent: number,
    alwaysUseSarosColorForSelections = this.alwaysUseSarosColorForSelections,
    showContributionHighlights = this.showContributionHighlights
  ): void {
    this.localColorHex = normalizeHex(localColorHex) ?? DEFAULT_COLOR_HEX;
    this.tintPercent = clampTintPercent(tintPercent);
    this.alwaysUseSarosColorForSelections = alwaysUseSarosColorForSelections;
    this.showContributionHighlights = showContributionHighlights;
    this.disposeAllDecorations();
    this.reapplyAllDecorations();
    this.syncNativeSelectionColor();
  }

  public updateUserColor(userJid: string, colorHex: string, nickname?: string): void {
    const bareLower = userJid.split('/')[0].trim().toLowerCase();
    const norm = normalizeHex(colorHex) ?? DEFAULT_COLOR_HEX;
    let changed = false;
    for (const sel of this.remoteSelections.values()) {
      if (sel.userJid.split('/')[0].trim().toLowerCase() === bareLower) {
        if (sel.colorHex !== norm) {
          sel.colorHex = norm;
          changed = true;
        }
        if (nickname !== undefined && sel.displayName !== nickname) {
          sel.displayName = nickname;
          changed = true;
        }
      }
    }
    for (const [key, list] of this.contributions) {
      const keyUser = key.split('|')[0].toLowerCase();
      if (keyUser === bareLower) {
        for (const rec of list) {
          if (rec.colorHex !== norm) {
            rec.colorHex = norm;
            changed = true;
          }
        }
      }
    }
    if (changed) {
      this.disposeAllDecorations();
      this.reapplyAllDecorations();
    }
  }

  public resyncOpenDocument(targetUri: vscode.Uri): void {
    if (!this.sessionActive || targetUri.scheme !== 'file' || !this.client.isRunning()) {
      return;
    }
    const targetKey = CollabEditorManager.uriKey(targetUri);
    const sep = process.platform === 'win32' ? '\\' : '/';
    const prefix = targetKey.endsWith(sep) ? targetKey : targetKey + sep;
    const active = vscode.window.activeTextEditor;
    const activeKey =
      active && active.document.uri.scheme === 'file'
        ? CollabEditorManager.uriKey(active.document.uri)
        : null;
    for (const doc of vscode.workspace.textDocuments) {
      if (doc.uri.scheme !== 'file') {
        continue;
      }
      const docKey = CollabEditorManager.uriKey(doc.uri);
      if (docKey === targetKey || docKey.startsWith(prefix)) {
        const isActive = activeKey !== null && docKey === activeKey;
        const promise = this.openDocumentInLsp(doc);
        if (isActive) {
          void promise
            .then(() => this.client.editorActivate(doc.uri.toString()))
            .catch(() => undefined);
        } else {
          void promise.catch(() => undefined);
        }
      }
    }
    this.syncNativeSelectionColor();
  }

  public markResourceExcluded(targetUri: vscode.Uri): void {
    const targetKey = CollabEditorManager.uriKey(targetUri);
    const sep = process.platform === 'win32' ? '\\' : '/';
    const prefix = targetKey.endsWith(sep) ? targetKey : targetKey + sep;
    for (const k of Array.from(this.sharedUris)) {
      if (k === targetKey || k.startsWith(prefix)) {
        this.sharedUris.delete(k);
      }
    }
    for (const [userKey, sel] of Array.from(this.remoteSelections)) {
      if (sel.uriKey === targetKey || sel.uriKey.startsWith(prefix)) {
        this.remoteSelections.delete(userKey);
        this.selectionDecorations.get(userKey)?.dispose();
        this.selectionDecorations.delete(userKey);
        this.selectionDecorationSigs.delete(userKey);
        this.caretDecorations.get(userKey)?.dispose();
        this.caretDecorations.delete(userKey);
        this.caretDecorationSigs.delete(userKey);
      }
    }
    for (const [contribKey, list] of Array.from(this.contributions)) {
      const recKey = list[0]?.uriKey ?? '';
      if (recKey === targetKey || recKey.startsWith(prefix)) {
        this.contributions.delete(contribKey);
        this.contributionDecorations.get(contribKey)?.dispose();
        this.contributionDecorations.delete(contribKey);
        this.contributionDecorationSigs.delete(contribKey);
      }
    }
    const active = vscode.window.activeTextEditor;
    if (
      active &&
      active.document.uri.scheme === 'file' &&
      this.sessionActive &&
      this.client.isRunning()
    ) {
      const activeKey = CollabEditorManager.uriKey(active.document.uri);
      if (activeKey === targetKey || activeKey.startsWith(prefix)) {
        void this.client.editorActivate(null).catch(() => undefined);
      }
    }
    this.reapplyAllDecorations();
    this.syncNativeSelectionColor();
  }

  /**
   * Produces a canonical lookup key for comparing URIs across Java LSP (`file:///C:/...`)
   * and VS Code on Windows (`file:///c%3A/...`).
   */
  public static uriKey(rawOrUri: string | vscode.Uri): string {
    const parsed = typeof rawOrUri === 'string' ? vscode.Uri.parse(rawOrUri) : rawOrUri;
    if (parsed.scheme === 'file' && process.platform === 'win32') {
      return path.normalize(parsed.fsPath).toLowerCase();
    }
    return parsed.toString();
  }

  private isFileShared(rawOrUri: string | vscode.Uri): boolean {
    return this.sessionActive && this.sharedUris.has(CollabEditorManager.uriKey(rawOrUri));
  }

  private async openDocumentInLsp(doc: vscode.TextDocument): Promise<boolean> {
    if (!this.sessionActive || doc.uri.scheme !== 'file' || !this.client.isRunning()) {
      return false;
    }
    const uri = doc.uri.toString();
    const key = CollabEditorManager.uriKey(doc.uri);
    const eol = doc.eol === vscode.EndOfLine.CRLF ? 'CRLF' : 'LF';
    const res = await this.client.editorOpen(uri, normalizeToLf(doc.getText()), eol);
    if (res.shared) {
      this.sharedUris.add(key);
      this.syncNativeSelectionColor();
    }
    return Boolean(res.shared);
  }

  private handleDocOpen(doc: vscode.TextDocument): void {
    const promise = this.openDocumentInLsp(doc);
    if (vscode.window.activeTextEditor?.document === doc) {
      void promise
        .then(() => {
          if (
            this.sessionActive &&
            this.client.isRunning() &&
            vscode.window.activeTextEditor?.document === doc
          ) {
            return this.client.editorActivate(doc.uri.toString());
          }
          return undefined;
        })
        .catch(() => undefined);
    } else {
      void promise.catch(() => undefined);
    }
  }

  private handleDocClose(doc: vscode.TextDocument): void {
    if (!this.sessionActive || doc.uri.scheme !== 'file' || !this.client.isRunning()) {
      return;
    }
    const uri = doc.uri.toString();
    this.sharedUris.delete(CollabEditorManager.uriKey(doc.uri));
    this.syncNativeSelectionColor();
    void this.client.editorClose(uri).catch(() => undefined);
  }

  private handleActiveEditor(editor: vscode.TextEditor | undefined): void {
    this.syncNativeSelectionColor();
    if (!editor) {
      if (
        this.sessionActive &&
        this.client.isRunning() &&
        vscode.window.visibleTextEditors.length === 0
      ) {
        void this.client.editorActivate(null).catch(() => undefined);
      }
      return;
    }
    if (editor.document.uri.scheme !== 'file') {
      if (this.sessionActive && this.client.isRunning()) {
        void this.client.editorActivate(null).catch(() => undefined);
      }
      return;
    }
    const uri = editor.document.uri.toString();
    const key = CollabEditorManager.uriKey(editor.document.uri);
    if (this.sessionActive && this.client.isRunning()) {
      if (!this.sharedUris.has(key)) {
        void this.openDocumentInLsp(editor.document)
          .then(() => {
            if (
              this.sessionActive &&
              this.client.isRunning() &&
              vscode.window.activeTextEditor?.document === editor.document
            ) {
              return this.client.editorActivate(uri);
            }
            return undefined;
          })
          .catch(() => undefined);
      } else {
        void this.client.editorActivate(uri).catch(() => undefined);
      }
    }
    this.applyDecorationsForEditor(editor);
  }

  private handleDocChange(e: vscode.TextDocumentChangeEvent): void {
    if (!this.sessionActive || e.document.uri.scheme !== 'file' || !this.client.isRunning()) {
      return;
    }
    const uri = e.document.uri.toString();
    const key = CollabEditorManager.uriKey(e.document.uri);
    if (this.applyingRemoteUris.has(key)) {
      return;
    }
    if (!this.sharedUris.has(key)) {
      return;
    }
    for (const change of e.contentChanges) {
      const range: LspRange = {
        start: { line: change.range.start.line, character: change.range.start.character },
        end: { line: change.range.end.line, character: change.range.end.character },
      };
      void this.client
        .editorEdit(uri, range, normalizeToLf(change.text), undefined, e.document.version)
        .catch(() => undefined);
    }
  }

  private handleSelectionChange(e: vscode.TextEditorSelectionChangeEvent): void {
    const editor = e.textEditor;
    if (editor.document.uri.scheme !== 'file') {
      return;
    }
    const uri = editor.document.uri.toString();
    if (!this.isFileShared(editor.document.uri) || !this.client.isRunning()) {
      return;
    }
    const sel = e.selections[0];
    if (!sel) {
      return;
    }
    const range: LspRange = {
      start: { line: sel.start.line, character: sel.start.character },
      end: { line: sel.end.line, character: sel.end.character },
    };
    void this.client.editorSelection(uri, range).catch(() => undefined);
  }

  private handleViewportChange(e: vscode.TextEditorVisibleRangesChangeEvent): void {
    if (!this.sessionActive || e.textEditor.document.uri.scheme !== 'file' || !this.client.isRunning()) {
      return;
    }
    const uri = e.textEditor.document.uri.toString();
    if (!this.sharedUris.has(CollabEditorManager.uriKey(e.textEditor.document.uri))) {
      return;
    }
    const visible = e.visibleRanges[0];
    if (!visible) {
      return;
    }
    void this.client
      .editorViewport(uri, visible.start.line, visible.end.line)
      .catch(() => undefined);
  }

  private async handleRemoteEdit(event: RemoteEditEvent): Promise<void> {
    const uri = vscode.Uri.parse(event.uri);
    const key = CollabEditorManager.uriKey(uri);
    this.sharedUris.add(key);
    this.syncNativeSelectionColor();

    let doc: vscode.TextDocument;
    try {
      doc = await vscode.workspace.openTextDocument(uri);
    } catch (err) {
      this.client.log(`[Saros] Could not open document for remote edit ${event.uri}: ${String(err)}`);
      return;
    }

    const edit = new vscode.WorkspaceEdit();
    const start = new vscode.Position(event.range.start.line, event.range.start.character);
    const end = new vscode.Position(event.range.end.line, event.range.end.character);
    const range = new vscode.Range(start, end);
    const text = denormalizeFromLf(event.text, doc.eol);
    edit.replace(uri, range, text);

    let applied = false;
    this.applyingRemoteUris.add(key);
    try {
      applied = await vscode.workspace.applyEdit(edit);
      if (!applied) {
        this.client.log(
          `[Saros] workspace.applyEdit returned false for ${event.uri} (${start.line}:${start.character}-${end.line}:${end.character})`
        );
      }
    } catch (err) {
      this.client.log(`[Saros] workspace.applyEdit failed for ${event.uri}: ${String(err)}`);
    } finally {
      this.applyingRemoteUris.delete(key);
    }

    if (!applied) {
      return;
    }

    const revealEnd =
      text.length > 0 ? doc.positionAt(doc.offsetAt(start) + text.length) : start;

    // Track contribution highlight for non-empty inserted text
    if (text.length > 0) {
      const contribKey = `${event.userJid.split('/')[0]}|${key}`;
      const list = this.contributions.get(contribKey) ?? [];
      list.push({
        uriKey: key,
        userJid: event.userJid,
        colorHex: normalizeHex(event.colorHex) ?? DEFAULT_COLOR_HEX,
        range: new vscode.Range(start, revealEnd),
      });
      // Cap per-user contribution ranges per file to keep editor snappy
      if (list.length > 100) {
        list.splice(0, list.length - 100);
      }
      this.contributions.set(contribKey, list);
      if (this.showContributionHighlights) {
        this.reapplyAllDecorations();
      }
    }

    if (this.isFollowingUser(event.userJid)) {
      await this.revealRemoteRange(uri, start, revealEnd);
    }
  }

  private handleRemoteSelection(event: RemoteSelectionEvent): void {
    const userKey = event.userJid.split('/')[0].trim().toLowerCase();
    const uriKey = CollabEditorManager.uriKey(event.uri);
    this.sharedUris.add(uriKey);
    this.syncNativeSelectionColor();
    this.remoteSelections.set(userKey, {
      uriKey,
      userJid: event.userJid,
      displayName: event.displayName || userKey,
      colorHex: normalizeHex(event.colorHex) ?? DEFAULT_COLOR_HEX,
      range: event.range,
    });
    this.reapplyAllDecorations();

    if (this.isFollowingUser(event.userJid)) {
      const start = new vscode.Position(
        Math.max(0, event.range.start.line),
        Math.max(0, event.range.start.character)
      );
      const end = new vscode.Position(
        Math.max(0, event.range.end.line),
        Math.max(0, event.range.end.character)
      );
      void this.revealRemoteRange(vscode.Uri.parse(event.uri), start, end);
    }
  }

  private async handleRemoteViewport(event: RemoteViewportEvent): Promise<void> {
    if (!event.follow && !this.isFollowingUser(event.userJid)) {
      return;
    }
    const uri = vscode.Uri.parse(event.uri);
    this.sharedUris.add(CollabEditorManager.uriKey(uri));
    this.syncNativeSelectionColor();
    const start = new vscode.Position(Math.max(0, event.startLine), 0);
    const end = new vscode.Position(Math.max(event.startLine, event.endLine), 0);
    await this.revealRemoteRange(uri, start, end);
  }

  private async closeTabsForDeletedResource(
    targetUri: vscode.Uri,
    isFolder: boolean
  ): Promise<void> {
    const targetKey = CollabEditorManager.uriKey(targetUri);
    const sep = process.platform === 'win32' ? '\\' : '/';
    const prefix = targetKey.endsWith(sep) ? targetKey : targetKey + sep;
    const matches: Array<{ tab: vscode.Tab; uri: vscode.Uri; tabKey: string }> = [];
    for (const group of vscode.window.tabGroups.all) {
      for (const tab of group.tabs) {
        if (tab.input instanceof vscode.TabInputText) {
          const tabUri = tab.input.uri;
          const tabKey = CollabEditorManager.uriKey(tabUri);
          if (tabKey === targetKey || (isFolder && tabKey.startsWith(prefix))) {
            matches.push({ tab, uri: tabUri, tabKey });
          }
        }
      }
    }
    for (const { tab, uri, tabKey } of matches) {
      const dirtyDoc = vscode.workspace.textDocuments.find(
        (doc) => doc.isDirty && CollabEditorManager.uriKey(doc.uri) === tabKey
      );
      if (dirtyDoc) {
        try {
          await vscode.window.showTextDocument(dirtyDoc, {
            viewColumn: tab.group.viewColumn,
            preserveFocus: false,
            preview: false,
          });
          await vscode.commands.executeCommand('workbench.action.revertAndCloseActiveEditor');
        } catch (err) {
          this.client.log(
            `[Saros] Failed to revert/close deleted tab ${uri.toString()}: ${String(err)}`
          );
        }
      } else {
        try {
          await vscode.window.tabGroups.close(tab, true);
        } catch (err) {
          this.client.log(
            `[Saros] Failed to close deleted tab ${uri.toString()}: ${String(err)}`
          );
        }
      }
    }
  }

  private async handleRemoteEditorActivity(event: RemoteEditorActivityEvent): Promise<void> {
    if (event.action === 'DELETED' || event.action === 'FOLDER_DELETED') {
      if (!event.uri) {
        return;
      }
      const uri = vscode.Uri.parse(event.uri);
      this.markResourceExcluded(uri);
      await this.closeTabsForDeletedResource(uri, event.action === 'FOLDER_DELETED');
      return;
    }
    if (event.action === 'EXCLUDED' || event.action === 'FOLDER_EXCLUDED') {
      if (!event.uri) {
        return;
      }
      this.markResourceExcluded(vscode.Uri.parse(event.uri));
      return;
    }
    if (event.action === 'INCLUDED' || event.action === 'FOLDER_INCLUDED') {
      if (!event.uri) {
        return;
      }
      this.resyncOpenDocument(vscode.Uri.parse(event.uri));
      return;
    }
    if ((!event.follow && !this.isFollowingUser(event.userJid)) || !event.uri || event.action === 'CLOSED') {
      return;
    }
    const uri = vscode.Uri.parse(event.uri);
    this.sharedUris.add(CollabEditorManager.uriKey(uri));
    this.syncNativeSelectionColor();
    try {
      const doc = await vscode.workspace.openTextDocument(uri);
      await vscode.window.showTextDocument(doc, { preserveFocus: true, preview: false });
    } catch (err) {
      this.client.log(`[Saros] Follow editor activity failed for ${event.uri}: ${String(err)}`);
    }
  }

  private reapplyAllDecorations(): void {
    for (const editor of vscode.window.visibleTextEditors) {
      this.applyDecorationsForEditor(editor);
    }
  }

  private shouldUseNativeSarosSelection(): boolean {
    if (this.alwaysUseSarosColorForSelections) {
      return true;
    }
    const activeEditor = vscode.window.activeTextEditor;
    return Boolean(
      this.sessionActive && activeEditor && this.isFileShared(activeEditor.document.uri)
    );
  }

  private syncNativeSelectionColor(): void {
    if (this.deactivating) {
      return;
    }
    if (!this.shouldUseNativeSarosSelection()) {
      void this.enqueueNativeSelectionSync(null);
      return;
    }
    const selectionAlpha = getSelectionAlpha(this.tintPercent);
    const inactiveAlpha = Math.max(0.12, selectionAlpha * 0.6);
    void this.enqueueNativeSelectionSync({
      selectionBg: hexWithAlpha(this.localColorHex, selectionAlpha),
      inactiveBg: hexWithAlpha(this.localColorHex, inactiveAlpha),
    });
  }

  private enqueueNativeSelectionSync(target: SelectionColorPair | null): Promise<void> {
    this.desiredSelectionPair = target;
    this.selectionSyncQueue = this.selectionSyncQueue
      .then(() => this.flushNativeSelectionSync())
      .catch(() => undefined);
    return this.selectionSyncQueue;
  }

  private async flushNativeSelectionSync(): Promise<void> {
    const target = this.desiredSelectionPair;
    const cfg = vscode.workspace.getConfiguration(COLOR_CUSTOMIZATIONS_SECTION);
    const globalValue = cfg.inspect<unknown>(COLOR_CUSTOMIZATIONS_KEY)?.globalValue;
    const existingBackup = this.globalState.get<SelectionColorBackup>(
      SAVED_SELECTION_COLOR_BACKUP_KEY
    );

    if (!target) {
      if (!existingBackup) {
        this.lastAppliedSelectionBg = null;
        this.lastAppliedInactiveBg = null;
        return;
      }
      const next: Record<string, unknown> = isPlainObject(globalValue) ? { ...globalValue } : {};
      if (existingBackup.hadSelectionBackground) {
        next[SELECTION_BG_KEY] = existingBackup.selectionBackground;
      } else {
        delete next[SELECTION_BG_KEY];
      }
      if (existingBackup.hadInactiveSelectionBackground) {
        next[INACTIVE_SELECTION_BG_KEY] = existingBackup.inactiveSelectionBackground;
      } else {
        delete next[INACTIVE_SELECTION_BG_KEY];
      }
      const payload =
        !existingBackup.hadColorCustomizations && Object.keys(next).length === 0 ? undefined : next;
      await cfg.update(COLOR_CUSTOMIZATIONS_KEY, payload, vscode.ConfigurationTarget.Global);
      await this.globalState.update(SAVED_SELECTION_COLOR_BACKUP_KEY, undefined);
      this.lastAppliedSelectionBg = null;
      this.lastAppliedInactiveBg = null;
      return;
    }

    if (
      this.lastAppliedSelectionBg === target.selectionBg &&
      this.lastAppliedInactiveBg === target.inactiveBg
    ) {
      return;
    }

    const hadColorCustomizations = isPlainObject(globalValue);
    const base: Record<string, unknown> = hadColorCustomizations ? globalValue : {};
    if (!existingBackup) {
      const hadSel = Object.prototype.hasOwnProperty.call(base, SELECTION_BG_KEY);
      const hadInactive = Object.prototype.hasOwnProperty.call(base, INACTIVE_SELECTION_BG_KEY);
      const backup: SelectionColorBackup = {
        hadColorCustomizations,
        hadSelectionBackground: hadSel,
        selectionBackground: hadSel ? base[SELECTION_BG_KEY] : undefined,
        hadInactiveSelectionBackground: hadInactive,
        inactiveSelectionBackground: hadInactive ? base[INACTIVE_SELECTION_BG_KEY] : undefined,
      };
      await this.globalState.update(SAVED_SELECTION_COLOR_BACKUP_KEY, backup);
    }

    if (
      base[SELECTION_BG_KEY] === target.selectionBg &&
      base[INACTIVE_SELECTION_BG_KEY] === target.inactiveBg
    ) {
      this.lastAppliedSelectionBg = target.selectionBg;
      this.lastAppliedInactiveBg = target.inactiveBg;
      return;
    }

    const next: Record<string, unknown> = {
      ...base,
      [SELECTION_BG_KEY]: target.selectionBg,
      [INACTIVE_SELECTION_BG_KEY]: target.inactiveBg,
    };
    await cfg.update(COLOR_CUSTOMIZATIONS_KEY, next, vscode.ConfigurationTarget.Global);
    this.lastAppliedSelectionBg = target.selectionBg;
    this.lastAppliedInactiveBg = target.inactiveBg;
  }

  public restoreSelectionColorOnDeactivate(): Promise<void> {
    this.deactivating = true;
    if (!this.alwaysUseSarosColorForSelections) {
      return this.enqueueNativeSelectionSync(null);
    }
    return this.selectionSyncQueue;
  }

  private applyDecorationsForEditor(editor: vscode.TextEditor): void {
    const editorKey = CollabEditorManager.uriKey(editor.document.uri);

    // Clear stale decorations first for remote users
    const selRanges = new Map<string, vscode.Range[]>();
    const caretRanges = new Map<string, vscode.Range[]>();

    for (const [userKey, state] of this.remoteSelections) {
      if (state.uriKey !== editorKey) {
        continue;
      }
      const start = new vscode.Position(state.range.start.line, state.range.start.character);
      const end = new vscode.Position(state.range.end.line, state.range.end.character);
      const range = new vscode.Range(start, end);
      if (!range.isEmpty) {
        selRanges.set(userKey, [range]);
      }
      const caretPos = new vscode.Range(end, end);
      caretRanges.set(userKey, [caretPos]);
    }

    for (const [userKey, state] of this.remoteSelections) {
      const selDeco = this.getOrCreateSelectionDecoration(userKey, state.colorHex);
      editor.setDecorations(selDeco, selRanges.get(userKey) ?? []);

      const caretDeco = this.getOrCreateCaretDecoration(userKey, state.colorHex, state.displayName);
      editor.setDecorations(caretDeco, caretRanges.get(userKey) ?? []);
    }

    // Contribution highlights (35% proportional tint)
    if (this.showContributionHighlights) {
      for (const [contribKey, list] of this.contributions) {
        if (!contribKey.endsWith(`|${editorKey}`)) {
          continue;
        }
        const colorHex = list[0]?.colorHex ?? DEFAULT_COLOR_HEX;
        const deco = this.getOrCreateContributionDecoration(contribKey, colorHex);
        editor.setDecorations(
          deco,
          list.map((r) => r.range)
        );
      }
    }
  }

  private getOrCreateSelectionDecoration(
    userKey: string,
    colorHex: string
  ): vscode.TextEditorDecorationType {
    const sig = `${colorHex}|${this.tintPercent}`;
    let deco = this.selectionDecorations.get(userKey);
    if (!deco || this.selectionDecorationSigs.get(userKey) !== sig) {
      deco?.dispose();
      const alpha = getSelectionAlpha(this.tintPercent);
      deco = vscode.window.createTextEditorDecorationType({
        backgroundColor: hexToRgba(colorHex, alpha),
        borderRadius: '2px',
        overviewRulerColor: colorHex,
        overviewRulerLane: vscode.OverviewRulerLane.Right,
      });
      this.selectionDecorations.set(userKey, deco);
      this.selectionDecorationSigs.set(userKey, sig);
    }
    return deco;
  }

  private getOrCreateCaretDecoration(
    userKey: string,
    colorHex: string,
    displayName: string
  ): vscode.TextEditorDecorationType {
    const sig = `${colorHex}|${displayName}`;
    let deco = this.caretDecorations.get(userKey);
    if (!deco || this.caretDecorationSigs.get(userKey) !== sig) {
      deco?.dispose();
      const textColor = contrastTextColor(colorHex);
      deco = vscode.window.createTextEditorDecorationType({
        borderWidth: '0 0 0 2px',
        borderStyle: 'solid',
        borderColor: colorHex,
        after: {
          contentText: ` ${displayName} `,
          backgroundColor: colorHex,
          color: textColor,
          margin: '0 0 0 2px',
          fontWeight: '600',
        },
        rangeBehavior: vscode.DecorationRangeBehavior.ClosedClosed,
      });
      this.caretDecorations.set(userKey, deco);
      this.caretDecorationSigs.set(userKey, sig);
    }
    return deco;
  }

  private getOrCreateContributionDecoration(
    contribKey: string,
    colorHex: string
  ): vscode.TextEditorDecorationType {
    const sig = `${colorHex}|${this.tintPercent}`;
    let deco = this.contributionDecorations.get(contribKey);
    if (!deco || this.contributionDecorationSigs.get(contribKey) !== sig) {
      deco?.dispose();
      const alpha = getContributionAlpha(this.tintPercent);
      deco = vscode.window.createTextEditorDecorationType({
        backgroundColor: hexToRgba(colorHex, alpha),
        borderRadius: '2px',
      });
      this.contributionDecorations.set(contribKey, deco);
      this.contributionDecorationSigs.set(contribKey, sig);
    }
    return deco;
  }

  private disposeAllDecorations(): void {
    for (const d of this.selectionDecorations.values()) {
      d.dispose();
    }
    this.selectionDecorations.clear();
    this.selectionDecorationSigs.clear();
    for (const d of this.caretDecorations.values()) {
      d.dispose();
    }
    this.caretDecorations.clear();
    this.caretDecorationSigs.clear();
    for (const d of this.contributionDecorations.values()) {
      d.dispose();
    }
    this.contributionDecorations.clear();
    this.contributionDecorationSigs.clear();
  }

  public dispose(): void {
    if (!this.deactivating && !this.alwaysUseSarosColorForSelections) {
      this.deactivating = true;
      void this.enqueueNativeSelectionSync(null);
    }
    this.disposeAllDecorations();
    for (const d of this.disposables) {
      d.dispose();
    }
  }
}
