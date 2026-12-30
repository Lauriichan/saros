package saros.editor.annotations;

import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.AnnotationPainter.IDrawingStrategy;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;

/**
 * A strategy fixing the highlighting of a remote user's selection in one's own editor by filling
 * the trailing space past the end of fully selected lines (whose line delimiter is included in the
 * selection) without overwriting the last character on any line.
 */
public class SelectionFillUpStrategy implements IDrawingStrategy {

  @Override
  public void draw(
      Annotation annotation,
      GC gc,
      StyledText textWidget,
      int startOffset,
      int length,
      Color color) {

    SelectionFillUpAnnotation cursorAnnotation = (SelectionFillUpAnnotation) annotation;

    int realOffset = cursorAnnotation.getOffset();
    int realLength = cursorAnnotation.getLength();

    String stateKey = cursorAnnotation.getSource().getJID() + ".fillUpState";
    if (cursorAnnotation.isDeselection()) {
      textWidget.setData(stateKey, null);
      if (gc != null) {
        return;
      }
    }

    int[] state = (int[]) textWidget.getData(stateKey);
    int foldingOffset = computeFoldingOffset(state, realOffset, realLength, startOffset);
    textWidget.setData(stateKey, new int[] {realOffset, realLength, foldingOffset});

    int realEnd = realOffset + realLength - foldingOffset;

    int charCount = textWidget.getCharCount();
    int lineNo = textWidget.getLineAtOffset(startOffset);
    int lineOffset = textWidget.getOffsetAtLine(lineNo);
    String line = textWidget.getLine(lineNo);
    int lastOffsInLine = lineOffset + line.length();
    boolean hasNextLine = lineNo + 1 < textWidget.getLineCount();
    int lineEndWithDelim = hasNextLine ? textWidget.getOffsetAtLine(lineNo + 1) : charCount;

    int xMax = textWidget.getClientArea().width;
    int lineHeight = textWidget.getLineHeight(startOffset);

    if (lastOffsInLine >= charCount) {
      return;
    }

    // Start strictly AFTER the last character on the line so glyphs like ';' are never painted over
    int x = computeFillStartX(textWidget, line, lineOffset, lastOffsInLine);
    if (xMax <= x) {
      return;
    }

    int y = textWidget.getLocationAtOffset(startOffset).y;

    // Clear the space for drawing (see IDrawingStrategy's javadoc)
    if (gc == null) {
      textWidget.redraw(x, y, xMax - x, lineHeight, true);
      return;
    }

    if (!shouldFillLine(
        lastOffsInLine, lineEndWithDelim, startOffset, length, realEnd, hasNextLine)) {
      return;
    }

    // Do nothing if drawing would hide the local selection
    Point localSelection = textWidget.getSelection();
    if (localSelection.x != localSelection.y) {
      int firstLineOfLocalSelection = textWidget.getLineAtOffset(localSelection.x);
      int lastLineOfLocalSelection = textWidget.getLineAtOffset(localSelection.y);
      if (lineNo >= firstLineOfLocalSelection && lineNo < lastLineOfLocalSelection) {
        return;
      }
    }

    // Match the exact color AnnotationPainter draws for SelectionAnnotation (no double-blending)
    Color c =
        SarosAnnotation.getRawColor(
            SelectionAnnotation.TYPE, cursorAnnotation.getSource().getColorID());
    try {
      gc.setBackground(c);
      gc.fillRectangle(x, y, xMax - x, lineHeight);
    } finally {
      c.dispose();
    }
  }

  private static int computeFillStartX(
      StyledText textWidget, String line, int lineOffset, int lastOffsInLine) {
    if (line.isEmpty()) {
      return textWidget.getLocationAtOffset(lineOffset).x;
    }
    Rectangle lastCharBounds = textWidget.getTextBounds(lastOffsInLine - 1, lastOffsInLine - 1);
    int afterLastChar = lastCharBounds.x + lastCharBounds.width;
    int caretAtLineEnd = textWidget.getLocationAtOffset(lastOffsInLine).x;
    return Math.max(afterLastChar, caretAtLineEnd);
  }

  /**
   * Computes the non-negative folding offset between the document-based annotation start and the
   * widget-based {@code startOffset}. Reuses the cached offset only for the exact same selection
   * range so stale state from a prior selection never leaks into the current line's end check.
   */
  public static int computeFoldingOffset(
      int[] cachedState, int realOffset, int realLength, int startOffset) {
    if (cachedState != null
        && cachedState.length == 3
        && cachedState[0] == realOffset
        && cachedState[1] == realLength) {
      return cachedState[2];
    }
    return Math.max(0, realOffset - startOffset);
  }

  /**
   * Returns {@code true} iff the line's trailing delimiter is strictly included in the remote
   * selection, so the right-margin fill should be drawn for this line.
   */
  public static boolean shouldFillLine(
      int lastOffsInLine,
      int lineEndWithDelim,
      int startOffset,
      int length,
      int realEnd,
      boolean hasNextLine) {
    if (!hasNextLine) {
      return false;
    }
    int currentEnd = startOffset + length;
    if (currentEnd < lastOffsInLine) {
      return false;
    }
    return realEnd >= lineEndWithDelim;
  }
}
