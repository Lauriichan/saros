import * as vscode from 'vscode';
import * as crypto from 'crypto';
import {
  COLOR_PRESETS,
  DEFAULT_COLOR_HEX,
  DEFAULT_TINT_PERCENT,
  clampTintPercent,
  contrastTextColor,
  hexToRgb,
  hexToRgba,
  normalizeHex,
} from '../util/color';

export interface AppearanceSettings {
  colorHex: string;
  tintPercent: number;
  alwaysUseSarosSelectionColor: boolean;
}

export class ColorPickerPanel {
  public static readonly viewType = 'saros.colorPicker';
  private static currentPanel: ColorPickerPanel | undefined;

  private readonly panel: vscode.WebviewPanel;
  private readonly disposables: vscode.Disposable[] = [];
  private colorHex: string;
  private tintPercent: number;
  private alwaysUseSarosSelectionColor: boolean;
  private readonly onSave: (settings: AppearanceSettings) => Promise<void> | void;

  public static createOrShow(
    initial: AppearanceSettings,
    onSave: (settings: AppearanceSettings) => Promise<void> | void
  ): void {
    const column = vscode.window.activeTextEditor?.viewColumn ?? vscode.ViewColumn.One;
    if (ColorPickerPanel.currentPanel) {
      ColorPickerPanel.currentPanel.updateValues(initial);
      ColorPickerPanel.currentPanel.panel.reveal(column);
      return;
    }
    const panel = vscode.window.createWebviewPanel(
      ColorPickerPanel.viewType,
      'Saros Color & Highlight Tint',
      column,
      {
        enableScripts: true,
        retainContextWhenHidden: true,
        localResourceRoots: [],
      }
    );
    ColorPickerPanel.currentPanel = new ColorPickerPanel(panel, initial, onSave);
  }

  private constructor(
    panel: vscode.WebviewPanel,
    initial: AppearanceSettings,
    onSave: (settings: AppearanceSettings) => Promise<void> | void
  ) {
    this.panel = panel;
    this.colorHex = normalizeHex(initial.colorHex) ?? DEFAULT_COLOR_HEX;
    this.tintPercent = clampTintPercent(initial.tintPercent ?? DEFAULT_TINT_PERCENT);
    this.alwaysUseSarosSelectionColor = Boolean(initial.alwaysUseSarosSelectionColor);
    this.onSave = onSave;

    this.panel.webview.html = this.buildHtml();

    this.panel.webview.onDidReceiveMessage(
      async (message: {
        command: string;
        colorHex?: string;
        tintPercent?: number;
        alwaysUseSarosSelectionColor?: boolean;
      }) => {
        if (message.command === 'save') {
          const hex = normalizeHex(message.colorHex) ?? this.colorHex;
          const tint = clampTintPercent(message.tintPercent);
          const always = Boolean(message.alwaysUseSarosSelectionColor);
          this.colorHex = hex;
          this.tintPercent = tint;
          this.alwaysUseSarosSelectionColor = always;
          await this.onSave({
            colorHex: hex,
            tintPercent: tint,
            alwaysUseSarosSelectionColor: always,
          });
          this.panel.dispose();
        } else if (message.command === 'cancel') {
          this.panel.dispose();
        }
      },
      null,
      this.disposables
    );

    this.panel.onDidDispose(() => this.dispose(), null, this.disposables);
  }

  public updateValues(settings: AppearanceSettings): void {
    this.colorHex = normalizeHex(settings.colorHex) ?? this.colorHex;
    this.tintPercent = clampTintPercent(settings.tintPercent);
    this.alwaysUseSarosSelectionColor = Boolean(settings.alwaysUseSarosSelectionColor);
    void this.panel.webview.postMessage({
      command: 'sync',
      colorHex: this.colorHex,
      tintPercent: this.tintPercent,
      alwaysUseSarosSelectionColor: this.alwaysUseSarosSelectionColor,
    });
  }

  private dispose(): void {
    ColorPickerPanel.currentPanel = undefined;
    while (this.disposables.length > 0) {
      this.disposables.pop()?.dispose();
    }
  }

