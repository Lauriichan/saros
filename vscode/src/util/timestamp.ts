/**
 * Formats chat timestamps matching Eclipse & IntelliJ:
 * - `[Today HH:mm]`
 * - `[Yesterday HH:mm]`
 * - `[dd.MM.yyyy HH:mm]`
 */
export function formatChatTimestamp(epochMillis: number, nowMillis: number = Date.now()): string {
  const date = new Date(epochMillis);
  const now = new Date(nowMillis);

  const pad = (n: number) => n.toString().padStart(2, '0');
  const time = `${pad(date.getHours())}:${pad(date.getMinutes())}`;

  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startOfDate = new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
  const diffDays = Math.round((startOfToday - startOfDate) / (24 * 60 * 60 * 1000));

  if (diffDays === 0) {
    return `[Today ${time}]`;
  }
  if (diffDays === 1) {
    return `[Yesterday ${time}]`;
  }
  const day = pad(date.getDate());
  const month = pad(date.getMonth() + 1);
  const year = date.getFullYear();
  return `[${day}.${month}.${year} ${time}]`;
}

/**
 * Computes a display name matching Eclipse & IntelliJ rules:
 * - Local user: nickname if set, otherwise `"Me"`.
 * - Remote user: nickname if set, otherwise full bare JID.
 */
export function formatDisplayName(
  jid: string,
  nickname: string | undefined | null,
  isLocal: boolean
): string {
  const trimmed = (nickname ?? '').trim();
  if (trimmed.length > 0) {
    return trimmed;
  }
  return isLocal ? 'Me' : jid;
}

/** Escapes HTML special characters for safe rendering inside webviews. */
export function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}
