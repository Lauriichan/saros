import * as crypto from 'crypto';
import * as vscode from 'vscode';
import {
  FileSyncResolution,
  PreSyncPromptEvent,
  PreSyncResolveParams,
} from '../protocol';

/**
 * Pre-Sync Conflict & Divergence Resolution Webview Panel matching Eclipse,
 * IntelliJ, and `core/SYNC_CONCEPT.md` § 3.
 * 100% VSCodium-compatible & CSP-safe (zero inline style attributes,
 * zero external CDNs, `textContent`-only rendering).
 */
export class PreSyncPanel {
  public static readonly viewType = 'saros.preSyncPanel';

  public static show(
    event: PreSyncPromptEvent,
    onResolve: (params: PreSyncResolveParams) => Promise<void> | void
  ): void {
    const panel = vscode.window.createWebviewPanel(
      PreSyncPanel.viewType,
      `Synchronize Changes from ${event.peerJid}`,
      vscode.ViewColumn.Active,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );

    let settled = false;
    const nonce = crypto.randomBytes(16).toString('base64');
    panel.webview.html = PreSyncPanel.buildHtml(nonce, event.peerJid);

    const sendInit = () => {
      void panel.webview.postMessage({ command: 'init', event });
    };

    panel.webview.onDidReceiveMessage(
      async (msg: {
        command: 'ready' | 'apply' | 'checkoutNewFolder' | 'cancel';
        resolutions?: Record<string, Record<string, FileSyncResolution>>;
      }) => {
        if (msg.command === 'ready') {
          sendInit();
        } else if (msg.command === 'apply') {
          if (settled) {
            return;
          }
          settled = true;
          panel.dispose();
          await onResolve({
            negotiationId: event.negotiationId,
            action: 'APPLY',
            resolutions: msg.resolutions ?? {},
          });
        } else if (msg.command === 'checkoutNewFolder') {
          if (settled) {
            return;
          }
          const newFolderMappings: Record<string, string> = {};
          for (const proj of event.projects) {
            const picked = await vscode.window.showOpenDialog({
              canSelectFiles: false,
              canSelectFolders: true,
              canSelectMany: false,
              openLabel: `Use folder for "${proj.referencePointName}"`,
              title: `Select new destination folder for "${proj.referencePointName}"`,
            });
            if (!picked || picked.length === 0) {
              // User aborted folder picker: keep Pre-Sync dialog open
              return;
            }
            newFolderMappings[proj.referencePointId] = picked[0].fsPath;
          }
          settled = true;
          panel.dispose();
          await onResolve({
            negotiationId: event.negotiationId,
            action: 'CHECKOUT_NEW_FOLDER',
            newFolderMappings,
          });
        } else if (msg.command === 'cancel') {
          if (settled) {
            return;
          }
          settled = true;
          panel.dispose();
          await onResolve({
            negotiationId: event.negotiationId,
            action: 'CANCEL',
          });
        }
      }
    );

    panel.onDidDispose(() => {
      if (!settled) {
        settled = true;
        void onResolve({
          negotiationId: event.negotiationId,
          action: 'CANCEL',
        });
      }
    });
  }

