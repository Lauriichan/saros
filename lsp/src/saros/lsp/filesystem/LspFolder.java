package saros.lsp.filesystem;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import saros.filesystem.IFolder;

/** Directory-backed {@link IFolder} implementation. */
public class LspFolder extends LspContainer implements IFolder {

  public LspFolder(LspReferencePoint referencePoint, Path relativePath) {
    super(referencePoint, relativePath);
  }

  @Override
  public void create() throws IOException {
    Path location = getLocation();
    if (Files.exists(location)) {
      throw new IOException("Folder already exists: " + location);
    }
    Files.createDirectories(location);
  }

  @Override
  public void delete() throws IOException {
    Path location = getLocation();
    if (!Files.exists(location)) {
      return;
    }
    Files.walkFileTree(
        location,
        new SimpleFileVisitor<>() {
          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
              throws IOException {
            LspFile.deleteWithRetry(file);
            return FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
            if (exc != null) {
              throw exc;
            }
            LspFile.deleteWithRetry(dir);
            return FileVisitResult.CONTINUE;
          }
        });
  }
}
