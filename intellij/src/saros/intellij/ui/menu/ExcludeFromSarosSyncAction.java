package saros.intellij.ui.menu;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.intellij.ui.menu.IncludeInSarosSyncAction.SharedTarget;
import saros.intellij.ui.util.NotificationPanel;

/**
 * Project View context action to dynamically exclude a synchronized file or folder inside a shared
 * reference point from the running Saros session (persisted in {@code .sarosignore}).
 */
public class ExcludeFromSarosSyncAction extends AnAction {

  public ExcludeFromSarosSyncAction() {
    super(
        "Remove from Session",
        "Remove this file or folder from the active Saros session",
        AllIcons.General.Remove);
  }

  @Override
  public @NotNull ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Override
  public void update(@NotNull AnActionEvent e) {
    SharedTarget target = IncludeInSarosSyncAction.resolveSharedTarget(e);
    boolean visible = target != null && !ShareSelectionFilter.isConfigFile(target.relativePath);
    e.getPresentation().setVisible(visible);
    e.getPresentation().setEnabled(visible && !target.resource.isIgnored());
  }

  @Override
  public void actionPerformed(@NotNull AnActionEvent e) {
    SharedTarget target = IncludeInSarosSyncAction.resolveSharedTarget(e);
    if (target == null) {
      return;
    }
    Project project = e.getProject();
    ApplicationManager.getApplication()
        .executeOnPooledThread(
            () -> {
              ShareSelectionRegistry.excludeResource(
                  target.referencePoint, target.rootPath, target.relativePath);
              IncludeInSarosSyncAction.refreshProjectView(project);
              NotificationPanel.showInformation(
                  "Removed '" + target.virtualFile.getName() + "' from Saros session.",
                  "Saros Session");
            });
  }
}
