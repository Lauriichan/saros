package saros.editor.annotations;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import org.apache.log4j.Logger;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.AnnotationPainter;
import org.eclipse.jface.text.source.AnnotationPainter.IDrawingStrategy;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import saros.editor.AlwaysUseSarosSelectionColorManager;
import saros.preferences.NicknameDisambiguator;
import saros.session.User;

/**
 * Draws a crisp colored 2px vertical cursor bar and compact rounded nickname pill at the folded
 * widget position of a remote user's cursor/selection end directly inside {@link AnnotationPainter}
 * at the highest annotation layer.
 */
public class RemoteCursorStrategy implements IDrawingStrategy {

  private static final Logger log = Logger.getLogger(RemoteCursorStrategy.class);
  private static final int CURSOR_WIDTH = 2;
  public static final int PILL_PAD_X = 4;
  public static final int PILL_PAD_Y = 1;
  private static final int PILL_ARC = 4;
  private static final int END_OF_LINE_GAP = 3;

  private final WeakHashMap<StyledText, Font> cachedBoldFonts = new WeakHashMap<>();
  private final WeakHashMap<StyledText, Font> cachedBaseFonts = new WeakHashMap<>();
  private final Set<StyledText> disposeHooked = Collections.newSetFromMap(new WeakHashMap<>());

  /**
   * {@inheritDoc}
   *
   * @param annotation a {@link RemoteCursorAnnotation} passed by {@link AnnotationPainter}
   * @param offset folded widget offset of the end of the remote selection
   * @param length always 0, ignored
   */
  @Override
  public void draw(
      Annotation annotation, GC gc, StyledText textWidget, int offset, int length, Color color) {
    if (textWidget == null || textWidget.isDisposed()) {
      return;
    }
    int charCount = textWidget.getCharCount();
    int safeOffset = Math.max(0, Math.min(offset, charCount));

    Point pos;
    int lineHeight;
    try {
      pos = textWidget.getLocationAtOffset(safeOffset);
      lineHeight = textWidget.getLineHeight(safeOffset);
    } catch (IllegalArgumentException e) {
      log.warn("Could not compute remote cursor location at offset " + safeOffset, e);
      return;
    }
    Rectangle area = textWidget.getClientArea();

    // Clearing mode: redraw full 2-line horizontal strip covering both above-line and same-line
    // pill positions so moving or clearing the cursor never leaves ghost pixels.
    if (gc == null) {
      textWidget.redraw(
          0, Math.max(0, pos.y - lineHeight - 8), Math.max(area.width, 400), lineHeight * 2 + 16, false);
      return;
    }

    User user =
        annotation instanceof RemoteCursorAnnotation
            ? ((RemoteCursorAnnotation) annotation).getSource()
            : null;
    if (user != null && user.isLocal()) {
      return;
    }

    final Color oldBackground = gc.getBackground();
    final Color oldForeground = gc.getForeground();
    final Font oldFont = gc.getFont();
    final int oldAntialias = gc.getAntialias();
    final int oldTextAntialias = gc.getTextAntialias();
    final Rectangle oldClip = gc.getClipping();

    Color userColor = null;
    Color textColor = null;
    try {
      if (user != null) {
        userColor = SarosAnnotation.getUserColor(user);
      }
      Color effectiveColor =
          (userColor != null && !userColor.isDisposed()) ? userColor : color;
      if (effectiveColor == null || effectiveColor.isDisposed()) {
        return;
      }

      gc.setAntialias(SWT.ON);
      gc.setTextAntialias(SWT.ON);

      // Draw crisp 2px vertical cursor bar in the user's vibrant Saros color
      gc.setBackground(effectiveColor);
      gc.setForeground(effectiveColor);
      gc.fillRectangle(pos.x, pos.y, CURSOR_WIDTH, lineHeight);

      if (user == null) {
        return;
      }
      String baseLabel = SarosAnnotation.resolveUserDisplayName(user);
      if (baseLabel == null || baseLabel.trim().isEmpty()) {
        return;
      }
      String label =
          NicknameDisambiguator.formatFull(
              baseLabel, SarosAnnotation.resolveDisambiguationSuffix(user.getJID()));

      Display display = textWidget.getDisplay();
      gc.setFont(getPillFont(textWidget, display));
      Point textSize = gc.stringExtent(label);
      boolean atEndOfLine = isAtEndOfLine(textWidget, safeOffset);
      Rectangle pill =
          computePillBounds(pos.x, pos.y, lineHeight, textSize.x, textSize.y, area.width, atEndOfLine);

      // Allow the pill to paint cleanly even when AnnotationPainter passed a narrow single-line clip
      Rectangle expandedClip = oldClip.union(pill);
      gc.setClipping(expandedClip);

      RGB textRgb =
          AlwaysUseSarosSelectionColorManager.computeContrastForeground(effectiveColor.getRGB());
      textColor = new Color(display, textRgb);

      gc.setBackground(effectiveColor);
      gc.fillRoundRectangle(pill.x, pill.y, pill.width, pill.height, PILL_ARC, PILL_ARC);
      gc.setForeground(textColor);
      gc.drawText(label, pill.x + PILL_PAD_X, pill.y + PILL_PAD_Y, true);
    } catch (RuntimeException e) {
      log.warn("Failed to draw remote cursor pill for " + user, e);
    } finally {
      if (textColor != null && !textColor.isDisposed()) {
        textColor.dispose();
      }
      if (userColor != null && !userColor.isDisposed()) {
        userColor.dispose();
      }
      if (!gc.isDisposed()) {
        gc.setClipping(oldClip);
        gc.setAntialias(oldAntialias);
        gc.setTextAntialias(oldTextAntialias);
        gc.setFont(oldFont);
        gc.setBackground(oldBackground);
        gc.setForeground(oldForeground);
      }
    }
  }

