import * as fs from 'fs';
import * as path from 'path';
import * as vscode from 'vscode';
import {
  LanguageClient,
  LanguageClientOptions,
  ServerOptions,
} from 'vscode-languageclient/node';
import {
  AccountInfo,
  ChatMessageInfo,
  ColorChangedEvent,
  ConnectionStateChangedEvent,
  ContactInfo,
  ContactsChangedEvent,
  FileTransferStatusEvent,
  IncomingFileTransferEvent,
  IncomingInviteEvent,
  IncomingResourcesEvent,
  JumpToUserResponse,
  LspRange,
  OkResponse,
  OverwritePromptParams,
  OverwritePromptResponse,
  PreSyncMergeApplyParams,
  PreSyncMergePromptEvent,
  PreSyncPromptEvent,
  PreSyncResolveParams,
  PreferencesInfo,
  RemoteEditEvent,
  RemoteEditorActivityEvent,
  RemoteSelectionEvent,
  RemoteViewportEvent,
  ResourceStatesEvent,
  SelectionFilterParams,
  SessionChangedEvent,
  SessionInfo,
  ShareTreeNode,
  SubscriptionRequestEvent,
} from '../protocol';

/** Required Java 25 --add-opens flags matching root `build.gradle.kts` for XStream / Smack. */
const JAVA_ADD_OPENS_ARGS: readonly string[] = [
  '--add-opens=java.base/java.lang=ALL-UNNAMED',
  '--add-opens=java.base/java.lang.reflect=ALL-UNNAMED',
  '--add-opens=java.base/java.util=ALL-UNNAMED',
  '--add-opens=java.base/java.util.concurrent=ALL-UNNAMED',
  '--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED',
  '--add-opens=java.base/java.util.concurrent.locks=ALL-UNNAMED',
  '--add-opens=java.base/java.io=ALL-UNNAMED',
  '--add-opens=java.base/java.net=ALL-UNNAMED',
  '--add-opens=java.base/java.nio=ALL-UNNAMED',
  '--add-opens=java.base/java.time=ALL-UNNAMED',
  '--add-opens=java.base/java.text=ALL-UNNAMED',
  '--add-opens=java.desktop/java.awt=ALL-UNNAMED',
];

export class SarosLspClient implements vscode.Disposable {
  private client: LanguageClient | undefined;
  private readonly outputChannel: vscode.OutputChannel;
  private overwritePromptHandler:
    | ((params: OverwritePromptParams) => Promise<OverwritePromptResponse>)
    | undefined;

  public readonly onConnectionStateChanged = new vscode.EventEmitter<ConnectionStateChangedEvent>();
  public readonly onContactsChanged = new vscode.EventEmitter<ContactsChangedEvent>();
  public readonly onSubscriptionRequest = new vscode.EventEmitter<SubscriptionRequestEvent>();
  public readonly onColorChanged = new vscode.EventEmitter<ColorChangedEvent>();
  public readonly onSessionChanged = new vscode.EventEmitter<SessionChangedEvent>();
  public readonly onIncomingInvite = new vscode.EventEmitter<IncomingInviteEvent>();
  public readonly onIncomingResources = new vscode.EventEmitter<IncomingResourcesEvent>();
  public readonly onPreSyncPrompt = new vscode.EventEmitter<PreSyncPromptEvent>();
  public readonly onPreSyncMergePrompt = new vscode.EventEmitter<PreSyncMergePromptEvent>();
  public readonly onIncomingFileTransfer = new vscode.EventEmitter<IncomingFileTransferEvent>();
  public readonly onFileTransferStatus = new vscode.EventEmitter<FileTransferStatusEvent>();
  public readonly onRemoteEdit = new vscode.EventEmitter<RemoteEditEvent>();
  public readonly onRemoteSelection = new vscode.EventEmitter<RemoteSelectionEvent>();
  public readonly onRemoteViewport = new vscode.EventEmitter<RemoteViewportEvent>();
  public readonly onRemoteEditorActivity = new vscode.EventEmitter<RemoteEditorActivityEvent>();
  public readonly onResourceStatesChanged = new vscode.EventEmitter<ResourceStatesEvent>();
  public readonly onChatMessage = new vscode.EventEmitter<ChatMessageInfo>();

