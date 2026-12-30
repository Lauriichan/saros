package saros.ui.sounds;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.preferences.PreferenceConstants;

public class SoundPlayerTest {

  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void testCustomSoundKeyMapping() {
    assertEquals(
        PreferenceConstants.SOUND_FILE_MESSAGE_SENT,
        SoundPlayer.customSoundKey(Sounds.MESSAGE_SENT));
    assertEquals(
        PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED,
        SoundPlayer.customSoundKey(Sounds.MESSAGE_RECEIVED));
    assertEquals(
        PreferenceConstants.SOUND_FILE_CONTACT_ONLINE,
        SoundPlayer.customSoundKey(Sounds.USER_ONLINE));
    assertEquals(
        PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE,
        SoundPlayer.customSoundKey(Sounds.USER_OFFLINE));
    assertNull(SoundPlayer.customSoundKey("Unknown.wav"));
  }

  @Test
  public void testResolveCustomSoundFileHandlesValidMissingBlankAndDirectory() throws IOException {
    assertNull(SoundPlayer.resolveCustomSoundFile(null));
    assertNull(SoundPlayer.resolveCustomSoundFile(""));
    assertNull(SoundPlayer.resolveCustomSoundFile("   "));

    File dir = temp.newFolder("audio-dir");
    assertNull(SoundPlayer.resolveCustomSoundFile(dir.getAbsolutePath()));

    File missing = new File(temp.getRoot(), "does-not-exist.wav");
    assertNull(SoundPlayer.resolveCustomSoundFile(missing.getAbsolutePath()));

    File custom = temp.newFile("custom.wav");
    Files.write(custom.toPath(), new byte[] {1, 2, 3});
    assertEquals(custom, SoundPlayer.resolveCustomSoundFile("  " + custom.getAbsolutePath() + " "));
  }
}
