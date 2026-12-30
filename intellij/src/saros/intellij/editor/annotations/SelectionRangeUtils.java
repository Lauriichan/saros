package saros.intellij.editor.annotations;

import com.intellij.openapi.editor.Document;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Shared utility for splitting editor selection ranges into per-line segments excluding line
 * separators so background highlighters stop cleanly at the end of text on each line.
 */
public final class SelectionRangeUtils {

  private SelectionRangeUtils() {}

  /**
   * Splits {@code [start, end]} into non-empty per-line ranges excluding line separators ({@code
   * \n}). Returns an empty list if {@code [start, end]} covers only line breaks.
   */
  @NotNull
  public static List<int[]> splitByLine(@Nullable Document document, int start, int end) {
    if (document == null || start >= end) {
      return Collections.singletonList(new int[] {start, end});
    }
    int docLength = document.getTextLength();
    if (docLength <= 0 || end > docLength) {
      return Collections.singletonList(new int[] {start, end});
    }
    int startLine = document.getLineNumber(start);
    int endLine = document.getLineNumber(end);
    if (startLine == endLine) {
      return Collections.singletonList(new int[] {start, end});
    }

    List<int[]> segments = new ArrayList<>(endLine - startLine + 1);
    for (int line = startLine; line <= endLine; line++) {
      int segStart = (line == startLine) ? start : document.getLineStartOffset(line);
      int segEnd = (line == endLine) ? end : document.getLineEndOffset(line);
      if (segStart < segEnd) {
        segments.add(new int[] {segStart, segEnd});
      }
    }
    return segments;
  }
}
