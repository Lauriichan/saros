package saros.ui.sounds;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import org.apache.log4j.Logger;
import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.preference.IPreferenceStore;
import saros.Saros;
import saros.SarosPluginContext;
import saros.preferences.EclipsePreferenceConstants;
import saros.preferences.PreferenceConstants;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.util.ThreadUtils;

public class SoundPlayer {

  private static final Logger log = Logger.getLogger(SoundPlayer.class.getName());

  private static final String SOUND_DIR = "/assets/sounds/";

  @Inject private static IPreferenceStore store;

  static {
    if (Saros.isInitialized()) {
      SarosPluginContext.initComponent(new SoundPlayer());
    }
  }

  public static void playSound(final String filename) {
    if (store == null && Saros.isInitialized()) {
      SarosPluginContext.initComponent(new SoundPlayer());
    }
    if (store == null || !store.getBoolean(EclipsePreferenceConstants.SOUND_ENABLED)) {
      return;
    }

    final String customPath = lookupCustomSoundPath(filename);
    ThreadUtils.runSafeAsync("sound", log, () -> playWithFallback(filename, customPath));
  }

  /**
   * Plays a sound preview immediately on a background thread, ignoring master and per-event mute
   * flags so users can test sounds directly from Preferences.
   */
  public static void playPreview(final String builtInFilename, final String customPath) {
    ThreadUtils.runSafeAsync(
        "sound-preview", log, () -> playWithFallback(builtInFilename, customPath));
  }

  /**
   * Returns the custom sound file when {@code customPath} points to an existing readable file;
   * otherwise returns {@code null} so callers can fall back to the built-in sound.
   */
  public static File resolveCustomSoundFile(String customPath) {
    if (customPath == null) {
      return null;
    }
    String trimmed = customPath.trim();
    if (trimmed.isEmpty()) {
      return null;
    }
    File file = new File(trimmed);
    return (file.isFile() && file.canRead()) ? file : null;
  }

  static String customSoundKey(String filename) {
    if (filename == null) {
      return null;
    }
    switch (filename) {
      case Sounds.MESSAGE_SENT:
        return PreferenceConstants.SOUND_FILE_MESSAGE_SENT;
      case Sounds.MESSAGE_RECEIVED:
        return PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED;
      case Sounds.USER_ONLINE:
        return PreferenceConstants.SOUND_FILE_CONTACT_ONLINE;
      case Sounds.USER_OFFLINE:
        return PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE;
      default:
        return null;
    }
  }

  private static String lookupCustomSoundPath(String filename) {
    String key = customSoundKey(filename);
    if (key == null || store == null) {
      return "";
    }
    String value = store.getString(key);
    return value != null ? value.trim() : "";
  }

  private static void playWithFallback(String builtInFilename, String customPath) {
    File customFile = resolveCustomSoundFile(customPath);
    if (customFile != null) {
      if (isSupportedAudioFile(customFile)) {
        try {
          saros.misc.sound.SoundPlayer.playSound(customFile);
          return;
        } catch (RuntimeException e) {
          log.warn("Failed to play custom sound " + customFile + ", falling back to default", e);
        }
      } else {
        log.warn("Unsupported custom sound " + customFile + ", falling back to default");
      }
    }

    File builtInFile = getSoundFile(builtInFilename);
    if (builtInFile != null && builtInFile.isFile()) {
      try {
        saros.misc.sound.SoundPlayer.playSound(builtInFile);
      } catch (RuntimeException e) {
        log.warn("Failed to play built-in sound " + builtInFilename, e);
      }
    }
  }

  private static boolean isSupportedAudioFile(File file) {
    try {
      AudioSystem.getAudioFileFormat(file);
      return true;
    } catch (UnsupportedAudioFileException | IOException | RuntimeException e) {
      return false;
    }
  }

  /** Returns a file from path */
  private static File getSoundFile(String filename) {
    org.osgi.framework.Bundle bundle = Platform.getBundle(Saros.PLUGIN_ID);
    if (bundle == null) {
      return null;
    }
    URL url = bundle.getEntry(SOUND_DIR + filename);
    if (url == null) {
      return null;
    }
    try {
      url = FileLocator.toFileURL(url);
    } catch (IOException e1) {
      log.debug("Could not convert to file URL:", e1);
      return null;
    }

    return new File(url.getFile());
  }
}
