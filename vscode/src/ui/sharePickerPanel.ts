import * as vscode from 'vscode';
import * as crypto from 'crypto';
import { ShareTreeNode } from '../protocol';
import { escapeHtml } from '../util/timestamp';

export interface SharePickerOptions {
  mode?: 'share' | 'addToSession';
}

/**
 * Checkbox tree picker Webview for sharing a workspace folder or adding a
 * project to an active session with `.sarosignore` and `.gitignore` awareness
 * backed by `saros/session/getShareTree` and `saros/session/setShareFilter`.
 */
export class SharePickerPanel {
  public static readonly viewType = 'saros.sharePicker';

  public static show(
    folderPath: string,
    targetJid: string,
    tree: ShareTreeNode,
    onConfirm: (excludedPaths: string[], includedPaths: string[]) => Promise<void> | void,
    options?: SharePickerOptions
  ): void {
    const mode = options?.mode ?? 'share';
    const panelTitle =
      mode === 'addToSession'
        ? `Add ${tree.name || folderPath} to Session`
        : `Share ${tree.name || folderPath}`;
    const panel = vscode.window.createWebviewPanel(
      SharePickerPanel.viewType,
      panelTitle,
      vscode.ViewColumn.Active,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );

    const nonce = crypto.randomBytes(16).toString('base64');
    panel.webview.html = SharePickerPanel.buildHtml(nonce, folderPath, targetJid, tree, mode);

    panel.webview.onDidReceiveMessage(
      async (msg: {
        command: string;
        excludedPaths?: string[];
        includedPaths?: string[];
      }) => {
        if (msg.command === 'confirm') {
          await onConfirm(msg.excludedPaths ?? [], msg.includedPaths ?? []);
          panel.dispose();
        } else if (msg.command === 'cancel') {
          panel.dispose();
        }
      }
    );
  }

  private static sortChildren(children: ShareTreeNode[]): ShareTreeNode[] {
    return [...children].sort((a, b) => {
      if (a.isDirectory !== b.isDirectory) {
        return a.isDirectory ? -1 : 1;
      }
      return a.name.localeCompare(b.name);
    });
  }

  private static renderNode(node: ShareTreeNode, depth: number): string {
    const sortedChildren = SharePickerPanel.sortChildren(node.children ?? []);
    if (depth === 0) {
      return sortedChildren
        .map((child) => SharePickerPanel.renderNode(child, 1))
        .join('\n');
    }

    const checked = node.excluded ? '' : 'checked';
    const indent = (depth - 1) * 18;
    const hasChildren = node.isDirectory && sortedChildren.length > 0;
    const startCollapsed =
      hasChildren &&
      (Boolean(node.excluded || node.gitIgnored || node.sarosIgnored) || depth > 1);
    const badges: string[] = [];
    if (node.gitIgnored) {
      badges.push('<span class="badge git">.gitignore</span>');
    }
    if (node.sarosIgnored) {
      badges.push('<span class="badge saros">.sarosignore</span>');
    }
    const icon = node.isDirectory ? '📁' : '📄';
    const toggleControl = hasChildren
      ? `<button type="button" class="tree-toggle" aria-expanded="${startCollapsed ? 'false' : 'true'}" title="Expand or collapse folder">${startCollapsed ? '▸' : '▾'}</button>`
      : '<span class="tree-spacer"></span>';
    const itemContent = hasChildren
      ? `<input type="checkbox" class="node-cb" data-path="${escapeHtml(node.relativePath)}" data-dir="1" data-git-ignored="${node.gitIgnored ? '1' : '0'}" ${checked} />
         <span class="dir-label" role="button" tabindex="0">
           <span class="icon">${icon}</span>
           <span class="name">${escapeHtml(node.name)}</span>
           ${badges.join(' ')}
         </span>`
      : `<label class="tree-label">
           <input type="checkbox" class="node-cb" data-path="${escapeHtml(node.relativePath)}" data-dir="${node.isDirectory ? '1' : '0'}" data-git-ignored="${node.gitIgnored ? '1' : '0'}" ${checked} />
           <span class="icon">${icon}</span>
           <span class="name">${escapeHtml(node.name)}</span>
           ${badges.join(' ')}
         </label>`;

    const childrenHtml = hasChildren
      ? `<div class="children${startCollapsed ? ' collapsed' : ''}">${sortedChildren
          .map((child) => SharePickerPanel.renderNode(child, depth + 1))
          .join('\n')}</div>`
      : '';

    return `<div class="node-branch">
      <div class="row" data-indent="${indent}">
        ${toggleControl}
        ${itemContent}
      </div>
      ${childrenHtml}
    </div>`;
  }