  constructor(private readonly extensionPath: string) {
    this.outputChannel = vscode.window.createOutputChannel('Saros LSP');
  }

  public isRunning(): boolean {
    return this.client !== undefined;
  }

  public log(message: string): void {
    this.outputChannel.appendLine(message);
  }

  public setOverwritePromptHandler(
    handler: (params: OverwritePromptParams) => Promise<OverwritePromptResponse>
  ): void {
    this.overwritePromptHandler = handler;
  }

  public resolveJarPath(): string | undefined {
    const config = vscode.workspace.getConfiguration('saros');
    const configured = (config.get<string>('lspJarPath') ?? '').trim();
    if (configured.length > 0 && fs.existsSync(configured)) {
      return configured;
    }
    const candidates = [
      path.join(this.extensionPath, 'server', 'saros.lsp.jar'),
      path.join(this.extensionPath, '..', 'build', 'distribution', 'lsp', 'saros.lsp.jar'),
      path.join(this.extensionPath, '..', 'lsp', 'build', 'libs', 'saros.lsp-all.jar'),
    ];
    return candidates.find((candidate) => fs.existsSync(candidate));
  }

  private static javaBinaryIn(javaHome: string | undefined): string | undefined {
    const trimmed = (javaHome ?? '').trim();
    if (!trimmed) {
      return undefined;
    }
    const exe = process.platform === 'win32' ? 'java.exe' : 'java';
    const candidate = path.join(trimmed, 'bin', exe);
    return fs.existsSync(candidate) ? candidate : undefined;
  }

  private static parseRuntimeMajor(name: string | undefined): number {
    if (!name) {
      return 0;
    }
    const match = /\b1\.(\d+)\b/.exec(name) ?? /\b(\d+)\b/.exec(name);
    return match ? parseInt(match[1], 10) : 0;
  }

  /**
   * Resolves the Java executable using `redhat.java`'s configuration (no separate `saros.javaPath` setting):
   * 1. `java.jdt.ls.java.home`
   * 2. `java.configuration.runtimes` (prefer JDK 25 -> >= 25 highest -> default -> highest available)
   * 3. `redhat.java` bundled JRE (`jre/<subdir>/bin/java(.exe)`)
   * 4. `process.env.JAVA_HOME`
   * 5. `java` on `PATH`
   */
  public resolveJavaExecutable(): { path: string; source: string } {
    const javaCfg = vscode.workspace.getConfiguration('java');

    // 1. java.jdt.ls.java.home
    const jdtHome = javaCfg.get<string>('jdt.ls.java.home');
    const jdtBin = SarosLspClient.javaBinaryIn(jdtHome);
    if (jdtBin) {
      return { path: jdtBin, source: 'java.jdt.ls.java.home' };
    }

    // 2. java.configuration.runtimes
    const runtimes =
      javaCfg.get<Array<{ name?: string; path?: string; default?: boolean }>>(
        'configuration.runtimes'
      ) ?? [];
    const validRuntimes = runtimes
      .map((rt) => ({
        name: rt.name ?? '',
        major: SarosLspClient.parseRuntimeMajor(rt.name),
        isDefault: Boolean(rt.default),
        bin: SarosLspClient.javaBinaryIn(rt.path),
      }))
      .filter((rt): rt is { name: string; major: number; isDefault: boolean; bin: string } =>
        Boolean(rt.bin)
      );

    if (validRuntimes.length > 0) {
      const exact25 = validRuntimes.find((rt) => /\b25\b/.test(rt.name) || rt.major === 25);
      if (exact25) {
        return { path: exact25.bin, source: `java.configuration.runtimes (${exact25.name})` };
      }
      const ge25 = validRuntimes
        .filter((rt) => rt.major >= 25)
        .sort((a, b) => b.major - a.major);
      if (ge25.length > 0) {
        return { path: ge25[0].bin, source: `java.configuration.runtimes (${ge25[0].name})` };
      }
      const def = validRuntimes.find((rt) => rt.isDefault);
      if (def) {
        return { path: def.bin, source: `java.configuration.runtimes (${def.name || 'default'})` };
      }
      const highest = [...validRuntimes].sort((a, b) => b.major - a.major)[0];
      return { path: highest.bin, source: `java.configuration.runtimes (${highest.name})` };
    }

    // 3. redhat.java bundled JRE
    const redhatExt = vscode.extensions.getExtension('redhat.java');
    if (redhatExt?.extensionPath) {
      const jreDir = path.join(redhatExt.extensionPath, 'jre');
      try {
        if (fs.existsSync(jreDir)) {
          for (const entry of fs.readdirSync(jreDir, { withFileTypes: true })) {
            if (entry.isDirectory()) {
              const bundledBin = SarosLspClient.javaBinaryIn(path.join(jreDir, entry.name));
              if (bundledBin) {
                return { path: bundledBin, source: `redhat.java bundled JRE (${entry.name})` };
              }
            }
          }
        }
      } catch {
        // Ignore directory read errors
      }
    }

    // 4. process.env.JAVA_HOME
    const envBin = SarosLspClient.javaBinaryIn(process.env.JAVA_HOME);
    if (envBin) {
      return { path: envBin, source: 'JAVA_HOME' };
    }

    // 5. PATH fallback
    return { path: 'java', source: 'PATH' };
  }

