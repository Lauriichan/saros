package saros.lsp.filesystem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import saros.filesystem.GitIgnoreMatcher;
import saros.filesystem.IContainer;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionRegistry;
import saros.util.PathUtils;

/** Base class for {@link java.nio.file.Path}-backed {@link IResource} implementations. */
public abstract class LspResource implements IResource {

  private final LspReferencePoint referencePoint;
  private final Path relativePath;

  protected LspResource(LspReferencePoint referencePoint, Path relativePath) {
    this.referencePoint = Objects.requireNonNull(referencePoint, "referencePoint must not be null");
    this.relativePath = PathUtils.normalize(Objects.requireNonNull(relativePath, "path is null"));
  }

  /** Special constructor used only by {@link LspReferencePoint} (which is its own reference point). */
  protected LspResource(Path relativePath) {
    this.referencePoint = null;
    this.relativePath = PathUtils.normalize(Objects.requireNonNull(relativePath, "path is null"));
  }

  public Path getLocation() {
    LspReferencePoint rp = getLspReferencePoint();
    if (relativePath.toString().isEmpty()) {
      return rp.getLocation();
    }
    return rp.getLocation().resolve(relativePath).normalize();
  }

  @Override
  public boolean exists() {
    return Files.exists(getLocation());
  }

  @Override
  public String getName() {
    if (relativePath.toString().isEmpty()) {
      return getLspReferencePoint().getName();
    }
    Path fileName = relativePath.getFileName();
    return fileName != null ? fileName.toString() : getLspReferencePoint().getName();
  }

  @Override
  public IContainer getParent() {
    LspReferencePoint rp = getLspReferencePoint();
    Path parent = relativePath.getParent();
    if (parent == null || parent.toString().isEmpty()) {
      return rp;
    }
    return new LspFolder(rp, parent);
  }

  @Override
  public IReferencePoint getReferencePoint() {
    return getLspReferencePoint();
  }

  protected LspReferencePoint getLspReferencePoint() {
    return referencePoint;
  }

  @Override
  public Path getReferencePointRelativePath() {
    return relativePath;
  }

  @Override
  public boolean isIgnored() {
    LspReferencePoint rp = getLspReferencePoint();
    if (isGitMetadataPath(relativePath)) {
      return true;
    }
    boolean isDirectory = getType() == Type.FOLDER;
    boolean gitIgnored =
        GitIgnoreMatcher.isIgnored(rp.getLocation(), relativePath, isDirectory);
    return ShareSelectionRegistry.applyFilter(rp, relativePath, gitIgnored);
  }

  private static boolean isGitMetadataPath(Path path) {
    if (path == null) {
      return false;
    }
    for (Path segment : path) {
      if (".git".equals(segment.toString())) {
        return true;
      }
    }
    return false;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    LspResource other = (LspResource) obj;
    return Objects.equals(getLspReferencePoint(), other.getLspReferencePoint())
        && Objects.equals(relativePath, other.relativePath);
  }

  @Override
  public int hashCode() {
    return Objects.hash(getClass(), getLspReferencePoint(), relativePath);
  }

  @Override
  public String toString() {
    LspReferencePoint rp = getLspReferencePoint();
    return getClass().getSimpleName()
        + "["
        + (rp != null ? rp.getName() : "?")
        + ":"
        + PathUtils.toPortableString(relativePath)
        + "]";
  }
}
