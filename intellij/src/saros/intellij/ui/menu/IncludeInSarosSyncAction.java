package saros.intellij.ui.menu;

import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.UIUtil;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.SarosComponent;
import saros.intellij.eventhandler.filesystem.LocalFilesystemModificationHandler;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.filesystem.VirtualFileConverter;
import saros.intellij.ui.util.NotificationPanel;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * Project View context action to dynamically include an excluded/unsynchronized file or folder
 * inside a shared reference point into the running Saros session and push its contents to peers.
 */
public class IncludeInSarosSyncAction extends AnAction {

  public IncludeInSarosSyncAction() {
    super(
        "Add to Session",
        "Add this file or folder to the active Saros session",
        AllIcons.Actions.Checked);
  }

  @Override
  public @NotNull ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Override
  public void update(@NotNull AnActionEvent e) {
    SharedTarget target = resolveSharedTarget(e);
    boolean visible = target != null && !ShareSelectionFilter.isConfigFile(target.relativePath);
    e.getPresentation().setVisible(visible);
    e.getPresentation().setEnabled(visible && target.resource.isIgnored());
  }

  @Override
  public void actionPerformed(@NotNull AnActionEvent e) {
    SharedTarget target = resolveSharedTarget(e);
    if (target == null) {
      return;
    }
    Project project = e.getProject();
    ApplicationManager.getApplication()
        .executeOnPooledThread(
            () -> {
              ShareSelectionRegistry.includeResource(
                  target.referencePoint, target.rootPath, target.relativePath);
              LocalFilesystemModificationHandler.syncIncludedResource(
                  target.session, target.referencePoint, target.virtualFile);
              refreshProjectView(project);
              NotificationPanel.showInformation(
                  "Added '" + target.virtualFile.getName() + "' to Saros session.",
                  "Saros Session");
            });
  }

  static final class SharedTarget {
    final ISarosSession session;
    final IntellijReferencePoint referencePoint;
    final VirtualFile virtualFile;
    final IResource resource;
    final Path rootPath;
    final Path relativePath;

    SharedTarget(
        @NotNull ISarosSession session,
        @NotNull IntellijReferencePoint referencePoint,
        @NotNull VirtualFile virtualFile,
        @NotNull IResource resource,
        @NotNull Path rootPath,
        @NotNull Path relativePath) {
      this.session = session;
      this.referencePoint = referencePoint;
      this.virtualFile = virtualFile;
      this.resource = resource;
      this.rootPath = rootPath;
      this.relativePath = relativePath;
    }
  }

  @Nullable
  static SharedTarget resolveSharedTarget(@NotNull AnActionEvent e) {
    if (!SarosComponent.isInitialized()) {
      return null;
    }
    VirtualFile vf = e.getData(CommonDataKeys.VIRTUAL_FILE);
    if (vf == null) {
      return null;
    }

    ISarosSession session;
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      session = sessionManager != null ? sessionManager.getSession() : null;
    } catch (RuntimeException ignored) {
      return null;
    }
    if (session == null) {
      return null;
    }

    Path candidatePath;
    try {
      candidatePath = Paths.get(vf.getPath()).normalize();
    } catch (InvalidPathException ignored) {
      return null;
    }
    for (IReferencePoint rp : session.getReferencePoints()) {
      if (!(rp instanceof IntellijReferencePoint)) {
        continue;
      }
      IntellijReferencePoint refPoint = (IntellijReferencePoint) rp;
      VirtualFile rootVf = refPoint.getVirtualFile();
      if (rootVf == null) {
        continue;
      }
      Path rootPath;
      try {
        rootPath = Paths.get(rootVf.getPath()).normalize();
      } catch (InvalidPathException ignored) {
        continue;
      }
      if (!candidatePath.startsWith(rootPath) || candidatePath.equals(rootPath)) {
        continue;
      }
      IResource resource = VirtualFileConverter.convertToResource(vf, refPoint);
      if (resource == null) {
        return null;
      }
      Path relativePath = rootPath.relativize(candidatePath);
      return new SharedTarget(session, refPoint, vf, resource, rootPath, relativePath);
    }
    return null;
  }

  static void refreshProjectView(@Nullable Project project) {
    if (project == null) {
      return;
    }
    UIUtil.invokeLaterIfNeeded(
        () -> {
          if (!project.isDisposed()) {
            ProjectView projectView = ProjectView.getInstance(project);
            if (projectView != null) {
              projectView.refresh();
            }
          }
        });
  }
}
