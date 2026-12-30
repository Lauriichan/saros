import * as path from 'path';
import * as vscode from 'vscode';
import {
  ConnectionState,
  ContactInfo,
  ParticipantInfo,
  SessionInfo,
  SharedFolderInfo,
} from '../protocol';
import { colorDotSvgUri, participantAvatarSvgUri } from '../util/color';
import { formatDisplayName } from '../util/timestamp';

export type SarosTreeNode =
  | { kind: 'status-header' }
  | { kind: 'session-root'; session: SessionInfo }
  | { kind: 'shared-roots-group'; folders: SharedFolderInfo[] }
  | { kind: 'shared-folder'; folder: SharedFolderInfo }
  | { kind: 'participant'; participant: ParticipantInfo }
  | { kind: 'active-file'; uri: string; label: string; participant: ParticipantInfo }
  | { kind: 'non-shared-file' }
  | { kind: 'contacts-group'; contacts: ContactInfo[] }
  | { kind: 'contact'; contact: ContactInfo }
  | { kind: 'empty-hint'; label: string };

export class SessionContactsProvider
  implements vscode.TreeDataProvider<SarosTreeNode>, vscode.Disposable
{
  private readonly onDidChangeEmitter = new vscode.EventEmitter<SarosTreeNode | undefined | void>();
  public readonly onDidChangeTreeData = this.onDidChangeEmitter.event;

  private connectionState: ConnectionState = 'NOT_CONNECTED';
  private localJid = '';
  private session: SessionInfo | null = null;
  private contacts: ContactInfo[] = [];

  constructor(private readonly extensionUri: vscode.Uri) {}

  private iconUri(fileName: string): vscode.Uri {
    return vscode.Uri.joinPath(this.extensionUri, 'media', 'icons', fileName);
  }

  public setConnectionState(state: ConnectionState, jid?: string): void {
    this.connectionState = state;
    if (jid !== undefined) {
      this.localJid = jid;
    }
    this.refresh();
  }

  public setSession(session: SessionInfo | null | undefined): void {
    this.session = session ?? null;
    this.refresh();
  }

  public getSession(): SessionInfo | null {
    return this.session;
  }

  public setContacts(contacts: ContactInfo[]): void {
    this.contacts = contacts;
    this.refresh();
  }

  public getContacts(): ContactInfo[] {
    return this.contacts;
  }

  public getVisibleContacts(): ContactInfo[] {
    const participantBareJids = new Set(
      (this.session?.participants ?? []).map((p) =>
        (p.bareJid || p.jid.split('/')[0]).trim().toLowerCase()
      )
    );
    return this.contacts.filter((c) => {
      const bare = (c.bareJid || c.jid.split('/')[0]).trim().toLowerCase();
      return !participantBareJids.has(bare);
    });
  }

  public updateLocalAppearance(colorHex: string, nickname: string): void {
    const trimmed = nickname.trim();
    if (this.session) {
      this.session.localDisplayName = formatDisplayName(this.localJid, trimmed, true);
      for (const p of this.session.participants) {
        if (p.isLocal) {
          p.colorHex = colorHex;
          p.nickname = trimmed;
          p.displayName = formatDisplayName(p.bareJid, trimmed, true);
        }
      }
    }
    this.refresh();
  }

  public updateUserColorOrNickname(jid: string, colorHex: string, nickname?: string): void {
    const bareLower = jid.split('/')[0].toLowerCase();
    const jidLower = jid.toLowerCase();
    if (this.session) {
      for (const p of this.session.participants) {
        if (p.bareJid.toLowerCase() === bareLower || p.jid.toLowerCase() === jidLower) {
          p.colorHex = colorHex;
          if (nickname !== undefined) {
            const trimmed = nickname.trim();
            p.nickname = trimmed;
            p.displayName = formatDisplayName(p.bareJid, trimmed, p.isLocal);
            if (p.isLocal) {
              this.session.localDisplayName = p.displayName;
            }
          }
        }
      }
    }
    if (nickname !== undefined) {
      const trimmed = nickname.trim();
      for (const c of this.contacts) {
        if (c.bareJid.toLowerCase() === bareLower || c.jid.toLowerCase() === jidLower) {
          c.nickname = trimmed;
          c.displayName = formatDisplayName(c.bareJid, trimmed, false);
        }
      }
    }
    this.refresh();
  }

  public updateParticipantActiveFile(
    userJid: string,
    uri: string | null,
    action: 'OPENED' | 'ACTIVATED' | 'CLOSED'
  ): void {
    if (!this.session) {
      return;
    }
    const bareLower = userJid.split('/')[0].trim().toLowerCase();
    const participant = this.session.participants.find(
      (p) => !p.isLocal && (p.bareJid.toLowerCase() === bareLower || p.jid.split('/')[0].toLowerCase() === bareLower)
    );
    if (!participant) {
      return;
    }
    if (action === 'CLOSED') {
      if (!uri || !participant.activeFile || participant.activeFile === uri) {
        participant.activeFile = null;
        participant.activeFileRelative = null;
        participant.hasNonSharedFileOpen = true;
        this.refresh();
      }
      return;
    }
    if (!uri) {
      participant.activeFile = null;
      participant.activeFileRelative = null;
      participant.hasNonSharedFileOpen = true;
      this.refresh();
      return;
    }
    participant.activeFile = uri;
    participant.hasNonSharedFileOpen = false;
    try {
      const parsed = vscode.Uri.parse(uri);
      const fsPath = parsed.scheme === 'file' ? parsed.fsPath : uri;
      let rel = path.basename(fsPath);
      for (const folder of this.session.sharedFolders) {
        const folderNorm = path.normalize(folder.path);
        const fileNorm = path.normalize(fsPath);
        const cmpFolder = process.platform === 'win32' ? folderNorm.toLowerCase() : folderNorm;
        const cmpFile = process.platform === 'win32' ? fileNorm.toLowerCase() : fileNorm;
        const sep = process.platform === 'win32' ? '\\' : '/';
        const prefix = cmpFolder.endsWith(sep) ? cmpFolder : cmpFolder + sep;
        if (cmpFile.startsWith(prefix)) {
          rel = path.relative(folderNorm, fileNorm).replace(/\\/g, '/');
          break;
        }
      }
      participant.activeFileRelative = rel;
    } catch {
      participant.activeFileRelative = path.basename(uri.replace(/^file:\/\//, ''));
    }
    this.refresh();
  }

  public setFollowTargetLocal(followTargetBareJid: string | null): void {
    if (!this.session) {
      return;
    }
    const targetLower = (followTargetBareJid ?? '').split('/')[0].trim().toLowerCase();
    this.session.followTargetJid = targetLower ? (followTargetBareJid ?? '').split('/')[0].trim() : null;
    for (const p of this.session.participants) {
      const pBareLower = (p.bareJid || p.jid.split('/')[0]).trim().toLowerCase();
      p.isFollowed = !p.isLocal && Boolean(targetLower && pBareLower === targetLower);
    }
    this.refresh();
  }

  public refresh(): void {
    this.onDidChangeEmitter.fire();
  }

  public dispose(): void {
    this.onDidChangeEmitter.dispose();
  }

  public getTreeItem(element: SarosTreeNode): vscode.TreeItem {
    switch (element.kind) {
      case 'status-header': {
        const bare = this.localJid ? this.localJid.split('/')[0] : '';
        let label = 'Not connected — Click to manage accounts';
        let dotColor = '#9E9E9E';
        if (this.connectionState === 'CONNECTED') {
          label = bare ? `${bare} (connected)` : 'Connected';
          dotColor = '#4CAF50';
        } else if (this.connectionState === 'CONNECTING') {
          label = bare ? `Connecting as ${bare}...` : 'Connecting...';
          dotColor = '#FFCA28';
        } else if (this.connectionState === 'DISCONNECTING') {
          label = 'Disconnecting...';
          dotColor = '#9E9E9E';
        } else if (this.connectionState === 'ERROR') {
          label = 'Connection error — Click to manage accounts';
          dotColor = '#EF5350';
        }
        const item = new vscode.TreeItem(label, vscode.TreeItemCollapsibleState.None);
        item.description = 'Accounts';
        item.tooltip = 'Click to open Saros Accounts Manager';
        item.iconPath = vscode.Uri.parse(colorDotSvgUri(dotColor, 12));
        item.contextValue = 'saros.statusHeader';
        item.command = {
          command: 'saros.manageAccounts',
          title: 'Manage Accounts',
        };
        return item;
      }
      case 'session-root': {
        const item = new vscode.TreeItem(
          `Session (${element.session.participants.length})`,
          vscode.TreeItemCollapsibleState.Expanded
        );
        item.iconPath = this.iconUri('session_tsk.png');
        item.contextValue = 'saros.session';
        return item;
      }
      case 'shared-roots-group': {
        const item = new vscode.TreeItem(
          'Shared Root Directories',
          vscode.TreeItemCollapsibleState.Expanded
        );
        item.iconPath = this.iconUri('fldr_obj.png');
        item.contextValue = 'saros.sharedRoots';
        return item;
      }
      case 'shared-folder': {
        const item = new vscode.TreeItem(element.folder.name, vscode.TreeItemCollapsibleState.None);
        item.description = element.folder.path;
        item.tooltip = `${element.folder.name}\n${element.folder.path}`;
        item.iconPath = this.iconUri('fldr_obj.png');
        item.contextValue = 'saros.sharedFolder';
        item.command = {
          command: 'saros.openSharedFolder',
          title: 'Reveal Shared Folder',
          arguments: [element.folder],
        };
        return item;
      }
      case 'participant': {
        const p = element.participant;
        const name = formatDisplayName(p.bareJid, p.nickname ?? p.displayName, p.isLocal);
        const suffix = (p.disambiguationSuffix ?? '').trim();
        const descParts: string[] = [];
        if (suffix) {
          descParts.push(suffix);
        }
        if (p.isHost) {
          descParts.push('Host');
        }
        if (p.permission === 'READONLY_ACCESS') {
          descParts.push('read-only');
        }
        const followTargetLower = (this.session?.followTargetJid ?? '')
          .split('/')[0]
          .trim()
          .toLowerCase();
        const pBareLower = (p.bareJid || p.jid.split('/')[0]).trim().toLowerCase();
        const isFollowed =
          !p.isLocal &&
          Boolean(p.isFollowed || (followTargetLower && pBareLower === followTargetLower));
        const label = isFollowed ? `${name} (following)` : name;
        const hasChild = !p.isLocal && Boolean(p.activeFile || p.hasNonSharedFileOpen);
        const item = new vscode.TreeItem(
          label,
          hasChild
            ? vscode.TreeItemCollapsibleState.Expanded
            : vscode.TreeItemCollapsibleState.None
        );
        item.description = descParts.join(' • ');
        const fullLabel = suffix ? `${name} ${suffix}` : name;
        item.tooltip = `${fullLabel}\n${p.bareJid}\nPermission: ${p.permission ?? 'WRITE_ACCESS'}\nColor: ${p.colorHex}`;
        item.iconPath = vscode.Uri.parse(participantAvatarSvgUri(p.colorHex, isFollowed));
        item.contextValue = p.isLocal
          ? 'saros.participant.local'
          : `${
              p.permission === 'READONLY_ACCESS'
                ? 'saros.participant.remote.readonly'
                : 'saros.participant.remote.write'
            }${isFollowed ? '.followed' : ''}`;
        return item;
      }
      case 'active-file': {
        const item = new vscode.TreeItem(element.label, vscode.TreeItemCollapsibleState.None);
        item.resourceUri = vscode.Uri.parse(element.uri);
        item.iconPath = vscode.ThemeIcon.File;
        item.tooltip = element.uri;
        item.contextValue = 'saros.activeFile';
        item.command = element.participant.isLocal
          ? {
              command: 'saros.openSharedFile',
              title: 'Open Shared File',
              arguments: [element.uri],
            }
          : {
              command: 'saros.jumpToUser',
              title: 'Jump to Editing Position',
              arguments: [element.participant],
            };
        return item;
      }
      case 'non-shared-file': {
        const item = new vscode.TreeItem(
          '(non-shared file open)',
          vscode.TreeItemCollapsibleState.None
        );
        item.iconPath = new vscode.ThemeIcon('eye-closed');
        item.contextValue = 'saros.nonSharedFile';
        return item;
      }
      case 'contacts-group': {
        const item = new vscode.TreeItem(
          `Contacts (${element.contacts.length})`,
          vscode.TreeItemCollapsibleState.Expanded
        );
        item.iconPath = this.iconUri('group_obj.png');
        item.contextValue = 'saros.contactsGroup';
        return item;
      }
      case 'contact': {
        const c = element.contact;
        const baseName = formatDisplayName(c.bareJid, c.nickname ?? c.displayName, false);
        const suffix = (c.disambiguationSuffix ?? '').trim();
        const subStatus = c.subscriptionStatus;
        const tag =
          subStatus === 'canceled'
            ? ' (subscription canceled)'
            : subStatus === 'pending'
            ? ' (request pending)'
            : '';
        const item = new vscode.TreeItem(`${baseName}${tag}`, vscode.TreeItemCollapsibleState.None);
        const statusDesc =
          subStatus === 'canceled'
            ? 'unsubscribed'
            : subStatus === 'pending'
            ? 'pending'
            : c.status === 'ONLINE'
            ? c.sarosSupported
              ? 'online • saros'
              : 'online'
            : c.status.toLowerCase();
        item.description = suffix ? `${suffix} • ${statusDesc}` : statusDesc;
        const fullLabel = suffix ? `${baseName} ${suffix}` : baseName;
        item.tooltip = `${fullLabel}${tag}\n${c.bareJid}\nStatus: ${c.status}${c.sarosSupported ? ' (Saros)' : ''}`;
        const contactIcon =
          subStatus === 'canceled' || subStatus === 'pending' || c.status === 'OFFLINE'
            ? 'contact_offline_obj.png'
            : c.sarosSupported
            ? 'contact_saros_obj.png'
            : 'contact_obj.png';
        item.iconPath = this.iconUri(contactIcon);
        item.contextValue =
          subStatus === 'canceled'
            ? 'saros.contact.canceled'
            : subStatus === 'pending'
            ? 'saros.contact.pending'
            : c.status === 'ONLINE'
            ? 'saros.contact.online'
            : 'saros.contact.offline';
        return item;
      }
      case 'empty-hint': {
        const item = new vscode.TreeItem(element.label, vscode.TreeItemCollapsibleState.None);
        item.iconPath = new vscode.ThemeIcon('info');
        item.contextValue = 'saros.hint';
        return item;
      }
    }
  }

  public getChildren(element?: SarosTreeNode): SarosTreeNode[] {
    if (!element) {
      const roots: SarosTreeNode[] = [{ kind: 'status-header' }];
      if (this.session) {
        roots.push({ kind: 'session-root', session: this.session });
      }
      if (this.connectionState === 'CONNECTED') {
        roots.push({ kind: 'contacts-group', contacts: this.getVisibleContacts() });
      }
      return roots;
    }

    switch (element.kind) {
      case 'session-root': {
        const children: SarosTreeNode[] = [];
        if (element.session.sharedFolders.length > 0) {
          children.push({
            kind: 'shared-roots-group',
            folders: element.session.sharedFolders,
          });
        }
        for (const p of element.session.participants) {
          children.push({ kind: 'participant', participant: p });
        }
        return children;
      }
      case 'shared-roots-group':
        return element.folders.map((folder) => ({ kind: 'shared-folder', folder }));
      case 'participant': {
        if (element.participant.isLocal) {
          return [];
        }
        if (element.participant.activeFile) {
          const uri = element.participant.activeFile;
          const label =
            element.participant.activeFileRelative ||
            path.basename(uri.replace(/^file:\/\//, ''));
          return [{ kind: 'active-file', uri, label, participant: element.participant }];
        }
        if (element.participant.hasNonSharedFileOpen) {
          return [{ kind: 'non-shared-file' }];
        }
        return [];
      }
      case 'contacts-group': {
        const visible = this.getVisibleContacts();
        if (visible.length === 0) {
          return [{ kind: 'empty-hint', label: 'No contacts yet.' }];
        }
        const sorted = [...visible].sort((a, b) => {
          const aOnline = a.status === 'ONLINE' ? 0 : 1;
          const bOnline = b.status === 'ONLINE' ? 0 : 1;
          if (aOnline !== bOnline) {
            return aOnline - bOnline;
          }
          return a.displayName.localeCompare(b.displayName);
        });
        return sorted.map((contact) => ({ kind: 'contact', contact }));
      }
      default:
        return [];
    }
  }
}
