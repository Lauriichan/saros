package saros.intellij.ui.preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;
import saros.intellij.preferences.IntelliJPreferences;

public class SarosConfigurableTest {

  @Test
  public void testConfigurableMetadataAndSoundKey() {
    SarosConfigurable configurable = new SarosConfigurable();
    assertEquals("saros.settings", configurable.getId());
    assertEquals("Saros", configurable.getDisplayName());
    assertFalse(configurable.isModified());
    assertEquals("saros.intellij.sound.enabled", IntelliJPreferences.SOUND_ENABLED);
  }
}