  private Font getPillFont(StyledText textWidget, Display display) {
    if (disposeHooked.add(textWidget)) {
      textWidget.addDisposeListener(
          e -> {
            cachedBaseFonts.remove(textWidget);
            disposeHooked.remove(textWidget);
            Font bold = cachedBoldFonts.remove(textWidget);
            if (bold != null && !bold.isDisposed()) {
              bold.dispose();
            }
          });
    }
    Font baseFont = textWidget.getFont();
    Font prevBase = cachedBaseFonts.get(textWidget);
    Font existing = cachedBoldFonts.get(textWidget);
    if (existing != null && !existing.isDisposed() && baseFont.equals(prevBase)) {
      return existing;
    }
    if (existing != null && !existing.isDisposed()) {
      existing.dispose();
    }
    FontData[] data = baseFont.getFontData();
    for (FontData fd : data) {
      fd.setHeight(Math.max(8, fd.getHeight() - 2));
      fd.setStyle(fd.getStyle() | SWT.BOLD);
    }
    Font pillFont = new Font(display, data);
    cachedBaseFonts.put(textWidget, baseFont);
    cachedBoldFonts.put(textWidget, pillFont);
    return pillFont;
  }

  private static boolean isAtEndOfLine(StyledText textWidget, int offset) {
    int line = textWidget.getLineAtOffset(offset);
    int lineStart = textWidget.getOffsetAtLine(line);
    int lineEnd = lineStart + textWidget.getLine(line).length();
    return offset >= lineEnd;
  }

  /**
   * Computes screen-space bounds for the remote nickname pill anchored to {@code (caretX, caretY)}.
   * When the caret is at end-of-line and the pill fits to the right, places it beside the caret on
   * the same line (matching VS Code); otherwise floats above the caret line when vertical room
   * exists, falling back beside on the top line, always clamped inside {@code clientWidth}.
   */
  public static Rectangle computePillBounds(
      int caretX,
      int caretY,
      int lineHeight,
      int textWidth,
      int textHeight,
      int clientWidth,
      boolean atEndOfLine) {
    int pillW = textWidth + 2 * PILL_PAD_X;
    int pillH = textHeight + 2 * PILL_PAD_Y;
    int sameLineY = caretY + Math.max(0, (lineHeight - pillH) / 2);

    if (atEndOfLine && (clientWidth <= 0 || caretX + END_OF_LINE_GAP + pillW <= clientWidth - 2)) {
      return new Rectangle(Math.max(0, caretX + END_OF_LINE_GAP), sameLineY, pillW, pillH);
    }

    int pillY = caretY >= pillH ? caretY - pillH : sameLineY;
    int pillX = caretX + (caretY >= pillH ? CURSOR_WIDTH : END_OF_LINE_GAP);
    if (clientWidth > 0 && pillX + pillW > clientWidth - 2) {
      pillX = clientWidth - pillW - 2;
    }
    pillX = Math.max(0, pillX);
    return new Rectangle(pillX, pillY, pillW, pillH);
  }
}
