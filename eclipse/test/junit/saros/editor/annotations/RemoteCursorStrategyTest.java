package saros.editor.annotations;

import static org.junit.Assert.assertEquals;

import org.eclipse.swt.graphics.Rectangle;
import org.junit.Test;

public class RemoteCursorStrategyTest {

  @Test
  public void testEndOfLinePlacesPillBesideCaretWhenItFits() {
    // textWidth=40 -> pillW=48, textHeight=12 -> pillH=14, caret at x=120, y=30
    Rectangle pill = RemoteCursorStrategy.computePillBounds(120, 30, 16, 40, 12, 400, true);
    assertEquals(123, pill.x);
    assertEquals(31, pill.y);
    assertEquals(48, pill.width);
    assertEquals(14, pill.height);
  }

  @Test
  public void testMidLineOrTightRightEdgeFloatsAboveCaret() {
    Rectangle midLine = RemoteCursorStrategy.computePillBounds(100, 30, 16, 40, 12, 400, false);
    assertEquals(102, midLine.x);
    assertEquals(16, midLine.y);
    assertEquals(48, midLine.width);
    assertEquals(14, midLine.height);

    // End of line, but pill would overflow clientWidth=400 -> floats above and clamps right
    Rectangle overflow = RemoteCursorStrategy.computePillBounds(370, 30, 16, 40, 12, 400, true);
    assertEquals(350, overflow.x);
    assertEquals(16, overflow.y);
  }

  @Test
  public void testTopLineFallbackAndNarrowViewportClamping() {
    Rectangle topLine = RemoteCursorStrategy.computePillBounds(50, 0, 16, 40, 12, 400, false);
    assertEquals(53, topLine.x);
    assertEquals(1, topLine.y);

    Rectangle narrow = RemoteCursorStrategy.computePillBounds(5, 40, 16, 80, 12, 40, false);
    assertEquals(0, narrow.x);
    assertEquals(26, narrow.y);
  }
}
