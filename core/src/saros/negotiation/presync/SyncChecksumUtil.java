package saros.negotiation.presync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.zip.Adler32;
import org.apache.commons.io.IOUtils;
import saros.filesystem.IFile;

/**
 * Adler-32 checksum helper with binary detection (NUL byte in the first {@value
 * #BINARY_SNIFF_BYTES} bytes) and LF/CRLF variants so Windows CRLF vs. Linux LF differences never
 * trigger false Pre-Sync conflicts.
 */
public final class SyncChecksumUtil {

  static final int BINARY_SNIFF_BYTES = 8192;
  private static final int BUFFER_SIZE = 32 * 1024;
  private static final byte BYTE_CR = 0x0D;
  private static final byte BYTE_LF = 0x0A;

  private SyncChecksumUtil() {
    // utility class
  }

  /** Computed checksums and metadata for one file. */
  public static final class FileChecksums {
    private final long rawChecksum;
    private final long lfChecksum;
    private final Long crlfChecksum;
    private final boolean binary;
    private final long size;

    public FileChecksums(
        long rawChecksum, long lfChecksum, Long crlfChecksum, boolean binary, long size) {
      this.rawChecksum = rawChecksum;
      this.lfChecksum = lfChecksum;
      this.crlfChecksum = crlfChecksum;
      this.binary = binary;
      this.size = size;
    }

    public long getRawChecksum() {
      return rawChecksum;
    }

    public long getLfChecksum() {
      return lfChecksum;
    }

    /** Returns the CRLF-normalized checksum for text files, or {@code null} for binary files. */
    public Long getCrlfChecksum() {
      return crlfChecksum;
    }

    public boolean isBinary() {
      return binary;
    }

