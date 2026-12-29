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
}
