package saros.filesystem;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.OperationCanceledException;
import saros.util.PathUtils;

/** Abstract Eclipse implementation of the Saros resource interface. */
public abstract class AbstractEclipseResource implements IResource {

  private static final Set<String> ECLIPSE_PROJECT_METADATA =
      Set.of(IProjectDescription.DESCRIPTION_FILE_NAME, ".classpath", ".settings");

  private static final boolean JDT_AVAILABLE = isJdtAvailable();

  /** The reference point this resource belongs to. */
  protected final EclipseReferencePoint referencePoint;

  /** The reference-point-relative path for this resource. */
  protected final Path relativePath;

  /**
   * Instantiates an Eclipse resource object.
   *
   * @param referencePoint the reference point the resource is located beneath
   * @param relativePath the relative path from the reference point
   * @throws NullPointerException if the given reference point or path is <code>null</code>
   * @throws IllegalArgumentException if the given path is absolute or empty
   */
  public AbstractEclipseResource(EclipseReferencePoint referencePoint, Path relativePath) {
    Objects.requireNonNull(referencePoint, "The given reference point must not be null");
    Objects.requireNonNull(relativePath, "The given relative path must not be null");

    if (PathUtils.isEmpty(relativePath)) {
      throw new IllegalArgumentException("Given path must not be empty");

    } else if (relativePath.isAbsolute()) {
      throw new IllegalArgumentException("The given path must not be absolute - " + relativePath);
    }

    this.referencePoint = referencePoint;
    this.relativePath = PathUtils.normalize(relativePath);
  }

  @Override
  public boolean exists() {
    return getDelegate().exists();
  }

  @Override
  public String getName() {
    return relativePath.getFileName().toString();
  }

  @Override
  public IReferencePoint getReferencePoint() {
    return referencePoint;
  }

  @Override
  public Path getReferencePointRelativePath() {
    return relativePath;
  }

  @Override
  public IContainer getParent() {
    if (relativePath.getNameCount() <= 1) {
      return referencePoint;
    }

    return new EclipseFolder(referencePoint, PathUtils.removeLastSegments(relativePath, 1));
  }

  /**
   * Returns whether this resource is ignored by default (before any user override from {@link
   * ShareSelectionRegistry}).
   */
  public boolean isDefaultIgnored() {
    if (ShareSelectionFilter.isConfigFile(relativePath)
        || isGitConfig()
        || isEclipseProjectMetadata()) {
      return true;
    }

    org.eclipse.core.resources.IResource delegate = getDelegate();

    if (delegate.isDerived(org.eclipse.core.resources.IResource.CHECK_ANCESTORS)
        || delegate.isTeamPrivateMember(org.eclipse.core.resources.IResource.CHECK_ANCESTORS)) {
      return true;
    }

    if (isIgnoredByGitIgnore(delegate)) {
      return true;
    }

    return JDT_AVAILABLE && isInJavaOutputLocation(delegate);
  }

  private boolean isIgnoredByGitIgnore(org.eclipse.core.resources.IResource delegate) {
    IPath location = referencePoint.getDelegate().getLocation();
    if (location == null) {
      return false;
    }
    return GitIgnoreMatcher.isIgnored(
        location.toFile().toPath(),
        relativePath,
        delegate instanceof org.eclipse.core.resources.IContainer);
  }

  @Override
  public boolean isIgnored() {
    return ShareSelectionRegistry.applyFilter(referencePoint, relativePath, isDefaultIgnored());
  }

  /**
   * Returns whether this resource is Eclipse-specific project metadata ({@code .project}, {@code
   * .classpath}, or {@code .settings}) at the root of an Eclipse {@code IProject}.
   */
  private boolean isEclipseProjectMetadata() {
    if (referencePoint.getDelegate().getType() != org.eclipse.core.resources.IResource.PROJECT) {
      return false;
    }

    String firstSegment = relativePath.getName(0).toString();
    return ECLIPSE_PROJECT_METADATA.contains(firstSegment);
  }

  /**
   * Returns whether this resource is part of a {@code .git} metadata directory.
   */
  private boolean isGitConfig() {
    for (Path segment : relativePath) {
      if (".git".equals(segment.toString())) {
        return true;
      }
    }

    return false;
  }

  private static boolean isInJavaOutputLocation(org.eclipse.core.resources.IResource delegate) {
    try {
      return EclipseJdtOutputFilter.isInJavaOutputLocation(delegate);
    } catch (LinkageError | RuntimeException e) {
      return false;
    }
  }

  private static boolean isJdtAvailable() {
    try {
      Class.forName("org.eclipse.jdt.core.JavaCore");
      return true;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }

  @Override
  public void delete() throws IOException {
    try {
      getDelegate().delete(org.eclipse.core.resources.IResource.KEEP_HISTORY, null);

    } catch (CoreException | OperationCanceledException e) {
      throw new IOException(e);
    }
  }

  /**
   * Returns an {@link org.eclipse.core.resources.IResource} object representing this resource.
   *
   * @return an {@link org.eclipse.core.resources.IResource} object representing this resource
   */
  public abstract org.eclipse.core.resources.IResource getDelegate();

  @Override
  public int hashCode() {
    return referencePoint.hashCode() + 31 * relativePath.hashCode();
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (obj == null) return false;
    if (getClass() != obj.getClass()) return false;

    AbstractEclipseResource other = (AbstractEclipseResource) obj;

    return this.referencePoint.equals(other.referencePoint)
        && this.relativePath.equals(other.relativePath);
  }

  @Override
  public String toString() {
    return "[" + getClass().getSimpleName() + " : " + relativePath + " - " + referencePoint + "]";
  }
}
