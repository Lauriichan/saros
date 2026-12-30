package saros.intellij.ui.sounds;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.util.IconManager;
import saros.preferences.PreferenceStore;

public class SoundPlayerTest {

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
  public void testAllSoundResourcesArePackaged() throws Exception {
    for (String file :
        new String[] {
          Sounds.USER_ONLINE,
          Sounds.USER_OFFLINE,
          Sounds.MESSAGE_RECEIVED,
          Sounds.MESSAGE_SENT
        }) {
      try (InputStream stream = SoundPlayer.openSoundStream(file)) {
        assertNotNull("Missing sound resource: " + file, stream);
        assertTrue("Empty sound resource: " + file, stream.available() > 0);
      }
    }
  }

  @Test
  public void testContactIconsArePackaged() {
    assertNotNull(IconManager.CONTACT_ONLINE_ICON);
    assertNotNull(IconManager.CONTACT_OFFLINE_ICON);
    assertTrue(IconManager.CONTACT_ONLINE_ICON.getIconWidth() > 0);
    assertTrue(IconManager.CONTACT_OFFLINE_ICON.getIconWidth() > 0);
  }

  @Test
  public void testPerEventSoundTogglesHonorMasterAndSpecificFlags() {
    IntelliJPreferences prefs = createInMemoryPreferences();
    String previousProp = System.getProperty("saros.sound.enabled");
    System.clearProperty("saros.sound.enabled");
    try {
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_SENT, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_RECEIVED, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.USER_ONLINE, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.USER_OFFLINE, prefs));

      prefs.setSoundPlayEventMessageSent(false);
      assertFalse(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_SENT, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_RECEIVED, prefs));

      prefs.setSoundPlayEventMessageReceived(false);
      assertFalse(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_RECEIVED, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.USER_ONLINE, prefs));

      prefs.setSoundPlayEventContactOnline(false);
      assertFalse(SoundPlayer.isSoundEnabledFor(Sounds.USER_ONLINE, prefs));
      assertTrue(SoundPlayer.isSoundEnabledFor(Sounds.USER_OFFLINE, prefs));

      prefs.setSoundPlayEventContactOffline(false);
      assertFalse(SoundPlayer.isSoundEnabledFor(Sounds.USER_OFFLINE, prefs));

      prefs.setSoundPlayEventMessageSent(true);
      prefs.setSoundEnabled(false);
      assertFalse(SoundPlayer.isSoundEnabledFor(Sounds.MESSAGE_SENT, prefs));
    } finally {
      if (previousProp != null) {
        System.setProperty("saros.sound.enabled", previousProp);
      }
    }
  }

  @Test
  public void testCustomSoundResolutionAndFallbackSafety() throws Exception {
    IntelliJPreferences prefs = createInMemoryPreferences();
    assertEquals("", SoundPlayer.getCustomSoundFile(Sounds.MESSAGE_SENT, prefs));
    assertEquals("", SoundPlayer.getCustomSoundFile(Sounds.MESSAGE_RECEIVED, prefs));
    assertEquals("", SoundPlayer.getCustomSoundFile(Sounds.USER_ONLINE, prefs));
    assertEquals("", SoundPlayer.getCustomSoundFile(Sounds.USER_OFFLINE, prefs));

    assertNull(SoundPlayer.resolveCustomSoundFile(null));
    assertNull(SoundPlayer.resolveCustomSoundFile("   "));
    assertNull(SoundPlayer.resolveCustomSoundFile("/nonexistent/path/saros-missing-sound.wav"));

    Path tempDir = Files.createTempDirectory("saros-sound-test");
    try {
      Path invalidAudio = tempDir.resolve("invalid.wav");
      Files.write(invalidAudio, "not a wav file".getBytes(StandardCharsets.UTF_8));
      File resolved = SoundPlayer.resolveCustomSoundFile("  " + invalidAudio + "  ");
      assertNotNull(resolved);
      assertEquals(invalidAudio.toFile(), resolved);

      prefs.setSoundFileMessageSent(invalidAudio.toString());
      assertEquals(
          invalidAudio.toString(), SoundPlayer.getCustomSoundFile(Sounds.MESSAGE_SENT, prefs));

      // Must fall back cleanly to built-in resource and never throw, even headless.
      SoundPlayer.playBlocking(Sounds.MESSAGE_SENT, invalidAudio.toString());
      SoundPlayer.playBlocking(Sounds.MESSAGE_RECEIVED, "/nonexistent/missing.wav");
    } finally {
      Files.deleteIfExists(tempDir.resolve("invalid.wav"));
      Files.deleteIfExists(tempDir);
    }
  }
}
