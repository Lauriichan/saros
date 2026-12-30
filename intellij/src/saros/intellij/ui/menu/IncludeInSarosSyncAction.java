package saros.intellij.ui.menu;

import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.ProjectView;
import com.intellij.ide.projectView.ProjectViewNode;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiUtilCore;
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
import saros.session.ShareSelectionManager;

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
    applyPresentation(e.getPresentation(), resolveSharedTarget(e), true);
  }

  static void applyPresentation(
      @NotNull Presentation presentation, @Nullable SharedTarget target, boolean isInclude) {
    boolean visible = target != null && !ShareSelectionFilter.isConfigFile(target.relativePath);
    presentation.setVisible(visible);
    if (!visible) {
      presentation.setEnabled(false);
      return;
    }
    boolean ignored = target.resource.isIgnored();
    presentation.setEnabled(target.session.hasWriteAccess() && (isInclude ? ignored : !ignored));
  }

  @Override
  public void actionPerformed(@NotNull AnActionEvent e) {
    SharedTarget target = resolveSharedTarget(e);
    if (target == null || !target.session.hasWriteAccess()) {
      return;
    }
    Project project = e.getProject();
    ApplicationManager.getApplication()
        .executeOnPooledThread(
            () -> {
              if (!target.session.hasWriteAccess()) {
                return;
              }
              ShareSelectionManager ssm =
                  target.session.getComponent(ShareSelectionManager.class);
              boolean included =
                  ssm != null
                      ? ssm.includeResource(
                          target.referencePoint, target.rootPath, target.resource)
                      : (ShareSelectionRegistry.includeResource(
                              target.referencePoint, target.rootPath, target.relativePath)
                          != null);
              if (!included) {
                return;
              }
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
  static VirtualFile resolveVirtualFile(@NotNull AnActionEvent e) {
    VirtualFile vf = e.getData(CommonDataKeys.VIRTUAL_FILE);
    if (vf != null) {
      return vf;
    }
    VirtualFile[] array = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY);
    if (array != null && array.length == 1 && array[0] != null) {
      return array[0];
    }
    PsiFile psiFile = e.getData(CommonDataKeys.PSI_FILE);
    if (psiFile != null && psiFile.getVirtualFile() != null) {
      return psiFile.getVirtualFile();
    }
    PsiElement psiElement = e.getData(CommonDataKeys.PSI_ELEMENT);
    if (psiElement != null) {
      VirtualFile fromPsi = PsiUtilCore.getVirtualFile(psiElement);
      if (fromPsi != null) {
        return fromPsi;
      }
    }
    Object selectedItem = e.getData(PlatformCoreDataKeys.SELECTED_ITEM);
    if (selectedItem instanceof ProjectViewNode<?>) {
      return ((ProjectViewNode<?>) selectedItem).getVirtualFile();
    }
    return null;
  }

  @Nullable
  static SharedTarget resolveSharedTarget(@NotNull AnActionEvent e) {
    if (!SarosComponent.isInitialized()) {
      return null;
    }
    VirtualFile vf = resolveVirtualFile(e);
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

    return resolveSharedTarget(session, vf);
  }

  @Nullable
  static SharedTarget resolveSharedTarget(@NotNull ISarosSession session, @NotNull VirtualFile vf) {
    Path candidatePath;
    try {
      candidatePath = Paths.get(vf.getPath()).normalize();
    } catch (InvalidPathException ignored) {
      candidatePath = null;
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
      boolean hasFileSystems = rootVf.getFileSystem() != null && vf.getFileSystem() != null;
      boolean strictDescendant =
          (hasFileSystems && VfsUtilCore.isAncestor(rootVf, vf, true))
              || (candidatePath != null
                  && candidatePath.startsWith(rootPath)
                  && !candidatePath.equals(rootPath));
      if (!strictDescendant) {
        continue;
      }
      String vfsRelative = hasFileSystems ? VfsUtilCore.getRelativePath(vf, rootVf) : null;
      Path relativePath;
      if (vfsRelative != null && !vfsRelative.isEmpty()) {
        relativePath = Paths.get(vfsRelative);
      } else if (candidatePath != null && candidatePath.startsWith(rootPath)) {
        relativePath = rootPath.relativize(candidatePath);
      } else {
        continue;
      }
      if (relativePath.getNameCount() == 0 || relativePath.toString().isEmpty()) {
        continue;
      }
      IResource resource = VirtualFileConverter.convertToResource(vf, refPoint);
      if (resource == null) {
        resource = vf.isDirectory() ? refPoint.getFolder(relativePath) : refPoint.getFile(relativePath);
      }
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