  private static buildHtml(
    nonce: string,
    folderPath: string,
    targetJid: string,
    tree: ShareTreeNode,
    mode: 'share' | 'addToSession'
  ): string {
    const rows = SharePickerPanel.renderNode(tree, 0);
    const heading = mode === 'addToSession' ? 'Add Project to Session' : 'Share Workspace Folder';
    const metaHtml =
      mode === 'addToSession'
        ? `Folder: <b>${escapeHtml(folderPath)}</b><br/>Unchecked items will be excluded and saved to <code>.sarosignore</code>.`
        : `Folder: <b>${escapeHtml(folderPath)}</b> &rarr; Invite: <b>${escapeHtml(targetJid)}</b><br/>Unchecked items will be excluded and saved to <code>.sarosignore</code>.`;
    const primaryLabel =
      mode === 'addToSession'
        ? 'Save .sarosignore &amp; Add to Session'
        : 'Save .sarosignore &amp; Share';
    return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
    }
    h2 { margin: 0 0 4px 0; font-size: 16px; }
    .meta { color: var(--vscode-descriptionForeground); margin-bottom: 12px; font-size: 12px; }
    .tree-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      margin-bottom: 6px;
      flex-wrap: wrap;
    }
    .tree-title {
      font-size: 12px;
      font-weight: 600;
      color: var(--vscode-descriptionForeground);
    }
    .tree-tools {
      display: flex;
      align-items: center;
      gap: 6px;
      flex-wrap: wrap;
    }
    .tree-tools button {
      padding: 4px 10px;
      font-size: 12px;
    }
    .tree {
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      padding: 8px 10px;
      max-height: 60vh;
      overflow-y: auto;
      margin-bottom: 14px;
    }
    .row {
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
      flex-shrink: 0;
    }
    .tree-spacer {
      display: inline-block;
      width: 16px;
      flex-shrink: 0;
    }
    .tree-label, .dir-label {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      cursor: pointer;
      user-select: none;
    }
    .children.collapsed {
      display: none;
    }
    .badge {
      font-size: 10px;
      padding: 0 5px;
      border-radius: 3px;
      border: 1px solid var(--vscode-panel-border);
      color: var(--vscode-descriptionForeground);
    }
    .badge.saros { border-color: var(--vscode-focusBorder); }
    .actions { display: flex; gap: 8px; }
    button {
      padding: 6px 14px;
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
    button.secondary {
      background: var(--vscode-button-secondaryBackground);
      color: var(--vscode-button-secondaryForeground);
    }
  </style>
</head>
<body>
  <h2>${heading}</h2>
  <div class="meta">${metaHtml}</div>
  <div class="tree-header">
    <span class="tree-title">Files to Share</span>
    <div class="tree-tools">
      <button id="expandAllBtn" type="button">Expand All</button>
      <button id="collapseAllBtn" type="button">Collapse All</button>
      <button id="selectAllBtn" type="button">Select All</button>
      <button id="deselectAllBtn" type="button">Deselect All</button>
    </div>
  </div>
  <div class="tree">${rows || '<div class="meta">Folder is empty.</div>'}</div>
  <div class="actions">
    <button id="shareBtn" type="button" class="primary">${primaryLabel}</button>
    <button id="cancelBtn" type="button" class="secondary">Cancel</button>
  </div>
  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    document.querySelectorAll('.row[data-indent]').forEach((el) => {
      if (el.dataset.indent) {
        el.style.paddingLeft = el.dataset.indent + 'px';
      }
    });
    const checkboxes = Array.from(document.querySelectorAll('.node-cb'));
    const branches = Array.from(document.querySelectorAll('.node-branch'));

    function setBranchExpanded(branch, expanded) {
      const childrenEl = branch.querySelector(':scope > .children');
      const toggleBtn = branch.querySelector(':scope > .row > .tree-toggle');
      if (!childrenEl || !toggleBtn) {
        return;
      }
      childrenEl.classList.toggle('collapsed', !expanded);
      toggleBtn.textContent = expanded ? '▾' : '▸';
      toggleBtn.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    }

    function syncParentStates() {
      for (let i = branches.length - 1; i >= 0; i--) {
        const branch = branches[i];
        const cb = branch.querySelector(':scope > .row .node-cb');
        if (!cb || cb.dataset.dir !== '1') {
          continue;
        }
        const childrenEl = branch.querySelector(':scope > .children');
        if (!childrenEl) {
          cb.indeterminate = false;
          continue;
        }
        const directChildCbs = Array.from(
          childrenEl.querySelectorAll(':scope > .node-branch > .row .node-cb')
        );
        if (directChildCbs.length === 0) {
          cb.indeterminate = false;
          continue;
        }
        let checkedCount = 0;
        let indeterminateCount = 0;
        directChildCbs.forEach((other) => {
          if (other.indeterminate) {
            indeterminateCount += 1;
          } else if (other.checked) {
            checkedCount += 1;
          }
        });
        cb.checked = checkedCount === directChildCbs.length;
        cb.indeterminate =
          indeterminateCount > 0 || (checkedCount > 0 && checkedCount < directChildCbs.length);
      }
    }

    branches.forEach((branch) => {
      const childrenEl = branch.querySelector(':scope > .children');
      const toggleBtn = branch.querySelector(':scope > .row > .tree-toggle');
      const dirLabel = branch.querySelector(':scope > .row > .dir-label');
      if (!childrenEl || !toggleBtn) {
        return;
      }
      const toggle = () => {
        const expanded = childrenEl.classList.contains('collapsed');
        setBranchExpanded(branch, expanded);
      };
      toggleBtn.addEventListener('click', toggle);
      if (dirLabel) {
        dirLabel.addEventListener('click', toggle);
        dirLabel.addEventListener('keydown', (e) => {
          if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            toggle();
          }
        });
      }
    });

    checkboxes.forEach((cb) => {
      cb.addEventListener('change', () => {
        cb.indeterminate = false;
        if (cb.dataset.dir === '1') {
          const prefix = cb.dataset.path + '/';
          checkboxes.forEach((other) => {
            if (other.dataset.path.startsWith(prefix)) {
              other.checked = cb.checked;
              other.indeterminate = false;
            }
          });
        }
        syncParentStates();
      });
    });

    document.getElementById('expandAllBtn').addEventListener('click', () => {
      branches.forEach((branch) => setBranchExpanded(branch, true));
    });
    document.getElementById('collapseAllBtn').addEventListener('click', () => {
      branches.forEach((branch) => setBranchExpanded(branch, false));
    });
    document.getElementById('selectAllBtn').addEventListener('click', () => {
      checkboxes.forEach((cb) => {
        cb.checked = true;
        cb.indeterminate = false;
      });
    });
    document.getElementById('deselectAllBtn').addEventListener('click', () => {
      checkboxes.forEach((cb) => {
        cb.checked = false;
        cb.indeterminate = false;
      });
    });

    document.getElementById('shareBtn').addEventListener('click', () => {
      const includedPaths = [];
      const rawExcluded = [];
      checkboxes.forEach((cb) => {
        const p = cb.dataset.path;
        const isTopLevel = p.indexOf('/') === -1;
        if (isTopLevel && (cb.checked || cb.indeterminate)) {
          includedPaths.push(p);
        } else if (!isTopLevel && cb.checked && cb.dataset.gitIgnored === '1') {
          includedPaths.push(p);
        }
        if (!cb.checked && !cb.indeterminate) {
          rawExcluded.push(p);
        }
      });
      const excludedSet = new Set(rawExcluded);
      const excludedPaths = rawExcluded.filter((p) => {
        const parts = p.split('/');
        for (let i = 1; i < parts.length; i++) {
          if (excludedSet.has(parts.slice(0, i).join('/'))) {
            return false;
          }
        }
        return true;
      });
      vscode.postMessage({ command: 'confirm', excludedPaths, includedPaths });
    });
    document.getElementById('cancelBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'cancel' });
    });

    syncParentStates();
  </script>
</body>
</html>`;
  }
}
