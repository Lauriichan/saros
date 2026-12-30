package saros.intellij.ui.menu;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.text.MessageFormat;
import java.util.Collections;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import saros.core.ui.util.CollaborationUtils;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.SarosComponent;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.ui.Messages;
import saros.intellij.ui.dialogs.ShareResourcesDialog;
import saros.intellij.ui.util.IconManager;
import saros.intellij.ui.util.NotificationPanel;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * An action that adds an additional directory (including from another open IntelliJ project window)
 * to an already running Saros session.
 */
public class AddReferencePointToSessionAction extends AnAction {

  private static final Logger log = Logger.getLogger(AddReferencePointToSessionAction.class);

  public AddReferencePointToSessionAction() {
    super(
        "Add Project to Session",
        "Add this project/directory to the currently running Saros session",
        IconManager.SESSIONS_ICON);
  }

  @Override
  public @NotNull ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Override
  public void actionPerformed(@NotNull AnActionEvent event) {
    SarosComponent.ensureInitialized();

    Project project = event.getProject();
    if (project == null) {
      log.warn("Cannot add directory to session: project is null");
      return;
    }

    VirtualFile virtualFile = event.getData(CommonDataKeys.VIRTUAL_FILE);
    if (virtualFile == null || !virtualFile.isDirectory()) {
      log.warn("Cannot add directory to session: virtual file is missing or not a directory");
      return;
    }

    IntellijReferencePoint referencePoint;
    try {
      referencePoint = new IntellijReferencePoint(project, virtualFile);
    } catch (IllegalArgumentException e) {
      log.error("Failed to create reference point for " + virtualFile + " in " + project, e);
      NotificationPanel.showError(
          MessageFormat.format(
              Messages.ShareWithUserAction_failed_to_share_directory_message, e.getMessage()),
          Messages.ShareWithUserAction_failed_to_share_directory_title);
      return;
    }

    ShareSelectionFilter filter = ShareResourcesDialog.showAndBuildFilter(project, referencePoint);
    if (filter == null) {
      return;
    }

    ShareSelectionRegistry.setFilter(referencePoint, filter);
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (session != null) {
        SharedIDEContext ideContext = session.getComponent(SharedIDEContext.class);
        if (ideContext != null) {
          ideContext.attachProject(project);
        }
      }
    } catch (RuntimeException ignored) {
      // Safe to ignore if lifecycle unavailable
    }
    CollaborationUtils.addResourcesToSession(
        Collections.<IReferencePoint>singleton(referencePoint));
  }
}
