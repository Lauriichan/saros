package saros.intellij.preferences;

import saros.preferences.PreferenceInitializer;
import saros.preferences.Preferences;

/**
 * IntelliJ implementation of the {@link Preferences} abstract class, that uses an {@link
 * PropertiesComponentAdapter}.
 *
 * <p>Preferences that are custom to IntelliJ may be defined here.
 */
public class IntelliJPreferences extends Preferences {

  public static final String SOUND_ENABLED = "saros.intellij.sound.enabled";

  public IntelliJPreferences(PropertiesComponentAdapter store) {
    super(store);
    PreferenceInitializer.initialize(store);
    store.setDefault(SOUND_ENABLED, true);
  }

  public boolean isSoundEnabled() {
    return store.getBoolean(SOUND_ENABLED);
  }

  public void setSoundEnabled(boolean enabled) {
    store.setValue(SOUND_ENABLED, enabled);
  }
}
