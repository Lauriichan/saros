package saros.editor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.eclipse.swt.graphics.RGB;
import org.junit.Test;
import saros.editor.AlwaysUseSarosSelectionColorManager.SelectionColorPair;

public class AlwaysUseSarosSelectionColorManagerTest {

  @Test
  public void testSelectFallbackUserRgbPrefersHexOverPaletteAndDefault() {
    RGB rgb =
        AlwaysUseSarosSelectionColorManager.selectFallbackUserRgb(
            "#FF00AA", 2, id -> new RGB(10, 20, 30));
    assertEquals(new RGB(255, 0, 170), rgb);
  }

  @Test
  public void testSelectFallbackUserRgbUsesPaletteWhenHexEmptyAndIdValid() {
    RGB rgb =
        AlwaysUseSarosSelectionColorManager.selectFallbackUserRgb(
            "", 3, id -> id == 3 ? new RGB(186, 220, 81) : null);
    assertEquals(new RGB(186, 220, 81), rgb);
  }

  @Test
  public void testSelectFallbackUserRgbFallsBackToDefaultWhenUnsetOrInvalid() {
    RGB unset = AlwaysUseSarosSelectionColorManager.selectFallbackUserRgb("", -1, id -> null);
    assertEquals(AlwaysUseSarosSelectionColorManager.DEFAULT_USER_RGB, unset);

    RGB invalid =
        AlwaysUseSarosSelectionColorManager.selectFallbackUserRgb(
            "not-a-color", 99, id -> new RGB(1, 2, 3));
    assertEquals(AlwaysUseSarosSelectionColorManager.DEFAULT_USER_RGB, invalid);
  }

  @Test
  public void testComputeSelectionColorsOverrideSyntaxTrueAndFalse() {
    RGB darkBg = new RGB(43, 45, 48);
    RGB lightBg = new RGB(255, 255, 255);
    RGB darkAccent = new RGB(20, 30, 60);
    RGB brightAccent = new RGB(240, 240, 180);

    SelectionColorPair darkOverride =
        AlwaysUseSarosSelectionColorManager.computeSelectionColors(darkBg, darkAccent, 0.6, true);
    assertEquals(new RGB(255, 255, 255), darkOverride.foreground);

    SelectionColorPair lightOverride =
        AlwaysUseSarosSelectionColorManager.computeSelectionColors(
            lightBg, brightAccent, 0.6, true);
    assertEquals(new RGB(24, 24, 24), lightOverride.foreground);

    SelectionColorPair noOverride =
        AlwaysUseSarosSelectionColorManager.computeSelectionColors(darkBg, darkAccent, 0.6, false);
    assertNull(noOverride.foreground);
    assertEquals(darkOverride.background, noOverride.background);
  }
}
