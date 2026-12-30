import * as vscode from 'vscode';
import * as crypto from 'crypto';
import { escapeHtml, formatChatTimestamp } from '../util/timestamp';
import { DEFAULT_COLOR_HEX, normalizeHex } from '../util/color';

export interface ChatEntry {
  threadId: string; // 'session' for MUC or bare JID for 1-on-1
  senderJid: string;
  senderName?: string;
  disambiguationSuffix?: string;
  colorHex?: string;
  text: string;
  timestamp: number;
  isSystem: boolean;
}

export interface ChatTabInfo {
  id: string;
  label: string;
}

export interface ChatIdentityResolver {
  getDisplayName(jid: string, fallbackName?: string): string;
  getDisambiguationSuffix?(jid: string, fallbackSuffix?: string): string;
  getColorHex(jid: string, fallbackColor?: string): string;
}

/**
 * Compact Saros Chat WebviewView supporting Session Chat (MUC) + 1-on-1 tabs.
 * Format matches Eclipse & IntelliJ:
 * - `[Today HH:mm]` / `[Yesterday HH:mm]` / `[dd.MM.yyyy HH:mm]` muted timestamps
 * - bold colored sender names
 * - italic system messages (`joined.` / `left.`)
 * - Enter-to-send (`Shift+Enter` for newline)
 * - Live color & nickname re-render via `refreshAllTabs()`
 */
export class ChatViewProvider implements vscode.WebviewViewProvider {
  public static readonly viewType = 'saros.chatView';

  private view: vscode.WebviewView | undefined;
  private sessionActive = false;
  private activeTabId: string | null = null;
  private readonly tabs = new Map<string, ChatTabInfo>();
  private readonly messages = new Map<string, ChatEntry[]>();

  constructor(
    private readonly resolver: ChatIdentityResolver,
    private readonly onSendMessage: (threadId: string, text: string) => Promise<void> | void
  ) {}

  public resolveWebviewView(webviewView: vscode.WebviewView): void {
    this.view = webviewView;
    webviewView.webview.options = {
      enableScripts: true,
      localResourceRoots: [],
    };
    webviewView.webview.html = this.buildHtml();

    webviewView.webview.onDidReceiveMessage(
      async (msg: { command: string; tabId?: string; text?: string }) => {
        if (msg.command === 'ready') {
          this.postRenderState();
        } else if (msg.command === 'selectTab' && msg.tabId && this.tabs.has(msg.tabId)) {
          this.activeTabId = msg.tabId;
          this.postRenderState();
        } else if (msg.command === 'send' && msg.text && msg.text.trim().length > 0) {
          const targetTab =
            msg.tabId && this.tabs.has(msg.tabId) ? msg.tabId : this.activeTabId;
          if (!targetTab || (targetTab === 'session' && !this.sessionActive)) {
            return;
          }
          await this.onSendMessage(targetTab, msg.text);
        }
      }
    );

    this.postRenderState();
  }

  public setSessionActive(active: boolean): void {
    this.sessionActive = active;
    if (active) {
      if (!this.tabs.has('session')) {
        const existing = Array.from(this.tabs.entries());
        this.tabs.clear();
        this.tabs.set('session', { id: 'session', label: 'Session' });
        for (const [k, v] of existing) {
          this.tabs.set(k, v);
        }
      }
      if (!this.activeTabId || !this.tabs.has(this.activeTabId)) {
        this.activeTabId = 'session';
      }
    } else {
      this.tabs.delete('session');
      this.messages.delete('session');
      if (this.activeTabId === 'session') {
        this.activeTabId = this.tabs.keys().next().value ?? null;
      }
    }
    this.postRenderState();
  }

  public ensureTab(threadId: string, label: string, activate = false): void {
    if (threadId === 'session' && !this.sessionActive) {
      return;
    }
    if (!this.tabs.has(threadId)) {
      this.tabs.set(threadId, { id: threadId, label });
    } else if (label) {
      this.tabs.set(threadId, { id: threadId, label });
    }
    if (activate || !this.activeTabId) {
      this.activeTabId = threadId;
      if (activate) {
        this.view?.show?.(true);
      }
    }
    this.postRenderState();
  }

