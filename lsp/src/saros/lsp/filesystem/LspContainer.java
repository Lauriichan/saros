package saros.lsp.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import saros.filesystem.IContainer;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IResource;
import saros.util.PathUtils;

/** Base class for directory-backed {@link IContainer} implementations. */
public abstract class LspContainer extends LspResource implements IContainer {

  protected LspContainer(LspReferencePoint referencePoint, Path relativePath) {
    super(referencePoint, relativePath);
  }

  protected LspContainer(Path relativePath) {
    super(relativePath);
  }

  private Path resolveChildRelative(Path childRelative) {
    Objects.requireNonNull(childRelative, "path must not be null");
    if (childRelative.isAbsolute()) {
      throw new IllegalArgumentException(
          "Relative path must be non-empty and relative: " + childRelative);
    }
    Path normalizedChild = PathUtils.normalize(childRelative);
    if (normalizedChild.toString().isEmpty()) {
      throw new IllegalArgumentException(
          "Relative path must be non-empty and relative: " + childRelative);
    }
    Path base = getReferencePointRelativePath();
    Path combined = base.toString().isEmpty() ? normalizedChild : base.resolve(normalizedChild);
    return PathUtils.normalize(combined);
  }

  @Override
  public boolean exists(Path relativePath) {
    Objects.requireNonNull(relativePath, "relativePath must not be null");
    return Files.exists(getLocation().resolve(relativePath));
  }

  @Override
  public List<IResource> members() throws IOException {
    Path location = getLocation();
    if (!Files.isDirectory(location)) {
      throw new IOException("Container does not exist or is not a directory: " + location);
    }
    List<IResource> result = new ArrayList<>();
    try (Stream<Path> stream = Files.list(location)) {
      stream.forEach(
          entry -> {
            if (Files.isSymbolicLink(entry)) {
              return;
            }
            Path rel = getLspReferencePoint().getLocation().relativize(entry);
            if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
              result.add(new LspFolder(getLspReferencePoint(), rel));
            } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
              result.add(new LspFile(getLspReferencePoint(), rel));
            }
          });
    }
    return result;
  }

  @Override
  public IFile getFile(String pathString) {
    Objects.requireNonNull(pathString, "pathString must not be null");
    return getFile(PathUtils.fromPortableString(pathString));
  }

  @Override
  public IFile getFile(Path path) {
    return new LspFile(getLspReferencePoint(), resolveChildRelative(path));
  }

  @Override
  public IFolder getFolder(String pathString) {
    Objects.requireNonNull(pathString, "pathString must not be null");
    return getFolder(PathUtils.fromPortableString(pathString));
  }

  @Override
  public IFolder getFolder(Path path) {
    return new LspFolder(getLspReferencePoint(), resolveChildRelative(path));
  }
}
