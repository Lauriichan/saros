import * as crypto from 'crypto';
import * as vscode from 'vscode';
import { AccountInfo, OkResponse } from '../protocol';

export interface AccountPanelCallbacks {
  listAccounts(): Promise<AccountInfo[]>;
  addAccount(params: {
    username: string;
    domain: string;
    password: string;
    server?: string;
    port?: number;
    useTLS?: boolean;
    useSASL?: boolean;
    makeDefault?: boolean;
  }): Promise<OkResponse>;
  editAccount(params: {
    oldUsername: string;
    oldDomain: string;
    username?: string;
    domain?: string;
    password?: string;
    server?: string;
    port?: number;
    useTLS?: boolean;
    useSASL?: boolean;
  }): Promise<OkResponse>;
  deleteAccount(username: string, domain: string): Promise<OkResponse>;
  setDefaultAccount(username: string, domain: string): Promise<OkResponse>;
  connect(username: string, domain: string): Promise<{ ok: boolean; error?: string }>;
}

interface PanelMessage {
  command: 'refresh' | 'add' | 'edit' | 'delete' | 'setDefault' | 'connect';
  oldUsername?: string;
  oldDomain?: string;
  username?: string;
  domain?: string;
  password?: string;
  server?: string;
  port?: number;
  useTLS?: boolean;
  useSASL?: boolean;
  makeDefault?: boolean;
}

/**
 * Single-flow Account Manager Webview Panel backed by shared `~/.saros/config.dat`
 * and per-IDE default account persistence in `~/.saros/lsp-preferences.properties`.
 * 100% VSCodium-compatible & CSP-safe (zero inline style attributes, zero external CDNs).
 */
export class AccountsPanel {
  public static readonly viewType = 'saros.accountsPanel';
  private static currentPanel: AccountsPanel | undefined;

  private readonly panel: vscode.WebviewPanel;
  private readonly disposables: vscode.Disposable[] = [];

  public static createOrShow(callbacks: AccountPanelCallbacks): void {
    const column = vscode.window.activeTextEditor?.viewColumn ?? vscode.ViewColumn.One;
    if (AccountsPanel.currentPanel) {
      AccountsPanel.currentPanel.panel.reveal(column);
      void AccountsPanel.currentPanel.refresh();
      return;
    }
    const panel = vscode.window.createWebviewPanel(
      AccountsPanel.viewType,
      'Saros Accounts',
      column,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );
    AccountsPanel.currentPanel = new AccountsPanel(panel, callbacks);
  }

  private constructor(
    panel: vscode.WebviewPanel,
    private readonly callbacks: AccountPanelCallbacks
  ) {
    this.panel = panel;
    this.panel.webview.html = this.buildHtml();

    this.panel.webview.onDidReceiveMessage(
      async (msg: PanelMessage) => {
        try {
          if (msg.command === 'refresh') {
            await this.refresh();
          } else if (msg.command === 'add') {
            if (!msg.username || !msg.domain || !msg.password) {
              this.postNotice('Username, domain, and password are required.', true);
              return;
            }
            const res = await this.callbacks.addAccount({
              username: msg.username.trim(),
              domain: msg.domain.trim(),
              password: msg.password,
              server: msg.server?.trim() || undefined,
              port: msg.port && msg.port > 0 ? msg.port : undefined,
              useTLS: msg.useTLS,
              useSASL: msg.useSASL,
              makeDefault: msg.makeDefault,
            });
            if (!res.ok) {
              this.postNotice(res.error ?? 'Failed to add account.', true);
            } else {
              this.postNotice(`Added ${msg.username}@${msg.domain}.`, false);
            }
            await this.refresh();
          } else if (msg.command === 'edit') {
            if (!msg.oldUsername || !msg.oldDomain || !msg.username || !msg.domain) {
              this.postNotice('Username and domain are required.', true);
              return;
            }
            const res = await this.callbacks.editAccount({
              oldUsername: msg.oldUsername,
              oldDomain: msg.oldDomain,
              username: msg.username.trim(),
              domain: msg.domain.trim(),
              password: msg.password && msg.password.length > 0 ? msg.password : undefined,
              server: msg.server?.trim() || undefined,
              port: msg.port && msg.port > 0 ? msg.port : undefined,
              useTLS: msg.useTLS,
              useSASL: msg.useSASL,
            });
            if (!res.ok) {
              this.postNotice(res.error ?? 'Failed to update account.', true);
            } else {
              this.postNotice(`Updated ${msg.username}@${msg.domain}.`, false);
            }
            await this.refresh();
          } else if (msg.command === 'delete' && msg.username && msg.domain) {
            const confirm = await vscode.window.showWarningMessage(
              `Delete ${msg.username}@${msg.domain} from shared ~/.saros/config.dat?`,
              { modal: true },
              'Delete'
            );
            if (confirm === 'Delete') {
              const res = await this.callbacks.deleteAccount(msg.username, msg.domain);
              if (!res.ok) {
                this.postNotice(res.error ?? 'Failed to delete account.', true);
              }
              await this.refresh();
            }
          } else if (msg.command === 'setDefault' && msg.username && msg.domain) {
            const res = await this.callbacks.setDefaultAccount(msg.username, msg.domain);
            if (!res.ok) {
              this.postNotice(res.error ?? 'Failed to set default account.', true);
            } else {
              this.postNotice(`Set ${msg.username}@${msg.domain} as default for VS Code.`, false);
            }
            await this.refresh();
          } else if (msg.command === 'connect' && msg.username && msg.domain) {
            const res = await this.callbacks.connect(msg.username, msg.domain);
            if (!res.ok) {
              this.postNotice(res.error ?? 'Connection failed.', true);
            } else {
              this.postNotice(`Connected as ${msg.username}@${msg.domain}.`, false);
            }
          }
        } catch (err) {
          this.postNotice(String(err), true);
        }
      },
      null,
      this.disposables
    );

    this.panel.onDidDispose(() => this.dispose(), null, this.disposables);
  }

