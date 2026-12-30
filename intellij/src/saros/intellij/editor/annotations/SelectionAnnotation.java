package saros.intellij.editor.annotations;

import static saros.intellij.editor.annotations.AnnotationHighlighterLayers.CARET_HIGHLIGHTER_LAYER;
import static saros.intellij.editor.annotations.AnnotationHighlighterLayers.SELECTION_HIGHLIGHTER_LAYER;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.CustomHighlighterRenderer;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.IFile;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.editor.colorstorage.ColorManager.ColorKeys;
import saros.intellij.ui.util.IntellijDisplayNames;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

/**
 * Represents a Saros selection annotation. Selection annotations are used during a session to
 * highlight the text sections that are currently selected by other participants.
 *
 * <p>Selection annotations also include a caret annotation that is displayed either at the start or
 * end of the annotation, depending on {@link #isBackwardsSelection}. These caret annotations are
 * only held as a range highlighter when there is an open editor for the file and are dependent on
 * the start or end of the selection. Therefore, they don't have to be updated when the document
 * content changes without an open editor.
 */
class SelectionAnnotation extends AbstractEditorAnnotation {
  private static final Logger log = Logger.getLogger(SelectionAnnotation.class);

  /**
   * Empty attributes used for the invisible full-span offset tracker highlighter on multi-line
   * selections so IntelliJ never paints background stripes across newline characters to the right
   * viewport edge.
   */
  private static final TextAttributes INVISIBLE_TRACKER_ATTRIBUTES =
      new TextAttributes(null, null, null, null, Font.PLAIN);

  /**
   * Whether the selection is a backwards selection. Backwards selections display the caret at the
   * start of the selection.
   */
  private final boolean isBackwardsSelection;

  /**
   * Per-line visual range highlighters (excluding line separators) created for multi-line
   * selections. Empty for single-line selections or when no editor is attached.
   */
  private final List<RangeHighlighter> lineHighlighters = new ArrayList<>();

  /**
   * The caret annotation range highlighter. This reference is not <code>null</code> iff the held
   * editor reference is not <code>null</code>.
   */
  private RangeHighlighter caretHighlighter;

  /**
   * Creates a selection annotation with the given parameters.
   *
   * <p>A selection annotation must have exactly one annotation range.
   *
   * @param user the user the annotation belongs to and whose color is used
   * @param file the file the annotation belongs to
   * @param start the start offset of the annotation
   * @param end the end offset of the annotation
   * @param editor the editor the annotation is displayed in
   * @param isBackwardsSelection whether the annotation represents a backwards selection
   * @see AbstractEditorAnnotation#AbstractEditorAnnotation(User, IFile, Editor, List)
   * @throws IllegalStateException if some parts of the annotation are located after the file end
   */
  SelectionAnnotation(
      @NotNull User user,
      @NotNull IFile file,
      int start,
      int end,
      @Nullable Editor editor,
      boolean isBackwardsSelection) {

    super(user, file, editor, prepareAnnotationRange(user, file, start, end, editor));

    this.isBackwardsSelection = isBackwardsSelection;

    if (editor != null) {
      List<AnnotationRange> annotationRanges = getAnnotationRanges();

      int numberOfAnnotations = annotationRanges.size();
      if (numberOfAnnotations != 1) {
        throw new IllegalStateException(
            "Encountered selection annotation with "
                + numberOfAnnotations
                + " annotation ranges - "
                + this);
      }

      AnnotationRange annotationRange = annotationRanges.get(0);

      addLineRangeHighlighters(annotationRange, editor, user, file);
      addCaretRangeHighlighter(annotationRange, editor, user, file);
    }
  }

  private static List<AnnotationRange> prepareAnnotationRange(
      @NotNull User user, @NotNull IFile file, int start, int end, @Nullable Editor editor) {

    checkRange(start, end);

    AnnotationRange annotationRange;

    if (editor != null) {
      TextAttributes rangeAttributes =
          isMultiLineSelection(editor, start, end)
              ? INVISIBLE_TRACKER_ATTRIBUTES
              : getSelectionTextAttributes(editor, user);

      RangeHighlighter rangeHighlighter =
          addRangeHighlighter(
              start, end, editor, rangeAttributes, SELECTION_HIGHLIGHTER_LAYER, file);

      if (rangeHighlighter == null) {
        throw new IllegalStateException(
            "Failed to create range highlighter for range ("
                + start
                + ","
                + end
                + ") for file "
                + file);
      }

      annotationRange = new AnnotationRange(start, end, rangeHighlighter);

    } else {
      annotationRange = new AnnotationRange(start, end);
    }

    return Collections.singletonList(annotationRange);
  }

