package saros.editor.annotations;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SelectionFillUpStrategyTest {

  @Test
  public void testSingleLineAndExactEndBeforeNewlineDoNotFill() {
    // Line 24: offsets [100..130), delimiter '\n' at 130, next line starts at 131
    assertFalse(SelectionFillUpStrategy.shouldFillLine(130, 131, 110, 10, 120, true));
    // Selected up to right after ';' (offset 130), excluding '\n'
    assertFalse(SelectionFillUpStrategy.shouldFillLine(130, 131, 100, 30, 130, true));
    // Last line of file has no delimiter to include
    assertFalse(SelectionFillUpStrategy.shouldFillLine(130, 130, 100, 30, 130, false));
  }

  @Test
  public void testMultiLineSelectionFillsOnlyLinesWhoseDelimiterIsIncluded() {
    // Lines 24..28, selection ends right after ';' on line 28 (offset 230, before '\n' at 230)
    int realEnd = 230;
    // Line 24: [100..125), next line 126
    assertTrue(SelectionFillUpStrategy.shouldFillLine(125, 126, 110, 15, realEnd, true));
    // Empty line 25: [126..126), next line 127
    assertTrue(SelectionFillUpStrategy.shouldFillLine(126, 127, 126, 0, realEnd, true));
    // Line 27: [180..200), next line 201
    assertTrue(SelectionFillUpStrategy.shouldFillLine(200, 201, 180, 20, realEnd, true));
    // Line 28: [201..230), next line 231 -> must NOT fill past ';'
    assertFalse(SelectionFillUpStrategy.shouldFillLine(230, 231, 201, 29, realEnd, true));
  }

  @Test
  public void testMultiLineSelectionEndingAtNextLineColZeroFillsPreviousLine() {
    // Selection extends through line 28's '\n' to line 29 col 0 (offset 231)
    int realEnd = 231;
    assertTrue(SelectionFillUpStrategy.shouldFillLine(230, 231, 201, 29, realEnd, true));
    // Line 29 itself: [231..250), next line 251 -> must NOT fill
    assertFalse(SelectionFillUpStrategy.shouldFillLine(250, 251, 231, 0, realEnd, true));
  }

  @Test
  public void testComputeFoldingOffsetAvoidsNegativeAndStaleState() {
    // Unfolded first line scrolled offscreen (startOffset > realOffset) must not yield negative
    assertEquals(0, SelectionFillUpStrategy.computeFoldingOffset(null, 100, 50, 125));
    // Folded region above selection yields positive offset
    assertEquals(40, SelectionFillUpStrategy.computeFoldingOffset(null, 100, 50, 60));
    // Reuses cached offset for same selection
    assertEquals(
        40, SelectionFillUpStrategy.computeFoldingOffset(new int[] {100, 50, 40}, 100, 50, 80));
    // Recomputes when selection range changes (never leaks stale offset)
    assertEquals(
        0, SelectionFillUpStrategy.computeFoldingOffset(new int[] {100, 50, 40}, 200, 30, 210));
  }
}
