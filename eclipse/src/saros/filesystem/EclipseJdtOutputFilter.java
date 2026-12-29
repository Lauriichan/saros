package saros.filesystem;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;

/**
 * Checks whether an Eclipse resource lies inside a JDT compiler output folder.
 *
 * <p>Kept in a separate class so {@link AbstractEclipseResource} can run even when {@code
 * org.eclipse.jdt.core} (declared {@code resolution:=optional} in {@code MANIFEST.MF}) is not
 * installed.
 */
final class EclipseJdtOutputFilter {

  private EclipseJdtOutputFilter() {}

  static boolean isInJavaOutputLocation(IResource delegate) {
    IProject project = delegate.getProject();
    if (project == null || !project.isOpen()) {
      return false;
    }

    IPath resourcePath = delegate.getFullPath();
    if (resourcePath == null) {
      return false;
    }

    IJavaProject javaProject = JavaCore.create(project);
    if (javaProject == null || !javaProject.exists()) {
      return false;
    }

    try {
      IPath defaultOutput = javaProject.getOutputLocation();
      if (defaultOutput != null && defaultOutput.isPrefixOf(resourcePath)) {
        return true;
      }

      for (IClasspathEntry entry : javaProject.getRawClasspath()) {
        IPath entryOutput = entry.getOutputLocation();
        if (entryOutput != null && entryOutput.isPrefixOf(resourcePath)) {
          return true;
        }
      }
    } catch (JavaModelException e) {
      return false;
    }

    return false;
  }
}