  // TODO check whether local representation already added; see #958
  @Override
  void addLocalRepresentation(@NotNull Editor editor) {
    User user = getUser();

    addEditor(editor);

    IFile file = getFile();

    List<AnnotationRange> annotationRanges = getAnnotationRanges();

    int numberOfAnnotations = annotationRanges.size();

    if (numberOfAnnotations != 1) {
      throw new IllegalStateException(
          "Encountered selection annotation with "
              + numberOfAnnotations
              + " annotation ranges - "
              + this);
    }

    AnnotationRange annotationRange = annotationRanges.get(0);

    int start = annotationRange.getStart();
    int end = annotationRange.getEnd();

    TextAttributes rangeAttributes =
        isMultiLineSelection(editor, start, end)
            ? INVISIBLE_TRACKER_ATTRIBUTES
            : getSelectionTextAttributes(editor, user);

    RangeHighlighter rangeHighlighter =
        AbstractEditorAnnotation.addRangeHighlighter(
            start, end, editor, rangeAttributes, SELECTION_HIGHLIGHTER_LAYER, file);

    if (rangeHighlighter != null) {
      annotationRange.addRangeHighlighter(rangeHighlighter);

    } else {
      log.warn("Could not create range highlighter for range " + annotationRange + " for " + this);
    }

    addLineRangeHighlighters(annotationRange, editor, user, file);
    addCaretRangeHighlighter(annotationRange, editor, user, file);
  }

  /**
   * Returns {@code true} if {@code [start, end]} spans more than one document line in {@code
   * editor}.
   */
  static boolean isMultiLineSelection(@Nullable Editor editor, int start, int end) {
    if (editor == null || start >= end) {
      return false;
    }
    Document document = editor.getDocument();
    if (document == null) {
      return false;
    }
    int docLength = document.getTextLength();
    if (docLength <= 0 || end > docLength) {
      return false;
    }
    return document.getLineNumber(start) < document.getLineNumber(end);
  }

  /**
   * Splits {@code [start, end]} into non-empty per-line ranges excluding line separators so
   * background highlighters stop cleanly at the end of text on each line.
   */
  @NotNull
  static List<int[]> splitSelectionByLine(@Nullable Document document, int start, int end) {
    return SelectionRangeUtils.splitByLine(document, start, end);
  }

  /**
   * Adds per-line {@link RangeHighlighter}s for multi-line selections so highlighting stops at the
   * end of text on each line rather than filling empty right-margin space across newlines.
   */
  private void addLineRangeHighlighters(
      @NotNull AnnotationRange annotationRange,
      @NotNull Editor editor,
      @NotNull User user,
      @NotNull IFile file) {
    int start = annotationRange.getStart();
    int end = annotationRange.getEnd();
    if (!isMultiLineSelection(editor, start, end)) {
      return;
    }

    List<int[]> segments = splitSelectionByLine(editor.getDocument(), start, end);
    if (segments.isEmpty()) {
      return;
    }

    TextAttributes textAttributes = getSelectionTextAttributes(editor, user);
    for (int[] segment : segments) {
      RangeHighlighter lineHighlighter =
          AbstractEditorAnnotation.addRangeHighlighter(
              segment[0],
              segment[1],
              editor,
              textAttributes,
              SELECTION_HIGHLIGHTER_LAYER,
              file);
      if (lineHighlighter != null) {
        lineHighlighters.add(lineHighlighter);
      } else {
        log.warn(
            "Could not create line range highlighter for segment ("
                + segment[0]
                + ","
                + segment[1]
                + ") for "
                + this);
      }
    }
  }

  private void removeLineRangeHighlighters(@Nullable Editor editor) {
    if (lineHighlighters.isEmpty()) {
      return;
    }

    for (RangeHighlighter lineHighlighter : lineHighlighters) {
      if (lineHighlighter != null && lineHighlighter.isValid()) {
        if (editor != null) {
          removeRangeHighlighter(editor, lineHighlighter);
        } else {
          log.warn(
              "Could not remove line range highlighter "
                  + lineHighlighter
                  + " during teardown as no editor is present. annotation: "
                  + this);
        }
      }
    }
    lineHighlighters.clear();
  }

