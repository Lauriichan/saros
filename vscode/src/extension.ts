import * as fs from 'fs';
import * as path from 'path';
import * as vscode from 'vscode';
import { SarosLspClient } from './client/sarosClient';
import { CollabEditorManager } from './editor/collabEditorManager';
import { AccountsPanel } from './ui/accountsPanel';
import { ChatViewProvider } from './ui/chatViewProvider';
import { ColorPickerPanel } from './ui/colorPickerPanel';
import { IncomingResourcesPanel } from './ui/incomingResourcesPanel';
import { PreSyncMergePanel } from './ui/preSyncMergePanel';
import { PreSyncPanel } from './ui/preSyncPanel';
import { SarosFileDecorationProvider } from './ui/sarosFileDecorationProvider';
import { SarosTreeNode, SessionContactsProvider } from './ui/sessionContactsProvider';
import { SharePickerPanel } from './ui/sharePickerPanel';
import {
  DEFAULT_COLOR_HEX,
  DEFAULT_TINT_PERCENT,
  clampTintPercent,
  normalizeHex,
} from './util/color';
import { formatDisplayName } from './util/timestamp';
import {
  ShareableProject,
  listShareableProjects,
  resolveIncomingProjectTarget,
} from './util/workspaceProjects';
import {
  ConnectionState,
  ParticipantInfo,
  PreferencesInfo,
  ProjectType,
  ResourceStatesEvent,
  SessionInfo,
  SharedFolderInfo,
} from './protocol';

const GRADLE_EXTENSION_ID = 'vscjava.vscode-gradle';
const MAVEN_EXTENSION_ID = 'vscjava.vscode-maven';
const JAVA_PACK_EXTENSION_ID = 'vscjava.vscode-java-pack';
const JAVA_DEPENDENCY_EXTENSION_ID = 'vscjava.vscode-java-dependency';
const JAVA_PACK_PROMPT_DISMISSED_KEY = 'saros.javaPackPromptDismissed';

function detectProjectType(folderPath: string | undefined, declared?: ProjectType): ProjectType | undefined {
  if (declared) {
    return declared;
  }
  if (!folderPath) {
    return undefined;
  }
  try {
    const gradleFiles = ['build.gradle', 'build.gradle.kts', 'settings.gradle', 'settings.gradle.kts'];
    if (gradleFiles.some((f) => fs.existsSync(path.join(folderPath, f)))) {
      return 'GRADLE';
    }
    if (fs.existsSync(path.join(folderPath, 'pom.xml'))) {
      return 'MAVEN';
    }
  } catch {
    // Ignore filesystem errors
  }
  return undefined;
}

const SECRET_PREFIX = 'saros.account.password.';
let activeCollabManager: CollabEditorManager | undefined;
let activeClient: SarosLspClient | undefined;

type ResourceArg = vscode.Uri | { resourceUri?: vscode.Uri; uri?: string; path?: string };

function extractResourceUri(arg?: ResourceArg): vscode.Uri | undefined {
  if (!arg) {
    return undefined;
  }
  if (arg instanceof vscode.Uri) {
    return arg;
  }
  const maybeUri = arg as vscode.Uri;
  if (typeof maybeUri.scheme === 'string' && typeof maybeUri.fsPath === 'string') {
    return maybeUri;
  }
  const obj = arg as { resourceUri?: vscode.Uri; uri?: string; path?: string };
  if (obj.resourceUri) {
    return obj.resourceUri;
  }
  if (typeof obj.uri === 'string' && obj.uri.length > 0) {
    return vscode.Uri.parse(obj.uri);
  }
  if (typeof obj.path === 'string' && obj.path.length > 0) {
    return vscode.Uri.file(obj.path);
  }
  return undefined;
}

function normalizePathForOverlap(p: string): string {
  const norm = path.normalize(path.resolve(p));
  return process.platform === 'win32' ? norm.toLowerCase() : norm;
}

function pathsOverlap(a: string, b: string): boolean {
  const na = normalizePathForOverlap(a);
  const nb = normalizePathForOverlap(b);
  if (na === nb) {
    return true;
  }
  const sep = process.platform === 'win32' ? '\\' : '/';
  const aPrefix = na.endsWith(sep) ? na : na + sep;
  const bPrefix = nb.endsWith(sep) ? nb : nb + sep;
  return na.startsWith(bPrefix) || nb.startsWith(aPrefix);
}

