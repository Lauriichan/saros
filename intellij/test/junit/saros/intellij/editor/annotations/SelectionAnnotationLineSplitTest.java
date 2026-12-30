package saros.intellij.editor.annotations;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.markup.HighlighterLayer;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.Color;
import java.awt.Rectangle;
import java.util.List;
import org.easymock.EasyMock;
import org.junit.Test;

public class SelectionAnnotationLineSplitTest {

  private static Document mockDocument(String text) {
    // Line layout computed directly from text so tests stay headless without ApplicationManager.
    String[] lines = text.split("\n", -1);
    int[] starts = new int[lines.length];
    int[] ends = new int[lines.length];
    int offset = 0;
    for (int i = 0; i < lines.length; i++) {
      starts[i] = offset;
      ends[i] = offset + lines[i].length();
      offset = ends[i] + 1;
    }

    Document document = EasyMock.createNiceMock(Document.class);
    EasyMock.expect(document.getTextLength()).andStubReturn(text.length());
    EasyMock.expect(document.getCharsSequence()).andStubReturn(text);
    EasyMock.expect(document.getLineNumber(EasyMock.anyInt()))
        .andStubAnswer(
            () -> {
              int pos = (int) EasyMock.getCurrentArguments()[0];
              int line = 0;
              for (int i = 0; i < starts.length; i++) {
                if (pos >= starts[i]) {
                  line = i;
                }
              }
              return line;
            });
    EasyMock.expect(document.getLineStartOffset(EasyMock.anyInt()))
        .andStubAnswer(() -> starts[(int) EasyMock.getCurrentArguments()[0]]);
    EasyMock.expect(document.getLineEndOffset(EasyMock.anyInt()))
        .andStubAnswer(() -> ends[(int) EasyMock.getCurrentArguments()[0]]);
    EasyMock.replay(document);
    return document;
  }

  @Test
  public void testSplitSelectionByLineExcludesNewlinesAndEmptyLines() {
    // Offsets: "ab\ncd\n\nef" -> line0:[0,2], '\n'@2, line1:[3,5], '\n'@5, line2:[6,6], '\n'@6,
    // line3:[7,9]
    Document doc = mockDocument("ab\ncd\n\nef");

    List<int[]> multi = SelectionAnnotation.splitSelectionByLine(doc, 1, 9);
    assertEquals(3, multi.size());
    assertSegment(multi.get(0), 1, 2);
    assertSegment(multi.get(1), 3, 5);
    assertSegment(multi.get(2), 7, 9);

    List<int[]> trailingNewline = SelectionAnnotation.splitSelectionByLine(doc, 0, 3);
    assertEquals(1, trailingNewline.size());
    assertSegment(trailingNewline.get(0), 0, 2);

    List<int[]> newlineOnly = SelectionAnnotation.splitSelectionByLine(doc, 2, 3);
    assertTrue(newlineOnly.isEmpty());

    List<int[]> singleLine = SelectionAnnotation.splitSelectionByLine(doc, 0, 2);
    assertEquals(1, singleLine.size());
    assertSegment(singleLine.get(0), 0, 2);
  }

  @Test
  public void testIsMultiLineSelection() {
    Document doc = mockDocument("ab\ncd");
    Editor editor = EasyMock.createNiceMock(Editor.class);
    EasyMock.expect(editor.getDocument()).andStubReturn(doc);
    EasyMock.replay(editor);

    assertFalse(SelectionAnnotation.isMultiLineSelection(null, 0, 4));
    assertFalse(SelectionAnnotation.isMultiLineSelection(editor, 0, 2));
    assertFalse(SelectionAnnotation.isMultiLineSelection(editor, 2, 2));
    assertTrue(SelectionAnnotation.isMultiLineSelection(editor, 0, 4));
    assertTrue(SelectionAnnotation.isMultiLineSelection(editor, 2, 3));
  }

  @Test
  public void testContributionLineBreakRangeDetection() {
    Document doc = mockDocument("a\nb\r\nc");
    Editor editor = EasyMock.createNiceMock(Editor.class);
    EasyMock.expect(editor.getDocument()).andStubReturn(doc);
    EasyMock.replay(editor);

    assertFalse(ContributionAnnotation.isLineBreakRange(editor, 0, 1)); // 'a'
    assertTrue(ContributionAnnotation.isLineBreakRange(editor, 1, 2)); // '\n'
    assertTrue(ContributionAnnotation.isLineBreakRange(editor, 3, 4)); // '\r'
    assertTrue(ContributionAnnotation.isLineBreakRange(editor, 3, 5)); // "\r\n"
    assertFalse(ContributionAnnotation.isLineBreakRange(editor, 5, 6)); // 'c'
  }

  @Test
  public void testContributionVisibilityToggle() {
    Document doc = mockDocument("hello");
    Editor editor = EasyMock.createNiceMock(Editor.class);
    EasyMock.expect(editor.getDocument()).andStubReturn(doc);
    EasyMock.replay(editor);

    TextAttributes visible = new TextAttributes(null, Color.GREEN, null, null, 0);
    assertEquals(
        visible, ContributionAnnotation.resolveEffectiveAttributes(editor, 0, 1, visible, true));
    assertEquals(
        ContributionAnnotation.getInvisibleTrackerAttributes(),
        ContributionAnnotation.resolveEffectiveAttributes(editor, 0, 1, visible, false));
  }

  @Test
  public void testHighlighterLayerOrdering() {
    assertTrue(
        AnnotationHighlighterLayers.CONTRIBUTION_HIGHLIGHTER_LAYER < HighlighterLayer.CARET_ROW);
    assertTrue(
        AnnotationHighlighterLayers.SELECTION_HIGHLIGHTER_LAYER > HighlighterLayer.CARET_ROW);
    assertEquals(
        HighlighterLayer.SELECTION - 1, AnnotationHighlighterLayers.SELECTION_HIGHLIGHTER_LAYER);
    assertEquals(
        HighlighterLayer.SELECTION + 1,
        AnnotationHighlighterLayers.LOCAL_SELECTION_HIGHLIGHTER_LAYER);
    assertEquals(
        HighlighterLayer.SELECTION + 2, AnnotationHighlighterLayers.CARET_HIGHLIGHTER_LAYER);
  }

  @Test
  public void testRemoteCaretPillContrastAndBounds() {
    assertEquals(
        Color.WHITE, SelectionAnnotation.computeContrastForeground(new Color(0xCC, 0x14, 0x79)));
    assertEquals(
        new Color(24, 24, 24),
        SelectionAnnotation.computeContrastForeground(new Color(0xE6, 0xE6, 0x64)));

    Rectangle visible = new Rectangle(0, 100, 300, 200);
    // Floats above caret line when space is available.
    Rectangle above = SelectionAnnotation.computePillBounds(40, 140, 60, 16, visible);
    assertEquals(new Rectangle(42, 124, 60, 16), above);
    // Stays beside caret on the top visible line.
    Rectangle top = SelectionAnnotation.computePillBounds(40, 104, 60, 16, visible);
    assertEquals(new Rectangle(42, 104, 60, 16), top);
    // Clamps cleanly against the right edge of the viewport.
    Rectangle clamped = SelectionAnnotation.computePillBounds(280, 140, 60, 16, visible);
    assertEquals(new Rectangle(238, 124, 60, 16), clamped);
  }

  private static void assertSegment(int[] segment, int expectedStart, int expectedEnd) {
    assertEquals(expectedStart, segment[0]);
    assertEquals(expectedEnd, segment[1]);
  }
}