  /**
   * Adds a range highlighter for the caret annotation to the given editor and stores it in {@link
   * #caretHighlighter}.
   *
   * <p>The highlighter is added at the start of the given annotation range if this is a backwards
   * selection and at the end of the annotation range otherwise.
   *
   * @param annotationRange the annotation range of this annotations
   * @param editor the editor of this annotation
   * @param user the user of this annotation
   * @param file the file of this annotation
   */
  private void addCaretRangeHighlighter(
      @NotNull AnnotationRange annotationRange,
      @NotNull Editor editor,
      @NotNull User user,
      @NotNull IFile file) {

    int caretPosition;

    if (isBackwardsSelection) {
      caretPosition = annotationRange.getStart();
    } else {
      caretPosition = annotationRange.getEnd();
    }

    TextAttributes caretTextAttributes = getCaretTextAttributes(editor, user);

    caretHighlighter =
        AbstractEditorAnnotation.addRangeHighlighter(
            caretPosition,
            caretPosition,
            editor,
            caretTextAttributes,
            CARET_HIGHLIGHTER_LAYER,
            file);

    if (caretHighlighter == null) {
      log.warn("Could not create caret highlighter for position " + caretPosition + " for " + this);
    } else if (editor.getDocument() != null && !user.isLocal()) {
      Color caretColor = ColorManager.getUserColor(user);
      String displayName = resolveRemoteDisplayName(user);
      caretHighlighter.setCustomRenderer(new RemoteCaretRenderer(caretColor, displayName));
    }
  }

