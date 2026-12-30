import * as vscode from 'vscode';

/**
 * Converts a VS Code document position (line, character) or UTF-16 offset
 * to a Saros LF-normalized character offset (where `\r\n` counts as 1 char `\n`).
 */
export function documentOffsetToLfOffset(document: vscode.TextDocument, offset: number): number {
  if (document.eol === vscode.EndOfLine.LF) {
    return offset;
  }
  const pos = document.positionAt(offset);
  return offset - pos.line;
}

/**
 * Converts a Saros LF-normalized character offset (where `\n` is 1 char)
 * to a VS Code document offset in `document` (accounting for `\r\n` if CRLF).
 */
export function lfOffsetToDocumentOffset(document: vscode.TextDocument, lfOffset: number): number {
  if (document.eol === vscode.EndOfLine.LF) {
    return Math.max(0, Math.min(lfOffset, document.getText().length));
  }
  const text = document.getText();
  let docIdx = 0;
  let lfIdx = 0;
  while (lfIdx < lfOffset && docIdx < text.length) {
    if (text.charCodeAt(docIdx) === 13 && docIdx + 1 < text.length && text.charCodeAt(docIdx + 1) === 10) {
      docIdx += 2;
      lfIdx += 1;
    } else {
      docIdx += 1;
      lfIdx += 1;
    }
  }
  return docIdx;
}

/** Converts CRLF line endings to LF for sending edits to Saros. */
export function normalizeToLf(text: string): string {
  return text.replace(/\r\n/g, '\n');
}

/** Converts LF line endings to match the target document's EOL style. */
export function denormalizeFromLf(text: string, eol: vscode.EndOfLine): string {
  if (eol === vscode.EndOfLine.CRLF) {
    return text.replace(/\r?\n/g, '\r\n');
  }
  return text;
}