    public long getSize() {
      return size;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof FileChecksums)) return false;
      FileChecksums other = (FileChecksums) obj;
      return rawChecksum == other.rawChecksum
          && lfChecksum == other.lfChecksum
          && binary == other.binary
          && size == other.size
          && Objects.equals(crlfChecksum, other.crlfChecksum);
    }

    @Override
    public int hashCode() {
      return Objects.hash(rawChecksum, lfChecksum, crlfChecksum, binary, size);
    }

    @Override
    public String toString() {
      return "FileChecksums[raw="
          + rawChecksum
          + ", lf="
          + lfChecksum
          + ", crlf="
          + crlfChecksum
          + ", binary="
          + binary
          + ", size="
          + size
          + "]";
    }
  }

  public static FileChecksums compute(Path file) throws IOException {
    Objects.requireNonNull(file, "file is null");
    try (InputStream in = Files.newInputStream(file)) {
      return compute(in);
    }
  }

  public static FileChecksums compute(IFile file) throws IOException {
    Objects.requireNonNull(file, "file is null");
    InputStream in = file.getContents();
    try {
      return compute(in);
    } finally {
      IOUtils.closeQuietly(in);
    }
  }

  public static FileChecksums compute(byte[] bytes) {
    Objects.requireNonNull(bytes, "bytes is null");
    try {
      return compute(new ByteArrayInputStream(bytes));
    } catch (IOException e) {
      throw new IllegalStateException("Unexpected I/O error reading byte array", e);
    }
  }

  public static FileChecksums compute(InputStream in) throws IOException {
    Objects.requireNonNull(in, "in is null");

    byte[] buffer = new byte[BUFFER_SIZE];
    ByteArrayOutputStream sniff = new ByteArrayOutputStream(BINARY_SNIFF_BYTES);
    boolean binary = false;
    long size = 0L;
    Adler32 rawAdler = new Adler32();

    // Buffer up to BINARY_SNIFF_BYTES to detect NUL bytes before streaming normalized variants
    while (sniff.size() < BINARY_SNIFF_BYTES) {
      int toRead = Math.min(buffer.length, BINARY_SNIFF_BYTES - sniff.size());
      int read = in.read(buffer, 0, toRead);
      if (read == -1) {
        break;
      }
      if (read == 0) {
        continue;
      }
      size += read;
      rawAdler.update(buffer, 0, read);
      if (!binary) {
        for (int i = 0; i < read; i++) {
          if (buffer[i] == 0) {
            binary = true;
            break;
          }
        }
      }
      sniff.write(buffer, 0, read);
    }

    if (binary) {
      int read;
      while ((read = in.read(buffer)) != -1) {
        size += read;
        rawAdler.update(buffer, 0, read);
      }
      long raw = rawAdler.getValue();
      return new FileChecksums(raw, raw, null, true, size);
    }

    Adler32 lfAdler = new Adler32();
    Adler32 crlfAdler = new Adler32();
    byte[] head = sniff.toByteArray();
    boolean prevCR = updateNormalized(head, head.length, false, lfAdler, crlfAdler);

    int read;
    while ((read = in.read(buffer)) != -1) {
      size += read;
      rawAdler.update(buffer, 0, read);
      prevCR = updateNormalized(buffer, read, prevCR, lfAdler, crlfAdler);
    }

    if (prevCR) {
      lfAdler.update(BYTE_LF);
      crlfAdler.update(BYTE_CR);
      crlfAdler.update(BYTE_LF);
    }

    return new FileChecksums(
        rawAdler.getValue(), lfAdler.getValue(), crlfAdler.getValue(), false, size);
  }

  private static boolean updateNormalized(
      byte[] data, int length, boolean prevCR, Adler32 lfAdler, Adler32 crlfAdler) {
    for (int i = 0; i < length; i++) {
      byte b = data[i];
      if (b == BYTE_CR) {
        if (prevCR) {
          lfAdler.update(BYTE_LF);
          crlfAdler.update(BYTE_CR);
          crlfAdler.update(BYTE_LF);
        }
        prevCR = true;
      } else if (b == BYTE_LF) {
        prevCR = false;
        lfAdler.update(BYTE_LF);
        crlfAdler.update(BYTE_CR);
        crlfAdler.update(BYTE_LF);
      } else {
        if (prevCR) {
          lfAdler.update(BYTE_LF);
          crlfAdler.update(BYTE_CR);
          crlfAdler.update(BYTE_LF);
          prevCR = false;
        }
        lfAdler.update(b);
        crlfAdler.update(b);
      }
    }
    return prevCR;
  }

  /** Returns {@code true} if {@code local} matches {@code remoteChecksum} (raw, LF, or CRLF). */
  public static boolean localMatchesRemote(FileChecksums local, Long remoteChecksum) {
    if (local == null && remoteChecksum == null) {
      return true;
    }
    if (local == null || remoteChecksum == null) {
      return false;
    }
    long remote = remoteChecksum.longValue();
    return remote == local.rawChecksum
        || remote == local.lfChecksum
        || (local.crlfChecksum != null && remote == local.crlfChecksum.longValue());
  }

  /** Returns {@code true} if {@code local} matches the stored baseline checksum. */
  public static boolean localMatchesBase(
      FileChecksums local, LocalSyncStateStore.StoredChecksum base) {
    if (local == null && base == null) {
      return true;
    }
    if (local == null || base == null) {
      return false;
    }
    if (local.lfChecksum == base.getLf() || local.rawChecksum == base.getLf()) {
      return true;
    }
    Long baseCrlf = base.getCrlf();
    if (baseCrlf != null) {
      long crlf = baseCrlf.longValue();
      return local.rawChecksum == crlf
          || (local.crlfChecksum != null && local.crlfChecksum.longValue() == crlf);
    }
    return false;
  }

  /** Returns {@code true} if {@code remoteChecksum} matches the stored baseline checksum. */
  public static boolean remoteMatchesBase(
      Long remoteChecksum, LocalSyncStateStore.StoredChecksum base) {
    if (remoteChecksum == null && base == null) {
      return true;
    }
    if (remoteChecksum == null || base == null) {
      return false;
    }
    long remote = remoteChecksum.longValue();
    return remote == base.getLf()
        || (base.getCrlf() != null && remote == base.getCrlf().longValue());
  }
}
