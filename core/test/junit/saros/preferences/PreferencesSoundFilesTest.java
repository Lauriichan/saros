package saros.preferences;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import saros.misc.sound.SoundPlayer;

public class PreferencesSoundFilesTest {

  @Test
  public void testCustomSoundFileDefaultsRoundTripAndClear() {
    PreferenceStore store = new PreferenceStore();
    PreferenceInitializer.initialize(store);
    Preferences prefs = new Preferences(store) {};

    assertEquals("", prefs.getSoundFileMessageSent());
    assertEquals("", prefs.getSoundFileMessageReceived());
    assertEquals("", prefs.getSoundFileContactOnline());
    assertEquals("", prefs.getSoundFileContactOffline());

    prefs.setSoundFileMessageSent("  /sounds/sent.wav  ");
    prefs.setSoundFileMessageReceived("C:\\audio\\recv.wav");
    prefs.setSoundFileContactOnline("/sounds/online.aiff");
    prefs.setSoundFileContactOffline("/sounds/offline.au");

    assertEquals("/sounds/sent.wav", prefs.getSoundFileMessageSent());
    assertEquals("/sounds/sent.wav", store.getString(PreferenceConstants.SOUND_FILE_MESSAGE_SENT));
    assertEquals("C:\\audio\\recv.wav", prefs.getSoundFileMessageReceived());
    assertEquals(
        "C:\\audio\\recv.wav", store.getString(PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED));
    assertEquals("/sounds/online.aiff", prefs.getSoundFileContactOnline());
    assertEquals(
        "/sounds/online.aiff", store.getString(PreferenceConstants.SOUND_FILE_CONTACT_ONLINE));
    assertEquals("/sounds/offline.au", prefs.getSoundFileContactOffline());
    assertEquals(
        "/sounds/offline.au", store.getString(PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE));

    prefs.setSoundFileMessageSent("   ");
    prefs.setSoundFileMessageReceived(null);
    prefs.setSoundFileContactOnline("");
    prefs.setSoundFileContactOffline(null);

    assertEquals("", prefs.getSoundFileMessageSent());
    assertEquals("", prefs.getSoundFileMessageReceived());
    assertEquals("", prefs.getSoundFileContactOnline());
    assertEquals("", prefs.getSoundFileContactOffline());
  }

  @Test
  public void testSoundPlayerHandlesInvalidCustomFilesSafely() throws IOException {
    SoundPlayer.playSound(null);
    SoundPlayer.playSound(new File("/nonexistent/saros-missing-sound.wav"));

    Path invalidFile = Files.createTempFile("saros-invalid-sound", ".wav");
    try {
      Files.writeString(invalidFile, "not a wav file", StandardCharsets.UTF_8);
      SoundPlayer.playSound(invalidFile.toFile());
    } finally {
      Files.deleteIfExists(invalidFile);
    }
  }
}
