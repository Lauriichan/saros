package saros.intellij.editor.colorstorage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Color;
import javax.swing.Icon;
import org.junit.Test;

public class ColorManagerTest {

  @Test
  public void testParseHexColor() {
    assertEquals(new Color(0xFF, 0x80, 0x00), ColorManager.parseHexColor("#ff8000"));
    assertEquals(new Color(0x4A, 0x90, 0xE2), ColorManager.parseHexColor("4a90e2"));
    assertEquals(new Color(0xFF, 0x00, 0x00), ColorManager.parseHexColor("#f00"));
    assertNull(ColorManager.parseHexColor(""));
    assertNull(ColorManager.parseHexColor("not-a-color"));
  }

  @Test
  public void testBlendColorsReadableOnDarkAndLightThemes() {
    assertEquals(0.60, ColorManager.SELECTION_BLEND_RATIO, 0.001);
    assertEquals(0.35, ColorManager.CONTRIBUTION_BLEND_RATIO, 0.001);

    Color darkBg = new Color(0x2B, 0x2D, 0x30);
    Color lightBg = new Color(0xFF, 0xFF, 0xFF);
    Color brightAccent = new Color(0x00, 0xFF, 0x00);

    Color darkContrib =
        ColorManager.blendColors(darkBg, brightAccent, ColorManager.CONTRIBUTION_BLEND_RATIO);
    Color darkSelect =
        ColorManager.blendColors(darkBg, brightAccent, ColorManager.SELECTION_BLEND_RATIO);
    assertNotNull(darkContrib);
    assertTrue("Contribution highlight must stay subtle on dark theme", darkContrib.getGreen() < 140);
    assertTrue(
        "Selection highlight should be ~60% blend strength",
        darkSelect.getGreen() > 150 && darkSelect.getGreen() < 190);
    assertTrue(
        "Selection highlight should be stronger than contribution",
        darkSelect.getGreen() > darkContrib.getGreen());

    Color lightContrib =
        ColorManager.blendColors(lightBg, brightAccent, ColorManager.CONTRIBUTION_BLEND_RATIO);
    assertTrue("Contribution highlight must stay light on light theme", lightContrib.getRed() > 150);
  }

  @Test
  public void testPaletteAndSwatchIcon() {
    Color c0 = ColorManager.getDefaultPaletteColor(0);
    Color c1 = ColorManager.getDefaultPaletteColor(1);
    Color fallback = ColorManager.getDefaultPaletteColor(99);
    assertNotNull(c0);
    assertNotNull(c1);
    assertNotNull(fallback);
    assertTrue("Palette colors 0 and 1 should be distinct", !c0.equals(c1));
    assertEquals("#FF8000", ColorManager.toHexString(new Color(0xFF, 0x80, 0x00)));

    Icon swatch = ColorManager.createColorSwatchIcon(c0);
    assertEquals(12, swatch.getIconWidth());
    assertEquals(12, swatch.getIconHeight());
  }
}
