package saros.intellij.ui.sounds;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import org.junit.Test;
import saros.intellij.ui.util.IconManager;

public class SoundPlayerTest {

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
}
