package saros.intellij.ui.preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import saros.intellij.preferences.IntelliJPreferences;
import saros.preferences.PreferenceStore;

public class SarosConfigurableTest {

  private static IntelliJPreferences createInMemoryPreferences() {
    Map<String, String> values = new HashMap<>();
    return IntelliJPreferences.createForTesting(
        new PreferenceStore() {
          @Override
          protected void setPreference(String name, String value) {
            values.put(name, value);
          }

          @Override
          protected String getPreference(String name) {
            return values.get(name);
          }
        });
  }

  @Test
  public void testConfigurableMetadataAndSoundKey() {
    SarosConfigurable configurable = new SarosConfigurable();
    assertEquals("saros.settings", configurable.getId());
    assertEquals("Saros", configurable.getDisplayName());
    assertFalse(configurable.isModified());
    assertEquals("saros.intellij.sound.enabled", IntelliJPreferences.SOUND_ENABLED);
  }

  @Test
  public void testNewPreferenceDefaultsAndRoundTrip() {
    IntelliJPreferences prefs = createInMemoryPreferences();

    assertTrue(prefs.isShowContributionAnnotations());
    assertEquals(IntelliJPreferences.AUTO_STOP_PROMPT, prefs.getAutoStopEmptySession());
    assertTrue(prefs.isBalloonNotificationEnabled());
    assertTrue(prefs.isSoundEnabled());
    assertTrue(prefs.isSoundPlayEventMessageSent());
    assertTrue(prefs.isSoundPlayEventMessageReceived());
    assertTrue(prefs.isSoundPlayEventContactOnline());
    assertTrue(prefs.isSoundPlayEventContactOffline());

    prefs.setShowContributionAnnotations(false);
    prefs.setAutoStopEmptySession("ALWAYS");
    prefs.setBalloonNotificationEnabled(false);
    prefs.setSoundEnabled(false);
    prefs.setSoundPlayEventMessageSent(false);
    prefs.setSoundPlayEventMessageReceived(false);
    prefs.setSoundPlayEventContactOnline(false);
    prefs.setSoundPlayEventContactOffline(false);

    assertFalse(prefs.isShowContributionAnnotations());
    assertEquals(IntelliJPreferences.AUTO_STOP_ALWAYS, prefs.getAutoStopEmptySession());
    assertFalse(prefs.isBalloonNotificationEnabled());
    assertFalse(prefs.isSoundEnabled());
    assertFalse(prefs.isSoundPlayEventMessageSent());
    assertFalse(prefs.isSoundPlayEventMessageReceived());
    assertFalse(prefs.isSoundPlayEventContactOnline());
    assertFalse(prefs.isSoundPlayEventContactOffline());

    prefs.setAutoStopEmptySession("never");
    assertEquals(IntelliJPreferences.AUTO_STOP_NEVER, prefs.getAutoStopEmptySession());
    prefs.setAutoStopEmptySession("invalid-value");
    assertEquals(IntelliJPreferences.AUTO_STOP_PROMPT, prefs.getAutoStopEmptySession());

    assertEquals("", prefs.getSoundFileMessageSent());
    assertEquals("", prefs.getSoundFileMessageReceived());
    assertEquals("", prefs.getSoundFileContactOnline());
    assertEquals("", prefs.getSoundFileContactOffline());

    prefs.setSoundFileMessageSent("  /tmp/sent.wav  ");
    prefs.setSoundFileMessageReceived("/tmp/recv.wav");
    prefs.setSoundFileContactOnline("/tmp/online.wav");
    prefs.setSoundFileContactOffline("/tmp/offline.wav");

    assertEquals("/tmp/sent.wav", prefs.getSoundFileMessageSent());
    assertEquals("/tmp/recv.wav", prefs.getSoundFileMessageReceived());
    assertEquals("/tmp/online.wav", prefs.getSoundFileContactOnline());
    assertEquals("/tmp/offline.wav", prefs.getSoundFileContactOffline());
  }
}
