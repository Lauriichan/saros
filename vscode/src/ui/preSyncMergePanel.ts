import * as crypto from 'crypto';
import * as vscode from 'vscode';
import {
  OkResponse,
  PreSyncMergeApplyParams,
  PreSyncMergeItemInfo,
  PreSyncMergePromptEvent,
} from '../protocol';

/**
 * Sequential Pre-Sync manual Merge Webview Panel for resolving conflicting
 * text files after incoming negotiation completes.
 * 100% VSCodium-compatible and CSP-safe (zero inline style attributes,
 * textContent-only rendering, zero external CDNs).
 */
export class PreSyncMergePanel {
  public static readonly viewType = 'saros.preSyncMergePanel';

  public static show(
    event: PreSyncMergePromptEvent,
    onApply: (params: PreSyncMergeApplyParams) => Promise<OkResponse | void> | OkResponse | void
  ): void {
    const items = event.items ?? [];
    if (items.length === 0) {
      return;
    }

    const panel = vscode.window.createWebviewPanel(
      PreSyncMergePanel.viewType,
      `Pre-Sync Merge (${event.peerJid})`,
      vscode.ViewColumn.Active,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );

    const itemKey = (item: PreSyncMergeItemInfo) =>
      `${item.referencePointId}\0${item.relativePath}`;
    const pendingItems = new Map<string, PreSyncMergeItemInfo>();
    for (const item of items) {
      pendingItems.set(itemKey(item), item);
    }

    const submitItem = async (params: PreSyncMergeApplyParams): Promise<void> => {
      try {
        const res = await onApply(params);
        if (res && !res.ok) {
          void vscode.window.showErrorMessage(
            `Pre-sync merge failed for ${params.relativePath}: ${res.error ?? 'Unknown error'}`
          );
        }
      } catch (err) {
        void vscode.window.showErrorMessage(
          `Pre-sync merge failed for ${params.relativePath}: ${String(err)}`
        );
      }
    };

    const nonce = crypto.randomBytes(16).toString('base64');
    panel.webview.html = PreSyncMergePanel.buildHtml(nonce, event.peerJid);

    const sendInit = () => {
      void panel.webview.postMessage({ command: 'init', event });
    };

    panel.webview.onDidReceiveMessage(
      async (msg: {
        command: 'ready' | 'apply' | 'cancel' | 'done';
        referencePointId?: string;
        relativePath?: string;
        mergedContent?: string;
      }) => {
        if (msg.command === 'ready') {
          sendInit();
        } else if (msg.command === 'apply' && msg.referencePointId && msg.relativePath) {
          const key = `${msg.referencePointId}\0${msg.relativePath}`;
          if (!pendingItems.has(key)) {
            return;
          }
          pendingItems.delete(key);
          await submitItem({
            mergeSessionId: event.mergeSessionId,
            referencePointId: msg.referencePointId,
            relativePath: msg.relativePath,
            action: 'APPLY',
            mergedContent: msg.mergedContent ?? '',
          });
          if (pendingItems.size === 0) {
            panel.dispose();
          }
        } else if (msg.command === 'cancel' && msg.referencePointId && msg.relativePath) {
          const key = `${msg.referencePointId}\0${msg.relativePath}`;
          if (!pendingItems.has(key)) {
            return;
          }
          pendingItems.delete(key);
          await submitItem({
            mergeSessionId: event.mergeSessionId,
            referencePointId: msg.referencePointId,
            relativePath: msg.relativePath,
            action: 'CANCEL',
          });
          if (pendingItems.size === 0) {
            panel.dispose();
          }
        } else if (msg.command === 'done') {
          panel.dispose();
        }
      }
    );

    panel.onDidDispose(() => {
      if (pendingItems.size === 0) {
        return;
      }
      const remaining = Array.from(pendingItems.values());
      pendingItems.clear();
      for (const item of remaining) {
        void submitItem({
          mergeSessionId: event.mergeSessionId,
          referencePointId: item.referencePointId,
          relativePath: item.relativePath,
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
  <title>Pre-Sync Merge</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
      max-width: 1180px;
    }
    .header-row {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: 12px;
      flex-wrap: wrap;
      margin-bottom: 4px;
    }
    h2 { margin: 0; font-size: 16px; }
    .progress {
      font-size: 12px;
      font-weight: 600;
      padding: 2px 8px;
      border-radius: 10px;
      border: 1px solid var(--vscode-panel-border);
      color: var(--vscode-descriptionForeground);
    }
    .meta {
      color: var(--vscode-descriptionForeground);
      font-size: 12px;
      margin-bottom: 12px;
      word-break: break-all;
    }
    .file-path {
      font-family: var(--vscode-editor-font-family);
      color: var(--vscode-foreground);
      font-weight: 600;
    }
    .section-title {
      font-size: 12px;
      font-weight: 600;
      color: var(--vscode-descriptionForeground);
      margin: 10px 0 6px 0;
    }
    .hunks-wrap {
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      max-height: 360px;
      overflow-y: auto;
      margin-bottom: 12px;
    }
    .hunk-block {
      border-bottom: 1px solid var(--vscode-panel-border);
    }
    .hunk-block:last-child {
      border-bottom: none;
    }
    .hunk-equal {
      padding: 4px 10px;
      font-family: var(--vscode-editor-font-family);
      font-size: 12px;
      white-space: pre-wrap;
      word-break: break-word;
      color: var(--vscode-descriptionForeground);
      background: var(--vscode-editor-background);
    }
    .hunk-diff-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      padding: 5px 10px;
      background: var(--vscode-textBlockQuote-background);
      border-bottom: 1px solid var(--vscode-panel-border);
      flex-wrap: wrap;
    }
    .hunk-diff-label {
      font-size: 11px;
      font-weight: 600;
      color: var(--vscode-editorWarning-foreground, #d29922);
    }
    .choice-group {
      display: flex;
      gap: 4px;
      flex-wrap: wrap;
    }
    .choice-btn {
      padding: 2px 8px;
      font-size: 11px;
      border-radius: 2px;
      border: 1px solid var(--vscode-panel-border);
      background: transparent;
      color: var(--vscode-foreground);
      cursor: pointer;
    }
    .choice-btn.active {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
      border-color: var(--vscode-button-background);
    }
    .side-by-side {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0;
    }
    .pane {
      padding: 6px 10px;
      min-width: 0;
    }
    .pane.local {
      border-right: 1px solid var(--vscode-panel-border);
    }
    .pane-label {
      font-size: 10px;
      font-weight: 600;
      color: var(--vscode-descriptionForeground);
      margin-bottom: 4px;
      text-transform: uppercase;
    }
    .pane pre {
      margin: 0;
      font-family: var(--vscode-editor-font-family);
      font-size: 12px;
      white-space: pre-wrap;
      word-break: break-word;
    }
    .pane.local pre {
      color: var(--vscode-charts-blue, #4a90e2);
    }
    .pane.remote pre {
      color: var(--vscode-charts-green, #4caf50);
    }
    .empty-note {
      color: var(--vscode-descriptionForeground);
      font-style: italic;
      font-size: 11px;
    }
    textarea {
      width: 100%;
      box-sizing: border-box;
      min-height: 220px;
      padding: 8px 10px;
      font-family: var(--vscode-editor-font-family);
      font-size: 12px;
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      border-radius: 3px;
      resize: vertical;
      margin-bottom: 12px;
    }
    .footer {
      display: flex;
      justify-content: space-between;
      gap: 10px;
      flex-wrap: wrap;
      align-items: center;
    }
    button.action {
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
    button.primary:hover {
      background: var(--vscode-button-hoverBackground);
    }
    .note {
      color: var(--vscode-descriptionForeground);
      font-size: 11px;
      margin-bottom: 6px;
    }
    .hidden { display: none; }
  </style>
</head>
<body>
  <div class="header-row">
    <h2>Pre-Sync Merge</h2>
    <span id="progressBadge" class="progress">0 / 0</span>
  </div>
  <div class="meta">Session peer: <b>${safePeer}</b> &bull; File: <span id="filePath" class="file-path"></span></div>

  <div class="section-title">Diff Hunks (Local vs Remote)</div>
  <div id="hunksWrap" class="hunks-wrap"></div>

  <div class="section-title">Merged Result (Editable)</div>
  <div id="manualEditNote" class="note hidden">Manual edits active — clicking a hunk button will rebuild Merged Result from your hunk choices.</div>
  <textarea id="mergedTextarea" spellcheck="false"></textarea>

  <div class="footer">
    <button id="cancelBtn" type="button" class="action">Cancel (Save .backup)</button>
    <button id="applyBtn" type="button" class="action primary">Apply &amp; Sync</button>
  </div>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const progressBadge = document.getElementById('progressBadge');
    const filePathEl = document.getElementById('filePath');
    const hunksWrap = document.getElementById('hunksWrap');
    const mergedTextarea = document.getElementById('mergedTextarea');
    const manualEditNote = document.getElementById('manualEditNote');
    const cancelBtn = document.getElementById('cancelBtn');
    const applyBtn = document.getElementById('applyBtn');

    let items = [];
    let currentIndex = 0;
    let currentChoices = [];

    function buildMergedFromChoices(item, choices) {
      const out = [];
      let diffIdx = 0;
      (item.hunks || []).forEach((hunk) => {
        if (hunk.type === 'DIFF') {
          const choice = choices[diffIdx] || hunk.defaultChoice || 'REMOTE';
          diffIdx += 1;
          const localLines = Array.isArray(hunk.localLines) ? hunk.localLines : [];
          const remoteLines = Array.isArray(hunk.remoteLines) ? hunk.remoteLines : [];
          if (choice === 'LOCAL') {
            localLines.forEach((l) => out.push(l));
          } else if (choice === 'BOTH') {
            localLines.forEach((l) => out.push(l));
            remoteLines.forEach((l) => out.push(l));
          } else {
            remoteLines.forEach((l) => out.push(l));
          }
        } else {
          (Array.isArray(hunk.localLines) ? hunk.localLines : []).forEach((l) => out.push(l));
        }
      });
      return out.join('\\n');
    }

    function renderHunks(item) {
      hunksWrap.innerHTML = '';
      const hunks = Array.isArray(item.hunks) ? item.hunks : [];
      if (hunks.length === 0) {
        const empty = document.createElement('div');
        empty.className = 'hunk-equal empty-note';
        empty.textContent = 'No diff hunks available — edit the merged result below directly.';
        hunksWrap.appendChild(empty);
        return;
      }

      let diffIdx = 0;
      hunks.forEach((hunk) => {
        const block = document.createElement('div');
        block.className = 'hunk-block';

        if (hunk.type !== 'DIFF') {
          const eq = document.createElement('div');
          eq.className = 'hunk-equal';
          eq.textContent = (Array.isArray(hunk.localLines) ? hunk.localLines : []).join('\\n');
          block.appendChild(eq);
          hunksWrap.appendChild(block);
          return;
        }

        const myDiffIdx = diffIdx;
        diffIdx += 1;
        const selected = currentChoices[myDiffIdx] || 'REMOTE';

        const header = document.createElement('div');
        header.className = 'hunk-diff-header';

        const label = document.createElement('span');
        label.className = 'hunk-diff-label';
        label.textContent = 'Conflict Hunk #' + (myDiffIdx + 1);
        header.appendChild(label);

        const group = document.createElement('div');
        group.className = 'choice-group';
        const defs = [
          ['LOCAL', 'Use Local'],
          ['REMOTE', 'Use Remote'],
          ['BOTH', 'Use Both'],
        ];
        defs.forEach(([val, text]) => {
          const btn = document.createElement('button');
          btn.type = 'button';
          btn.className = val === selected ? 'choice-btn active' : 'choice-btn';
          btn.textContent = text;
          btn.addEventListener('click', () => {
            currentChoices[myDiffIdx] = val;
            manualEditNote.classList.add('hidden');
            mergedTextarea.value = buildMergedFromChoices(item, currentChoices);
            renderHunks(item);
          });
          group.appendChild(btn);
        });
        header.appendChild(group);
        block.appendChild(header);

        const grid = document.createElement('div');
        grid.className = 'side-by-side';

        const localPane = document.createElement('div');
        localPane.className = 'pane local';
        const localTitle = document.createElement('div');
        localTitle.className = 'pane-label';
        localTitle.textContent = 'Local (Your Changes)';
        localPane.appendChild(localTitle);
        const localPre = document.createElement('pre');
        const localLines = Array.isArray(hunk.localLines) ? hunk.localLines : [];
        if (localLines.length > 0) {
          localPre.textContent = localLines.join('\\n');
        } else {
          localPre.className = 'empty-note';
          localPre.textContent = '(empty)';
        }
        localPane.appendChild(localPre);

        const remotePane = document.createElement('div');
        remotePane.className = 'pane remote';
        const remoteTitle = document.createElement('div');
        remoteTitle.className = 'pane-label';
        remoteTitle.textContent = 'Remote (Session)';
        remotePane.appendChild(remoteTitle);
        const remotePre = document.createElement('pre');
        const remoteLines = Array.isArray(hunk.remoteLines) ? hunk.remoteLines : [];
        if (remoteLines.length > 0) {
          remotePre.textContent = remoteLines.join('\\n');
        } else {
          remotePre.className = 'empty-note';
          remotePre.textContent = '(empty)';
        }
        remotePane.appendChild(remotePre);

        grid.appendChild(localPane);
        grid.appendChild(remotePane);
        block.appendChild(grid);
        hunksWrap.appendChild(block);
      });
    }

    function renderCurrentItem() {
      if (currentIndex >= items.length) {
        vscode.postMessage({ command: 'done' });
        return;
      }
      const item = items[currentIndex];
      progressBadge.textContent = (currentIndex + 1) + ' / ' + items.length;
      filePathEl.textContent = item.referencePointName + '/' + item.relativePath;
      currentChoices = [];
      (item.hunks || []).forEach((hunk) => {
        if (hunk.type === 'DIFF') {
          currentChoices.push(hunk.defaultChoice || 'REMOTE');
        }
      });
      manualEditNote.classList.add('hidden');
      mergedTextarea.value =
        typeof item.mergedText === 'string'
          ? item.mergedText
          : buildMergedFromChoices(item, currentChoices);
      renderHunks(item);
    }

    mergedTextarea.addEventListener('input', () => {
      manualEditNote.classList.remove('hidden');
    });

    cancelBtn.addEventListener('click', () => {
      if (currentIndex >= items.length) return;
      const item = items[currentIndex];
      vscode.postMessage({
        command: 'cancel',
        referencePointId: item.referencePointId,
        relativePath: item.relativePath,
      });
      currentIndex += 1;
      renderCurrentItem();
    });

    applyBtn.addEventListener('click', () => {
      if (currentIndex >= items.length) return;
      const item = items[currentIndex];
      vscode.postMessage({
        command: 'apply',
        referencePointId: item.referencePointId,
        relativePath: item.relativePath,
        mergedContent: mergedTextarea.value,
      });
      currentIndex += 1;
      renderCurrentItem();
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (msg && msg.command === 'init' && msg.event) {
        items = Array.isArray(msg.event.items) ? msg.event.items : [];
        currentIndex = 0;
        renderCurrentItem();
      }
    });

    vscode.postMessage({ command: 'ready' });
  </script>
</body>
</html>`;
  }
}