  @NotNull
  private static String resolveRemoteDisplayName(@NotNull User user) {
    try {
      saros.context.ContainerContext ctx =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      Preferences prefs = ctx.getComponent(Preferences.class);
      XMPPContactsService contacts = ctx.getComponent(XMPPContactsService.class);
      ISarosSessionManager sessionManager = ctx.getComponent(ISarosSessionManager.class);
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (prefs != null) {
        String name =
            IntellijDisplayNames.formatFullRemoteName(user.getJID(), prefs, contacts, session);
        if (!name.trim().isEmpty()) {
          return name.trim();
        }
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is uninitialized (e.g. unit tests)
    }
    return user.getJID().getBase();
  }

  /**
   * {@inheritDoc}
   *
   * <p>Also removes the additional per-line and caret range highlighters from the editor and drops
   * their local references.
   */
  @Override
  void removeLocalRepresentation() {
    Editor editor = getEditor();

    removeLineRangeHighlighters(editor);

    if (editor != null) {
      if (caretHighlighter != null && caretHighlighter.isValid()) {
        removeRangeHighlighter(editor, caretHighlighter);
      }

      caretHighlighter = null;
    }

    super.removeLocalRepresentation();
  }

  @Override
  protected void dispose() {
    Editor editor = getEditor();

    removeLineRangeHighlighters(editor);

    if (caretHighlighter != null && caretHighlighter.isValid()) {
      if (editor != null) {
        removeRangeHighlighter(editor, caretHighlighter);

      } else {
        log.warn(
            "Could not remove caret range highlighter "
                + caretHighlighter
                + " during teardown as no editor is present. annotation: "
                + this);
      }
    }
    caretHighlighter = null;

    super.dispose();
  }

  /**
   * Returns the text attributes used for selection annotation range highlighters.
   *
   * @param editor the editor to which the annotation belongs
   * @param user the user to whom the annotation belongs
   * @return the text attributes used for selection annotation range highlighters
   */
  private static TextAttributes getSelectionTextAttributes(
      @NotNull Editor editor, @NotNull User user) {

    ColorKeys colorKeys = ColorManager.getColorKeys(user.getColorID());
    TextAttributesKey highlightColorKey = colorKeys.getSelectionColorKey();
    TextAttributes baseAttributes = editor.getColorsScheme().getAttributes(highlightColorKey);

    Color customColor = ColorManager.getCustomUserColor(user);
    return ColorManager.createSoftHighlightAttributes(
        editor, baseAttributes, customColor, ColorManager.getSelectionBlendRatio());
  }

  /**
   * Returns the text attributes for caret annotation range highlighters.
   *
   * <p>Caret annotations are mimicking a real caret in the local editor by adding a zero-width
   * range highlighter only consisting of a colored border.
   *
   * <p>The color of the caret range highlighter is determined by the caret color in the local
   * editor.
   *
   * @param editor the editor of the annotation
   * @param user the user of the annotation
   * @return the text attributes for caret annotation range highlighters
   */
  private static TextAttributes getCaretTextAttributes(@NotNull Editor editor, @NotNull User user) {
    ColorKeys colorKeys = ColorManager.getColorKeys(user.getColorID());
    TextAttributesKey highlightColorKey = colorKeys.getSelectionColorKey();
    TextAttributes defaultTextAttributes =
        editor.getColorsScheme().getAttributes(highlightColorKey);

    int font = defaultTextAttributes.getFontType();

    return new TextAttributes(null, null, null, null, font);
  }

  /** High-contrast foreground color (white or near-black) for text painted on {@code bg}. */
  @NotNull
  static Color computeContrastForeground(@NotNull Color bg) {
    double luminance = 0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue();
    return luminance < 140.0 ? Color.WHITE : new Color(24, 24, 24);
  }

  /**
   * Computes the remote cursor name pill bounds: floats right above the caret line when vertical
   * space allows, sits beside the caret on the top visible line, and clamps against the right
   * viewport edge.
   */
  @NotNull
  static Rectangle computePillBounds(
      int caretX, int caretY, int pillW, int pillH, @NotNull Rectangle visibleArea) {
    int pillX = caretX + 2;
    int pillY = (caretY - visibleArea.y >= pillH) ? caretY - pillH : caretY;
    int maxX = visibleArea.x + visibleArea.width - pillW - 2;
    if (pillX > maxX) {
      pillX = Math.max(visibleArea.x + 2, maxX);
    }
    return new Rectangle(pillX, pillY, pillW, pillH);
  }

  /**
   * Renders a crisp vertical 2px remote cursor bar and compact rounded nickname pill visible even
   * inside local selections.
   */
  private static final class RemoteCaretRenderer implements CustomHighlighterRenderer {
    private static final int PAD_X = 4;
    private static final int PAD_Y = 1;
    private static final int ARC = 4;

    private final Color color;
    private final String label;

    RemoteCaretRenderer(@NotNull Color color, @NotNull String label) {
      this.color = color;
      this.label = label;
    }

    @Override
    public void paint(
        @NotNull Editor editor, @NotNull RangeHighlighter highlighter, @NotNull Graphics g) {
      if (!highlighter.isValid() || editor.isDisposed() || editor.getDocument() == null) {
        return;
      }
      int offset = highlighter.getStartOffset();
      if (offset < 0 || offset > editor.getDocument().getTextLength()) {
        return;
      }
      Point point = editor.visualPositionToXY(editor.offsetToVisualPosition(offset));
      int lineHeight = editor.getLineHeight();

      Graphics2D g2 = (Graphics2D) g.create();
      try {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(
            RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        g2.setColor(color);
        g2.fillRect(point.x, point.y, 2, lineHeight);

        if (label.isEmpty()) {
          return;
        }

        Font baseFont = editor.getColorsScheme().getFont(EditorFontType.BOLD);
        float pillSize = Math.max(9f, baseFont.getSize2D() - 2f);
        Font pillFont = baseFont.deriveFont(Font.BOLD, pillSize);
        g2.setFont(pillFont);
        FontMetrics fm = g2.getFontMetrics(pillFont);
        int pillW = fm.stringWidth(label) + PAD_X * 2;
        int pillH = fm.getAscent() + fm.getDescent() + PAD_Y * 2;

        Rectangle visible = editor.getScrollingModel().getVisibleArea();
        Rectangle bounds = computePillBounds(point.x, point.y, pillW, pillH, visible);

        g2.setColor(color);
        g2.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, ARC, ARC);
        g2.setColor(computeContrastForeground(color));
        g2.drawString(label, bounds.x + PAD_X, bounds.y + PAD_Y + fm.getAscent());
      } finally {
        g2.dispose();
      }
    }
  }

  @Override
  public String toString() {
    return getClass().getSimpleName()
        + "[user="
        + getUser()
        + ", file="
        + getFile()
        + ", editor="
        + getEditor()
        + ", annotationRanges="
        + getAnnotationRanges()
        + ", caretHighlighter="
        + caretHighlighter
        + "]";
  }
}