  public async start(): Promise<boolean> {
    if (this.client) {
      return true;
    }
    const jarPath = this.resolveJarPath();
    if (!jarPath) {
      const msg =
        'Saros LSP server JAR not found. Bundle server/saros.lsp.jar or set saros.lspJarPath.';
      this.outputChannel.appendLine(`[Saros] ${msg}`);
      void vscode.window.showErrorMessage(msg);
      return false;
    }

    const java = this.resolveJavaExecutable();
    this.outputChannel.appendLine(`[Saros] Using Java executable from ${java.source}: ${java.path}`);
    const javaPath = java.path;

    const serverOptions: ServerOptions = {
      command: javaPath,
      args: [
        '-Dlog4j2.disableJmx=true',
        ...JAVA_ADD_OPENS_ARGS,
        '-jar',
        jarPath,
        '--stdio',
      ],
      options: {
        env: process.env,
      },
    };

    const clientOptions: LanguageClientOptions = {
      documentSelector: [{ scheme: 'file' }],
      outputChannel: this.outputChannel,
      traceOutputChannel: this.outputChannel,
    };

    const client = new LanguageClient('sarosLsp', 'Saros Language Server', serverOptions, clientOptions);

    client.onNotification('saros/connectionStateChanged', (e: ConnectionStateChangedEvent) =>
      this.onConnectionStateChanged.fire(e)
    );
    client.onNotification('saros/contactsChanged', (e: ContactsChangedEvent) =>
      this.onContactsChanged.fire(e)
    );
    client.onNotification('saros/subscriptionRequest', (e: SubscriptionRequestEvent) =>
      this.onSubscriptionRequest.fire(e)
    );
    client.onNotification('saros/colorChanged', (e: ColorChangedEvent) =>
      this.onColorChanged.fire(e)
    );
    client.onNotification('saros/sessionChanged', (e: SessionChangedEvent) =>
      this.onSessionChanged.fire(e)
    );
    client.onNotification('saros/incomingInvite', (e: IncomingInviteEvent) =>
      this.onIncomingInvite.fire(e)
    );
    client.onNotification('saros/incomingResources', (e: IncomingResourcesEvent) =>
      this.onIncomingResources.fire(e)
    );
    client.onNotification('saros/preSyncPrompt', (e: PreSyncPromptEvent) =>
      this.onPreSyncPrompt.fire(e)
    );
    client.onNotification('saros/preSyncMergePrompt', (e: PreSyncMergePromptEvent) =>
      this.onPreSyncMergePrompt.fire(e)
    );
    client.onNotification('saros/incomingFileTransfer', (e: IncomingFileTransferEvent) =>
      this.onIncomingFileTransfer.fire(e)
    );
    client.onNotification('saros/fileTransferStatus', (e: FileTransferStatusEvent) =>
      this.onFileTransferStatus.fire(e)
    );
    client.onNotification('saros/remoteEdit', (e: RemoteEditEvent) =>
      this.onRemoteEdit.fire(e)
    );
    client.onNotification('saros/remoteSelection', (e: RemoteSelectionEvent) =>
      this.onRemoteSelection.fire(e)
    );
    client.onNotification('saros/remoteViewport', (e: RemoteViewportEvent) =>
      this.onRemoteViewport.fire(e)
    );
    client.onNotification('saros/remoteEditorActivity', (e: RemoteEditorActivityEvent) =>
      this.onRemoteEditorActivity.fire(e)
    );
    client.onNotification('saros/resourceStatesChanged', (e: ResourceStatesEvent) =>
      this.onResourceStatesChanged.fire(e)
    );
    client.onNotification('saros/chatMessage', (e: ChatMessageInfo) =>
      this.onChatMessage.fire(e)
    );
    client.onRequest(
      'saros/promptOverwrite',
      async (params: OverwritePromptParams): Promise<OverwritePromptResponse> => {
        if (!this.overwritePromptHandler) {
          return { action: 'backup' };
        }
        try {
          return await this.overwritePromptHandler(params);
        } catch {
          return { action: 'backup' };
        }
      }
    );

    this.client = client;
    try {
      await client.start();
      this.outputChannel.appendLine(`[Saros] Started LSP server from ${jarPath}`);
      return true;
    } catch (err) {
      this.client = undefined;
      this.outputChannel.appendLine(`[Saros] Failed to start LSP server: ${String(err)}`);
      void vscode.window.showErrorMessage(
        `Failed to start Saros LSP server using Java from ${java.source} (${java.path}). Check Red Hat Java settings 'java.jdt.ls.java.home' or 'java.configuration.runtimes' (JDK 25 recommended): ${String(err)}`
      );
      return false;
    }
  }

