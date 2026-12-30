package saros.lsp.filesystem;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import saros.filesystem.IFile;

/** File-backed {@link IFile} implementation respecting {@code .gitignore} and {@code .sarosignore}. */
public class LspFile extends LspResource implements IFile {

  private volatile String charset = StandardCharsets.UTF_8.name();

  public LspFile(LspReferencePoint referencePoint, Path relativePath) {
    super(referencePoint, relativePath);
  }

  @Override
  public String getCharset() {
    return charset;
  }

  @Override
  public void setCharset(String charset) throws IOException {
    if (charset == null) {
      return;
    }
    // Validate charset name
    Charset.forName(charset);
    this.charset = charset;
  }

  @Override
  public InputStream getContents() throws IOException {
    return Files.newInputStream(getLocation());
  }

  @Override
  public void setContents(InputStream input) throws IOException {
    Path location = getLocation();
    if (!Files.exists(location)) {
      throw new IOException("File does not exist: " + location);
    }
    if (input == null) {
      Files.copy(new ByteArrayInputStream(new byte[0]), location, StandardCopyOption.REPLACE_EXISTING);
    } else {
      Files.copy(input, location, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  @Override
  public void create(InputStream input) throws IOException {
    Path location = getLocation();
    if (Files.exists(location)) {
      throw new IOException("File already exists: " + location);
    }
    Path parent = location.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    if (input == null) {
      Files.createFile(location);
    } else {
      Files.copy(input, location);
    }
  }

  @Override
  public long getSize() throws IOException {
    return Files.size(getLocation());
  }

  @Override
  public void delete() throws IOException {
    deleteWithRetry(getLocation());
  }

  /**
   * Deletes {@code path} if it exists, retrying briefly on transient {@link IOException}s (e.g.
   * short file-handle locks from {@code redhat.java} or VS Code on Windows).
   */
  public static void deleteWithRetry(Path path) throws IOException {
    final int maxAttempts = 4;
    IOException last = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        Files.deleteIfExists(path);
        return;
      } catch (IOException e) {
        last = e;
        if (attempt < maxAttempts) {
          try {
            Thread.sleep(50L);
          } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw e;
          }
        }
      }
    }
    throw last;
  }
}
