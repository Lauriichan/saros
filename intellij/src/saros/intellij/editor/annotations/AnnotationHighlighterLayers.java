package saros.intellij.editor.annotations;

import com.intellij.openapi.editor.markup.HighlighterLayer;

/**
 * Constants defining the different highlighter layers used by Saros editor annotations.
 *
 * <p>Annotations on a layer with a higher number overshadow annotations on a layer with a lower
 * number.
 *
 * @see HighlighterLayer
 */
public class AnnotationHighlighterLayers {

  private AnnotationHighlighterLayers() {}

  /**
   * Highlighter layer for the remote caret/cursor indicators displayed as part of selection
   * annotations. Placed above {@link #LOCAL_SELECTION_HIGHLIGHTER_LAYER} so remote cursors stay
   * visible even inside the local user's selection.
   *
   * @see SelectionAnnotation
   */
  public static final int CARET_HIGHLIGHTER_LAYER = HighlighterLayer.SELECTION + 2;

  /**
   * Highlighter layer for the local user's per-line Saros selection highlighters. Placed above
   * {@link HighlighterLayer#SELECTION} so it reliably paints over IntelliJ's native selection in
   * every theme (including Islands Dark) without double-painting or right-margin bleeding.
   */
  public static final int LOCAL_SELECTION_HIGHLIGHTER_LAYER = HighlighterLayer.SELECTION + 1;

  /**
   * Highlighter layer for remote selection annotations. Placed above {@link
   * HighlighterLayer#CARET_ROW} so remote selections remain visible, and below {@link
   * HighlighterLayer#SELECTION} so local selections take priority cleanly on overlap.
   *
   * @see SelectionAnnotation
   */
  public static final int SELECTION_HIGHLIGHTER_LAYER = HighlighterLayer.SELECTION - 1;

  /**
   * Highlighter layer for contribution annotations. Placed below {@link HighlighterLayer#CARET_ROW}
   * so subtle contribution highlights never obscure caret rows or selections.
   *
   * @see ContributionAnnotation
   */
  public static final int CONTRIBUTION_HIGHLIGHTER_LAYER = HighlighterLayer.CARET_ROW - 1;
}