  private static buildHtml(nonce: string, peerJid: string): string {
    const safePeer = peerJid.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Synchronize Changes</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
      max-width: 1120px;
    }
    h2 { margin: 0 0 6px 0; font-size: 16px; }
    .meta {
      color: var(--vscode-descriptionForeground);
      font-size: 12px;
      margin-bottom: 10px;
    }
    .summary {
      display: flex;
      gap: 8px;
      flex-wrap: wrap;
      margin-bottom: 10px;
      align-items: center;
    }
    .pill {
      display: inline-flex;
      align-items: center;
      font-size: 11px;
      font-weight: 600;
      padding: 2px 8px;
      border-radius: 10px;
      border: 1px solid var(--vscode-panel-border);
    }
    .pill.conflict {
      border-color: var(--vscode-editorError-foreground, #e5534b);
      color: var(--vscode-editorError-foreground, #e5534b);
    }
    .pill.local {
      border-color: var(--vscode-charts-blue, #4a90e2);
      color: var(--vscode-charts-blue, #4a90e2);
    }
    .pill.remote {
      border-color: var(--vscode-charts-green, #4caf50);
      color: var(--vscode-charts-green, #4caf50);
    }
    .banner {
      font-size: 12px;
      padding: 7px 10px;
      border-radius: 3px;
      margin-bottom: 10px;
      border: 1px solid var(--vscode-panel-border);
      background: var(--vscode-textBlockQuote-background);
    }
    .banner.warn {
      border-color: var(--vscode-editorWarning-foreground, #d29922);
      color: var(--vscode-editorWarning-foreground, #d29922);
    }
    .banner.readonly {
      border-color: var(--vscode-charts-blue, #4a90e2);
      color: var(--vscode-foreground);
    }
    .hidden { display: none; }
    .toolbar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      margin-bottom: 8px;
      flex-wrap: wrap;
    }
    .search-input {
      flex: 1;
      min-width: 220px;
      max-width: 420px;
      padding: 4px 8px;
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      border-radius: 2px;
    }
    .chips {
      display: flex;
      gap: 5px;
      flex-wrap: wrap;
    }
    .chip {
      padding: 3px 10px;
      font-size: 12px;
      border-radius: 12px;
      border: 1px solid var(--vscode-panel-border);
      background: transparent;
      color: var(--vscode-foreground);
      cursor: pointer;
    }
    .chip.active {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
      border-color: var(--vscode-button-background);
    }
    .table-wrap {
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      max-height: 360px;
      overflow-y: auto;
      margin-bottom: 12px;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th, td {
      text-align: left;
      padding: 6px 8px;
      border-bottom: 1px solid var(--vscode-panel-border);
      vertical-align: middle;
      font-size: 12px;
    }
    th {
      position: sticky;
      top: 0;
      background: var(--vscode-editor-background);
      color: var(--vscode-descriptionForeground);
      font-weight: 600;
      z-index: 1;
    }
    tbody tr {
      cursor: pointer;
    }
    tbody tr:hover {
      background: var(--vscode-list-hoverBackground);
    }
    tbody tr.selected {
      background: var(--vscode-list-activeSelectionBackground);
      color: var(--vscode-list-activeSelectionForeground);
    }
    .path-cell {
      font-family: var(--vscode-editor-font-family);
      word-break: break-all;
    }
    .status-badge {
      display: inline-block;
      font-size: 10px;
      font-weight: 600;
      padding: 1px 6px;
      border-radius: 3px;
      border: 1px solid var(--vscode-panel-border);
      white-space: nowrap;
    }
    .status-conflict {
      border-color: var(--vscode-editorError-foreground, #e5534b);
      color: var(--vscode-editorError-foreground, #e5534b);
    }
    .status-local {
      border-color: var(--vscode-charts-blue, #4a90e2);
      color: var(--vscode-charts-blue, #4a90e2);
    }
    .status-remote {
      border-color: var(--vscode-charts-green, #4caf50);
      color: var(--vscode-charts-green, #4caf50);
    }
    .open-badge {
      display: inline-block;
      margin-left: 6px;
      font-size: 10px;
      padding: 1px 5px;
      border-radius: 3px;
      border: 1px solid var(--vscode-editorWarning-foreground, #d29922);
      color: var(--vscode-editorWarning-foreground, #d29922);
      white-space: nowrap;
    }
    .open-badge.strong {
      font-weight: 700;
    }
    select {
      padding: 3px 6px;
      background: var(--vscode-dropdown-background, var(--vscode-input-background));
      color: var(--vscode-dropdown-foreground, var(--vscode-input-foreground));
      border: 1px solid var(--vscode-dropdown-border, var(--vscode-input-border));
      border-radius: 2px;
      font-size: 12px;
    }
    .preview-box {
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      margin-bottom: 14px;
      overflow: hidden;
    }
    .preview-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      padding: 6px 10px;
      background: var(--vscode-textBlockQuote-background);
      border-bottom: 1px solid var(--vscode-panel-border);
      font-size: 12px;
    }
    .preview-toggle {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      background: transparent;
      color: var(--vscode-foreground);
      border: none;
      padding: 0;
      cursor: pointer;
      font-weight: 600;
    }
    .preview-meta {
      color: var(--vscode-descriptionForeground);
      font-size: 11px;
    }
    .preview-content {
      margin: 0;
      padding: 8px 10px;
      max-height: 220px;
      overflow: auto;
      font-family: var(--vscode-editor-font-family);
      font-size: 12px;
      white-space: pre-wrap;
      word-break: break-word;
    }
    .empty-row {
      color: var(--vscode-descriptionForeground);
      font-style: italic;
      text-align: center;
      padding: 12px;
    }
    .footer {
      display: flex;
      justify-content: space-between;
      gap: 10px;
      flex-wrap: wrap;
      align-items: center;
    }
    .btn-group {
      display: flex;
      gap: 8px;
      flex-wrap: wrap;
    }
    button {
      padding: 6px 12px;
      border: none;
      border-radius: 2px;
      cursor: pointer;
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
    button:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }
  </style>
</head>
<body>
  <h2>Synchronize Incoming Changes</h2>
  <div class="meta">Local files differ from the incoming session state from <b>${safePeer}</b>. Review and choose how to synchronize each file.</div>

  <div id="summary" class="summary"></div>
  <div id="readonlyBanner" class="banner readonly hidden"></div>
  <div id="timelineBanner" class="banner hidden"></div>

  <div class="toolbar">
    <input id="searchInput" class="search-input" type="search" placeholder="Filter by path or project..." />
    <div id="filterChips" class="chips">
      <button type="button" class="chip active" data-filter="ALL">All</button>
      <button type="button" class="chip" data-filter="CONFLICTS">Conflicts</button>
      <button type="button" class="chip" data-filter="LOCAL">Local</button>
      <button type="button" class="chip" data-filter="REMOTE">Remote</button>
    </div>
  </div>

  <div class="table-wrap">
    <table>
      <thead>
        <tr>
          <th id="projectColHeader">Project</th>
          <th>Path</th>
          <th>Status</th>
          <th>Action</th>
        </tr>
      </thead>
      <tbody id="rowsBody"></tbody>
    </table>
  </div>

  <div class="preview-box">
    <div class="preview-header">
      <button id="previewToggleBtn" type="button" class="preview-toggle">▾ Local File Preview</button>
      <span id="previewMeta" class="preview-meta">Select a file row to inspect its local contents.</span>
    </div>
    <pre id="previewContent" class="preview-content"></pre>
  </div>

  <div class="footer">
    <div class="btn-group">
      <button id="acceptAllRemoteBtn" type="button">Accept All Remote</button>
      <button id="pushAllBtn" type="button">Push All to Host</button>
      <button id="checkoutNewBtn" type="button">Check Out to New Folder</button>
    </div>
    <div class="btn-group">
      <button id="cancelBtn" type="button">Cancel</button>
      <button id="syncBtn" type="button" class="primary">Synchronize</button>
    </div>
  </div>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const summaryEl = document.getElementById('summary');
    const readonlyBanner = document.getElementById('readonlyBanner');
    const timelineBanner = document.getElementById('timelineBanner');
    const searchInput = document.getElementById('searchInput');
    const filterChips = Array.from(document.querySelectorAll('.chip'));
    const projectColHeader = document.getElementById('projectColHeader');
    const rowsBody = document.getElementById('rowsBody');
    const previewToggleBtn = document.getElementById('previewToggleBtn');
    const previewMeta = document.getElementById('previewMeta');
    const previewContent = document.getElementById('previewContent');
    const pushAllBtn = document.getElementById('pushAllBtn');

    let promptEvent = null;
    let hasWriteAccess = true;
    let statusFilter = 'ALL';
    let searchQuery = '';
    let previewExpanded = true;
    let selectedRowKey = null;
    // refPointId -> Map<relativePath, FileSyncResolution>
    const resolutionMap = new Map();
    let flatRows = [];

    function isConflictStatus(status) {
      return status === 'CONFLICT' || status === 'MODIFIED';
    }

    function isLocalStatus(status) {
      return status === 'LOCAL_ONLY_CHANGED' || status === 'LOCAL_ONLY';
    }

    function isRemoteStatus(status) {
      return status === 'REMOTE_ONLY_CHANGED' || status === 'REMOTE_ONLY';
    }

    function statusLabel(status) {
      switch (status) {
        case 'CONFLICT': return 'Conflict';
        case 'MODIFIED': return 'Modified';
        case 'LOCAL_ONLY_CHANGED': return 'Local change';
        case 'LOCAL_ONLY': return 'Local only';
        case 'REMOTE_ONLY_CHANGED': return 'Remote change';
        case 'REMOTE_ONLY': return 'Remote only';
        default: return status;
      }
    }

    function statusClass(status) {
      if (isConflictStatus(status)) return 'status-badge status-conflict';
      if (isLocalStatus(status)) return 'status-badge status-local';
      return 'status-badge status-remote';
    }

    function formatBytes(bytes) {
      if (typeof bytes !== 'number' || bytes < 0) return '—';
      if (bytes < 1024) return bytes + ' B';
      if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
      return (bytes / (1024 * 1024)).toFixed(2) + ' MB';
    }

    function getResolution(projId, relPath, fallback) {
      const m = resolutionMap.get(projId);
      const val = m ? m.get(relPath) : fallback;
      if (!hasWriteAccess && (val === 'PUSH' || val === 'MERGE')) {
        return 'PULL';
      }
      return val || 'PULL';
    }

    function setResolution(projId, relPath, value) {
      let m = resolutionMap.get(projId);
      if (!m) {
        m = new Map();
        resolutionMap.set(projId, m);
      }
      m.set(relPath, !hasWriteAccess && (value === 'PUSH' || value === 'MERGE') ? 'PULL' : value);
    }

    function rowKey(row) {
      return row.proj.referencePointId + '\\0' + row.entry.relativePath;
    }

    function renderSummaryAndBanners() {
      summaryEl.innerHTML = '';
      if (!promptEvent) return;
      let conflicts = 0;
      let locals = 0;
      let remotes = 0;
      const changedProjects = [];
      const changesNotes = [];

      promptEvent.projects.forEach((p) => {
        conflicts += p.conflictCount || 0;
        locals += p.localCount || 0;
        remotes += p.remoteCount || 0;
        if (p.timelineChanged) {
          changedProjects.push(p.referencePointName);
        } else if (typeof p.serverChangesSince === 'number' && p.serverChangesSince > 0) {
          changesNotes.push(p.referencePointName + ': ' + p.serverChangesSince + ' server changes since last sync');
        }
      });

      const addPill = (text, cls) => {
        const span = document.createElement('span');
        span.className = 'pill ' + cls;
        span.textContent = text;
        summaryEl.appendChild(span);
      };
      addPill('Conflicts: ' + conflicts, 'conflict');
      addPill('Local: ' + locals, 'local');
      addPill('Remote: ' + remotes, 'remote');

      if (!hasWriteAccess) {
        readonlyBanner.textContent =
          'Read-only access: PUSH and MERGE are disabled. You can PULL remote files or EXCLUDE_LOCAL to keep local files unsynchronized.';
        readonlyBanner.classList.remove('hidden');
        pushAllBtn.disabled = true;
        pushAllBtn.classList.add('hidden');
      } else {
        readonlyBanner.classList.add('hidden');
        pushAllBtn.disabled = false;
        pushAllBtn.classList.remove('hidden');
      }

      if (changedProjects.length > 0) {
        timelineBanner.className = 'banner warn';
        timelineBanner.textContent =
          'Server timeline changed or rolled back since last sync for: ' + changedProjects.join(', ') + '. Review differences carefully before synchronizing.';
        timelineBanner.classList.remove('hidden');
      } else if (changesNotes.length > 0) {
        timelineBanner.className = 'banner';
        timelineBanner.textContent = changesNotes.join(' • ');
        timelineBanner.classList.remove('hidden');
      } else {
        timelineBanner.classList.add('hidden');
      }
    }

    function updatePreview(row) {
      previewContent.classList.toggle('hidden', !previewExpanded);
      previewToggleBtn.textContent = (previewExpanded ? '▾' : '▸') + ' Local File Preview';
      if (!row) {
        previewMeta.textContent = 'Select a file row to inspect its local contents.';
        previewContent.textContent = '';
        return;
      }
      const e = row.entry;
      previewMeta.textContent =
        row.proj.referencePointName + '/' + e.relativePath +
        ' • Local: ' + (e.localExists ? formatBytes(e.localSize) : 'deleted') +
        ' • Remote: ' + (e.remoteExists ? formatBytes(e.remoteSize) : 'deleted');
      if (!e.localExists) {
        previewContent.textContent = '[deleted locally]';
      } else if (e.binary) {
        previewContent.textContent = '[binary file]';
      } else if (typeof e.preview === 'string') {
        previewContent.textContent = e.preview.length > 0 ? e.preview : '[empty file]';
      } else {
        previewContent.textContent = '[no preview available]';
      }
    }

    function getFilteredRows() {
      const q = searchQuery.trim().toLowerCase();
      return flatRows.filter((row) => {
        const status = row.entry.status;
        if (statusFilter === 'CONFLICTS' && !isConflictStatus(status)) return false;
        if (statusFilter === 'LOCAL' && !isLocalStatus(status)) return false;
        if (statusFilter === 'REMOTE' && !isRemoteStatus(status)) return false;
        if (q) {
          const hay = (row.proj.referencePointName + '/' + row.entry.relativePath).toLowerCase();
          if (!hay.includes(q)) return false;
        }
        return true;
      });
    }

    function renderTable() {
      rowsBody.innerHTML = '';
      const showProjectCol = promptEvent && promptEvent.projects.length > 1;
      projectColHeader.classList.toggle('hidden', !showProjectCol);

      const filtered = getFilteredRows();
      if (filtered.length === 0) {
        const tr = document.createElement('tr');
        const td = document.createElement('td');
        td.colSpan = showProjectCol ? 4 : 3;
        td.className = 'empty-row';
        td.textContent = 'No matching files.';
        tr.appendChild(td);
        rowsBody.appendChild(tr);
        updatePreview(null);
        return;
      }

      let selectedRowObj = null;
      filtered.forEach((row) => {
        const key = rowKey(row);
        if (key === selectedRowKey) {
          selectedRowObj = row;
        }
        const tr = document.createElement('tr');
        if (key === selectedRowKey) {
          tr.classList.add('selected');
        }

        if (showProjectCol) {
          const tdProj = document.createElement('td');
          tdProj.textContent = row.proj.referencePointName;
          tr.appendChild(tdProj);
        }

        const tdPath = document.createElement('td');
        tdPath.className = 'path-cell';
        tdPath.textContent = row.entry.relativePath;
        const openUsers = Array.isArray(row.entry.openByRemoteUsers) ? row.entry.openByRemoteUsers : [];
        const currentAction = getResolution(row.proj.referencePointId, row.entry.relativePath, row.entry.defaultResolution);
        if (openUsers.length > 0) {
          const isOverwrite = currentAction === 'PUSH' || currentAction === 'MERGE';
          const badge = document.createElement('span');
          badge.className = isOverwrite ? 'open-badge strong' : 'open-badge';
          badge.textContent = isOverwrite
            ? 'Open by ' + openUsers.join(', ') + ' (PUSH/MERGE will overwrite)'
            : 'Open by ' + openUsers.join(', ');
          tdPath.appendChild(badge);
        }
        tr.appendChild(tdPath);

        const tdStatus = document.createElement('td');
        const sBadge = document.createElement('span');
        sBadge.className = statusClass(row.entry.status);
        sBadge.textContent = statusLabel(row.entry.status);
        tdStatus.appendChild(sBadge);
        tr.appendChild(tdStatus);

        const tdAction = document.createElement('td');
        const select = document.createElement('select');
        const options = [['PULL', 'PULL (use remote)']];
        if (hasWriteAccess) {
          options.push(['PUSH', 'PUSH (use local)']);
          if (row.entry.canMerge) {
            options.push(['MERGE', 'MERGE']);
          }
        }
        options.push(['EXCLUDE_LOCAL', 'EXCLUDE_LOCAL (keep local)']);
        options.forEach(([val, label]) => {
          const opt = document.createElement('option');
          opt.value = val;
          opt.textContent = label;
          if (val === currentAction) {
            opt.selected = true;
          }
          select.appendChild(opt);
        });
        select.addEventListener('click', (ev) => ev.stopPropagation());
        select.addEventListener('change', () => {
          setResolution(row.proj.referencePointId, row.entry.relativePath, select.value);
          renderTable();
        });
        tdAction.appendChild(select);
        tr.appendChild(tdAction);

        tr.addEventListener('click', () => {
          selectedRowKey = key;
          renderTable();
        });

        rowsBody.appendChild(tr);
      });

      if (!selectedRowObj && filtered.length > 0) {
        selectedRowObj = filtered[0];
        selectedRowKey = rowKey(selectedRowObj);
      }
      updatePreview(selectedRowObj);
    }

    function initFromEvent(ev) {
      promptEvent = ev;
      hasWriteAccess = Boolean(ev.hasWriteAccess);
      flatRows = [];
      resolutionMap.clear();
      (ev.projects || []).forEach((proj) => {
        const map = new Map();
        (proj.entries || []).forEach((entry) => {
          const def = !hasWriteAccess && (entry.defaultResolution === 'PUSH' || entry.defaultResolution === 'MERGE')
            ? 'PULL'
            : (entry.defaultResolution === 'MERGE' && !entry.canMerge ? 'PULL' : (entry.defaultResolution || 'PULL'));
          map.set(entry.relativePath, def);
          flatRows.push({ proj, entry });
        });
        resolutionMap.set(proj.referencePointId, map);
      });
      selectedRowKey = flatRows.length > 0 ? rowKey(flatRows[0]) : null;
      renderSummaryAndBanners();
      renderTable();
    }

    searchInput.addEventListener('input', () => {
      searchQuery = searchInput.value || '';
      renderTable();
    });

    filterChips.forEach((chip) => {
      chip.addEventListener('click', () => {
        statusFilter = chip.dataset.filter || 'ALL';
        filterChips.forEach((c) => c.classList.toggle('active', c === chip));
        renderTable();
      });
    });

    previewToggleBtn.addEventListener('click', () => {
      previewExpanded = !previewExpanded;
      const current = flatRows.find((r) => rowKey(r) === selectedRowKey) || null;
      updatePreview(current);
    });

    document.getElementById('acceptAllRemoteBtn').addEventListener('click', () => {
      flatRows.forEach((row) => setResolution(row.proj.referencePointId, row.entry.relativePath, 'PULL'));
      renderTable();
    });

    pushAllBtn.addEventListener('click', () => {
      if (!hasWriteAccess) return;
      flatRows.forEach((row) => setResolution(row.proj.referencePointId, row.entry.relativePath, 'PUSH'));
      renderTable();
    });

    document.getElementById('checkoutNewBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'checkoutNewFolder' });
    });

    document.getElementById('cancelBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'cancel' });
    });

    document.getElementById('syncBtn').addEventListener('click', () => {
      const resolutions = {};
      resolutionMap.forEach((map, projId) => {
        const obj = {};
        map.forEach((val, relPath) => {
          obj[relPath] = !hasWriteAccess && (val === 'PUSH' || val === 'MERGE') ? 'PULL' : val;
        });
        resolutions[projId] = obj;
      });
      vscode.postMessage({ command: 'apply', resolutions });
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (msg && msg.command === 'init' && msg.event) {
        initFromEvent(msg.event);
      }
    });

    vscode.postMessage({ command: 'ready' });
  </script>
</body>
</html>`;
  }
}