  private async request<R>(method: string, params: unknown = {}): Promise<R> {
    if (!this.client) {
      throw new Error('Saros LSP client is not started.');
    }
    return this.client.sendRequest<R>(method, params);
  }

  // ---- Accounts (shared ~/.saros/config.dat + per-IDE default account) ----
  public async listAccounts(): Promise<AccountInfo[]> {
    const res = await this.request<{ accounts: AccountInfo[] }>('saros/listAccounts');
    return res?.accounts ?? [];
  }

  public addAccount(params: {
    username: string;
    domain: string;
    password: string;
    server?: string;
    port?: number;
    useTLS?: boolean;
    useSASL?: boolean;
    makeDefault?: boolean;
  }): Promise<OkResponse> {
    return this.request<OkResponse>('saros/addAccount', params);
  }

  public editAccount(params: {
    oldUsername: string;
    oldDomain: string;
    username?: string;
    domain?: string;
    password?: string;
    server?: string;
    port?: number;
    useTLS?: boolean;
    useSASL?: boolean;
  }): Promise<OkResponse> {
    return this.request<OkResponse>('saros/editAccount', params);
  }

  public deleteAccount(username: string, domain: string): Promise<OkResponse> {
    return this.request<OkResponse>('saros/deleteAccount', { username, domain });
  }

  public setDefaultAccount(username: string, domain: string): Promise<OkResponse> {
    return this.request<OkResponse>('saros/setDefaultAccount', { username, domain });
  }

  public connect(params: {
    username?: string;
    domain?: string;
    password?: string;
    id?: string;
  } = {}): Promise<{
    ok: boolean;
    state: string;
    jid?: string;
    error?: string;
  }> {
    return this.request('saros/connect', params);
  }

  public disconnect(): Promise<{ ok: boolean }> {
    return this.request('saros/account/disconnect');
  }

  // ---- Contacts ----
  public listContacts(): Promise<ContactInfo[]> {
    return this.request('saros/contacts/list');
  }

  public addContact(jid: string, nickname?: string): Promise<OkResponse> {
    return this.request('saros/contacts/add', { jid, nickname });
  }

  public requestSubscription(jid: string): Promise<OkResponse> {
    return this.request('saros/requestSubscription', { jid });
  }

  public respondSubscription(jid: string, accept: boolean, nickname?: string): Promise<OkResponse> {
    return this.request('saros/respondSubscription', { jid, accept, nickname });
  }

