package saros.intellij.editor;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import saros.editor.text.LineRange;
import saros.editor.text.TextPosition;
import saros.editor.text.TextSelection;

public class LocalEditorManipulatorTest {

  @Test
  public void testCalculateTargetLinePrefersSelectionOverRange() {
    LineRange range = new LineRange(10, 40);
    TextSelection forwardSelection =
        new TextSelection(new TextPosition(42, 0), new TextPosition(45, 5), false);
    TextSelection backwardsSelection =
        new TextSelection(new TextPosition(12, 0), new TextPosition(20, 5), true);

    assertEquals(45, LocalEditorManipulator.calculateTargetLine(range, forwardSelection, 100));
    assertEquals(12, LocalEditorManipulator.calculateTargetLine(range, backwardsSelection, 100));
  }

  @Test
  public void testCalculateTargetLineFallsBackToRangeMidpointAndClamps() {
    LineRange range = new LineRange(20, 40);

    assertEquals(40, LocalEditorManipulator.calculateTargetLine(range, null, 100));
    assertEquals(30, LocalEditorManipulator.calculateTargetLine(range, null, 30));
    assertEquals(0, LocalEditorManipulator.calculateTargetLine(new LineRange(-5, 0), null, 30));
  }
}