  public setHistory(threadId: string, entries: ChatEntry[]): void {
    if (threadId === 'session' && !this.sessionActive) {
      return;
    }
    this.messages.set(threadId, [...entries]);
    this.postRenderState();
  }

  public appendMessage(entry: ChatEntry): void {
    const id = (entry.threadId || '').trim();
    if (!id || (id === 'session' && !this.sessionActive)) {
      return;
    }
    if (!this.tabs.has(id)) {
      this.tabs.set(id, {
        id,
        label: id === 'session' ? 'Session' : this.resolver.getDisplayName(id),
      });
    }
    if (!this.activeTabId) {
      this.activeTabId = id;
    }
    let list = this.messages.get(id);
    if (!list) {
      list = [];
      this.messages.set(id, list);
    }
    list.push(entry);
    this.postRenderState();
  }

  /** Re-renders all tabs and messages with the latest nicknames & colors. */
  public refreshAllTabs(): void {
    for (const [id, tab] of this.tabs) {
      if (id !== 'session') {
        tab.label = this.resolver.getDisplayName(id);
      }
    }
    this.postRenderState();
  }

  public clearSessionMessages(): void {
    this.messages.delete('session');
    this.postRenderState();
  }

  private renderEntriesHtml(threadId: string | null): string {
    if (!threadId || this.tabs.size === 0) {
      return '<div class="empty">No active chats. Join a session or open a chat with an online contact.</div>';
    }
    const list = this.messages.get(threadId) ?? [];
    if (list.length === 0) {
      return '<div class="empty">No messages yet.</div>';
    }
    const now = Date.now();
    return list
      .map((entry) => {
        const ts = escapeHtml(formatChatTimestamp(entry.timestamp, now));
        const resolvedName = this.resolver.getDisplayName(entry.senderJid, entry.senderName);
        const safeName = (resolvedName || entry.senderName || entry.senderJid || 'Me').trim() || 'Me';
        const name = escapeHtml(safeName);
        const rawSuffix = (
          this.resolver.getDisambiguationSuffix?.(entry.senderJid, entry.disambiguationSuffix) ??
          entry.disambiguationSuffix ??
          ''
        ).trim();
        const suffixHtml = rawSuffix
          ? `<span class="disambig"> ${escapeHtml(rawSuffix)}</span>`
          : '';
        const color =
          normalizeHex(this.resolver.getColorHex(entry.senderJid, entry.colorHex)) ??
          DEFAULT_COLOR_HEX;
        const text = escapeHtml(entry.text).replace(/\n/g, '<br/>');
        if (entry.isSystem) {
          return `<div class="line system"><span class="ts">${ts}</span> <span class="sys-name" data-color="${color}">${name}</span>${suffixHtml} <span class="sys-text">${text}</span></div>`;
        }
        return `<div class="line"><span class="ts">${ts}</span> <span class="sender" data-color="${color}">${name}</span>${suffixHtml}<span class="sender" data-color="${color}">:</span> <span class="body">${text}</span></div>`;
      })
      .join('\n');
  }

  private postRenderState(): void {
    if (!this.view) {
      return;
    }
    const tabs = Array.from(this.tabs.values());
    if (this.activeTabId && !this.tabs.has(this.activeTabId)) {
      this.activeTabId = tabs[0]?.id ?? null;
    }
    const hasActiveChat = this.activeTabId !== null && tabs.length > 0;
    const html = this.renderEntriesHtml(this.activeTabId);
    void this.view.webview.postMessage({
      command: 'render',
      activeTabId: this.activeTabId,
      hasActiveChat,
      tabs,
      messagesHtml: html,
    });
  }