  public removeContact(jid: string): Promise<OkResponse> {
    return this.request('saros/deleteContact', { jid });
  }

  public renameContact(jid: string, nickname: string): Promise<OkResponse> {
    return this.request('saros/renameContact', { jid, nickname });
  }

  // ---- File Transfer ----
  public respondFileTransfer(
    transferId: string,
    accept: boolean,
    savePath?: string
  ): Promise<OkResponse> {
    return this.request('saros/respondFileTransfer', { transferId, accept, savePath });
  }

  public sendFile(jid: string, filePath: string): Promise<OkResponse> {
    return this.request('saros/sendFile', { jid, filePath });
  }

  // ---- Session Participant Parity ----
  public changePermission(
    jid: string,
    permission: 'WRITE_ACCESS' | 'READONLY_ACCESS'
  ): Promise<OkResponse> {
    return this.request('saros/changePermission', { jid, permission });
  }

  public kickUser(jid: string): Promise<OkResponse> {
    return this.request('saros/kickUser', { jid });
  }

  public jumpToUser(jid: string): Promise<JumpToUserResponse> {
    return this.request('saros/jumpToUser', { jid });
  }

  // ---- Preferences ----
  public getPreferences(): Promise<PreferencesInfo> {
    return this.request('saros/preferences/get');
  }

  public setPreferences(prefs: Partial<PreferencesInfo>): Promise<PreferencesInfo> {
    return this.request('saros/preferences/set', prefs);
  }

  public previewSound(event: string, customFile?: string): Promise<OkResponse> {
    return this.request('saros/sound/preview', { event, customFile: customFile ?? '' });
  }

  // ---- Session & Sharing ----
  public getSession(): Promise<SessionInfo | null> {
    return this.request('saros/session/get');
  }

  public startSession(name?: string): Promise<SessionInfo> {
    return this.request('saros/session/start', { name });
  }

  public leaveSession(): Promise<{ ok: boolean }> {
    return this.request('saros/session/leave');
  }

  public addFolder(
    folderPath: string,
    name?: string,
    excludedPaths?: string[],
    includedPaths?: string[],
    excludeUnlistedRootFiles?: boolean
  ): Promise<SessionInfo> {
    return this.request('saros/session/addFolder', {
      folderPath,
      name,
      excludedPaths,
      includedPaths,
      excludeUnlistedRootFiles,
    });
  }

  public invite(
    jids: string[],
    folderPath?: string,
    description?: string
  ): Promise<{ ok: boolean; error?: string }> {
    return this.request('saros/session/invite', { jids, folderPath, description });
  }

  public acceptInvite(negotiationId: string): Promise<{ ok: boolean; error?: string }> {
    return this.request('saros/session/acceptInvite', { negotiationId });
  }

  public declineInvite(negotiationId: string): Promise<{ ok: boolean }> {
    return this.request('saros/session/declineInvite', { negotiationId });
  }

  public getShareTree(folderPath: string): Promise<ShareTreeNode> {
    return this.request('saros/session/getShareTree', { folderPath });
  }

  public setShareFilter(
    folderPath: string,
    excludedPaths: string[],
    includedPaths?: string[],
    excludeUnlistedRootFiles?: boolean
  ): Promise<{ ok: boolean; savedToSarosIgnore: boolean }> {
    return this.request('saros/session/setShareFilter', {
      folderPath,
      excludedPaths,
      includedPaths,
      excludeUnlistedRootFiles,
    });
  }

  public acceptResources(
    negotiationId: string,
    folderMappings: Record<string, string>,
    filters?: Record<string, SelectionFilterParams>
  ): Promise<{ ok: boolean; error?: string }> {
    return this.request('saros/session/acceptResources', {
      negotiationId,
      folderMappings,
      filters: filters && Object.keys(filters).length > 0 ? filters : undefined,
    });
  }

  public declineResources(negotiationId: string): Promise<OkResponse> {
    return this.request('saros/session/declineResources', { negotiationId });
  }

  public resolvePreSync(params: PreSyncResolveParams): Promise<OkResponse> {
    return this.request('saros/session/preSyncResolve', params);
  }

