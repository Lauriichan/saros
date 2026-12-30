package saros.intellij.ui.wizards;

import com.intellij.ide.impl.ProjectUtil;
import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.editor.LocalEditorHandler;
import saros.intellij.eventhandler.project.ProjectClosedHandler;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.filesystem.VirtualFileConverter;
import saros.negotiation.additional_resource_data.ProjectType;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * Configures and opens/reveals a local IntelliJ project or module after incoming resource
 * negotiation completes, based on the received {@link ProjectType} and chosen {@link
 * OpenProjectMode}.
 */
public final class IntellijProjectImporter {
  private static final Logger log = Logger.getLogger(IntellijProjectImporter.class);

  /** Controls how a received project directory is opened after synchronization completes. */
  public enum OpenProjectMode {
    THIS_WINDOW("This window"),
    NEW_WINDOW("New window"),
    NONE("None");

    private final String label;

    OpenProjectMode(@NotNull String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private IntellijProjectImporter() {
    // utility class
  }

  /**
   * Ensures at most one entry in {@code modes} uses {@link OpenProjectMode#THIS_WINDOW}: when
   * {@code changedIndex} is set to {@code THIS_WINDOW}, any other entry holding {@code
   * THIS_WINDOW} is switched to {@link OpenProjectMode#NEW_WINDOW}.
   */
  public static void enforceSingleThisWindow(
      @NotNull List<OpenProjectMode> modes, int changedIndex) {
    if (changedIndex < 0 || changedIndex >= modes.size()) {
      return;
    }
    if (modes.get(changedIndex) != OpenProjectMode.THIS_WINDOW) {
      return;
    }
    for (int i = 0; i < modes.size(); i++) {
      if (i != changedIndex && modes.get(i) == OpenProjectMode.THIS_WINDOW) {
        modes.set(i, OpenProjectMode.NEW_WINDOW);
      }
    }
  }

  public static void configureAfterSync(
      @NotNull Project project, @NotNull VirtualFile rootDir, @NotNull ProjectType projectType) {
    configureAfterSync(project, rootDir, projectType, OpenProjectMode.NEW_WINDOW);
  }

  public static void configureAfterSync(
      @NotNull Project project,
      @NotNull VirtualFile rootDir,
      @NotNull ProjectType projectType,
      @NotNull OpenProjectMode openMode) {
    if (project.isDisposed()) {
      return;
    }

    VfsUtil.markDirtyAndRefresh(false, true, true, rootDir);

    if (projectType == ProjectType.JAVA
        || projectType == ProjectType.GRADLE
        || projectType == ProjectType.MAVEN) {
      configureJavaSourceRoots(project, rootDir);
      if (projectType == ProjectType.GRADLE || projectType == ProjectType.MAVEN) {
        log.info(
            "Synced "
                + projectType.getDisplayName()
                + " project '"
                + rootDir.getName()
                + "'. Refresh or link it in the "
                + projectType.getDisplayName()
                + " tool window if needed.");
      }
    }

    if (openMode == OpenProjectMode.NONE) {
      return;
    }

    openOrRevealInIde(project, rootDir, openMode);
  }

  private static void openOrRevealInIde(
      @NotNull Project project,
      @NotNull VirtualFile rootDir,
      @NotNull OpenProjectMode openMode) {
    ApplicationManager.getApplication()
        .invokeLater(
            () -> {
              if (project.isDisposed()) {
                return;
              }
              boolean inCurrentProject = false;
              String basePath = project.getBasePath();
              if (basePath != null) {
                Path base = Paths.get(basePath).toAbsolutePath().normalize();
                Path target = Paths.get(rootDir.getPath()).toAbsolutePath().normalize();
                inCurrentProject = target.startsWith(base);
              }
              if (!inCurrentProject) {
                try {
                  inCurrentProject = ProjectFileIndex.getInstance(project).isInContent(rootDir);
                } catch (RuntimeException ignored) {
                  // Ignore if index unavailable
                }
              }

              if (inCurrentProject) {
                ProjectView projectView = ProjectView.getInstance(project);
                if (projectView != null) {
                  projectView.refresh();
                }
                ToolWindow projectToolWindow =
                    ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.PROJECT_VIEW);
                if (projectToolWindow != null) {
                  projectToolWindow.activate(null, false);
                }
              } else {
                Path dirPath = Paths.get(rootDir.getPath()).toAbsolutePath().normalize();
                ProjectClosedHandler.beginProjectTransition(dirPath);
                try {
                  boolean openInNewFrame = openMode != OpenProjectMode.THIS_WINDOW;
                  Project opened = ProjectUtil.openOrImport(dirPath, null, openInNewFrame);
                  if (opened != null) {
                    rebindSessionReferencePoints(dirPath, opened);
                  }
                } catch (RuntimeException e) {
                  log.warn("Could not open synced project directory " + rootDir.getPath(), e);
                } finally {
                  ProjectClosedHandler.endProjectTransition(dirPath);
                }
              }
            });
  }

  private static void rebindSessionReferencePoints(
      @NotNull Path dirPath, @NotNull Project newProject) {
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (session == null) {
        return;
      }
      boolean reboundAny = false;
      for (IReferencePoint rp : session.getReferencePoints()) {
        if (rp instanceof IntellijReferencePoint) {
          IntellijReferencePoint irp = (IntellijReferencePoint) rp;
          Path rpPath = Paths.get(irp.getVirtualFile().getPath()).toAbsolutePath().normalize();
          if (rpPath.equals(dirPath) || rpPath.startsWith(dirPath)) {
            irp.rebindProject(newProject);
            reboundAny = true;
          }
        }
      }
      if (!reboundAny) {
        return;
      }

      SharedIDEContext ideContext = session.getComponent(SharedIDEContext.class);
      if (ideContext != null) {
        ideContext.rebindProject(newProject);
      }

      LocalEditorHandler localEditorHandler = session.getComponent(LocalEditorHandler.class);
      if (localEditorHandler != null) {
        ApplicationManager.getApplication()
            .invokeLater(
                () -> {
                  if (newProject.isDisposed()) {
                    return;
                  }
                  FileEditorManager fem = FileEditorManager.getInstance(newProject);
                  if (fem == null) {
                    return;
                  }
                  for (VirtualFile openVf : fem.getOpenFiles()) {
                    IResource res =
                        VirtualFileConverter.convertToResource(
                            session.getReferencePoints(), openVf);
                    if (res instanceof IFile && session.isShared(res)) {
                      localEditorHandler.openEditor(openVf, res.getReferencePoint(), false);
                    }
                  }
                  for (VirtualFile selectedVf : fem.getSelectedFiles()) {
                    IResource res =
                        VirtualFileConverter.convertToResource(
                            session.getReferencePoints(), selectedVf);
                    if (res instanceof IFile && session.isShared(res)) {
                      localEditorHandler.activateEditor(selectedVf);
                      break;
                    }
                  }
                });
      }
    } catch (RuntimeException ignored) {
      // Safe to ignore if lifecycle unavailable
    }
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
