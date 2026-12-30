package saros.lsp.editor;

import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.Range;

/**
 * Converts between 0-based LSP {@link Position}/{@link Range} coordinates and character offsets in
 * document text, handling both LF ({@code \n}) and CRLF ({@code \r\n}) line endings.
 */
public final class DocumentPositionConverter {

  private DocumentPositionConverter() {}

  public static int toOffset(String text, Position position) {
    if (text == null || position == null || position.line < 0) {
      return 0;
    }
    int line = 0;
    int idx = 0;
    int len = text.length();
    while (line < position.line && idx < len) {
      char c = text.charAt(idx++);
      if (c == '\r') {
        if (idx < len && text.charAt(idx) == '\n') {
          idx++;
        }
        line++;
      } else if (c == '\n') {
        line++;
      }
    }
    if (line < position.line) {
      return len;
    }
    int lineEnd = idx;
    while (lineEnd < len) {
      char c = text.charAt(lineEnd);
      if (c == '\n' || c == '\r') {
        break;
      }
      lineEnd++;
    }
    int col = Math.max(0, position.character);
    return Math.min(idx + col, lineEnd);
  }

  public static Position toPosition(String text, int offset) {
    if (text == null || offset <= 0) {
      return new Position(0, 0);
    }
    int clamped = Math.min(offset, text.length());
    int line = 0;
    int lineStart = 0;
    int i = 0;
    while (i < clamped) {
      char c = text.charAt(i);
      if (c == '\r') {
        if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
          if (i + 1 >= clamped) {
            break;
          }
          i += 2;
        } else {
          i++;
        }
        line++;
        lineStart = i;
      } else if (c == '\n') {
        i++;
        line++;
        lineStart = i;
      } else {
        i++;
      }
    }
    return new Position(line, clamped - lineStart);
  }

  public static Range toRange(String text, int startOffset, int length) {
    int safeStart = Math.max(0, startOffset);
    int safeEnd = Math.max(safeStart, safeStart + Math.max(0, length));
    return new Range(toPosition(text, safeStart), toPosition(text, safeEnd));
  }

  public static String normalizeToLf(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("\r\n", "\n").replace("\r", "\n");
  }

  public static String applyReplacement(String text, int offset, int deleteLength, String insert) {
    String base = text == null ? "" : text;
    int safeOffset = Math.max(0, Math.min(offset, base.length()));
    int safeEnd = Math.max(safeOffset, Math.min(safeOffset + Math.max(0, deleteLength), base.length()));
    String replacement = insert == null ? "" : insert;
    return base.substring(0, safeOffset) + replacement + base.substring(safeEnd);
  }
}
