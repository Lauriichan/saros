package saros.intellij.ui.sounds;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.preferences.IntelliJPreferences;

/** Plays Saros notification sounds asynchronously from custom files or packaged resources. */
public final class SoundPlayer {
  private static final Logger log = Logger.getLogger(SoundPlayer.class);
  private static final String SOUND_DIR = "/assets/sounds/";

  private SoundPlayer() {
    // utility class
  }

  public static boolean isSoundEnabled() {
    return isSoundEnabled(IntelliJPreferences.getActiveInstance());
  }

  static boolean isSoundEnabled(@Nullable IntelliJPreferences prefs) {
    String prop = System.getProperty("saros.sound.enabled");
    if (prop != null) {
      return Boolean.parseBoolean(prop);
    }

    if (prefs != null) {
      return prefs.isSoundEnabled();
    }
    return true;
  }

  /**
   * Returns {@code true} if sound playback is enabled globally and for the specific event mapped to
   * {@code filename}.
   */
  public static boolean isSoundEnabledFor(@NotNull String filename) {
    return isSoundEnabledFor(filename, IntelliJPreferences.getActiveInstance());
  }

  static boolean isSoundEnabledFor(@NotNull String filename, @Nullable IntelliJPreferences prefs) {
    if (!isSoundEnabled(prefs)) {
      return false;
    }
    if (prefs == null) {
      return true;
    }
    switch (filename) {
      case Sounds.MESSAGE_SENT:
        return prefs.isSoundPlayEventMessageSent();
      case Sounds.MESSAGE_RECEIVED:
        return prefs.isSoundPlayEventMessageReceived();
      case Sounds.USER_ONLINE:
        return prefs.isSoundPlayEventContactOnline();
      case Sounds.USER_OFFLINE:
        return prefs.isSoundPlayEventContactOffline();
      default:
        return true;
    }
  }

  @Nullable
  static String getCustomSoundFile(@NotNull String filename, @Nullable IntelliJPreferences prefs) {
    if (prefs == null) {
      return null;
    }
    switch (filename) {
      case Sounds.MESSAGE_SENT:
        return prefs.getSoundFileMessageSent();
      case Sounds.MESSAGE_RECEIVED:
        return prefs.getSoundFileMessageReceived();
      case Sounds.USER_ONLINE:
        return prefs.getSoundFileContactOnline();
      case Sounds.USER_OFFLINE:
        return prefs.getSoundFileContactOffline();
      default:
        return null;
    }
  }

  @Nullable
  static File resolveCustomSoundFile(@Nullable String customPath) {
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

  /** Plays the named sound file asynchronously on a daemon thread if sound is enabled. */
  public static void playSound(@NotNull final String filename) {
    IntelliJPreferences prefs = IntelliJPreferences.getActiveInstance();
    if (!isSoundEnabledFor(filename, prefs)) {
      return;
    }
    String customPath = getCustomSoundFile(filename, prefs);
    startPlaybackThread("saros-sound", filename, customPath);
  }

  /**
   * Plays a preview of {@code customPath} if non-empty and readable, otherwise {@code
   * builtInFilename}, ignoring master and per-event mute settings.
   */
  public static void playPreview(@NotNull String builtInFilename, @Nullable String customPath) {
    startPlaybackThread("saros-sound-preview", builtInFilename, customPath);
  }

  private static void startPlaybackThread(
      @NotNull String threadName, @NotNull String builtInFilename, @Nullable String customPath) {
    Thread thread =
        new Thread(
            saros.util.ThreadUtils.wrapSafe(log, () -> playBlocking(builtInFilename, customPath)),
            threadName);
    thread.setDaemon(true);
    thread.start();
  }

  static InputStream openSoundStream(@NotNull String filename) {
    return SoundPlayer.class.getResourceAsStream(SOUND_DIR + filename);
  }

  static void playBlocking(@NotNull String builtInFilename, @Nullable String customPath) {
    File customFile = resolveCustomSoundFile(customPath);
    if (customFile != null) {
      try (AudioInputStream audioInput = AudioSystem.getAudioInputStream(customFile)) {
        playAudioStream(audioInput);
        return;
      } catch (UnsupportedAudioFileException
          | IOException
          | LineUnavailableException
          | RuntimeException e) {
        log.debug(
            "Could not play custom sound "
                + customFile
                + ", falling back to built-in "
                + builtInFilename
                + ": "
                + e.getMessage());
      }
    }

    try (InputStream raw = openSoundStream(builtInFilename)) {
      if (raw == null) {
        log.warn("Sound resource not found: " + SOUND_DIR + builtInFilename);
        return;
      }

      try (BufferedInputStream buffered = new BufferedInputStream(raw);
          AudioInputStream audioInput = AudioSystem.getAudioInputStream(buffered)) {
        playAudioStream(audioInput);
      }
    } catch (UnsupportedAudioFileException
        | IOException
        | LineUnavailableException
        | RuntimeException e) {
      log.debug("Could not play sound " + builtInFilename + ": " + e.getMessage());
    }
  }

  private static void playAudioStream(@NotNull AudioInputStream audioInput)
      throws LineUnavailableException, IOException {
    Clip clip = AudioSystem.getClip();
    clip.addLineListener(
        event -> {
          if (event.getType() == LineEvent.Type.STOP) {
            clip.close();
          }
        });
    try {
      clip.open(audioInput);
      clip.start();
    } catch (LineUnavailableException | IOException | RuntimeException e) {
      clip.close();
      throw e;
    }
  }
}