  private buildHtml(): string {
    const nonce = crypto.randomBytes(16).toString('base64');
    const rgb = hexToRgb(this.colorHex);
    const selAlpha = (this.tintPercent / 100.0).toFixed(3);
    const conAlpha = Math.min(1.0, (this.tintPercent / 100.0) * 0.58).toFixed(3);
    const selBg = hexToRgba(this.colorHex, Number(selAlpha));
    const conBg = hexToRgba(this.colorHex, Number(conAlpha));
    const pillText = contrastTextColor(this.colorHex);

    const presetButtons = COLOR_PRESETS.map(
      (p) =>
        `<button type="button" class="preset" data-hex="${p.hex}" title="${p.name} (${p.hex})"></button>`
    ).join('\n');

    return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Saros Color &amp; Highlight Tint</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-editor-background);
      padding: 16px 20px;
      max-width: 520px;
    }
    h2 { margin: 0 0 12px 0; font-size: 16px; }
    .section { margin-bottom: 18px; }
    .label { font-weight: 600; margin-bottom: 6px; display: block; }
    .presets {
      display: grid;
      grid-template-columns: repeat(6, 36px);
      gap: 8px;
    }
    .preset {
      width: 36px;
      height: 28px;
      border-radius: 4px;
      border: 2px solid rgba(128, 128, 128, 0.35);
      padding: 0;
      cursor: pointer;
    }
    .preset.selected, .preset:hover {
      border-color: var(--vscode-focusBorder);
    }
    .tint-slider {
      width: 100%;
    }
    .checkbox-row {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-top: 10px;
      cursor: pointer;
    }
    .slider-row {
      display: grid;
      grid-template-columns: 24px 1fr 40px;
      align-items: center;
      gap: 8px;
      margin-bottom: 6px;
    }
    .hex-row {
      display: flex;
      align-items: center;
      gap: 10px;
      margin-top: 8px;
    }
    input[type="text"] {
      background: var(--vscode-input-background);
      color: var(--vscode-input-foreground);
      border: 1px solid var(--vscode-input-border);
      padding: 4px 8px;
      font-family: var(--vscode-editor-font-family);
      width: 110px;
    }
    .swatch {
      width: 32px;
      height: 24px;
      border-radius: 4px;
      border: 1px solid var(--vscode-input-border);
    }
    .preview-box {
      font-family: var(--vscode-editor-font-family);
      background: var(--vscode-editor-background);
      border: 1px solid var(--vscode-panel-border);
      border-radius: 4px;
      padding: 10px 12px;
      line-height: 1.7;
    }
    .hl-sel {
      background: ${selBg};
      border-radius: 2px;
      padding: 1px 2px;
    }
    .hl-con {
      background: ${conBg};
      border-radius: 2px;
      padding: 1px 2px;
    }
    .caret {
      display: inline-block;
      width: 2px;
      height: 1.1em;
      background: ${this.colorHex};
      vertical-align: text-bottom;
    }
    .pill {
      display: inline-block;
      margin-left: 4px;
      padding: 0 5px;
      border-radius: 3px;
      font-size: 11px;
      background: ${this.colorHex};
      color: ${pillText};
    }
    .actions {
      display: flex;
      gap: 8px;
      margin-top: 16px;
    }
    button.btn {
      padding: 6px 14px;
      border: none;
      border-radius: 2px;
      cursor: pointer;
    }
    button.primary {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
    }
    button.primary:hover {
      background: var(--vscode-button-hoverBackground);
    }
    button.secondary {
      background: var(--vscode-button-secondaryBackground);
      color: var(--vscode-button-secondaryForeground);
    }
  </style>
