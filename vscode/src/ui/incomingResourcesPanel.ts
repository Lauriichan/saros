import * as crypto from 'crypto';
import * as vscode from 'vscode';
import { ProjectType, SelectionFilterParams } from '../protocol';
import { IncomingTargetMode } from '../util/workspaceProjects';

export interface IncomingProjectRow {
  id: string;
  name: string;
  projectType?: ProjectType;
  mode: IncomingTargetMode;
  targetPath: string;
  files?: string[];
}

/**
 * Unified Incoming Resources Webview Panel matching Eclipse & IntelliJ:
 * - Project mapping table with detected type, Eclipse-style workspace defaults, Browse buttons
 * - Collapsible "Files to Synchronize" hierarchical checkbox tree with Select All / Deselect All
 *   and live counter, producing per-project `SelectionFilterParams` for `ShareSelectionFilter`.
 * 100% VSCodium-compatible & CSP-safe (zero inline style attributes).
 */
export class IncomingResourcesPanel {
  public static readonly viewType = 'saros.incomingResources';

  public static show(
    peerJid: string,
    initialRows: IncomingProjectRow[],
    onAccept: (
      mappings: Record<string, string>,
      filters: Record<string, SelectionFilterParams>
    ) => Promise<void> | void,
    onDecline: () => Promise<void> | void
  ): void {
    const panel = vscode.window.createWebviewPanel(
      IncomingResourcesPanel.viewType,
      `Incoming Projects from ${peerJid}`,
      vscode.ViewColumn.Active,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );

    const rows = initialRows.map((r) => ({ ...r }));
    let settled = false;
    const nonce = crypto.randomBytes(16).toString('base64');
    panel.webview.html = IncomingResourcesPanel.buildHtml(nonce, peerJid);

    const sendRows = () => {
      void panel.webview.postMessage({ command: 'rows', rows });
    };

    panel.webview.onDidReceiveMessage(
      async (msg: {
        command: 'ready' | 'browse' | 'updatePath' | 'accept' | 'decline';
        id?: string;
        path?: string;
        mappings?: Record<string, string>;
        filters?: Record<string, SelectionFilterParams>;
      }) => {
        if (msg.command === 'ready') {
          sendRows();
        } else if (msg.command === 'browse' && msg.id) {
          const row = rows.find((r) => r.id === msg.id);
          if (!row) {
            return;
          }
          const picked = await vscode.window.showOpenDialog({
            canSelectFiles: false,
            canSelectFolders: true,
            canSelectMany: false,
            openLabel: `Map "${row.name}" here`,
            title: `Select local folder for "${row.name}"`,
          });
          if (picked && picked.length > 0) {
            row.targetPath = picked[0].fsPath;
            row.mode = 'none';
            sendRows();
          }
        } else if (msg.command === 'updatePath' && msg.id) {
          const row = rows.find((r) => r.id === msg.id);
          if (row && typeof msg.path === 'string') {
            row.targetPath = msg.path;
          }
        } else if (msg.command === 'accept') {
          const mappings: Record<string, string> = {};
          for (const r of rows) {
            const val = (msg.mappings?.[r.id] ?? r.targetPath ?? '').trim();
            if (!val) {
              void panel.webview.postMessage({
                command: 'error',
                text: `Please choose a destination folder for "${r.name}".`,
              });
              return;
            }
            mappings[r.id] = val;
          }
          settled = true;
          panel.dispose();
          await onAccept(mappings, msg.filters ?? {});
        } else if (msg.command === 'decline') {
          settled = true;
          panel.dispose();
          await onDecline();
        }
      }
    );

    panel.onDidDispose(() => {
      if (!settled) {
        settled = true;
        void onDecline();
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
  <title>Incoming Projects</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
      max-width: 960px;
    }
    h2 { margin: 0 0 6px 0; font-size: 16px; }
    h3 { margin: 18px 0 6px 0; font-size: 14px; }
    .meta {
      color: var(--vscode-descriptionForeground);
      font-size: 12px;
      margin-bottom: 12px;
    }
    .error {
      color: var(--vscode-errorForeground);
      margin-bottom: 10px;
      font-size: 12px;
    }
    .hidden { display: none; }
    table {
      width: 100%;
      border-collapse: collapse;
      margin-bottom: 14px;
    }
    th, td {
      text-align: left;
      padding: 7px 8px;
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
      font-size: 10px;
      padding: 1px 6px;
      border-radius: 3px;
      border: 1px solid var(--vscode-panel-border);
      color: var(--vscode-descriptionForeground);
      margin-left: 6px;
    }
    .path-cell {
      display: flex;
      gap: 6px;
      align-items: center;
    }
    input[type="text"] {
      flex: 1;
      min-width: 240px;
      padding: 4px 7px;
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      border-radius: 2px;
      font-family: var(--vscode-editor-font-family);
      font-size: 12px;
    }
    button {
      padding: 5px 12px;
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
    .tree-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      margin-bottom: 6px;
      flex-wrap: wrap;
    }
    .tree-tools {
      display: flex;
      align-items: center;
      gap: 6px;
    }
    .counter {
      color: var(--vscode-descriptionForeground);
      font-size: 12px;
      margin-right: 6px;
    }
    .tree-box {
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      padding: 8px 10px;
      max-height: 360px;
      overflow-y: auto;
      margin-bottom: 14px;
    }
    .tree-row {
      display: flex;
      align-items: center;
      gap: 5px;
      line-height: 1.65;
      white-space: nowrap;
    }
    .tree-toggle {
      background: transparent;
      color: var(--vscode-foreground);
      padding: 0 3px;
      width: 16px;
      font-size: 11px;
      cursor: pointer;
      border: none;
    }
    .tree-spacer {
      display: inline-block;
      width: 16px;
    }
    .tree-label {
      display: flex;
      align-items: center;
      gap: 5px;
      cursor: pointer;
    }
    .tree-label.root {
      font-weight: 600;
    }
    .tree-empty {
      color: var(--vscode-descriptionForeground);
      font-style: italic;
      font-size: 12px;
      padding: 4px 0;
    }
    .actions { display: flex; gap: 8px; }
  </style>
</head>
<body>
  <h2>Incoming Projects from ${safePeer}</h2>
  <div class="meta">Review destination folders and choose which files to synchronize (open VS Code folder is used as an Eclipse-style workspace).</div>
  <div id="error" class="error hidden"></div>
  <table>
    <thead>
      <tr>
        <th>Project</th>
        <th>Mode</th>
        <th>Destination Path</th>
      </tr>
    </thead>
    <tbody id="rowsBody"></tbody>
  </table>

  <div id="filesSection" class="hidden">
    <div class="tree-header">
      <h3>Files to Synchronize</h3>
      <div class="tree-tools">
        <span id="fileCounter" class="counter"></span>
        <button id="selectAllBtn" type="button">Select All</button>
        <button id="deselectAllBtn" type="button">Deselect All</button>
      </div>
    </div>
    <div id="treeBox" class="tree-box"></div>
  </div>

  <div class="actions">
    <button id="acceptBtn" type="button" class="primary">Accept</button>
    <button id="declineBtn" type="button">Decline</button>
  </div>
  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const rowsBody = document.getElementById('rowsBody');
    const errorEl = document.getElementById('error');
    const filesSection = document.getElementById('filesSection');
    const treeBox = document.getElementById('treeBox');
    const fileCounter = document.getElementById('fileCounter');

    let currentRows = [];
    // Per-project file selection map: projectId -> Map<filePath, boolean>
    const projectFileState = new Map();
    // UI DOM references per project tree for cascading & indeterminate updates
    let treeNodesByProject = new Map();

    function modeLabel(mode) {
      if (mode === 'existing-workspace' || mode === 'existing-child') return 'Use existing';
      if (mode === 'create-child') return 'Create new in workspace';
      return 'Custom folder';
    }

    function buildTreeModel(projectName, files) {
      const root = { name: projectName, relPath: '', isDir: true, children: new Map(), parent: null };
      (files || []).forEach((raw) => {
        const clean = String(raw || '').replace(/\\\\/g, '/').replace(/^\\/+/, '');
        if (!clean) return;
        const parts = clean.split('/').filter(Boolean);
        let cur = root;
        let acc = '';
        for (let i = 0; i < parts.length; i++) {
          const part = parts[i];
          acc = acc ? acc + '/' + part : part;
          const isLeaf = i === parts.length - 1;
          let child = cur.children.get(part);
          if (!child) {
            child = {
              name: part,
              relPath: acc,
              isDir: !isLeaf,
              children: new Map(),
              parent: cur,
            };
            cur.children.set(part, child);
          } else if (!isLeaf) {
            child.isDir = true;
          }
          cur = child;
        }
      });
      return root;
    }

    function collectLeafPaths(node, out) {
      if (!node.isDir) {
        out.push(node.relPath);
        return;
      }
      node.children.forEach((child) => collectLeafPaths(child, out));
    }

    function updateCounter() {
      let total = 0;
      let selected = 0;
      projectFileState.forEach((fileMap) => {
        fileMap.forEach((checked) => {
          total += 1;
          if (checked) selected += 1;
        });
      });
      fileCounter.textContent = selected + ' / ' + total + ' files selected';
    }

    function syncCheckboxesForProject(projectId) {
      const fileMap = projectFileState.get(projectId);
      const records = treeNodesByProject.get(projectId) || [];
      // Walk bottom-up by updating leaves first, then directories
      for (let i = records.length - 1; i >= 0; i--) {
        const rec = records[i];
        if (!rec.node.isDir) {
          const checked = Boolean(fileMap && fileMap.get(rec.node.relPath));
          rec.checkbox.checked = checked;
          rec.checkbox.indeterminate = false;
        } else {
          const leaves = [];
          collectLeafPaths(rec.node, leaves);
          if (leaves.length === 0) {
            rec.checkbox.checked = true;
            rec.checkbox.indeterminate = false;
          } else {
            let checkedCount = 0;
            leaves.forEach((p) => {
              if (fileMap && fileMap.get(p)) checkedCount += 1;
            });
            rec.checkbox.checked = checkedCount === leaves.length;
            rec.checkbox.indeterminate = checkedCount > 0 && checkedCount < leaves.length;
          }
        }
      }
      updateCounter();
    }

    function setSubtreeVisibility(childrenContainer, expanded, toggleBtn) {
      if (!childrenContainer) return;
      childrenContainer.classList.toggle('hidden', !expanded);
      if (toggleBtn) {
        toggleBtn.textContent = expanded ? '▾' : '▸';
      }
    }

    function renderTreeNode(projectId, node, depth, records, container) {
      const row = document.createElement('div');
      row.className = 'tree-row';
      row.dataset.indent = String(depth * 18);
      row.style.paddingLeft = (depth * 18) + 'px';

      let childrenContainer = null;
      let toggleBtn = null;
      if (node.isDir && node.children.size > 0) {
        toggleBtn = document.createElement('button');
        toggleBtn.type = 'button';
        toggleBtn.className = 'tree-toggle';
        toggleBtn.textContent = '▾';
        row.appendChild(toggleBtn);
      } else {
        const spacer = document.createElement('span');
        spacer.className = 'tree-spacer';
        row.appendChild(spacer);
      }

      const label = document.createElement('label');
      label.className = depth === 0 ? 'tree-label root' : 'tree-label';
      const cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = true;
      const text = document.createElement('span');
      text.textContent = (node.isDir ? '📁 ' : '📄 ') + node.name;
      label.appendChild(cb);
      label.appendChild(text);
      row.appendChild(label);
      container.appendChild(row);

      records.push({ node, checkbox: cb });

      cb.addEventListener('change', () => {
        const fileMap = projectFileState.get(projectId);
        if (!fileMap) return;
        const checked = Boolean(cb.checked);
        const leaves = [];
        collectLeafPaths(node, leaves);
        leaves.forEach((p) => fileMap.set(p, checked));
        syncCheckboxesForProject(projectId);
      });

      if (node.isDir && node.children.size > 0) {
        childrenContainer = document.createElement('div');
        container.appendChild(childrenContainer);
        let expanded = true;
        toggleBtn.addEventListener('click', () => {
          expanded = !expanded;
          setSubtreeVisibility(childrenContainer, expanded, toggleBtn);
        });
        const sortedChildren = Array.from(node.children.values()).sort((a, b) => {
          if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
          return a.name.localeCompare(b.name);
        });
        sortedChildren.forEach((child) => {
          renderTreeNode(projectId, child, depth + 1, records, childrenContainer);
        });
      }
    }

    function renderFilesTree(rows) {
      treeBox.innerHTML = '';
      treeNodesByProject = new Map();
      let anyFiles = false;

      rows.forEach((r) => {
        const files = Array.isArray(r.files) ? r.files : [];
        if (files.length === 0) {
          return;
        }
        anyFiles = true;
        if (!projectFileState.has(r.id)) {
          const map = new Map();
          files.forEach((f) => {
            const clean = String(f || '').replace(/\\\\/g, '/').replace(/^\\/+/, '');
            if (clean) map.set(clean, true);
          });
          projectFileState.set(r.id, map);
        }
        const model = buildTreeModel(r.name, files);
        const records = [];
        treeNodesByProject.set(r.id, records);
        renderTreeNode(r.id, model, 0, records, treeBox);
        syncCheckboxesForProject(r.id);
      });

      filesSection.classList.toggle('hidden', !anyFiles);
      if (anyFiles) {
        updateCounter();
      }
    }

    function render(rows) {
      currentRows = rows || [];
      rowsBody.innerHTML = '';
      currentRows.forEach((r) => {
        const tr = document.createElement('tr');
        const tdName = document.createElement('td');
        tdName.textContent = r.name;
        if (r.projectType) {
          const badge = document.createElement('span');
          badge.className = 'badge';
          badge.textContent = r.projectType;
          tdName.appendChild(badge);
        }

        const tdMode = document.createElement('td');
        tdMode.textContent = modeLabel(r.mode);

        const tdPath = document.createElement('td');
        const cell = document.createElement('div');
        cell.className = 'path-cell';
        const input = document.createElement('input');
        input.type = 'text';
        input.value = r.targetPath || '';
        input.addEventListener('input', () => {
          r.targetPath = input.value;
          vscode.postMessage({ command: 'updatePath', id: r.id, path: input.value });
        });
        const browseBtn = document.createElement('button');
        browseBtn.type = 'button';
        browseBtn.textContent = 'Browse…';
        browseBtn.addEventListener('click', () => {
          vscode.postMessage({ command: 'browse', id: r.id });
        });
        cell.appendChild(input);
        cell.appendChild(browseBtn);
        tdPath.appendChild(cell);

        tr.appendChild(tdName);
        tr.appendChild(tdMode);
        tr.appendChild(tdPath);
        rowsBody.appendChild(tr);
      });

      renderFilesTree(currentRows);
    }

    document.getElementById('selectAllBtn').addEventListener('click', () => {
      projectFileState.forEach((fileMap, projectId) => {
        fileMap.forEach((_, key) => fileMap.set(key, true));
        syncCheckboxesForProject(projectId);
      });
    });

    document.getElementById('deselectAllBtn').addEventListener('click', () => {
      projectFileState.forEach((fileMap, projectId) => {
        fileMap.forEach((_, key) => fileMap.set(key, false));
        syncCheckboxesForProject(projectId);
      });
    });

    document.getElementById('acceptBtn').addEventListener('click', () => {
      const mappings = {};
      const filters = {};
      currentRows.forEach((r) => {
        mappings[r.id] = r.targetPath || '';
        const included = [];
        const excluded = [];
        const fileMap = projectFileState.get(r.id);
        if (fileMap && fileMap.size > 0) {
          const topGroups = new Map();
          fileMap.forEach((checked, relPath) => {
            const slashIdx = relPath.indexOf('/');
            if (slashIdx === -1) {
              if (checked) included.push(relPath);
              else excluded.push(relPath);
            } else {
              const top = relPath.slice(0, slashIdx);
              let group = topGroups.get(top);
              if (!group) {
                group = { hasChecked: false, unchecked: [] };
                topGroups.set(top, group);
              }
              if (checked) {
                group.hasChecked = true;
              } else {
                group.unchecked.push(relPath);
              }
            }
          });
          topGroups.forEach((group, top) => {
            if (group.hasChecked) {
              included.push(top);
              group.unchecked.forEach((p) => excluded.push(p));
            } else {
              excluded.push(top);
            }
          });
        }
        filters[r.id] = {
          included,
          excluded,
          excludeUnlistedRootFiles: true,
        };
      });
      vscode.postMessage({ command: 'accept', mappings, filters });
    });

    document.getElementById('declineBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'decline' });
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg) return;
      if (msg.command === 'rows') {
        errorEl.classList.add('hidden');
        render(msg.rows);
      } else if (msg.command === 'error') {
        errorEl.textContent = msg.text || '';
        errorEl.classList.remove('hidden');
      }
    });

    vscode.postMessage({ command: 'ready' });
  </script>
</body>
</html>`;
  }
}