  private buildHtml(): string {
    const nonce = crypto.randomBytes(16).toString('base64');
    return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <style nonce="${nonce}">
    html, body {
      height: 100%;
      margin: 0;
      padding: 0;
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-sideBar-background);
      display: flex;
      flex-direction: column;
    }
    .tabs {
      display: flex;
      gap: 2px;
      padding: 4px 6px 0 6px;
      border-bottom: 1px solid var(--vscode-panel-border);
      overflow-x: auto;
      flex-shrink: 0;
    }
    .tabs.hidden {
      display: none;
    }
    .tab {
      background: transparent;
      color: var(--vscode-tab-inactiveForeground, var(--vscode-foreground));
      border: none;
      border-bottom: 2px solid transparent;
      padding: 4px 8px;
      cursor: pointer;
      white-space: nowrap;
      font-size: 12px;
    }
    .tab.active {
      color: var(--vscode-tab-activeForeground, var(--vscode-foreground));
      border-bottom-color: var(--vscode-focusBorder);
      font-weight: 600;
    }
    .messages {
      flex: 1;
      overflow-y: auto;
      padding: 6px 8px;
      line-height: 1.45;
    }
    .line {
      margin-bottom: 2px;
      word-wrap: break-word;
    }
    .ts {
      color: var(--vscode-descriptionForeground);
      font-size: 0.9em;
    }
    .sender {
      font-weight: 700;
    }
    .disambig {
      color: var(--vscode-descriptionForeground);
      font-weight: 400;
      font-style: normal;
    }
    .system {
      font-style: italic;
    }
    .sys-name {
      font-style: italic;
      font-weight: 600;
    }
    .sys-text {
      color: var(--vscode-descriptionForeground);
    }
    .empty {
      color: var(--vscode-descriptionForeground);
      font-style: italic;
      padding: 8px 0;
    }
    .composer {
      display: flex;
      padding: 6px;
      border-top: 1px solid var(--vscode-panel-border);
      gap: 4px;
      flex-shrink: 0;
    }
    textarea {
      flex: 1;
      resize: none;
      min-height: 28px;
      max-height: 90px;
      padding: 4px 6px;
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      border-radius: 2px;
    }
    button.send {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
      border: none;
      border-radius: 2px;
      padding: 0 10px;
      cursor: pointer;
    }
    button.send:hover:not(:disabled) {
      background: var(--vscode-button-hoverBackground);
    }
    textarea:disabled, button.send:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }
  </style>
</head>
<body>
  <div id="tabs" class="tabs hidden"></div>
  <div id="messages" class="messages"><div class="empty">No active chats. Join a session or open a chat with an online contact.</div></div>
  <div class="composer">
    <textarea id="input" rows="1" placeholder="No active chat" disabled></textarea>
    <button id="sendBtn" class="send" disabled>Send</button>
  </div>
  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const tabsEl = document.getElementById('tabs');
    const messagesEl = document.getElementById('messages');
    const inputEl = document.getElementById('input');
    const sendBtn = document.getElementById('sendBtn');
    let activeTabId = null;
    let hasActiveChat = false;

    function send() {
      if (!hasActiveChat || !activeTabId) return;
      const text = inputEl.value;
      if (!text.trim()) return;
      vscode.postMessage({ command: 'send', tabId: activeTabId, text });
      inputEl.value = '';
    }

    inputEl.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && !e.shiftKey) {
        e.preventDefault();
        send();
      }
    });
    sendBtn.addEventListener('click', send);

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg || msg.command !== 'render') return;

      const tabs = msg.tabs || [];
      activeTabId = msg.activeTabId || null;
      hasActiveChat = Boolean(msg.hasActiveChat && activeTabId && tabs.length > 0);

      tabsEl.innerHTML = '';
      tabsEl.classList.toggle('hidden', tabs.length === 0);
      tabs.forEach((t) => {
        const btn = document.createElement('button');
        btn.className = 'tab' + (t.id === activeTabId ? ' active' : '');
        btn.textContent = t.label;
        btn.addEventListener('click', () => vscode.postMessage({ command: 'selectTab', tabId: t.id }));
        tabsEl.appendChild(btn);
      });

      inputEl.disabled = !hasActiveChat;
      sendBtn.disabled = !hasActiveChat;
      inputEl.placeholder = hasActiveChat
        ? 'Message (Enter to send, Shift+Enter newline)'
        : 'No active chat';

      const wasAtBottom = messagesEl.scrollTop + messagesEl.clientHeight >= messagesEl.scrollHeight - 24;
      messagesEl.innerHTML = msg.messagesHtml || '';
      messagesEl.querySelectorAll('[data-color]').forEach((el) => {
        if (el.dataset.color) {
          el.style.color = el.dataset.color;
        }
      });
      if (wasAtBottom) {
        messagesEl.scrollTop = messagesEl.scrollHeight;
      }
    });

    vscode.postMessage({ command: 'ready' });
  </script>
</body>
</html>`;
  }
}
