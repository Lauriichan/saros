package saros.editor.annotations;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.eclipse.swt.graphics.RGB;
import org.junit.Test;

public class SarosAnnotationColorTest {

  @Test
  public void testBlendRgbSoftensHighlightOnDarkTheme() {
    RGB darkBg = new RGB(43, 45, 48);
    RGB brightYellow = new RGB(255, 255, 100);

    RGB contribution =
        SarosAnnotation.blendRgb(darkBg, brightYellow, SarosAnnotation.CONTRIBUTION_BLEND_RATIO);
    assertEquals(117, contribution.red);
    assertEquals(119, contribution.green);
    assertEquals(66, contribution.blue);

    RGB selection =
        SarosAnnotation.blendRgb(darkBg, brightYellow, SarosAnnotation.SELECTION_BLEND_RATIO);
    assertEquals(170, selection.red);
    assertEquals(171, selection.green);
    assertEquals(79, selection.blue);
  }

  @Test
  public void testBlendRgbClampsRatio() {
    RGB base = new RGB(20, 30, 40);
    RGB accent = new RGB(200, 210, 220);

    assertEquals(base, SarosAnnotation.blendRgb(base, accent, -0.5));
    assertEquals(accent, SarosAnnotation.blendRgb(base, accent, 1.5));
  }

  @Test
  public void testParseHexRgb() {
    assertEquals(new RGB(74, 144, 226), SarosAnnotation.parseHexRgb("#4a90e2"));
    assertEquals(new RGB(255, 0, 170), SarosAnnotation.parseHexRgb("f0a"));
    assertNull(SarosAnnotation.parseHexRgb(""));
    assertNull(SarosAnnotation.parseHexRgb("not-a-color"));
  }
}