  public preSyncMergeApply(params: PreSyncMergeApplyParams): Promise<OkResponse> {
    return this.request('saros/session/preSyncMergeApply', params);
  }

  public includeResource(uri: string): Promise<OkResponse> {
    return this.request('saros/session/includeResource', { uri });
  }

  public excludeResource(uri: string): Promise<OkResponse> {
    return this.request('saros/session/excludeResource', { uri });
  }

  public getResourceStates(): Promise<ResourceStatesEvent> {
    return this.request('saros/session/resourceStates', {});
  }

  public notifyFilesCreated(uris: string[]): Promise<OkResponse> {
    return this.request('saros/filesystem/filesCreated', { uris });
  }

  public notifyFilesDeleted(uris: string[]): Promise<OkResponse> {
    return this.request('saros/filesystem/filesDeleted', { uris });
  }

  public notifyFilesRenamed(
    entries: Array<{ oldUri: string; newUri: string }>
  ): Promise<OkResponse> {
    return this.request('saros/filesystem/filesRenamed', { entries });
  }

  // ---- Editor / Cursors / Follow ----
  public editorOpen(uri: string, text?: string, eol?: 'LF' | 'CRLF'): Promise<{ ok: boolean; shared: boolean }> {
    return this.request('saros/editor/open', { uri, text, eol });
  }

  public editorClose(uri: string): Promise<{ ok: boolean }> {
    return this.request('saros/editor/close', { uri });
  }

  public editorActivate(uri: string | null): Promise<{ ok: boolean }> {
    return this.request('saros/editor/activate', { uri: uri ?? '' });
  }

  public editorEdit(
    uri: string,
    range: LspRange,
    text: string,
    replacedText?: string,
    version?: number
  ): Promise<{ ok: boolean }> {
    return this.request('saros/editor/edit', { uri, range, text, replacedText, version });
  }

  public editorSelection(uri: string, range: LspRange): Promise<{ ok: boolean }> {
    return this.request('saros/editor/selection', { uri, range });
  }

  public editorViewport(uri: string, startLine: number, endLine: number): Promise<{ ok: boolean }> {
    return this.request('saros/editor/viewport', { uri, startLine, endLine });
  }

  public follow(jid: string | null): Promise<{ ok: boolean; followTargetJid: string | null }> {
    return this.request('saros/editor/follow', { jid });
  }

  // ---- Chat ----
  public sendChat(threadId: string, text: string): Promise<{ ok: boolean }> {
    return this.request('saros/chat/send', { threadId, text });
  }

  public openDirectChat(jid: string): Promise<{ threadId: string; messages: ChatMessageInfo[] }> {
    return this.request('saros/chat/openDirect', { jid });
  }

  public getChatHistory(threadId: string): Promise<{ threadId: string; messages: ChatMessageInfo[] }> {
    return this.request('saros/chat/getHistory', { threadId });
  }

  public async stop(): Promise<void> {
    if (!this.client) {
      return;
    }
    const c = this.client;
    this.client = undefined;
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      await Promise.race([
        c.stop(),
        new Promise<void>((resolve) => {
          timer = setTimeout(resolve, 3000);
        }),
      ]);
    } finally {
      if (timer !== undefined) {
        clearTimeout(timer);
      }
    }
  }

  public dispose(): void {
    void this.stop();
    this.outputChannel.dispose();
    this.onConnectionStateChanged.dispose();
    this.onContactsChanged.dispose();
    this.onSubscriptionRequest.dispose();
    this.onColorChanged.dispose();
    this.onSessionChanged.dispose();
    this.onIncomingInvite.dispose();
    this.onIncomingResources.dispose();
    this.onPreSyncPrompt.dispose();
    this.onPreSyncMergePrompt.dispose();
    this.onIncomingFileTransfer.dispose();
    this.onFileTransferStatus.dispose();
    this.onRemoteEdit.dispose();
    this.onRemoteSelection.dispose();
    this.onRemoteViewport.dispose();
    this.onRemoteEditorActivity.dispose();
    this.onResourceStatesChanged.dispose();
    this.onChatMessage.dispose();
  }
}