  public async refresh(): Promise<void> {
    try {
      const accounts = await this.callbacks.listAccounts();
      void this.panel.webview.postMessage({
        command: 'accounts',
        accounts,
      });
    } catch (err) {
      this.postNotice(`Failed to load accounts: ${String(err)}`, true);
    }
  }

  private postNotice(text: string, isError: boolean): void {
    void this.panel.webview.postMessage({
      command: 'notice',
      text,
      isError,
    });
  }

  private dispose(): void {
    AccountsPanel.currentPanel = undefined;
    while (this.disposables.length > 0) {
      this.disposables.pop()?.dispose();
    }
  }

  private buildHtml(): string {
    const nonce = crypto.randomBytes(16).toString('base64');
    return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Saros Accounts</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
      max-width: 820px;
    }
    h2 { margin: 0 0 6px 0; font-size: 17px; }
    h3 { margin: 18px 0 8px 0; font-size: 14px; border-bottom: 1px solid var(--vscode-panel-border); padding-bottom: 4px; }
    .header-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      margin-bottom: 6px;
    }
    .header-row h2 { margin: 0; }
    .note {
      color: var(--vscode-descriptionForeground);
      font-size: 12px;
      margin-bottom: 12px;
    }
    .notice {
      padding: 6px 10px;
      border-radius: 3px;
      margin-bottom: 10px;
      font-size: 12px;
      border: 1px solid var(--vscode-panel-border);
      background: var(--vscode-textBlockQuote-background);
    }
    .notice.error {
      border-color: var(--vscode-inputValidation-errorBorder);
      color: var(--vscode-errorForeground);
    }
    .hidden { display: none; }
    table {
      width: 100%;
      border-collapse: collapse;
      margin-bottom: 12px;
    }
    th, td {
      text-align: left;
      padding: 6px 8px;
      border-bottom: 1px solid var(--vscode-panel-border);
      vertical-align: middle;
    }
    th {
      font-size: 12px;
      color: var(--vscode-descriptionForeground);
      font-weight: 600;
    }
    .badge {
      display: inline-block;
      margin-left: 6px;
      font-size: 10px;
      padding: 1px 5px;
      border-radius: 3px;
      border: 1px solid var(--vscode-focusBorder);
      color: var(--vscode-foreground);
    }
    .row-actions {
      display: flex;
      gap: 4px;
      flex-wrap: wrap;
    }
    button {
      padding: 4px 10px;
      border: none;
      border-radius: 2px;
      cursor: pointer;
      font-size: 12px;
      background: var(--vscode-button-secondaryBackground);
      color: var(--vscode-button-secondaryForeground);
    }
    button.primary {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
    }
    button.primary:hover {
      background: var(--vscode-button-hoverBackground);
    }
    .form-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 10px 14px;
      margin-top: 8px;
    }
    .field label {
      display: block;
      font-size: 12px;
      color: var(--vscode-descriptionForeground);
      margin-bottom: 3px;
    }
    input[type="text"], input[type="password"], input[type="number"] {
      width: 100%;
      box-sizing: border-box;
      padding: 4px 7px;
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      border-radius: 2px;
    }
    .checks {
      display: flex;
      gap: 14px;
      margin-top: 10px;
      font-size: 12px;
    }
    .checks label { display: flex; align-items: center; gap: 5px; cursor: pointer; }
    .form-actions {
      display: flex;
      gap: 8px;
      margin-top: 12px;
    }
    .empty {
      color: var(--vscode-descriptionForeground);
      font-style: italic;
      padding: 10px 0;
    }
  </style>