export async function activate(context: vscode.ExtensionContext): Promise<void> {
  const client = new SarosLspClient(context.extensionPath);
  activeClient = client;
  const treeProvider = new SessionContactsProvider(context.extensionUri);
  let refreshResourceStates = (): void => undefined;
  const fileDecorationProvider = new SarosFileDecorationProvider(() => refreshResourceStates());
  const collabManager = new CollabEditorManager(client, context.globalState);
  activeCollabManager = collabManager;
  const followStatusBar = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 100);
  followStatusBar.command = 'saros.followToggle';
  context.subscriptions.push(followStatusBar);
  void vscode.commands.executeCommand('setContext', 'saros.connected', false);
  void vscode.commands.executeCommand('setContext', 'saros.inSession', false);
  void vscode.commands.executeCommand('setContext', 'saros.isHost', false);
  void vscode.commands.executeCommand('setContext', 'saros.hasWriteAccess', false);
  void vscode.commands.executeCommand('setContext', 'saros.sharedResourcePaths', {});
  void vscode.commands.executeCommand('setContext', 'saros.excludedResourcePaths', {});
  void vscode.commands.executeCommand('setContext', 'saros.unsharedProjectPaths', {});

  const getUnsharedShareableProjects = (): ShareableProject[] => {
    const session = treeProvider.getSession();
    if (!session) {
      return [];
    }
    const candidates = listShareableProjects(vscode.workspace.workspaceFolders ?? []);
    return candidates.filter(
      (proj) => !session.sharedFolders.some((sf) => pathsOverlap(proj.path, sf.path))
    );
  };

  const updateUnsharedProjectPathsContext = (): void => {
    const session = treeProvider.getSession();
    if (!session) {
      void vscode.commands.executeCommand('setContext', 'saros.unsharedProjectPaths', {});
      return;
    }
    const unsharedPaths = getUnsharedShareableProjects().map((proj) => proj.path);
    void vscode.commands.executeCommand(
      'setContext',
      'saros.unsharedProjectPaths',
      SarosFileDecorationProvider.buildResourcePathContextMap(unsharedPaths)
    );
  };

  const applyResourceStates = (states: ResourceStatesEvent | null): void => {
    if (!states) {
      void vscode.commands.executeCommand('setContext', 'saros.sharedResourcePaths', {});
      void vscode.commands.executeCommand('setContext', 'saros.excludedResourcePaths', {});
      return;
    }
    fileDecorationProvider.applyResourceStates(states);
    void vscode.commands.executeCommand(
      'setContext',
      'saros.sharedResourcePaths',
      SarosFileDecorationProvider.buildResourcePathContextMap(states.sharedPaths)
    );
    void vscode.commands.executeCommand(
      'setContext',
      'saros.excludedResourcePaths',
      SarosFileDecorationProvider.buildResourcePathContextMap(states.excludedPaths)
    );
  };

  refreshResourceStates = (): void => {
    updateUnsharedProjectPathsContext();
    if (!client.isRunning() || !treeProvider.getSession()) {
      applyResourceStates(null);
      return;
    }
    void client
      .getResourceStates()
      .then((states) => applyResourceStates(states))
      .catch(() => undefined);
  };

  let connectionState: ConnectionState = 'NOT_CONNECTED';
  let localJid = '';
  let localNickname = '';
  let localColorHex = DEFAULT_COLOR_HEX;
  let highlightTintPercent = DEFAULT_TINT_PERCENT;
  let alwaysUseSarosColorForSelections = false;
  let showContributionHighlights = true;
  let prevSessionId: string | null = null;
  let prevHostRemoteCount = 0;
  let emptySessionPromptOpen = false;
  const promptedBuildTools = new Set<string>();

  const showInfoToast = (message: string): void => {
    if (vscode.workspace.getConfiguration('saros').get<boolean>('enableNotifications') ?? true) {
      void vscode.window.showInformationMessage(message);
    }
  };

  const buildPreferencesPayload = (overrideForceIbb?: boolean): PreferencesInfo => {
    const cfg = vscode.workspace.getConfiguration('saros');
    return {
      localNickname,
      favoriteColorHex: localColorHex,
      highlightTintPercent,
      forceIbb: overrideForceIbb ?? (cfg.get<boolean>('forceIbb') ?? false),
      instantSessionStartPreferred: cfg.get<boolean>('instantSessionStart') ?? true,
      autoStopEmptySession:
        cfg.get<'prompt' | 'always' | 'never'>('autoStopEmptySession') ?? 'prompt',
      showContributionHighlights,
      enableNotifications: cfg.get<boolean>('enableNotifications') ?? true,
      soundEnabled: cfg.get<boolean>('soundEnabled') ?? true,
      soundOnMessageSent: cfg.get<boolean>('sound.onMessageSent') ?? true,
      soundOnMessageReceived: cfg.get<boolean>('sound.onMessageReceived') ?? true,
      soundOnContactOnline: cfg.get<boolean>('sound.onContactOnline') ?? true,
      soundOnContactOffline: cfg.get<boolean>('sound.onContactOffline') ?? true,
      soundFileMessageSent: (cfg.get<string>('sound.file.messageSent') ?? '').trim(),
      soundFileMessageReceived: (cfg.get<string>('sound.file.messageReceived') ?? '').trim(),
      soundFileContactOnline: (cfg.get<string>('sound.file.contactOnline') ?? '').trim(),
      soundFileContactOffline: (cfg.get<string>('sound.file.contactOffline') ?? '').trim(),
    };
  };

  const suggestBuildToolExtension = (folderPath: string | undefined, declared?: ProjectType): void => {
    const projectType = detectProjectType(folderPath, declared);
    if (projectType !== 'GRADLE' && projectType !== 'MAVEN') {
      return;
    }
    if (promptedBuildTools.has(projectType)) {
      return;
    }
    const extId = projectType === 'GRADLE' ? GRADLE_EXTENSION_ID : MAVEN_EXTENSION_ID;
    const extLabel = projectType === 'GRADLE' ? 'Gradle for Java' : 'Maven for Java';
    const toolLabel = projectType === 'GRADLE' ? 'Gradle' : 'Maven';
    if (vscode.extensions.getExtension(extId)) {
      return;
    }
    promptedBuildTools.add(projectType);
    void vscode.window
      .showInformationMessage(
        `Shared project uses ${toolLabel}. Install '${extLabel}' (${extId})?`,
        'Install',
        'Dismiss'
      )
      .then((choice) => {
        if (choice === 'Install') {
          void vscode.commands.executeCommand('workbench.extensions.installExtension', extId);
        }
      });
  };

  const readConfigAppearance = () => {
    const cfg = vscode.workspace.getConfiguration('saros');
    localNickname = (cfg.get<string>('nickname') ?? '').trim();
    localColorHex = normalizeHex(cfg.get<string>('colorHex')) ?? DEFAULT_COLOR_HEX;
    highlightTintPercent = clampTintPercent(cfg.get<number>('highlightTintPercent'));
    alwaysUseSarosColorForSelections =
      cfg.get<boolean>('alwaysUseSarosSelectionColor') ?? false;
    showContributionHighlights = cfg.get<boolean>('showContributionHighlights') ?? true;
    collabManager.setAppearance(
      localColorHex,
      highlightTintPercent,
      alwaysUseSarosColorForSelections,
      showContributionHighlights
    );
  };
  readConfigAppearance();

  const resolveDisplayName = (jid: string, fallbackName?: string): string => {
    const raw = (jid ?? '').trim();
    const bare = raw.split('/')[0];
    const bareLower = bare.toLowerCase();
    const localBareLower = localJid.split('/')[0].toLowerCase();
    if (!bare) {
      const fb = (fallbackName ?? '').trim();
      return fb.length > 0 ? fb : formatDisplayName('', localNickname, true);
    }
    if (localBareLower && bareLower === localBareLower) {
      return formatDisplayName(bare, localNickname, true);
    }
    const session = treeProvider.getSession();
    const participant = session?.participants.find(
      (p) => p.bareJid.toLowerCase() === bareLower || p.jid === raw
    );
    if (participant) {
      const nick = participant.isLocal
        ? localNickname
        : (participant.nickname ?? participant.displayName);
      return formatDisplayName(participant.bareJid, nick, participant.isLocal);
    }
    const contact = treeProvider.getContacts().find(
      (c) => c.bareJid.toLowerCase() === bareLower || c.jid === raw
    );
    if (contact) {
      return formatDisplayName(contact.bareJid, contact.nickname ?? contact.displayName, false);
    }
    const fb = (fallbackName ?? '').trim();
    return bare || fb || 'Me';
  };

  const resolveColorHex = (jid: string, fallbackColor?: string): string => {
    const raw = (jid ?? '').trim();
    const bareLower = raw.split('/')[0].toLowerCase();
    const localBareLower = localJid.split('/')[0].toLowerCase();
    if (!bareLower || (localBareLower && bareLower === localBareLower)) {
      return normalizeHex(localColorHex) ?? normalizeHex(fallbackColor) ?? DEFAULT_COLOR_HEX;
    }
    const session = treeProvider.getSession();
    const participant = session?.participants.find(
      (p) => p.bareJid.toLowerCase() === bareLower || p.jid === raw
    );
    if (participant?.isLocal) {
      return normalizeHex(localColorHex) ?? normalizeHex(fallbackColor) ?? DEFAULT_COLOR_HEX;
    }
    return normalizeHex(participant?.colorHex) ?? normalizeHex(fallbackColor) ?? DEFAULT_COLOR_HEX;
  };

  const resolveDisambiguationSuffix = (jid: string, fallbackSuffix?: string): string => {
    const raw = (jid ?? '').trim();
    const bare = raw.split('/')[0];
    if (!bare) {
      return (fallbackSuffix ?? '').trim();
    }
    const session = treeProvider.getSession();
    const participant = session?.participants.find((p) => p.bareJid === bare || p.jid === raw);
    if (participant?.disambiguationSuffix) {
      return participant.disambiguationSuffix.trim();
    }
    const contact = treeProvider.getContacts().find((c) => c.bareJid === bare || c.jid === raw);
    if (contact?.disambiguationSuffix) {
      return contact.disambiguationSuffix.trim();
    }
    return (fallbackSuffix ?? '').trim();
  };

  const chatProvider = new ChatViewProvider(
    {
      getDisplayName: resolveDisplayName,
      getDisambiguationSuffix: resolveDisambiguationSuffix,
      getColorHex: resolveColorHex,
    },
    async (threadId, text) => {
      if (threadId === 'session' && !treeProvider.getSession()) {
        chatProvider.setSessionActive(false);
        return;
      }
      if (!(await ensureStarted())) {
        return;
      }
      await client.sendChat(threadId, text);
    }
  );

  const ensureStarted = async (): Promise<boolean> => {
    if (client.isRunning()) {
      return true;
    }
    const ok = await client.start();
    if (!ok) {
      return false;
    }
    try {
      await client.setPreferences(buildPreferencesPayload());
    } catch {
      // Server may not have persisted prefs yet
    }
    return true;
  };

  const secretKeyForAccount = (id: string) => `${SECRET_PREFIX}${id}`;

  const openAccountsPanel = async (): Promise<void> => {
    if (!(await ensureStarted())) {
      return;
    }
    AccountsPanel.createOrShow({
      listAccounts: () => client.listAccounts(),
      addAccount: (params) => client.addAccount(params),
      editAccount: (params) => client.editAccount(params),
      deleteAccount: async (username, domain) => {
        const res = await client.deleteAccount(username, domain);
        if (res.ok) {
          await context.secrets.delete(secretKeyForAccount(`${username}@${domain}`));
        }
        return res;
      },
      setDefaultAccount: (username, domain) => client.setDefaultAccount(username, domain),
      connect: (username, domain) => client.connect({ username, domain }),
    });
  };

  const connectFlow = async (): Promise<void> => {
    if (!(await ensureStarted())) {
      return;
    }
    const accounts = await client.listAccounts();
    if (accounts.length === 0) {
      await openAccountsPanel();
      return;
    }
    const active = accounts.find((a) => a.isDefault || a.active) ?? accounts[0];
    if (!active) {
      await openAccountsPanel();
      return;
    }
    const res = await client.connect({
      username: active.username,
      domain: active.domain,
    });
    if (!res.ok) {
      void vscode.window.showErrorMessage(`Saros connection failed: ${res.error ?? 'Unknown error'}`);
    }
  };

  const applyLocalAppearance = async (
    next: Partial<{
      nickname: string;
      colorHex: string;
      tintPercent: number;
      alwaysUseSarosSelectionColor: boolean;
      forceIbb: boolean;
    }>
  ): Promise<void> => {
    const cfg = vscode.workspace.getConfiguration('saros');
    if (next.nickname !== undefined) {
      localNickname = next.nickname.trim();
      await cfg.update('nickname', localNickname, vscode.ConfigurationTarget.Global);
    }
    if (next.colorHex !== undefined) {
      localColorHex = normalizeHex(next.colorHex) ?? localColorHex;
      await cfg.update('colorHex', localColorHex, vscode.ConfigurationTarget.Global);
    }
    if (next.tintPercent !== undefined) {
      highlightTintPercent = clampTintPercent(next.tintPercent);
      await cfg.update('highlightTintPercent', highlightTintPercent, vscode.ConfigurationTarget.Global);
    }
    if (next.alwaysUseSarosSelectionColor !== undefined) {
      alwaysUseSarosColorForSelections = Boolean(next.alwaysUseSarosSelectionColor);
      await cfg.update(
        'alwaysUseSarosSelectionColor',
        alwaysUseSarosColorForSelections,
        vscode.ConfigurationTarget.Global
      );
    }
    collabManager.setAppearance(
      localColorHex,
      highlightTintPercent,
      alwaysUseSarosColorForSelections,
      showContributionHighlights
    );
    treeProvider.updateLocalAppearance(localColorHex, localNickname);
    chatProvider.refreshAllTabs();
    if (client.isRunning()) {
      await client.setPreferences(buildPreferencesPayload(next.forceIbb));
    }
  };

  // Register views
  context.subscriptions.push(
    client,
    collabManager,
    treeProvider,
    fileDecorationProvider,
    vscode.window.registerFileDecorationProvider(fileDecorationProvider),
    vscode.window.registerTreeDataProvider('saros.sessionContactsView', treeProvider),
    vscode.window.registerWebviewViewProvider(ChatViewProvider.viewType, chatProvider)
  );

  const updateFollowStatusBar = (
    session: SessionInfo | null,
    overrideTarget?: string | null
  ): void => {
    const rawTarget = overrideTarget !== undefined ? overrideTarget : session?.followTargetJid;
    const targetBare = rawTarget ? rawTarget.split('/')[0].trim() : '';
    if (!session || !targetBare) {
      followStatusBar.hide();
      return;
    }
    const targetLower = targetBare.toLowerCase();
    const participant = session.participants.find(
      (p) =>
        !p.isLocal &&
        (p.bareJid.toLowerCase() === targetLower ||
          p.jid.split('/')[0].toLowerCase() === targetLower)
    );
    const displayName = participant
      ? formatDisplayName(
          participant.bareJid,
          participant.nickname ?? participant.displayName,
          false
        )
      : resolveDisplayName(targetBare);
    followStatusBar.text = `$(eye) Saros: Following ${displayName}`;
    followStatusBar.tooltip = `Click to stop following ${displayName}`;
    followStatusBar.show();
  };

  const applyFollowResult = (
    targetBare: string | null,
    labelName: string,
    hasActiveFile: boolean
  ): void => {
    treeProvider.setFollowTargetLocal(targetBare);
    collabManager.setFollowTarget(targetBare);
    updateFollowStatusBar(treeProvider.getSession(), targetBare);
    if (targetBare) {
      void vscode.window.showInformationMessage(
        hasActiveFile
          ? `Now following ${labelName}.`
          : `Now following ${labelName} (no shared file open yet).`
      );
    } else {
      void vscode.window.showInformationMessage(
        labelName ? `Stopped following ${labelName}.` : 'Stopped following.'
      );
    }
  };

  client.setOverwritePromptHandler(async (params) => {
    const choice = await vscode.window.showWarningMessage(
      'Saros: Overwrite Local File?',
      {
        modal: true,
        detail: `${params.senderName} wants to add '${params.projectName}/${params.relativePath}' to the Saros session.\n\nThis file already exists locally with different content and will be overwritten.`,
      },
      'Ok',
      'Ok & Backup'
    );
    return { action: choice === 'Ok' ? 'ok' : 'backup' };
  });

  // Wire LSP notifications
  context.subscriptions.push(
    client.onConnectionStateChanged.event(async (e) => {
      connectionState = e.state;
      void vscode.commands.executeCommand(
        'setContext',
        'saros.connected',
        e.state === 'CONNECTED' || e.state === 'CONNECTING'
      );
      if (e.jid) {
        localJid = e.jid;
      }
      treeProvider.setConnectionState(e.state, e.jid);
      if (e.state === 'CONNECTED') {
        const contacts = await client.listContacts().catch(() => []);
        treeProvider.setContacts(contacts);
        const session = (await client.getSession().catch(() => null)) ?? null;
        prevSessionId = session?.id ?? null;
        prevHostRemoteCount = session
          ? session.participants.filter((p) => !p.isLocal).length
          : 0;
        treeProvider.setSession(session);
        fileDecorationProvider.updateSession(session);
        collabManager.setSessionActive(Boolean(session));
        if (session) {
          collabManager.syncSessionFolders(session.sharedFolders.map((f) => f.path));
        }
        collabManager.setFollowTarget(session?.followTargetJid ?? null);
        updateFollowStatusBar(session);
        chatProvider.setSessionActive(Boolean(session));
        void vscode.commands.executeCommand('setContext', 'saros.inSession', Boolean(session));
        void vscode.commands.executeCommand('setContext', 'saros.isHost', Boolean(session?.isHost));
        void vscode.commands.executeCommand(
          'setContext',
          'saros.hasWriteAccess',
          Boolean(session?.hasWriteAccess)
        );
        if (session) {
          refreshResourceStates();
        } else {
          updateUnsharedProjectPathsContext();
          applyResourceStates(null);
        }
      } else if (e.state === 'NOT_CONNECTED') {
        prevSessionId = null;
        prevHostRemoteCount = 0;
        treeProvider.setContacts([]);
        treeProvider.setSession(null);
        fileDecorationProvider.updateSession(null);
        updateUnsharedProjectPathsContext();
        applyResourceStates(null);
        collabManager.setSessionActive(false);
        collabManager.setFollowTarget(null);
        updateFollowStatusBar(null);
        chatProvider.setSessionActive(false);
        void vscode.commands.executeCommand('setContext', 'saros.inSession', false);
        void vscode.commands.executeCommand('setContext', 'saros.isHost', false);
        void vscode.commands.executeCommand('setContext', 'saros.hasWriteAccess', false);
      } else if (e.state === 'ERROR' && e.error) {
        void vscode.window.showErrorMessage(`Saros connection error: ${e.error}`);
      }
    }),
    client.onContactsChanged.event((e) => {
      treeProvider.setContacts(e.contacts);
      updateFollowStatusBar(treeProvider.getSession());
      chatProvider.refreshAllTabs();
    }),
    client.onSubscriptionRequest.event(async (e) => {
      const fromName = resolveDisplayName(e.jid);
      const fromLabel = fromName !== e.jid ? `${fromName} (${e.jid})` : e.jid;
      const choice = await vscode.window.showInformationMessage(
        'Saros Contact Request',
        {
          modal: true,
          detail: `${fromLabel} wants to add you as a Saros contact.`,
        },
        'Accept',
        'Decline'
      );
      if (choice === 'Accept') {
        const nickname = await vscode.window.showInputBox({
          title: 'Accept Contact',
          prompt: `Optional nickname for ${e.jid}`,
          placeHolder: e.jid,
        });
        const res = await client.respondSubscription(e.jid, true, nickname?.trim() || undefined);
        if (!res.ok) {
          void vscode.window.showErrorMessage(
            `Failed to accept contact request: ${res.error ?? 'Unknown error'}`
          );
        }
      } else {
        await client.respondSubscription(e.jid, false).catch(() => undefined);
      }
    }),
    client.onIncomingFileTransfer.event(async (e) => {
      const fromName = resolveDisplayName(e.fromJid);
      const fromLabel = fromName !== e.fromJid ? `${fromName} (${e.fromJid})` : e.fromJid;
      const sizeKb = e.fileSize > 0 ? ` (${Math.max(1, Math.round(e.fileSize / 1024))} KB)` : '';
      const choice = await vscode.window.showInformationMessage(
        'Incoming Saros File Transfer',
        {
          modal: true,
          detail: `${fromLabel} wants to send you "${e.fileName}"${sizeKb}.`,
        },
        'Accept',
        'Decline'
      );
      if (choice !== 'Accept') {
        await client.respondFileTransfer(e.transferId, false);
        return;
      }
      const workspaceRoot = vscode.workspace.workspaceFolders?.[0]?.uri;
      const defaultUri = workspaceRoot
        ? vscode.Uri.joinPath(workspaceRoot, path.basename(e.fileName))
        : undefined;
      const dest = await vscode.window.showSaveDialog({
        title: `Save "${e.fileName}" from ${e.fromJid}`,
        defaultUri,
        saveLabel: 'Save File',
      });
      if (!dest) {
        await client.respondFileTransfer(e.transferId, false);
        return;
      }
      const res = await client.respondFileTransfer(e.transferId, true, dest.fsPath);
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `File transfer failed: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    client.onFileTransferStatus.event((e) => {
      const dir = e.direction === 'INCOMING' ? 'Received' : 'Sent';
      if (e.status === 'FAILED' || e.error) {
        void vscode.window.showErrorMessage(
          `File transfer "${e.fileName}" (${e.peerJid}) failed: ${e.error ?? e.status}`
        );
      } else if (e.status === 'COMPLETED' || e.status === 'DONE') {
        showInfoToast(
          `${dir} "${e.fileName}" ${e.direction === 'INCOMING' ? 'from' : 'to'} ${e.peerJid}${e.savePath ? ` (${e.savePath})` : ''}.`
        );
      }
    }),
    client.onColorChanged.event((e) => {
      if (e.isLocal) {
        localColorHex = normalizeHex(e.colorHex) ?? localColorHex;
        if (e.nickname !== undefined) {
          localNickname = e.nickname.trim();
        }
        collabManager.setAppearance(localColorHex, highlightTintPercent);
        treeProvider.updateLocalAppearance(localColorHex, localNickname);
      } else {
        collabManager.updateUserColor(e.jid, e.colorHex, e.nickname);
        treeProvider.updateUserColorOrNickname(e.jid, e.colorHex, e.nickname);
      }
      updateFollowStatusBar(treeProvider.getSession());
      chatProvider.refreshAllTabs();
    }),
    client.onSessionChanged.event((e) => {
      const session = e?.session ?? null;
      treeProvider.setSession(session);
      fileDecorationProvider.updateSession(session);
      collabManager.setSessionActive(Boolean(session));
      if (session) {
        collabManager.syncSessionFolders(session.sharedFolders.map((f) => f.path));
      }
      collabManager.setFollowTarget(session?.followTargetJid ?? null);
      updateFollowStatusBar(session);
      chatProvider.setSessionActive(Boolean(session));
      void vscode.commands.executeCommand('setContext', 'saros.inSession', Boolean(session));
      void vscode.commands.executeCommand('setContext', 'saros.isHost', Boolean(session?.isHost));
      void vscode.commands.executeCommand(
        'setContext',
        'saros.hasWriteAccess',
        Boolean(session?.hasWriteAccess)
      );
      if (!session) {
        prevSessionId = null;
        prevHostRemoteCount = 0;
        promptedBuildTools.clear();
        updateUnsharedProjectPathsContext();
        applyResourceStates(null);
      } else {
        const remoteCount = session.participants.filter((p) => !p.isLocal).length;
        const becameEmptyHosted =
          prevSessionId === session.id &&
          session.isHost &&
          prevHostRemoteCount > 0 &&
          remoteCount === 0;
        prevSessionId = session.id;
        prevHostRemoteCount = remoteCount;

        for (const p of session.participants) {
          if (!p.isLocal) {
            const fullName = p.disambiguationSuffix
              ? `${p.displayName} ${p.disambiguationSuffix}`
              : p.displayName;
            collabManager.updateUserColor(p.jid, p.colorHex, fullName);
          }
        }
        for (const folder of session.sharedFolders) {
          suggestBuildToolExtension(folder.path, folder.projectType);
        }
        refreshResourceStates();

        if (becameEmptyHosted) {
          const mode =
            vscode.workspace
              .getConfiguration('saros')
              .get<'prompt' | 'always' | 'never'>('autoStopEmptySession') ?? 'prompt';
          if (mode === 'always') {
            void client.leaveSession().catch(() => undefined);
          } else if (mode === 'prompt' && !emptySessionPromptOpen) {
            const sessionId = session.id;
            emptySessionPromptOpen = true;
            void vscode.window
              .showInformationMessage(
                'All remote participants have left the session. Leave the empty session?',
                { modal: true },
                'Leave Session',
                'Stay'
              )
              .then((choice) => {
                emptySessionPromptOpen = false;
                const current = treeProvider.getSession();
                const stillEmpty =
                  current?.id === sessionId &&
                  current.isHost &&
                  current.participants.filter((p) => !p.isLocal).length === 0;
                if (choice === 'Leave Session' && stillEmpty) {
                  void client.leaveSession().catch(() => undefined);
                }
              });
          }
        }
      }
      chatProvider.refreshAllTabs();
    }),
    vscode.workspace.onDidChangeWorkspaceFolders(() => {
      updateUnsharedProjectPathsContext();
    }),
    client.onResourceStatesChanged.event((states) => {
      applyResourceStates(states);
    }),
    vscode.workspace.onDidCreateFiles((e) => {
      if (!client.isRunning() || !treeProvider.getSession()) {
        return;
      }
      const uris = e.files.filter((u) => u.scheme === 'file').map((u) => u.toString());
      if (uris.length === 0) {
        return;
      }
      void client
        .notifyFilesCreated(uris)
        .then(() => refreshResourceStates())
        .catch(() => undefined);
    }),
    vscode.workspace.onDidDeleteFiles((e) => {
      if (!client.isRunning() || !treeProvider.getSession()) {
        return;
      }
      const uris = e.files.filter((u) => u.scheme === 'file').map((u) => u.toString());
      if (uris.length === 0) {
        return;
      }
      void client
        .notifyFilesDeleted(uris)
        .then(() => refreshResourceStates())
        .catch(() => undefined);
    }),
    vscode.workspace.onDidRenameFiles((e) => {
      if (!client.isRunning() || !treeProvider.getSession()) {
        return;
      }
      const entries = e.files
        .filter((f) => f.oldUri.scheme === 'file' && f.newUri.scheme === 'file')
        .map((f) => ({ oldUri: f.oldUri.toString(), newUri: f.newUri.toString() }));
      if (entries.length === 0) {
        return;
      }
      void client
        .notifyFilesRenamed(entries)
        .then(() => refreshResourceStates())
        .catch(() => undefined);
    }),
    client.onRemoteEditorActivity.event((e) => {
      if (e.action === 'DELETED' || e.action === 'FOLDER_DELETED' || e.action === 'EXCLUDED' || e.action === 'FOLDER_EXCLUDED') {
        fileDecorationProvider.updateRemoteEditorActivity('', e.uri, e.action);
        refreshResourceStates();
        return;
      }
      if (e.action === 'INCLUDED' || e.action === 'FOLDER_INCLUDED') {
        refreshResourceStates();
        return;
      }
      if (localJid && e.userJid.split('/')[0].toLowerCase() === localJid.split('/')[0].toLowerCase()) {
        return;
      }
      treeProvider.updateParticipantActiveFile(e.userJid, e.uri, e.action);
      fileDecorationProvider.updateRemoteEditorActivity(
        resolveDisplayName(e.userJid),
        e.uri,
        e.action
      );
    }),
    client.onIncomingInvite.event(async (e) => {
      const fromName = resolveDisplayName(e.peerJid);
      const fromLabel = fromName !== e.peerJid ? `${fromName} (${e.peerJid})` : e.peerJid;
      const detail = e.description
        ? `${fromLabel} invited you to join a Saros collaboration session.\n\n${e.description}`
        : `${fromLabel} invited you to join a Saros collaboration session.`;
      const choice = await vscode.window.showInformationMessage(
        'Saros Session Invitation',
        {
          modal: true,
          detail,
        },
        'Accept',
        'Decline'
      );
      if (choice === 'Accept') {
        const res = await client.acceptInvite(e.negotiationId);
        if (!res.ok) {
          void vscode.window.showErrorMessage(`Failed to accept invite: ${res.error ?? 'Unknown error'}`);
        }
      } else {
        // Covers both clicking 'Decline' and dismissing the notification via 'X'
        await client.declineInvite(e.negotiationId).catch(() => undefined);
      }
    }),
    client.onIncomingResources.event((e) => {
      const workspaceFolders = vscode.workspace.workspaceFolders ?? [];
      const rows = e.folders.map((folder) => {
        const target = resolveIncomingProjectTarget(folder.name, workspaceFolders);
        suggestBuildToolExtension(folder.suggestedPath, folder.projectType);
        return {
          id: folder.id,
          name: folder.name,
          projectType: folder.projectType,
          mode: target.mode,
          targetPath: target.targetPath ?? folder.suggestedPath ?? '',
          files: folder.files ?? [],
        };
      });

      IncomingResourcesPanel.show(
        e.peerJid,
        rows,
        async (mappings, filters) => {
          for (const folder of e.folders) {
            suggestBuildToolExtension(mappings[folder.id], folder.projectType);
          }
          const res = await client.acceptResources(e.negotiationId, mappings, filters);
          if (!res.ok) {
            void vscode.window.showErrorMessage(
              `Failed to accept resources: ${res.error ?? 'Unknown error'}`
            );
          }
        },
        async () => {
          const res = await client
            .declineResources(e.negotiationId)
            .catch(() => ({ ok: false, error: undefined }));
          if (res.ok) {
            showInfoToast(`Declined incoming projects from ${e.peerJid}.`);
          } else {
            void vscode.window.showWarningMessage(
              `Cancelled incoming projects from ${e.peerJid}${res.error ? `: ${res.error}` : '.'}`
            );
          }
        }
      );
    }),
    client.onPreSyncPrompt.event((e) => {
      PreSyncPanel.show(e, async (params) => {
        const res = await client
          .resolvePreSync(params)
          .catch((err) => ({ ok: false, error: String(err) }));
        if (!res.ok) {
          void vscode.window.showErrorMessage(
            `Pre-sync resolution failed: ${res.error ?? 'Unknown error'}`
          );
        } else if (params.action === 'CANCEL') {
          showInfoToast(`Cancelled synchronizing projects from ${e.peerJid}.`);
        }
      });
    }),
    client.onPreSyncMergePrompt.event((e) => {
      PreSyncMergePanel.show(e, (params) => client.preSyncMergeApply(params));
    }),
    client.onChatMessage.event((msg) => {
      chatProvider.appendMessage({
        threadId: msg.threadId,
        senderJid: msg.senderJid,
        senderName: msg.senderName,
        disambiguationSuffix: msg.disambiguationSuffix,
        colorHex: msg.colorHex,
        text: msg.text,
        timestamp: msg.timestamp,
        isSystem: msg.system,
      });
    }),
    vscode.workspace.onDidChangeConfiguration((e) => {
      if (e.affectsConfiguration('saros')) {
        const prevNick = localNickname;
        const prevColor = localColorHex;
        readConfigAppearance();
        if (client.isRunning()) {
          void client.setPreferences(buildPreferencesPayload()).catch(() => undefined);
        }
        if (prevNick !== localNickname || prevColor !== localColorHex) {
          treeProvider.updateLocalAppearance(localColorHex, localNickname);
          chatProvider.refreshAllTabs();
        }
      }
    })
  );

  // Register commands
  context.subscriptions.push(
    vscode.commands.registerCommand('saros.connectToggle', async () => {
      if (connectionState === 'CONNECTED' || connectionState === 'CONNECTING') {
        await client.disconnect();
      } else {
        await connectFlow();
      }
    }),
    vscode.commands.registerCommand('saros.connect', connectFlow),
    vscode.commands.registerCommand('saros.disconnect', async () => {
      if (client.isRunning()) {
        await client.disconnect();
      }
    }),
    vscode.commands.registerCommand('saros.addAccount', openAccountsPanel),
    vscode.commands.registerCommand('saros.manageAccounts', openAccountsPanel),
    vscode.commands.registerCommand('saros.accountDropdown', async () => {
      if (!(await ensureStarted())) {
        return;
      }
      const accounts = await client.listAccounts().catch(() => []);
      const localBare = localJid ? localJid.split('/')[0].toLowerCase() : '';
      const isActiveConn = connectionState === 'CONNECTED' || connectionState === 'CONNECTING';
      type AccountPick = vscode.QuickPickItem & {
        action?: 'connect' | 'manage' | 'disconnect';
        username?: string;
        domain?: string;
      };
      const items: AccountPick[] = accounts.map((acc) => {
        const bare = (acc.jid || `${acc.username}@${acc.domain}`).split('/')[0];
        const tags: string[] = [];
        if (isActiveConn && localBare && bare.toLowerCase() === localBare) {
          tags.push('connected');
        }
        if (acc.isDefault || acc.active) {
          tags.push('default');
        }
        return {
          label: `$(account) ${bare}`,
          description: tags.join(' • '),
          action: 'connect',
          username: acc.username,
          domain: acc.domain,
        };
      });
      if (items.length > 0) {
        items.push({ label: '', kind: vscode.QuickPickItemKind.Separator });
      }
      items.push({
        label: '$(account) Manage Accounts...',
        description: 'Shared ~/.saros/config.dat',
        action: 'manage',
      });
      if (isActiveConn) {
        items.push({
          label: '$(debug-disconnect) Disconnect',
          description: localBare || undefined,
          action: 'disconnect',
        });
      }
      const pick = await vscode.window.showQuickPick(items, {
        title: 'Saros Account',
        placeHolder: 'Switch account or manage accounts',
      });
      if (!pick || !pick.action) {
        return;
      }
      if (pick.action === 'manage') {
        await openAccountsPanel();
      } else if (pick.action === 'disconnect') {
        await client.disconnect();
      } else if (pick.action === 'connect' && pick.username && pick.domain) {
        const targetBare = `${pick.username}@${pick.domain}`.toLowerCase();
        if (isActiveConn && localBare !== targetBare) {
          await client.disconnect().catch(() => undefined);
        }
        const res = await client.connect({
          username: pick.username,
          domain: pick.domain,
        });
        if (!res.ok) {
          void vscode.window.showErrorMessage(
            `Saros connection failed: ${res.error ?? 'Unknown error'}`
          );
        }
      }
    }),
    vscode.commands.registerCommand('saros.addContact', async () => {
      if (!(await ensureStarted())) {
        return;
      }
      const jid = await vscode.window.showInputBox({
        title: 'Add Saros Contact',
        prompt: 'Enter contact JID (user@domain)',
        placeHolder: 'bob@example.org',
      });
      if (!jid) {
        return;
      }
      const nickname = await vscode.window.showInputBox({
        title: 'Contact Nickname (optional)',
        prompt: `Display nickname for ${jid}`,
      });
      const res = await client.addContact(jid.trim(), nickname?.trim() || undefined);
      if (!res.ok) {
        void vscode.window.showErrorMessage(`Could not add contact: ${res.error ?? 'Unknown error'}`);
      }
    }),
    vscode.commands.registerCommand('saros.changeColor', () => {
      ColorPickerPanel.createOrShow(
        {
          colorHex: localColorHex,
          tintPercent: highlightTintPercent,
          alwaysUseSarosSelectionColor: alwaysUseSarosColorForSelections,
        },
        async (settings) => {
          await applyLocalAppearance({
            colorHex: settings.colorHex,
            tintPercent: settings.tintPercent,
            alwaysUseSarosSelectionColor: settings.alwaysUseSarosSelectionColor,
          });
        }
      );
    }),
    vscode.commands.registerCommand('saros.changeNickname', async () => {
      const value = await vscode.window.showInputBox({
        title: 'Change Display Nickname',
        prompt: 'Leave empty to display as "Me"',
        value: localNickname,
        placeHolder: 'Me',
      });
      if (value === undefined) {
        return;
      }
      await applyLocalAppearance({ nickname: value });
    }),
    vscode.commands.registerCommand('saros.followToggle', async () => {
      if (!(await ensureStarted())) {
        return;
      }
      const session = treeProvider.getSession();
      if (!session) {
        void vscode.window.showInformationMessage('Start or join a Saros session first.');
        return;
      }
      if (session.followTargetJid) {
        const prevBare = session.followTargetJid.split('/')[0].trim();
        const prevName = resolveDisplayName(prevBare);
        const res = await client.follow(null);
        if (res.ok) {
          applyFollowResult(null, prevName, false);
        }
        return;
      }
      const remotes = session.participants.filter((p) => !p.isLocal);
      if (remotes.length === 0) {
        void vscode.window.showInformationMessage('No remote participants to follow.');
        return;
      }
      const target =
        remotes.length === 1
          ? remotes[0]
          : (
              await vscode.window.showQuickPick(
                remotes.map((p) => ({
                  label: formatDisplayName(p.bareJid, p.nickname ?? p.displayName, false),
                  description: p.bareJid,
                  participant: p,
                })),
                { title: 'Select participant to follow' }
              )
            )?.participant;
      if (target) {
        const targetBare = (target.bareJid || target.jid.split('/')[0]).trim();
        const targetName = formatDisplayName(
          targetBare,
          target.nickname ?? target.displayName,
          false
        );
        const res = await client.follow(targetBare);
        if (res.ok) {
          applyFollowResult(res.followTargetJid ?? targetBare, targetName, Boolean(target.activeFile));
        }
      }
    }),
    vscode.commands.registerCommand('saros.followUser', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'participant' || node.participant.isLocal || !(await ensureStarted())) {
        return;
      }
      const p = node.participant;
      const pBare = (p.bareJid || p.jid.split('/')[0]).trim();
      const pName = formatDisplayName(pBare, p.nickname ?? p.displayName, false);
      const session = treeProvider.getSession();
      const curFollowLower = (session?.followTargetJid ?? '').split('/')[0].trim().toLowerCase();
      const alreadyFollowed = Boolean(p.isFollowed || (curFollowLower && curFollowLower === pBare.toLowerCase()));
      const res = await client.follow(alreadyFollowed ? null : pBare);
      if (res.ok) {
        applyFollowResult(
          alreadyFollowed ? null : (res.followTargetJid ?? pBare),
          pName,
          Boolean(p.activeFile)
        );
      }
    }),
    vscode.commands.registerCommand('saros.unfollowUser', async (node?: SarosTreeNode) => {
      if (!(await ensureStarted())) {
        return;
      }
      const session = treeProvider.getSession();
      const rawTarget =
        node?.kind === 'participant'
          ? (node.participant.bareJid || node.participant.jid)
          : (session?.followTargetJid ?? '');
      const prevName = rawTarget ? resolveDisplayName(rawTarget.split('/')[0].trim()) : '';
      const res = await client.follow(null);
      if (res.ok) {
        applyFollowResult(null, prevName, false);
      }
    }),
    vscode.commands.registerCommand('saros.consistencyCheck', () => {
      const session = treeProvider.getSession();
      if (!session) {
        void vscode.window.showInformationMessage('Start or join a Saros session to check consistency.');
        return;
      }
      void vscode.window.showInformationMessage(
        'Saros consistency checks run automatically via the Language Server.'
      );
    }),
    vscode.commands.registerCommand('saros.leaveSession', async () => {
      if (!client.isRunning() || !treeProvider.getSession()) {
        return;
      }
      await client.leaveSession();
    }),
    vscode.commands.registerCommand('saros.openSettings', () => {
      void vscode.commands.executeCommand('workbench.action.openSettings', 'saros.');
    }),
    vscode.commands.registerCommand('saros.chooseCustomSound', async () => {
      const cfg = vscode.workspace.getConfiguration('saros');
      const soundEvents: Array<{
        label: string;
        event: string;
        configKey: string;
      }> = [
        { label: 'Message Sent', event: 'messageSent', configKey: 'sound.file.messageSent' },
        {
          label: 'Message Received',
          event: 'messageReceived',
          configKey: 'sound.file.messageReceived',
        },
        { label: 'Contact Online', event: 'contactOnline', configKey: 'sound.file.contactOnline' },
        {
          label: 'Contact Offline',
          event: 'contactOffline',
          configKey: 'sound.file.contactOffline',
        },
      ];
      const eventPick = await vscode.window.showQuickPick(
        soundEvents.map((item) => {
          const current = (cfg.get<string>(item.configKey) ?? '').trim();
          return {
            label: item.label,
            description: current ? path.basename(current) : 'Default',
            detail: current || 'Built-in Saros sound',
            item,
          };
        }),
        {
          title: 'Choose Custom Sound',
          placeHolder: 'Select the notification event to configure',
        }
      );
      if (!eventPick) {
        return;
      }
      const chosen = eventPick.item;
      const currentPath = (cfg.get<string>(chosen.configKey) ?? '').trim();
      const actionPick = await vscode.window.showQuickPick(
        [
          {
            label: '$(folder-opened) Choose Audio File…',
            description: 'Select a .wav, .aiff, or .au file',
            action: 'choose' as const,
          },
          {
            label: '$(play) Preview Current Sound',
            description: currentPath ? path.basename(currentPath) : 'Default',
            action: 'preview' as const,
          },
          {
            label: '$(discard) Reset to Built-in Default',
            description: currentPath ? `Clear ${path.basename(currentPath)}` : 'Already default',
            action: 'reset' as const,
          },
        ],
        {
          title: `Custom Sound: ${chosen.label}`,
          placeHolder: 'Choose an action',
        }
      );
      if (!actionPick) {
        return;
      }
      if (actionPick.action === 'reset') {
        await cfg.update(chosen.configKey, '', vscode.ConfigurationTarget.Global);
        showInfoToast(`Reset "${chosen.label}" sound to built-in default.`);
        return;
      }
      if (actionPick.action === 'preview') {
        if (!(await ensureStarted())) {
          return;
        }
        const res = await client.previewSound(chosen.event, currentPath);
        if (!res.ok) {
          void vscode.window.showErrorMessage(
            `Could not preview sound: ${res.error ?? 'Unknown error'}`
          );
        }
        return;
      }
      const pickedFiles = await vscode.window.showOpenDialog({
        canSelectFiles: true,
        canSelectFolders: false,
        canSelectMany: false,
        filters: {
          'Audio Files': ['wav', 'aiff', 'au'],
          'All Files': ['*'],
        },
        openLabel: `Use for ${chosen.label}`,
        title: `Select audio file for "${chosen.label}"`,
      });
      if (!pickedFiles || pickedFiles.length === 0) {
        return;
      }
      const filePath = pickedFiles[0].fsPath;
      await cfg.update(chosen.configKey, filePath, vscode.ConfigurationTarget.Global);
      if (!(await ensureStarted())) {
        return;
      }
      const res = await client.previewSound(chosen.event, filePath);
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Saved "${path.basename(filePath)}", but preview failed: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    vscode.commands.registerCommand('saros.inviteToSession', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'contact' || !(await ensureStarted())) {
        return;
      }
      const session = treeProvider.getSession();
      if (!session) {
        void vscode.window.showWarningMessage('Start a Saros session first.');
        return;
      }
      if (!session.isHost) {
        void vscode.window.showWarningMessage('Only the session host can invite participants.');
        return;
      }
      const targetBareLower = node.contact.bareJid.split('/')[0].trim().toLowerCase();
      const alreadyInSession = session.participants.some(
        (p) => (p.bareJid || p.jid.split('/')[0]).trim().toLowerCase() === targetBareLower
      );
      if (alreadyInSession) {
        showInfoToast(`${node.contact.displayName} is already in the current session.`);
        return;
      }
      const res = await client.invite([node.contact.bareJid]);
      if (!res.ok) {
        void vscode.window.showErrorMessage(`Invite failed: ${res.error ?? 'Unknown error'}`);
      } else {
        showInfoToast(`Invited ${node.contact.displayName} to the current session.`);
      }
    }),
    vscode.commands.registerCommand('saros.shareFolder', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'contact' || !(await ensureStarted())) {
        return;
      }
      if (treeProvider.getSession()) {
        await vscode.commands.executeCommand('saros.inviteToSession', node);
        return;
      }
      const folders = vscode.workspace.workspaceFolders ?? [];
      if (folders.length === 0) {
        void vscode.window.showWarningMessage('Open a workspace folder before sharing.');
        return;
      }
      const candidates = listShareableProjects(folders);
      let selected: ShareableProject[];
      if (candidates.length <= 1) {
        selected = candidates;
      } else {
        const picked = await vscode.window.showQuickPick(
          candidates.map((proj) => ({
            label: `${proj.isWorkspaceRoot ? '$(root-folder)' : '$(project)'} ${proj.name}`,
            description: proj.path,
            detail: proj.isWorkspaceRoot
              ? 'Open workspace folder'
              : proj.isStandaloneProject
              ? 'Project inside workspace'
              : 'Folder inside workspace',
            proj,
          })),
          {
            canPickMany: true,
            matchOnDescription: true,
            title: `Share project(s) with ${node.contact.displayName}`,
            placeHolder: 'Select one or more projects to share',
          }
        );
        if (!picked || picked.length === 0) {
          return;
        }
        selected = picked.map((item) => item.proj);
      }
      if (selected.length === 0) {
        return;
      }

      if (selected.length === 1) {
        const proj = selected[0];
        const tree = await client.getShareTree(proj.path);
        SharePickerPanel.show(
          proj.path,
          node.contact.bareJid,
          tree,
          async (excludedPaths, includedPaths) => {
            let startedSessionHere = false;
            try {
              await client.setShareFilter(proj.path, excludedPaths, includedPaths, true);
              if (!treeProvider.getSession()) {
                await client.startSession(proj.name);
                startedSessionHere = true;
              }
              await client.addFolder(proj.path, proj.name, excludedPaths, includedPaths, true);
              const res = await client.invite([node.contact.bareJid], proj.path);
              if (!res.ok) {
                if (startedSessionHere) {
                  await client.leaveSession().catch(() => undefined);
                }
                void vscode.window.showErrorMessage(`Invite failed: ${res.error ?? 'Unknown error'}`);
              } else {
                showInfoToast(`Invited ${node.contact.displayName} to ${proj.name}.`);
              }
            } catch (err) {
              if (startedSessionHere) {
                await client.leaveSession().catch(() => undefined);
              }
              void vscode.window.showErrorMessage(`Share failed: ${String(err)}`);
            }
          }
        );
        return;
      }

      let startedSessionHere = false;
      try {
        if (!treeProvider.getSession()) {
          await client.startSession(selected[0].name);
          startedSessionHere = true;
        }
        for (const proj of selected) {
          await client.addFolder(proj.path, proj.name);
        }
        const res = await client.invite([node.contact.bareJid]);
        if (!res.ok) {
          if (startedSessionHere) {
            await client.leaveSession().catch(() => undefined);
          }
          void vscode.window.showErrorMessage(`Invite failed: ${res.error ?? 'Unknown error'}`);
        } else {
          const names = selected.map((p) => p.name).join(', ');
          showInfoToast(
            `Invited ${node.contact.displayName} to ${selected.length} projects (${names}).`
          );
        }
      } catch (err) {
        if (startedSessionHere) {
          await client.leaveSession().catch(() => undefined);
        }
        void vscode.window.showErrorMessage(`Share failed: ${String(err)}`);
      }
    }),
    vscode.commands.registerCommand('saros.openChat', async (node?: SarosTreeNode) => {
      if (!(await ensureStarted())) {
        return;
      }
      const jid =
        node?.kind === 'contact'
          ? node.contact.bareJid
          : node?.kind === 'participant' && !node.participant.isLocal
          ? node.participant.bareJid
          : undefined;
      if (!jid) {
        return;
      }
      const res = await client.openDirectChat(jid);
      chatProvider.ensureTab(res.threadId, resolveDisplayName(jid), true);
      chatProvider.setHistory(
        res.threadId,
        res.messages.map((m) => ({
          threadId: m.threadId,
          senderJid: m.senderJid,
          senderName: m.senderName,
          disambiguationSuffix: m.disambiguationSuffix,
          colorHex: m.colorHex,
          text: m.text,
          timestamp: m.timestamp,
          isSystem: m.system,
        }))
      );
    }),
    vscode.commands.registerCommand('saros.requestSubscription', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'contact' || !(await ensureStarted())) {
        return;
      }
      const res = await client.requestSubscription(node.contact.bareJid);
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not send contact request to ${node.contact.bareJid}: ${res.error ?? 'Unknown error'}`
        );
      } else {
        showInfoToast(`Sent contact request to ${node.contact.displayName}.`);
      }
    }),
    vscode.commands.registerCommand('saros.sendFile', async (node?: SarosTreeNode) => {
      if (!(await ensureStarted())) {
        return;
      }
      const jid =
        node?.kind === 'contact'
          ? node.contact.bareJid
          : node?.kind === 'participant' && !node.participant.isLocal
          ? node.participant.bareJid
          : undefined;
      if (!jid) {
        return;
      }
      const picked = await vscode.window.showOpenDialog({
        canSelectFiles: true,
        canSelectFolders: false,
        canSelectMany: false,
        openLabel: `Send to ${resolveDisplayName(jid)}`,
        title: `Select file to send to ${resolveDisplayName(jid)}`,
      });
      if (!picked || picked.length === 0) {
        return;
      }
      const res = await client.sendFile(jid, picked[0].fsPath);
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Failed to send file: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    vscode.commands.registerCommand(
      'saros.jumpToUser',
      async (target?: SarosTreeNode | ParticipantInfo) => {
        const participant =
          target && 'kind' in target
            ? target.kind === 'participant'
              ? target.participant
              : undefined
            : target;
        if (!participant || participant.isLocal || !(await ensureStarted())) {
          return;
        }
        const res = await client.jumpToUser(participant.jid);
        if (!res.ok || !res.uri) {
          void vscode.window.showInformationMessage(
            res.error ?? `${participant.displayName} does not have a shared file open.`
          );
          return;
        }
        try {
          const doc = await vscode.workspace.openTextDocument(vscode.Uri.parse(res.uri));
          const editor = await vscode.window.showTextDocument(doc);
          const pos = new vscode.Position(Math.max(0, res.line ?? 0), Math.max(0, res.column ?? 0));
          editor.selection = new vscode.Selection(pos, pos);
          editor.revealRange(
            new vscode.Range(pos, pos),
            vscode.TextEditorRevealType.InCenterIfOutsideViewport
          );
        } catch {
          void vscode.window.showWarningMessage(`Could not open ${res.uri}`);
        }
      }
    ),
    vscode.commands.registerCommand('saros.grantWriteAccess', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'participant' || node.participant.isLocal || !(await ensureStarted())) {
        return;
      }
      const res = await client.changePermission(node.participant.jid, 'WRITE_ACCESS');
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not grant write access: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    vscode.commands.registerCommand('saros.restrictReadOnly', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'participant' || node.participant.isLocal || !(await ensureStarted())) {
        return;
      }
      const res = await client.changePermission(node.participant.jid, 'READONLY_ACCESS');
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not restrict to read-only: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    vscode.commands.registerCommand('saros.kickUser', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'participant' || node.participant.isLocal || !(await ensureStarted())) {
        return;
      }
      const confirm = await vscode.window.showWarningMessage(
        `Remove ${node.participant.displayName} from the session?`,
        { modal: true },
        'Remove'
      );
      if (confirm !== 'Remove') {
        return;
      }
      const res = await client.kickUser(node.participant.jid);
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not remove participant: ${res.error ?? 'Unknown error'}`
        );
      }
    }),
    vscode.commands.registerCommand('saros.renameContact', async (node?: SarosTreeNode) => {
      if (!node || !(await ensureStarted())) {
        return;
      }
      const bareJid =
        node.kind === 'contact'
          ? node.contact.bareJid
          : node.kind === 'participant' && !node.participant.isLocal
          ? node.participant.bareJid
          : undefined;
      const currentNick =
        node.kind === 'contact'
          ? node.contact.nickname ?? ''
          : node.kind === 'participant'
          ? node.participant.nickname ?? ''
          : '';
      if (!bareJid) {
        return;
      }
      const next = await vscode.window.showInputBox({
        title: `Change Nickname for ${bareJid}`,
        value: currentNick,
        placeHolder: bareJid,
      });
      if (next === undefined) {
        return;
      }
      await client.renameContact(bareJid, next.trim());
    }),
    vscode.commands.registerCommand('saros.removeContact', async (node?: SarosTreeNode) => {
      if (!node || node.kind !== 'contact' || !(await ensureStarted())) {
        return;
      }
      const confirm = await vscode.window.showWarningMessage(
        `Remove contact ${node.contact.displayName} (${node.contact.bareJid})?`,
        { modal: true },
        'Remove'
      );
      if (confirm === 'Remove') {
        const res = await client.removeContact(node.contact.bareJid);
        if (!res.ok) {
          void vscode.window.showErrorMessage(
            `Could not remove contact: ${res.error ?? 'Unknown error'}`
          );
        }
      }
    }),
    vscode.commands.registerCommand('saros.openSharedFolder', (folder?: SharedFolderInfo) => {
      if (folder?.path) {
        void vscode.commands.executeCommand('revealInExplorer', vscode.Uri.file(folder.path));
      }
    }),
    vscode.commands.registerCommand('saros.openSharedFile', async (uri?: string) => {
      if (!uri) {
        return;
      }
      try {
        const doc = await vscode.workspace.openTextDocument(vscode.Uri.parse(uri));
        await vscode.window.showTextDocument(doc);
      } catch {
        void vscode.window.showWarningMessage(`Could not open ${uri}`);
      }
    }),
    vscode.commands.registerCommand('saros.addProjectToSession', async (resourceArg?: ResourceArg) => {
      if (!(await ensureStarted())) {
        return;
      }
      const session = treeProvider.getSession();
      if (!session) {
        void vscode.window.showWarningMessage('Start a Saros session first.');
        return;
      }
      let targetUri = extractResourceUri(resourceArg);
      let folderPath: string | undefined;
      if (targetUri && targetUri.scheme === 'file') {
        folderPath = targetUri.fsPath;
      } else {
        const unshared = getUnsharedShareableProjects();
        if (unshared.length === 0) {
          void vscode.window.showInformationMessage('No unshared workspace projects available to add.');
          return;
        }
        const picked = await vscode.window.showQuickPick(
          unshared.map((proj) => ({
            label: `${proj.isWorkspaceRoot ? '$(root-folder)' : '$(project)'} ${proj.name}`,
            description: proj.path,
            detail: proj.isWorkspaceRoot
              ? 'Open workspace folder'
              : proj.isStandaloneProject
              ? 'Project inside workspace'
              : 'Folder inside workspace',
            proj,
          })),
          {
            matchOnDescription: true,
            title: 'Add Project to Session',
            placeHolder: 'Select an unshared project to add to the current session',
          }
        );
        if (!picked) {
          return;
        }
        folderPath = picked.proj.path;
      }
      if (session.sharedFolders.some((sf) => pathsOverlap(folderPath!, sf.path))) {
        void vscode.window.showWarningMessage(
          `${path.basename(folderPath)} is already shared or overlaps a shared folder.`
        );
        return;
      }
      const tree = await client.getShareTree(folderPath);
      const chosenFolder = folderPath;
      SharePickerPanel.show(
        chosenFolder,
        '',
        tree,
        async (excludedPaths, includedPaths) => {
          try {
            const projName = path.basename(chosenFolder);
            await client.setShareFilter(chosenFolder, excludedPaths, includedPaths, true);
            await client.addFolder(chosenFolder, projName, excludedPaths, includedPaths, true);
            refreshResourceStates();
            showInfoToast(`Added ${projName} to the Saros session.`);
          } catch (err) {
            void vscode.window.showErrorMessage(`Could not add project to session: ${String(err)}`);
          }
        },
        { mode: 'addToSession' }
      );
    }),
    vscode.commands.registerCommand('saros.includeResource', async (resourceArg?: ResourceArg) => {
      const target =
        extractResourceUri(resourceArg) ?? vscode.window.activeTextEditor?.document.uri;
      if (!target || target.scheme !== 'file' || !(await ensureStarted())) {
        return;
      }
      const res = await client.includeResource(target.toString());
      refreshResourceStates();
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not add to session: ${res.error ?? 'Unknown error'}`
        );
      } else {
        collabManager.resyncOpenDocument(target);
        showInfoToast(`Added ${path.basename(target.fsPath)} to Saros session.`);
      }
    }),
    vscode.commands.registerCommand('saros.excludeResource', async (resourceArg?: ResourceArg) => {
      const target =
        extractResourceUri(resourceArg) ?? vscode.window.activeTextEditor?.document.uri;
      if (!target || target.scheme !== 'file' || !(await ensureStarted())) {
        return;
      }
      const res = await client.excludeResource(target.toString());
      refreshResourceStates();
      if (!res.ok) {
        void vscode.window.showErrorMessage(
          `Could not remove from session: ${res.error ?? 'Unknown error'}`
        );
      } else {
        collabManager.markResourceExcluded(target);
        showInfoToast(`Removed ${path.basename(target.fsPath)} from Saros session.`);
      }
    })
  );

  // One-time non-blocking recommendation for Java tooling extensions
  if (
    !vscode.extensions.getExtension(JAVA_PACK_EXTENSION_ID) &&
    !vscode.extensions.getExtension(JAVA_DEPENDENCY_EXTENSION_ID) &&
    !context.globalState.get<boolean>(JAVA_PACK_PROMPT_DISMISSED_KEY)
  ) {
    void vscode.window
      .showInformationMessage(
        "For full Java project support with Saros, install 'Extension Pack for Java' (recommended) or 'Project Manager for Java'?",
        'Install Extension Pack',
        'Install Project Manager',
        "Don't Ask Again"
      )
      .then((choice) => {
        if (choice === 'Install Extension Pack') {
          void vscode.commands.executeCommand(
            'workbench.extensions.installExtension',
            JAVA_PACK_EXTENSION_ID
          );
        } else if (choice === 'Install Project Manager') {
          void vscode.commands.executeCommand(
            'workbench.extensions.installExtension',
            JAVA_DEPENDENCY_EXTENSION_ID
          );
        } else if (choice === "Don't Ask Again") {
          void context.globalState.update(JAVA_PACK_PROMPT_DISMISSED_KEY, true);
        }
      });
  }

  // Auto-connect on startup if enabled
  if (vscode.workspace.getConfiguration('saros').get<boolean>('autoConnect')) {
    void (async () => {
      if (!(await ensureStarted())) {
        return;
      }
      try {
        await client.connect();
      } catch {
        // Silently no-op when no default account or server unreachable
      }
    })();
  }
}

export async function deactivate(): Promise<void> {
  const mgr = activeCollabManager;
  const cli = activeClient;
  activeCollabManager = undefined;
  activeClient = undefined;
  await Promise.allSettled([mgr?.restoreSelectionColorOnDeactivate(), cli?.stop()]);
}
