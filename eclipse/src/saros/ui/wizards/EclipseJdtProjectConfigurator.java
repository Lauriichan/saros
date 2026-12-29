package saros.ui.wizards;

import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.launching.JavaRuntime;

/**
 * Configures JDT classpath source folders and default JRE container for a newly created Java
 * project. Isolated in a separate class so {@code org.eclipse.jdt.core} and {@code
 * org.eclipse.jdt.launching} stay {@code resolution:=optional} in {@code MANIFEST.MF}.
 */
final class EclipseJdtProjectConfigurator {

  private static final Logger log = Logger.getLogger(EclipseJdtProjectConfigurator.class);

  private static final String[] CANDIDATE_SOURCE_DIRS = {"src/main/java", "src/test/java", "src"};

  private EclipseJdtProjectConfigurator() {}

  static void configureJavaClasspath(IProject project) {
    IJavaProject javaProject = JavaCore.create(project);
    if (javaProject == null || !javaProject.exists()) {
      return;
    }

    List<IClasspathEntry> entries = new ArrayList<>();
    for (String candidate : CANDIDATE_SOURCE_DIRS) {
      IFolder folder = project.getFolder(candidate);
      if (folder.exists()) {
        // Skip plain "src" if Maven/Gradle layout (src/main/java or src/test/java) was already added
        if ("src".equals(candidate) && !entries.isEmpty()) {
          continue;
        }
        entries.add(JavaCore.newSourceEntry(folder.getFullPath()));
      }
    }

    entries.add(JavaRuntime.getDefaultJREContainerEntry());

    try {
      IPath outputLocation = project.getFullPath().append("bin");
      javaProject.setRawClasspath(entries.toArray(new IClasspathEntry[0]), outputLocation, null);
    } catch (JavaModelException e) {
      log.warn("Could not configure Java classpath for project " + project.getName(), e);
    }
  }
}
