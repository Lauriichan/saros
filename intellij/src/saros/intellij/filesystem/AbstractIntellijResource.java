package saros.intellij.filesystem;

import static saros.filesystem.IResource.Type.FOLDER;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.GitIgnoreMatcher;
import saros.filesystem.IContainer;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.intellij.editor.ProjectAPI;
import saros.util.PathUtils;

/** Abstract Intellij implementation of the Saros resource interface. */
public abstract class AbstractIntellijResource implements IResource {

  /** Reference point to which this resource belongs. */
  protected final IntellijReferencePoint referencePoint;

  /** Relative path from the given reference point. */
  protected final Path relativePath;

  /**
   * Instantiates an Intellij resource object.
   *
   * @param referencePoint the reference point the resource is located beneath
   * @param relativePath the relative path from the reference point
   * @throws IllegalArgumentException if the given path is absolute or empty
   */
  public AbstractIntellijResource(
      @NotNull IntellijReferencePoint referencePoint, @NotNull Path relativePath) {

    if (PathUtils.isEmpty(relativePath)) {
      throw new IllegalArgumentException("Given path must not be empty");
    }
    if (relativePath.isAbsolute()) {
      throw new IllegalArgumentException("The given path must not be absolute - " + relativePath);
    }

    this.referencePoint = referencePoint;
    this.relativePath = PathUtils.normalize(relativePath);
  }

  /**
   * Returns the virtual file represented by this resource.
   *
   * @return the virtual file represented by this resource or <code>null</code> if no such resource
   *     exists in the local VFS snapshot
   */
  @Nullable
  protected VirtualFile getVirtualFile() {
    return referencePoint.findVirtualFile(relativePath);
  }

  @Override
  @NotNull
  public String getName() {
    return relativePath.getFileName().toString();
  }

  @Override
  @NotNull
  public IContainer getParent() {
    if (relativePath.getNameCount() <= 1) {
      return referencePoint;
    }

    return new IntellijFolder(referencePoint, PathUtils.removeLastSegments(relativePath, 1));
  }

  @Override
  @NotNull
  public IReferencePoint getReferencePoint() {
    return referencePoint;
  }

  @Override
  @NotNull
  public Path getReferencePointRelativePath() {
    return relativePath;
  }

  @Override
  public boolean isIgnored() {
    return ShareSelectionRegistry.applyFilter(referencePoint, relativePath, isDefaultIgnored());
  }

  /**
   * Returns the IDE's default ignore status for this resource before any user overrides from {@link
   * ShareSelectionRegistry} are applied.
   */
  public boolean isDefaultIgnored() {
    return ShareSelectionFilter.isConfigFile(relativePath)
        || isIdeOrVcsMetadata(relativePath)
        || isIgnoredByGitIgnore()
        || isIgnoredByProject();
  }

  private boolean isIgnoredByGitIgnore() {
    VirtualFile rootFile = referencePoint.getVirtualFile();
    if (rootFile == null) {
      return false;
    }

    String rootPathString = rootFile.getPath();
    if (rootPathString == null || rootPathString.isEmpty()) {
      return false;
    }

    return GitIgnoreMatcher.isIgnored(
        Paths.get(rootPathString), relativePath, getType() == FOLDER);
  }

  /**
   * Returns whether the given relative path is IntelliJ IDEA metadata ({@code .idea}, {@code
   * *.iml}) or git repository metadata ({@code .git}).
   */
  static boolean isIdeOrVcsMetadata(@NotNull Path relativePath) {
    for (Path segment : relativePath) {
      String name = segment.toString();
      if (name.equals(".git") || name.equals(Project.DIRECTORY_STORE_FOLDER)) {
        return true;
      }
    }

    Path fileName = relativePath.getFileName();
    return fileName != null && fileName.toString().endsWith(".iml");
  }

  /**
   * Returns whether the resource is excluded or ignored by IntelliJ's project index, file type
   * manager, or VCS ignore rules (e.g. {@code .gitignore}).
   *
   * <p>Nonexistent resources are reported as ignored.
   */
  private boolean isIgnoredByProject() {
    VirtualFile virtualFile = getVirtualFile();

    if (virtualFile == null) {
      return true;
    }

    return ProjectAPI.isIgnoredByIde(referencePoint.getProject(), virtualFile);
  }

  @Override
  public int hashCode() {
    return referencePoint.hashCode() + 31 * relativePath.hashCode();
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (obj == null) return false;
    if (getClass() != obj.getClass()) return false;

    AbstractIntellijResource other = (AbstractIntellijResource) obj;

    return this.referencePoint.equals(other.referencePoint)
        && this.relativePath.equals(other.relativePath);
  }

  @Override
  public String toString() {
    return "[" + getClass().getSimpleName() + " : " + relativePath + " - " + referencePoint + "]";
  }
}
