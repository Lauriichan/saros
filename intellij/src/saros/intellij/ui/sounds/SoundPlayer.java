package saros.intellij.ui.sounds;

import java.io.BufferedInputStream;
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
import saros.util.ThreadUtils;

/** Plays Saros notification sounds asynchronously from packaged classpath resources. */
public final class SoundPlayer {
  private static final Logger log = Logger.getLogger(SoundPlayer.class);
  private static final String SOUND_DIR = "/assets/sounds/";

  private SoundPlayer() {
    // utility class
  }

  public static boolean isSoundEnabled() {
    String prop = System.getProperty("saros.sound.enabled");
    if (prop != null) {
      return Boolean.parseBoolean(prop);
    }

    try {
      saros.intellij.preferences.IntelliJPreferences prefs =
          saros.intellij.IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(saros.intellij.preferences.IntelliJPreferences.class);
      if (prefs != null) {
        return prefs.isSoundEnabled();
      }
    } catch (RuntimeException ignored) {
      // Fall back to enabled if lifecycle is not initialized yet (e.g. unit tests)
    }
    return true;
  }

  /** Plays the named sound file asynchronously if sound is enabled and an audio device exists. */
  public static void playSound(@NotNull final String filename) {
    if (!isSoundEnabled()) {
      return;
    }

    ThreadUtils.runSafeAsync("saros-sound", log, () -> playBlocking(filename));
  }

  static InputStream openSoundStream(@NotNull String filename) {
    return SoundPlayer.class.getResourceAsStream(SOUND_DIR + filename);
  }

  private static void playBlocking(@NotNull String filename) {
    try (InputStream raw = openSoundStream(filename)) {
      if (raw == null) {
        log.warn("Sound resource not found: " + SOUND_DIR + filename);
        return;
      }

      try (BufferedInputStream buffered = new BufferedInputStream(raw);
          AudioInputStream audioInput = AudioSystem.getAudioInputStream(buffered)) {
        Clip clip = AudioSystem.getClip();
        clip.addLineListener(
            event -> {
              if (event.getType() == LineEvent.Type.STOP) {
                clip.close();
              }
            });
        clip.open(audioInput);
        clip.start();
      }
    } catch (UnsupportedAudioFileException | IOException | LineUnavailableException | RuntimeException e) {
      log.debug("Could not play sound " + filename + ": " + e.getMessage());
    }
  }
}
