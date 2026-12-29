package saros.intellij.ui.wizards;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import saros.negotiation.additional_resource_data.ProjectType;

/**
 * Configures a local IntelliJ module after incoming resource negotiation completes, based on the
 * received {@link ProjectType}.
 */
public final class IntellijProjectImporter {
  private static final Logger log = Logger.getLogger(IntellijProjectImporter.class);

  private IntellijProjectImporter() {
    // utility class
  }

  public static void configureAfterSync(
      @NotNull Project project, @NotNull VirtualFile rootDir, @NotNull ProjectType projectType) {
    if (project.isDisposed()) {
      return;
    }

    rootDir.refresh(
        true,
        true,
        () -> {
          if (project.isDisposed()) {
            return;
          }

          if (projectType == ProjectType.JAVA) {
            configureJavaSourceRoots(project, rootDir);
          } else if (projectType == ProjectType.GRADLE || projectType == ProjectType.MAVEN) {
            configureJavaSourceRoots(project, rootDir);
            log.info(
                "Synced "
                    + projectType.getDisplayName()
                    + " project '"
                    + rootDir.getName()
                    + "'. Refresh or link it in the "
                    + projectType.getDisplayName()
                    + " tool window if needed.");
          }
        });
  }

  private static void configureJavaSourceRoots(
      @NotNull Project project, @NotNull VirtualFile rootDir) {
    ApplicationManager.getApplication()
        .runReadAction(
            () -> {
              if (project.isDisposed()) {
                return;
              }
              Module module =
                  ProjectRootManager.getInstance(project)
                      .getFileIndex()
                      .getModuleForFile(rootDir, false);
              if (module == null) {
                return;
              }

              ModuleRootManager rootManager = ModuleRootManager.getInstance(module);
              if (rootManager == null || rootManager.getSourceRoots().length > 0) {
                return;
              }

              VirtualFile mainJava = rootDir.findFileByRelativePath("src/main/java");
              VirtualFile testJava = rootDir.findFileByRelativePath("src/test/java");
              VirtualFile simpleSrc = rootDir.findChild("src");

              if (mainJava == null && testJava == null && simpleSrc == null) {
                return;
              }

              ApplicationManager.getApplication()
                  .invokeLater(
                      () -> {
                        if (project.isDisposed() || module.isDisposed()) {
                          return;
                        }
                        try {
                          ModuleRootModificationUtil.updateModel(
                              module,
                              model -> {
                                ContentEntry contentEntry = null;
                                for (ContentEntry entry : model.getContentEntries()) {
                                  if (rootDir.equals(entry.getFile())) {
                                    contentEntry = entry;
                                    break;
                                  }
                                }
                                if (contentEntry == null) {
                                  contentEntry = model.addContentEntry(rootDir);
                                }
                                if (mainJava != null && mainJava.isDirectory()) {
                                  contentEntry.addSourceFolder(mainJava, false);
                                } else if (simpleSrc != null && simpleSrc.isDirectory()) {
                                  contentEntry.addSourceFolder(simpleSrc, false);
                                }
                                if (testJava != null && testJava.isDirectory()) {
                                  contentEntry.addSourceFolder(testJava, true);
                                }
                              });
                        } catch (RuntimeException e) {
                          log.warn("Could not configure source roots for " + rootDir, e);
                        }
                      });
            });
  }
}
