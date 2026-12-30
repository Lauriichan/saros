package saros.filesystem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import saros.util.PathUtils;

/**
 * Helper for creating strictly unsynced local backups (e.g. {@code file.backup}, {@code
 * file.backup.1}, ...) when an incoming change would overwrite differing local content.
 */
public final class LocalBackupUtil {

  private static final int BINARY_SNIFF_BYTES = 8192;
  private static final byte BYTE_CR = 0x0D;
  private static final byte BYTE_LF = 0x0A;

  private LocalBackupUtil() {
    // utility class
  }

  /**
   * Returns {@code true} if {@code localBytes} and {@code incomingBytes} differ meaningfully. For
   * non-binary inputs (no NUL byte in the first {@value #BINARY_SNIFF_BYTES} bytes), {@code \r\n}
   * and standalone {@code \r} are normalized to {@code \n} before comparison.
   */
  public static boolean contentDiffers(byte[] localBytes, byte[] incomingBytes) {
    if (Arrays.equals(localBytes, incomingBytes)) {
      return false;
    }
    if (localBytes == null || incomingBytes == null) {
      return true;
    }
    if (isBinary(localBytes) || isBinary(incomingBytes)) {
      return true;
    }
    return !Arrays.equals(normalizeLineEndings(localBytes), normalizeLineEndings(incomingBytes));
  }

  /**
   * Computes the next unused sibling backup path relative to the reference point root: {@code
   * <filename>.backup}, then {@code <filename>.backup.1}, {@code <filename>.backup.2}, ...
   */
  public static Path nextAvailableBackupRelativePath(Path rootDir, Path relativePath) {
    Objects.requireNonNull(relativePath, "relativePath is null");
    Path normalized = PathUtils.normalize(relativePath);
    if (PathUtils.isEmpty(normalized)) {
      throw new IllegalArgumentException("relativePath must not be empty");
    }

    String fileName = normalized.getFileName().toString();
    Path parent = normalized.getParent();

    String baseName = fileName + ".backup";
    Path candidate = parent == null ? normalized.resolveSibling(baseName) : parent.resolve(baseName);
    if (rootDir == null || !Files.exists(rootDir.resolve(candidate))) {
      return PathUtils.normalize(candidate);
    }

    int counter = 1;
    while (true) {
      String numberedName = baseName + "." + counter;
      Path numbered =
          parent == null ? normalized.resolveSibling(numberedName) : parent.resolve(numberedName);
      if (!Files.exists(rootDir.resolve(numbered))) {
        return PathUtils.normalize(numbered);
      }
      counter++;
    }
  }

  /**
   * Creates an unsynced local backup copy of {@code localBytes} beside {@code relativePath}.
   *
   * <p>Registers and persists the backup path in {@link ShareSelectionRegistry} / {@code
   * .sarosignore} <b>before</b> writing the file to disk so it can never be synced to remote peers.
   */
  public static Path createLocalBackup(
      IReferencePoint refPoint, Path rootDir, Path relativePath, byte[] localBytes)
      throws IOException {
    Objects.requireNonNull(refPoint, "refPoint is null");
    Objects.requireNonNull(rootDir, "rootDir is null");
    Objects.requireNonNull(relativePath, "relativePath is null");

    Path backupRel = nextAvailableBackupRelativePath(rootDir, relativePath);

    // CRITICAL ORDER: exclude in registry + .sarosignore BEFORE creating the file on disk.
    ShareSelectionRegistry.excludeResource(refPoint, rootDir, backupRel);

    Path target = rootDir.resolve(backupRel);
    Path parent = target.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.write(target, localBytes == null ? new byte[0] : localBytes);
    return target;
  }

  private static boolean isBinary(byte[] bytes) {
    int limit = Math.min(bytes.length, BINARY_SNIFF_BYTES);
    for (int i = 0; i < limit; i++) {
      if (bytes[i] == 0) {
        return true;
      }
    }
    return false;
  }

  private static byte[] normalizeLineEndings(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
    boolean prevCR = false;
    for (byte b : bytes) {
      if (b == BYTE_CR) {
        if (prevCR) {
          out.write(BYTE_LF);
        }
        prevCR = true;
      } else if (b == BYTE_LF) {
        prevCR = false;
        out.write(BYTE_LF);
      } else {
        if (prevCR) {
          out.write(BYTE_LF);
          prevCR = false;
        }
        out.write(b);
      }
    }
    if (prevCR) {
      out.write(BYTE_LF);
    }
    return out.toByteArray();
  }
}