</head>
<body>
  <h2>Saros Color &amp; Highlight Tint</h2>

  <div class="section">
    <span class="label">Curated Presets</span>
    <div class="presets">${presetButtons}</div>
  </div>

  <div class="section">
    <span class="label">RGB &amp; Hex</span>
    <div class="slider-row">
      <span>R</span>
      <input id="rSlider" type="range" min="0" max="255" value="${rgb.r}" />
      <span id="rVal">${rgb.r}</span>
    </div>
    <div class="slider-row">
      <span>G</span>
      <input id="gSlider" type="range" min="0" max="255" value="${rgb.g}" />
      <span id="gVal">${rgb.g}</span>
    </div>
    <div class="slider-row">
      <span>B</span>
      <input id="bSlider" type="range" min="0" max="255" value="${rgb.b}" />
      <span id="bVal">${rgb.b}</span>
    </div>
    <div class="hex-row">
      <div id="swatch" class="swatch"></div>
      <input id="hexInput" type="text" value="${this.colorHex}" maxlength="7" aria-label="Hex color" />
    </div>
  </div>

  <div class="section">
    <span class="label">Highlight Tint: <span id="tintVal">${this.tintPercent}%</span></span>
    <input id="tintSlider" class="tint-slider" type="range" min="10" max="100" value="${this.tintPercent}" />
    <label class="checkbox-row">
      <input id="alwaysUseCb" type="checkbox"${this.alwaysUseSarosSelectionColor ? ' checked' : ''} />
      <span>Always use Saros color for editor selections (even outside sessions)</span>
    </label>
  </div>

  <div class="section">
    <span class="label">Live Preview (Selection <span id="selPct">${this.tintPercent}%</span> / Contribution <span id="conPct">${Math.round(Number(conAlpha) * 100)}%</span>)</span>
    <div class="preview-box">
      <div>const greeting = <span id="prevSel" class="hl-sel">"Hello Saros"</span><span id="prevCaret" class="caret"></span><span id="prevPill" class="pill">Me</span>;</div>
      <div><span id="prevCon" class="hl-con">console.log(greeting);</span></div>
    </div>
  </div>

  <div class="actions">
    <button id="saveBtn" class="btn primary">Save</button>
    <button id="cancelBtn" class="btn secondary">Cancel</button>
  </div>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const rSlider = document.getElementById('rSlider');
    const gSlider = document.getElementById('gSlider');
    const bSlider = document.getElementById('bSlider');
    const rVal = document.getElementById('rVal');
    const gVal = document.getElementById('gVal');
    const bVal = document.getElementById('bVal');
    const hexInput = document.getElementById('hexInput');
    const swatch = document.getElementById('swatch');
    const tintSlider = document.getElementById('tintSlider');
    const alwaysUseCb = document.getElementById('alwaysUseCb');
    const tintVal = document.getElementById('tintVal');
    const selPct = document.getElementById('selPct');
    const conPct = document.getElementById('conPct');
    const prevSel = document.getElementById('prevSel');
    const prevCon = document.getElementById('prevCon');
    const prevCaret = document.getElementById('prevCaret');
    const prevPill = document.getElementById('prevPill');
    const presetButtons = Array.from(document.querySelectorAll('.preset'));

    function toHex(n) {
      return Math.max(0, Math.min(255, Math.round(n))).toString(16).toUpperCase().padStart(2, '0');
    }

    function updatePreview() {
      const r = Number(rSlider.value);
      const g = Number(gSlider.value);
      const b = Number(bSlider.value);
      const tint = Math.max(10, Math.min(100, Number(tintSlider.value)));
      const hex = '#' + toHex(r) + toHex(g) + toHex(b);
      const selA = tint / 100.0;
      const conA = Math.min(1.0, selA * 0.58);
      const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;

      rVal.textContent = String(r);
      gVal.textContent = String(g);
      bVal.textContent = String(b);
      hexInput.value = hex;
      swatch.style.backgroundColor = hex;
      tintVal.textContent = tint + '%';
      selPct.textContent = tint + '%';
      conPct.textContent = Math.round(conA * 100) + '%';

      prevSel.style.background = 'rgba(' + r + ',' + g + ',' + b + ',' + selA.toFixed(3) + ')';
      prevCon.style.background = 'rgba(' + r + ',' + g + ',' + b + ',' + conA.toFixed(3) + ')';
      prevCaret.style.background = hex;
      prevPill.style.background = hex;
      prevPill.style.color = lum > 0.6 ? '#000000' : '#FFFFFF';

      presetButtons.forEach((btn) => {
        btn.classList.toggle('selected', btn.dataset.hex === hex);
      });
    }

    function applyHex(raw) {
      const m = /^#?([0-9a-fA-F]{6})$/.exec((raw || '').trim());
      if (!m) return;
      const v = parseInt(m[1], 16);
      rSlider.value = String((v >> 16) & 255);
      gSlider.value = String((v >> 8) & 255);
      bSlider.value = String(v & 255);
      updatePreview();
    }

    [rSlider, gSlider, bSlider, tintSlider].forEach((el) => el.addEventListener('input', updatePreview));
    hexInput.addEventListener('change', () => applyHex(hexInput.value));
    presetButtons.forEach((btn) => {
      if (btn.dataset.hex) {
        btn.style.backgroundColor = btn.dataset.hex;
      }
      btn.addEventListener('click', () => applyHex(btn.dataset.hex));
    });

    document.getElementById('saveBtn').addEventListener('click', () => {
      vscode.postMessage({
        command: 'save',
        colorHex: hexInput.value,
        tintPercent: Number(tintSlider.value),
        alwaysUseSarosSelectionColor: Boolean(alwaysUseCb.checked),
      });
    });
    document.getElementById('cancelBtn').addEventListener('click', () => {
      vscode.postMessage({ command: 'cancel' });
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (msg && msg.command === 'sync') {
        tintSlider.value = String(msg.tintPercent);
        alwaysUseCb.checked = Boolean(msg.alwaysUseSarosSelectionColor);
        applyHex(msg.colorHex);
      }
    });

    updatePreview();
  </script>
</body>
</html>`;
  }
}
