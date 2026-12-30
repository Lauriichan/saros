export interface RgbColor {
  r: number;
  g: number;
  b: number;
}

/** 12 curated presets matching Eclipse & IntelliJ color pickers. */
export const COLOR_PRESETS: ReadonlyArray<{ name: string; hex: string }> = [
  { name: 'Blue', hex: '#4A90E2' },
  { name: 'Teal', hex: '#26A69A' },
  { name: 'Green', hex: '#66BB6A' },
  { name: 'Lime', hex: '#9CCC65' },
  { name: 'Amber', hex: '#FFCA28' },
  { name: 'Orange', hex: '#FFA726' },
  { name: 'Coral', hex: '#FF7043' },
  { name: 'Red', hex: '#EF5350' },
  { name: 'Pink', hex: '#EC407A' },
  { name: 'Purple', hex: '#AB47BC' },
  { name: 'Indigo', hex: '#5C6BC0' },
  { name: 'Slate', hex: '#78909C' },
];

export const DEFAULT_COLOR_HEX = '#4A90E2';
export const DEFAULT_TINT_PERCENT = 60;

/** Normalizes a hex color string to uppercase `#RRGGBB`, or returns `null` if invalid. */
export function normalizeHex(input: string | undefined | null): string | null {
  if (!input) {
    return null;
  }
  const trimmed = input.trim();
  const match = /^#?([0-9a-fA-F]{6})$/.exec(trimmed);
  if (!match) {
    return null;
  }
  return `#${match[1].toUpperCase()}`;
}

export function hexToRgb(hex: string): RgbColor {
  const norm = normalizeHex(hex) ?? DEFAULT_COLOR_HEX;
  const value = parseInt(norm.slice(1), 16);
  return {
    r: (value >> 16) & 0xff,
    g: (value >> 8) & 0xff,
    b: value & 0xff,
  };
}

export function rgbToHex(r: number, g: number, b: number): string {
  const clamp = (n: number) => Math.max(0, Math.min(255, Math.round(n)));
  const toHex = (n: number) => clamp(n).toString(16).toUpperCase().padStart(2, '0');
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

/** Clamps tint percent to `10..100` (default `60`), matching `saros.core`'s `Preferences`. */
export function clampTintPercent(percent: number | undefined | null): number {
  if (typeof percent !== 'number' || Number.isNaN(percent)) {
    return DEFAULT_TINT_PERCENT;
  }
  return Math.max(10, Math.min(100, Math.round(percent)));
}

/** Selection alpha (`percent / 100.0`, default `0.60`). */
export function getSelectionAlpha(tintPercent: number): number {
  return clampTintPercent(tintPercent) / 100.0;
}

/** Contribution alpha (`min(1.0, (percent / 100.0) * 0.58)`, default `0.348`). */
export function getContributionAlpha(tintPercent: number): number {
  return Math.min(1.0, (clampTintPercent(tintPercent) / 100.0) * 0.58);
}

/** Formats an `#RRGGBB` color with explicit alpha as `rgba(r, g, b, a)`. */
export function hexToRgba(hex: string, alpha: number): string {
  const { r, g, b } = hexToRgb(hex);
  const clamped = Math.max(0, Math.min(1, alpha));
  return `rgba(${r}, ${g}, ${b}, ${clamped.toFixed(3)})`;
}

/** Formats an `#RRGGBB` color with explicit alpha as `#RRGGBBAA` (e.g. `#7C4DFF99`). */
export function hexWithAlpha(hex: string, alpha: number): string {
  const norm = normalizeHex(hex) ?? DEFAULT_COLOR_HEX;
  const clamped = Math.max(0, Math.min(1, Number.isFinite(alpha) ? alpha : 1));
  const alphaHex = Math.round(clamped * 255)
    .toString(16)
    .toUpperCase()
    .padStart(2, '0');
  return `${norm}${alphaHex}`;
}

/** Returns high-contrast dark or light text color for a given background hex. */
export function contrastTextColor(hex: string): '#000000' | '#FFFFFF' {
  const { r, g, b } = hexToRgb(hex);
  // Relative luminance approximation (ITU-R BT.601)
  const luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
  return luminance > 0.6 ? '#000000' : '#FFFFFF';
}

/** Builds a tiny inline SVG data URI for a colored dot icon (works offline in VSCodium). */
export function colorDotSvgUri(hex: string, size = 14): string {
  const norm = normalizeHex(hex) ?? DEFAULT_COLOR_HEX;
  const r = size / 2 - 1;
  const c = size / 2;
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">` +
    `<circle cx="${c}" cy="${c}" r="${r}" fill="${norm}" stroke="rgba(128,128,128,0.45)" stroke-width="1"/>` +
    `</svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}

/** Builds a 16x16 inline SVG person avatar tinted with the participant's Saros color (and optional follow glasses badge). */
export function participantAvatarSvgUri(hex: string, isFollowed = false): string {
  const norm = normalizeHex(hex) ?? DEFAULT_COLOR_HEX;
  const glasses = isFollowed
    ? `<rect x="1" y="1" width="4" height="3" rx="0.8" fill="#FFFFFF" stroke="#2C3E50" stroke-width="1"/>` +
      `<rect x="6" y="1" width="4" height="3" rx="0.8" fill="#FFFFFF" stroke="#2C3E50" stroke-width="1"/>` +
      `<line x1="5" y1="2.5" x2="6" y2="2.5" stroke="#2C3E50" stroke-width="1"/>`
    : '';
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 16 16">` +
    `<circle cx="8" cy="5.5" r="3" fill="${norm}" stroke="rgba(80,80,80,0.55)" stroke-width="0.9"/>` +
    `<path d="M2.5 14c0-3 2.4-5 5.5-5s5.5 2 5.5 5z" fill="${norm}" stroke="rgba(80,80,80,0.55)" stroke-width="0.9"/>` +
    glasses +
    `</svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}
