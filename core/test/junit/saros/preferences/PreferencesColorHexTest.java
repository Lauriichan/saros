package saros.preferences;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PreferencesColorHexTest {

  @Test
  public void testNormalizeHexColorValid() {
    assertEquals("#33AAFF", Preferences.normalizeHexColor("#33aaff"));
    assertEquals("#33AAFF", Preferences.normalizeHexColor(" 33aaFF "));
    assertEquals("#112233", Preferences.normalizeHexColor("#123"));
    assertEquals("#AABBCC", Preferences.normalizeHexColor("abc"));
  }

  @Test
  public void testNormalizeHexColorInvalidReturnsEmpty() {
    assertEquals("", Preferences.normalizeHexColor(null));
    assertEquals("", Preferences.normalizeHexColor(""));
    assertEquals("", Preferences.normalizeHexColor("   "));
    assertEquals("", Preferences.normalizeHexColor("#"));
    assertEquals("", Preferences.normalizeHexColor("#12"));
    assertEquals("", Preferences.normalizeHexColor("#12345"));
    assertEquals("", Preferences.normalizeHexColor("#1234567"));
    assertEquals("", Preferences.normalizeHexColor("#GGGGGG"));
    assertEquals("", Preferences.normalizeHexColor("red"));
  }

  @Test
  public void testGetSetFavoriteColorHex() {
    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};

    assertEquals("", prefs.getFavoriteColorHex());
    prefs.setFavoriteColorHex("#00ff88");
    assertEquals("#00FF88", prefs.getFavoriteColorHex());
    assertEquals("#00FF88", store.getString(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX));

    prefs.setFavoriteColorHex("invalid");
    assertEquals("", prefs.getFavoriteColorHex());
  }

  @Test
  public void testLocalNicknameAndDisplayName() {
    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};

    assertEquals("", prefs.getLocalNickname());
    assertEquals("Me", prefs.getLocalDisplayName());

    prefs.setLocalNickname("  Laura  ");
    assertEquals("Laura", prefs.getLocalNickname());
    assertEquals("Laura", prefs.getLocalDisplayName());
    assertEquals("Laura", store.getString(PreferenceConstants.LOCAL_NICKNAME));

    prefs.setLocalNickname("   ");
    assertEquals("", prefs.getLocalNickname());
    assertEquals("Me", prefs.getLocalDisplayName());

    prefs.setLocalNickname(null);
    assertEquals("Me", prefs.getLocalDisplayName());
  }

  @Test
  public void testHighlightTintPercentAndBlendRatios() {
    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};

    assertEquals(60, prefs.getHighlightTintPercent());
    assertEquals(0.60, prefs.getSelectionBlendRatio(), 0.0001);
    assertEquals(0.348, prefs.getContributionBlendRatio(), 0.0001);

    prefs.setHighlightTintPercent(80);
    assertEquals(80, prefs.getHighlightTintPercent());
    assertEquals(0.80, prefs.getSelectionBlendRatio(), 0.0001);
    assertEquals(0.464, prefs.getContributionBlendRatio(), 0.0001);

    prefs.setHighlightTintPercent(5);
    assertEquals(10, prefs.getHighlightTintPercent());

    prefs.setHighlightTintPercent(150);
    assertEquals(100, prefs.getHighlightTintPercent());
    assertEquals(1.0, prefs.getSelectionBlendRatio(), 0.0001);
    assertEquals(0.58, prefs.getContributionBlendRatio(), 0.0001);
  }
}
