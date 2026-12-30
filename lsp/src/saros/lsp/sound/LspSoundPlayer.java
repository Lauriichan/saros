package saros.lsp.sound;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import org.apache.log4j.Logger;

/**
 * Lightweight daemon-threaded sound player for bundled Saros WAV cues and optional user-configured
 * custom audio files. Safely no-ops on headless environments without an audio output device.
 */
public final class LspSoundPlayer {

  private static final Logger log = Logger.getLogger(LspSoundPlayer.class);
  private static final String SOUNDS_BASE = "/assets/sounds/";

  public static final String MESSAGE_SENT = "MessageSent.wav";
  public static final String MESSAGE_RECEIVED = "MessageReceived.wav";
  public static final String USER_COMES_ONLINE = "UserComesOnline.wav";
  public static final String USER_GOES_OFFLINE = "UserGoesOffline.wav";

  private static final ExecutorService SOUND_EXECUTOR =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "saros-lsp-sound");
            t.setDaemon(true);
            return t;
          });

  private LspSoundPlayer() {}

  public static void playMessageSent() {
    play(MESSAGE_SENT, null);
  }

  public static void playMessageSent(String customFilePath) {
    play(MESSAGE_SENT, customFilePath);
  }

  public static void playMessageReceived() {
    play(MESSAGE_RECEIVED, null);
  }

  public static void playMessageReceived(String customFilePath) {
    play(MESSAGE_RECEIVED, customFilePath);
  }

  public static void playContactOnline() {
    play(USER_COMES_ONLINE, null);
  }

  public static void playContactOnline(String customFilePath) {
    play(USER_COMES_ONLINE, customFilePath);
  }

  public static void playContactOffline() {
    play(USER_GOES_OFFLINE, null);
  }

  public static void playContactOffline(String customFilePath) {
    play(USER_GOES_OFFLINE, customFilePath);
  }

  public static void playAsync(String fileName) {
    play(fileName, null);
  }

  /** Plays {@code customFilePath} when non-empty and valid, falling back to {@code builtInResource}. */
  public static void play(String builtInResource, String customFilePath) {
    if ((builtInResource == null || builtInResource.isBlank())
        && (customFilePath == null || customFilePath.isBlank())) {
      return;
    }
    SOUND_EXECUTOR.submit(() -> playBlocking(builtInResource, customFilePath));
  }

  /** Resolves a logical sound event name to its bundled WAV resource filename, or {@code null}. */
  public static String resolveEventBuiltIn(String event) {
    if (event == null || event.isBlank()) {
      return null;
    }
    switch (event.trim().toLowerCase(Locale.ROOT)) {
      case "messagesent":
        return MESSAGE_SENT;
      case "messagereceived":
        return MESSAGE_RECEIVED;
      case "contactonline":
        return USER_COMES_ONLINE;
      case "contactoffline":
        return USER_GOES_OFFLINE;
      default:
        return null;
    }
  }

  /**
   * Validates that {@code customFilePath} refers to an existing, readable audio file supported by
   * {@link AudioSystem}. Returns {@code null} when valid, or a user-facing error message otherwise.
   */
  public static String validateCustomAudioFile(String customFilePath) {
    if (customFilePath == null || customFilePath.isBlank()) {
      return "Empty audio file path";
    }
    Path path;
    try {
      path = Paths.get(customFilePath.trim());
    } catch (InvalidPathException e) {
      return "Invalid audio file path: " + customFilePath;
    }
    if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
      return "Audio file not found or not readable: " + path;
    }
    File file = path.toFile();
    try {
      AudioSystem.getAudioFileFormat(file);
      return null;
    } catch (UnsupportedAudioFileException e) {
      return "Unsupported audio format: " + path;
    } catch (IOException | SecurityException e) {
      return "Could not read audio file " + path + ": " + e.getMessage();
    }
  }

  /**
   * Plays {@code customFilePath} synchronously if non-empty, existing, readable, and supported;
   * otherwise falls back cleanly to {@code builtInResource}. Never throws on headless systems.
   */
  public static boolean playBlocking(String builtInResource, String customFilePath) {
    if (customFilePath != null && !customFilePath.isBlank()) {
      try {
        Path path = Paths.get(customFilePath.trim());
        if (Files.isRegularFile(path) && Files.isReadable(path)) {
          if (playFileBlocking(path.toFile())) {
            return true;
          }
        } else {
          log.debug("Custom sound missing or unreadable, falling back to built-in: " + path);
        }
      } catch (InvalidPathException e) {
        log.debug("Invalid custom sound path, falling back to built-in: " + customFilePath);
      }
    }
    return playBlocking(builtInResource);
  }

  /**
   * Loads and attempts to play a bundled WAV file synchronously. Returns {@code true} if playback
   * started successfully, or {@code false} if missing or unavailable on the current host. Never
   * throws on headless/no-audio systems.
   */
  public static boolean playBlocking(String fileName) {
    if (fileName == null || fileName.isBlank()) {
      return false;
    }
    String resourcePath = SOUNDS_BASE + fileName;
    try (InputStream raw = LspSoundPlayer.class.getResourceAsStream(resourcePath)) {
      if (raw == null) {
        log.debug("Sound resource not found: " + resourcePath);
        return false;
      }
      try (BufferedInputStream buffered = new BufferedInputStream(raw);
          AudioInputStream audioIn = AudioSystem.getAudioInputStream(buffered)) {
        return startClip(audioIn);
      }
    } catch (LineUnavailableException
        | UnsupportedAudioFileException
        | IllegalArgumentException
        | IOException
        | SecurityException e) {
      log.debug("Could not play sound " + resourcePath + ": " + e.getMessage());
      return false;
    }
  }

  private static boolean playFileBlocking(File file) {
    try (AudioInputStream audioIn = AudioSystem.getAudioInputStream(file)) {
      return startClip(audioIn);
    } catch (LineUnavailableException
        | UnsupportedAudioFileException
        | IllegalArgumentException
        | IOException
        | SecurityException e) {
      log.debug("Could not play custom sound " + file + ": " + e.getMessage());
      return false;
    }
  }

  private static boolean startClip(AudioInputStream audioIn)
      throws LineUnavailableException, IOException {
    Clip clip = AudioSystem.getClip();
    try {
      clip.addLineListener(
          event -> {
            if (event.getType() == LineEvent.Type.STOP) {
              clip.close();
            }
          });
      clip.open(audioIn);
      clip.start();
      return true;
    } catch (LineUnavailableException | IOException | RuntimeException e) {
      clip.close();
      throw e;
    }
  }

  /** Checks whether a bundled WAV resource is present on the classpath. */
  public static boolean resourceExists(String fileName) {
    if (fileName == null || fileName.isBlank()) {
      return false;
    }
    try (InputStream raw = LspSoundPlayer.class.getResourceAsStream(SOUNDS_BASE + fileName)) {
      return raw != null;
    } catch (IOException e) {
      return false;
    }
  }
}
