package saros.lsp.filesystem;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;
import saros.filesystem.IContainer;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;

/**
 * {@link IReferencePoint} backed by a real directory {@link Path}. Automatically loads {@code
 * .sarosignore} into {@link ShareSelectionRegistry} when created.
 */
public class LspReferencePoint extends LspContainer implements IReferencePoint {

  private final String name;
  private final Path rootLocation;

  public LspReferencePoint(String name, Path rootLocation) {
    super(Paths.get(""));
    this.name = Objects.requireNonNull(name, "name must not be null");
    this.rootLocation =
        Objects.requireNonNull(rootLocation, "rootLocation must not be null")
            .toAbsolutePath()
            .normalize();
    reloadShareSelectionFilter();
  }

  public final void reloadShareSelectionFilter() {
    ShareSelectionFilter filter = ShareSelectionFilter.load(rootLocation);
    if (filter != null) {
      ShareSelectionRegistry.setFilter(this, filter);
    } else {
      ShareSelectionRegistry.clearFilter(this);
    }
  }

  @Override
  public Path getLocation() {
    return rootLocation;
  }

  @Override
  public String getName() {
    return name;
  }

  @Override
  public IContainer getParent() {
    return null;
  }

  @Override
  public IReferencePoint getReferencePoint() {
    return this;
  }

  @Override
  protected LspReferencePoint getLspReferencePoint() {
    return this;
  }

  @Override
  public Path getReferencePointRelativePath() {
    return Paths.get("");
  }

  @Override
  public boolean isIgnored() {
    return false;
  }

  @Override
  public boolean isNested(IReferencePoint otherReferencePoint) {
    if (!(otherReferencePoint instanceof LspReferencePoint)) {
      return false;
    }
    Path otherLoc = ((LspReferencePoint) otherReferencePoint).getLocation();
    return rootLocation.startsWith(otherLoc) || otherLoc.startsWith(rootLocation);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof LspReferencePoint)) {
      return false;
    }
    LspReferencePoint other = (LspReferencePoint) obj;
    return name.equals(other.name) && rootLocation.equals(other.rootLocation);
  }

  @Override
  public int hashCode() {
    return Objects.hash(name, rootLocation);
  }

  @Override
  public String toString() {
    return "LspReferencePoint[" + name + ":" + rootLocation + "]";
  }
}
