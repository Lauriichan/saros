package saros.intellij.editor.annotations;

import static saros.intellij.editor.annotations.AnnotationHighlighterLayers.CONTRIBUTION_HIGHLIGHTER_LAYER;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.Color;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.IFile;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.editor.colorstorage.ColorManager.ColorKeys;
import saros.intellij.preferences.IntelliJPreferences;
import saros.session.User;

/**
 * Represents a Saros contribution annotation. Contribution annotations are used during a session to
 * highlight the text additions that were made by other participants.
 *
 * <p>To avoid additional management logic when a contribution annotation is split (when a
 * participant types inside a section currently highlighted by a contribution annotation from
 * another user), contribution annotations are initially split into one character long <code>
 * AnnotationRange</code>s. This splitting is <b>not</b> done automatically but has to be done by
 * the creator of the contribution annotation.
 */
class ContributionAnnotation extends AbstractEditorAnnotation {
  private static Logger log = Logger.getLogger(ContributionAnnotation.class);

  /**
   * Empty attributes used for line-break characters so IntelliJ never paints full-width background
   * stripes across empty right-margin space past the end of text.
   */
  private static final TextAttributes INVISIBLE_TRACKER_ATTRIBUTES =
      new TextAttributes(null, null, null, null, Font.PLAIN);

  /**
   * Creates a contribution annotation with the given arguments.
   *
   * <p>The contribution annotation must be split into one character wide ranges for easier
   * handling. This means all annotation ranges for a contribution annotation must be exactly one
   * character long.
   *
   * @param user the user the annotation belongs to and whose color is used
   * @param file the file the annotation belongs to
   * @param start the start offset of the annotation
   * @param end the end offset of the annotation
   * @param editor the editor the annotation is displayed in
   * @see AbstractEditorAnnotation#AbstractEditorAnnotation(User, IFile, Editor, List)
   * @throws IllegalStateException if some parts of the annotation are located after the file end
   */
  ContributionAnnotation(
      @NotNull User user, @NotNull IFile file, int start, int end, @Nullable Editor editor) {

    super(user, file, editor, prepareAnnotationRanges(start, end, editor, user, file));
  }

  /**
   * Creates a list of one character long annotation ranges covering the given range. None of the
   * annotation ranges has a range highlighter associated with it.
   *
   * @param start the start of the range
   * @param end the end of the range
   * @return a list of one character long annotation ranges covering the given range
   */
  private static List<AnnotationRange> prepareAnnotationRanges(
      int start, int end, @Nullable Editor editor, @NotNull User user, @NotNull IFile file) {

    checkRange(start, end);

    List<AnnotationRange> annotationRanges = new ArrayList<>();

    TextAttributes contributionTextAttributes;
    if (editor != null) {
      contributionTextAttributes = getContributionTextAttributes(editor, user);
    } else {
      contributionTextAttributes = null;
    }

    for (int currentStart = start; currentStart < end; currentStart++) {
      int currentEnd = currentStart + 1;

      AnnotationRange annotationRange;
      if (editor != null) {
        TextAttributes effectiveAttributes =
            resolveEffectiveAttributes(editor, currentStart, currentEnd, contributionTextAttributes);

        RangeHighlighter rangeHighlighter =
            addRangeHighlighter(
                currentStart,
                currentEnd,
                editor,
                effectiveAttributes,
                CONTRIBUTION_HIGHLIGHTER_LAYER,
                file);

        if (rangeHighlighter == null) {
          throw new IllegalStateException(
              "Failed to create range highlighter for range ("
                  + currentStart
                  + ","
                  + currentEnd
                  + ") for file "
                  + file);
        }

        annotationRange = new AnnotationRange(currentStart, currentEnd, rangeHighlighter);

      } else {

        annotationRange = new AnnotationRange(currentStart, currentEnd);
      }

      annotationRanges.add(annotationRange);
    }

    return annotationRanges;
  }

  // TODO check whether local representation already added; see #958
  @Override
  void addLocalRepresentation(@NotNull Editor editor) {
    User user = getUser();

    TextAttributes textAttributes = getContributionTextAttributes(editor, user);

    addEditor(editor);

    IFile file = getFile();

    for (AnnotationRange annotationRange : getAnnotationRanges()) {
      int start = annotationRange.getStart();
      int end = annotationRange.getEnd();

      TextAttributes effectiveAttributes =
          resolveEffectiveAttributes(editor, start, end, textAttributes);

      RangeHighlighter rangeHighlighter =
          AbstractEditorAnnotation.addRangeHighlighter(
              start, end, editor, effectiveAttributes, CONTRIBUTION_HIGHLIGHTER_LAYER, file);

      if (rangeHighlighter != null) {
        annotationRange.addRangeHighlighter(rangeHighlighter);

      } else {
        log.warn(
            "Could not create range highlighter for range " + annotationRange + " for " + this);
      }
    }
  }

  private static TextAttributes resolveEffectiveAttributes(
      @NotNull Editor editor, int start, int end, @NotNull TextAttributes textAttributes) {
    return resolveEffectiveAttributes(
        editor, start, end, textAttributes, isShowContributionAnnotations());
  }

  static TextAttributes resolveEffectiveAttributes(
      @NotNull Editor editor,
      int start,
      int end,
      @NotNull TextAttributes textAttributes,
      boolean showContributions) {
    if (!showContributions || isLineBreakRange(editor, start, end)) {
      return INVISIBLE_TRACKER_ATTRIBUTES;
    }
    return textAttributes;
  }

  private static boolean isShowContributionAnnotations() {
    IntelliJPreferences prefs = IntelliJPreferences.getActiveInstance();
    return prefs == null || prefs.isShowContributionAnnotations();
  }

  static TextAttributes getInvisibleTrackerAttributes() {
    return INVISIBLE_TRACKER_ATTRIBUTES;
  }

  /**
   * Returns {@code true} if {@code [start, end)} consists solely of line-break characters ({@code
   * \n} or {@code \r}).
   */
  static boolean isLineBreakRange(@NotNull Editor editor, int start, int end) {
    Document document = editor.getDocument();
    if (document == null || start < 0 || end > document.getTextLength() || start >= end) {
      return false;
    }
    CharSequence chars = document.getCharsSequence();
    if (chars == null) {
      return false;
    }
    for (int i = start; i < end; i++) {
      char c = chars.charAt(i);
      if (c != '\n' && c != '\r') {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns the text attributes used for contribution annotation range highlighters.
   *
   * @param editor the editor to which the annotation belongs
   * @param user the user to whom the annotation belongs
   * @return the text attributes used for contribution annotation range highlighters
   */
  private static TextAttributes getContributionTextAttributes(
      @NotNull Editor editor, @NotNull User user) {

    ColorKeys colorKeys = ColorManager.getColorKeys(user.getColorID());
    TextAttributesKey highlightColorKey = colorKeys.getContributionColorKey();
    TextAttributes baseAttributes = editor.getColorsScheme().getAttributes(highlightColorKey);

    Color customColor = ColorManager.getCustomUserColor(user);
    return ColorManager.createSoftHighlightAttributes(
        editor, baseAttributes, customColor, ColorManager.getContributionBlendRatio());
  }
}