</head>
<body>
  <div class="header-row">
    <h2>Saros XMPP Accounts</h2>
    <button id="refreshBtn" type="button">Refresh</button>
  </div>
  <div class="note">
    Accounts are shared with Eclipse &amp; IntelliJ (<code>~/.saros/config.dat</code>).
    The <b>Default</b> account is saved separately per IDE for VS Code / VSCodium.
  </div>

  <div id="notice" class="notice hidden"></div>

  <div id="emptyState" class="empty hidden">No accounts configured yet. Add one below.</div>
  <table id="accountsTable" class="hidden">
    <thead>
      <tr>
        <th>JID</th>
        <th>Server / Port</th>
        <th>Actions</th>
      </tr>
    </thead>
    <tbody id="accountsBody"></tbody>
  </table>

  <h3 id="formTitle">Add Account</h3>
  <form id="accountForm">
    <div class="form-grid">
      <div class="field">
        <label for="username">Username</label>
        <input id="username" type="text" placeholder="alice" required />
      </div>
      <div class="field">
        <label for="domain">Domain</label>
        <input id="domain" type="text" placeholder="example.org" required />
      </div>
      <div class="field">
        <label for="password" id="passwordLabel">Password</label>
        <input id="password" type="password" placeholder="Required for new account" />
      </div>
      <div class="field">
        <label for="server">Server (optional)</label>
        <input id="server" type="text" placeholder="Auto-detect from domain" />
      </div>
      <div class="field">
        <label for="port">Port (optional)</label>
        <input id="port" type="number" min="0" max="65535" placeholder="5222" />
      </div>
    </div>
    <div class="checks">
      <label><input id="useTLS" type="checkbox" checked /> Use TLS</label>
      <label><input id="useSASL" type="checkbox" checked /> Use SASL</label>
      <label id="makeDefaultWrap"><input id="makeDefault" type="checkbox" checked /> Make Default</label>
    </div>
    <div class="form-actions">
      <button id="submitBtn" type="submit" class="primary">Add Account</button>
      <button id="cancelEditBtn" type="button" class="hidden">Cancel Edit</button>
    </div>
  </form>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const noticeEl = document.getElementById('notice');
    const emptyEl = document.getElementById('emptyState');
    const tableEl = document.getElementById('accountsTable');
    const bodyEl = document.getElementById('accountsBody');
    const formTitle = document.getElementById('formTitle');
    const formEl = document.getElementById('accountForm');
    const usernameEl = document.getElementById('username');
    const domainEl = document.getElementById('domain');
    const passwordEl = document.getElementById('password');
    const passwordLabel = document.getElementById('passwordLabel');
    const serverEl = document.getElementById('server');
    const portEl = document.getElementById('port');
    const useTLSEl = document.getElementById('useTLS');
    const useSASLEl = document.getElementById('useSASL');
    const makeDefaultWrap = document.getElementById('makeDefaultWrap');
    const makeDefaultEl = document.getElementById('makeDefault');
    const submitBtn = document.getElementById('submitBtn');
    const cancelEditBtn = document.getElementById('cancelEditBtn');

    let editing = null;

    function showNotice(text, isError) {
      noticeEl.textContent = text;
      noticeEl.className = isError ? 'notice error' : 'notice';
    }

    function resetForm() {
      editing = null;
      formTitle.textContent = 'Add Account';
      submitBtn.textContent = 'Add Account';
      passwordLabel.textContent = 'Password';
      passwordEl.placeholder = 'Required for new account';
      makeDefaultWrap.classList.remove('hidden');
      cancelEditBtn.classList.add('hidden');
      usernameEl.value = '';
      domainEl.value = '';
      passwordEl.value = '';
      serverEl.value = '';
      portEl.value = '';
      useTLSEl.checked = true;
      useSASLEl.checked = true;
      makeDefaultEl.checked = true;
    }

    function startEdit(acct) {
      editing = { oldUsername: acct.username, oldDomain: acct.domain };
      formTitle.textContent = 'Edit Account (' + acct.jid + ')';
      submitBtn.textContent = 'Save Changes';
      passwordLabel.textContent = 'Password (leave empty to keep existing)';
      passwordEl.placeholder = 'Unchanged';
      makeDefaultWrap.classList.add('hidden');
      cancelEditBtn.classList.remove('hidden');
      usernameEl.value = acct.username || '';
      domainEl.value = acct.domain || '';
      passwordEl.value = '';
      serverEl.value = acct.server || '';
      portEl.value = acct.port ? String(acct.port) : '';
      useTLSEl.checked = acct.useTLS !== false && acct.useTls !== false;
      useSASLEl.checked = acct.useSASL !== false && acct.useSasl !== false;
      usernameEl.focus();
    }

    cancelEditBtn.addEventListener('click', resetForm);
    document.getElementById('refreshBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'refresh' });
    });

    formEl.addEventListener('submit', (e) => {
      e.preventDefault();
      const portVal = portEl.value ? parseInt(portEl.value, 10) : 0;
      if (editing) {
        vscode.postMessage({
          command: 'edit',
          oldUsername: editing.oldUsername,
          oldDomain: editing.oldDomain,
          username: usernameEl.value,
          domain: domainEl.value,
          password: passwordEl.value,
          server: serverEl.value,
          port: isNaN(portVal) ? 0 : portVal,
          useTLS: useTLSEl.checked,
          useSASL: useSASLEl.checked,
        });
        resetForm();
      } else {
        vscode.postMessage({
          command: 'add',
          username: usernameEl.value,
          domain: domainEl.value,
          password: passwordEl.value,
          server: serverEl.value,
          port: isNaN(portVal) ? 0 : portVal,
          useTLS: useTLSEl.checked,
          useSASL: useSASLEl.checked,
          makeDefault: makeDefaultEl.checked,
        });
        passwordEl.value = '';
      }
    });

    function renderAccounts(accounts) {
      bodyEl.innerHTML = '';
      if (!accounts || accounts.length === 0) {
        emptyEl.classList.remove('hidden');
        tableEl.classList.add('hidden');
        return;
      }
      emptyEl.classList.add('hidden');
      tableEl.classList.remove('hidden');

      accounts.forEach((a) => {
        const tr = document.createElement('tr');
        const tdJid = document.createElement('td');
        tdJid.textContent = a.jid || (a.username + '@' + a.domain);
        if (a.isDefault || a.active) {
          const badge = document.createElement('span');
          badge.className = 'badge';
          badge.textContent = 'Default';
          tdJid.appendChild(badge);
        }

        const tdSrv = document.createElement('td');
        const srv = a.server ? a.server : 'auto';
        const prt = a.port ? ':' + a.port : '';
        tdSrv.textContent = srv + prt;

        const tdAct = document.createElement('td');
        const wrap = document.createElement('div');
        wrap.className = 'row-actions';

        const btnConn = document.createElement('button');
        btnConn.className = 'primary';
        btnConn.textContent = 'Connect';
        btnConn.addEventListener('click', () => {
          vscode.postMessage({ command: 'connect', username: a.username, domain: a.domain });
        });
        wrap.appendChild(btnConn);

        if (!(a.isDefault || a.active)) {
          const btnDef = document.createElement('button');
          btnDef.textContent = 'Set Default';
          btnDef.addEventListener('click', () => {
            vscode.postMessage({ command: 'setDefault', username: a.username, domain: a.domain });
          });
          wrap.appendChild(btnDef);
        }

        const btnEdit = document.createElement('button');
        btnEdit.textContent = 'Edit';
        btnEdit.addEventListener('click', () => startEdit(a));
        wrap.appendChild(btnEdit);

        const btnDel = document.createElement('button');
        btnDel.textContent = 'Delete';
        btnDel.addEventListener('click', () => {
          vscode.postMessage({ command: 'delete', username: a.username, domain: a.domain });
        });
        wrap.appendChild(btnDel);

        tdAct.appendChild(wrap);
        tr.appendChild(tdJid);
        tr.appendChild(tdSrv);
        tr.appendChild(tdAct);
        bodyEl.appendChild(tr);
      });
    }

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg) return;
      if (msg.command === 'accounts') {
        renderAccounts(msg.accounts || []);
      } else if (msg.command === 'notice') {
        showNotice(msg.text || '', Boolean(msg.isError));
      }
    });

    vscode.postMessage({ command: 'refresh' });
  </script>
</body>
</html>`;
  }
}
