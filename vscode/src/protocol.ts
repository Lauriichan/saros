/**
 * TypeScript definitions matching the exact `saros/*` JSON-RPC protocol
 * exposed by `saros.lsp` (LSP4J 0.24.0, LSP 3.17).
 */

export interface LspPosition {
  line: number;
  character: number;
}

export interface LspRange {
  start: LspPosition;
  end: LspPosition;
}

export type ConnectionState =
  | 'NOT_CONNECTED'
  | 'CONNECTING'
  | 'CONNECTED'
  | 'DISCONNECTING'
  | 'ERROR';

export interface AccountInfo {
  id: string;
  username: string;
  domain: string;
  server?: string;
  port: number;
  useTls: boolean;
  useTLS?: boolean;
  useSasl: boolean;
  useSASL?: boolean;
  active: boolean;
  isDefault?: boolean;
  jid: string;
}

export interface OkResponse {
  ok: boolean;
  error?: string;
}

export interface JumpToUserResponse {
  ok: boolean;
  uri?: string;
  line?: number;
  column?: number;
  error?: string;
}

export interface ContactInfo {
  jid: string;
  bareJid: string;
  nickname?: string;
  displayName: string;
  status: 'ONLINE' | 'OFFLINE' | 'AWAY' | 'BUSY';
  sarosSupported: boolean;
  subscription: 'BOTH' | 'TO' | 'FROM' | 'NONE';
  subscriptionStatus?: 'subscribed' | 'pending' | 'canceled';
  disambiguationSuffix?: string;
  group?: string;
}

export interface PreferencesInfo {
  localNickname: string;
  favoriteColorHex: string;
  highlightTintPercent: number;
  forceIbb: boolean;
  instantSessionStartPreferred?: boolean;
  autoStopEmptySession?: 'prompt' | 'always' | 'never';
  showContributionHighlights?: boolean;
  enableNotifications?: boolean;
  soundEnabled?: boolean;
  soundOnMessageSent?: boolean;
  soundOnMessageReceived?: boolean;
  soundOnContactOnline?: boolean;
  soundOnContactOffline?: boolean;
  soundFileMessageSent?: string;
  soundFileMessageReceived?: string;
  soundFileContactOnline?: string;
  soundFileContactOffline?: string;
}

export interface ParticipantInfo {
  jid: string;
  bareJid: string;
  displayName: string;
  nickname?: string;
  disambiguationSuffix?: string;
  colorHex: string;
  isLocal: boolean;
  isHost: boolean;
  isFollowed: boolean;
  permission?: 'WRITE_ACCESS' | 'READONLY_ACCESS';
  activeFile?: string | null;
  activeFileRelative?: string | null;
  hasNonSharedFileOpen?: boolean;
}

export type ProjectType = 'GRADLE' | 'MAVEN' | 'JAVA' | 'GENERIC';

export interface SharedFolderInfo {
  id: string;
  name: string;
  path: string;
  projectType?: ProjectType;
}

export interface SessionInfo {
  id: string;
  hostJid: string;
  isHost: boolean;
  localJid: string;
  localDisplayName: string;
  participants: ParticipantInfo[];
  sharedFolders: SharedFolderInfo[];
  followTargetJid?: string | null;
}

export interface ShareTreeNode {
  path: string;
  relativePath: string;
  name: string;
  isDirectory: boolean;
  excluded: boolean;
  gitIgnored: boolean;
  sarosIgnored: boolean;
  children?: ShareTreeNode[];
}

export interface ChatMessageInfo {
  threadId: string;
  senderJid: string;
  senderName: string;
  disambiguationSuffix?: string;
  colorHex: string;
  text: string;
  timestamp: number;
  system: boolean;
}

// Notification payloads
export interface ConnectionStateChangedEvent {
  state: ConnectionState;
  jid?: string;
  error?: string;
}

export interface ContactsChangedEvent {
  contacts: ContactInfo[];
}

export interface SubscriptionRequestEvent {
  jid: string;
}

export interface ColorChangedEvent {
  jid: string;
  colorHex: string;
  nickname?: string;
  isLocal: boolean;
}

export interface SessionChangedEvent {
  session: SessionInfo | null;
}

export interface IncomingInviteEvent {
  negotiationId: string;
  peerJid: string;
  description?: string;
}

export interface SelectionFilterParams {
  included: string[];
  excluded: string[];
  excludeUnlistedRootFiles?: boolean;
}

export interface IncomingResourcesEvent {
  negotiationId: string;
  peerJid: string;
  folders: Array<{
    id: string;
    name: string;
    suggestedPath?: string;
    projectType?: ProjectType;
    files?: string[];
  }>;
}

export interface IncomingFileTransferEvent {
  transferId: string;
  fromJid: string;
  fileName: string;
  fileSize: number;
}

export interface FileTransferStatusEvent {
  transferId: string;
  direction: 'INCOMING' | 'OUTGOING';
  peerJid: string;
  fileName: string;
  status: string;
  savePath?: string;
  error?: string;
}

export interface ResourceStatesEvent {
  sharedPaths: string[];
  excludedPaths: string[];
  configPaths: string[];
}

export interface RemoteEditEvent {
  uri: string;
  userJid: string;
  colorHex: string;
  range: LspRange;
  text: string;
  replacedText: string;
}

export interface RemoteSelectionEvent {
  uri: string;
  userJid: string;
  displayName: string;
  colorHex: string;
  range: LspRange;
}

export interface RemoteViewportEvent {
  uri: string;
  userJid: string;
  startLine: number;
  endLine: number;
  follow: boolean;
}

export interface RemoteEditorActivityEvent {
  userJid: string;
  uri: string | null;
  action: 'OPENED' | 'ACTIVATED' | 'CLOSED';
  follow: boolean;
}
