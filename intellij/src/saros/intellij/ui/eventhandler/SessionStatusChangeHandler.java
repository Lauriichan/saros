package saros.intellij.ui.eventhandler;

import java.text.MessageFormat;
import java.util.List;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.core.ui.util.CollaborationUtils;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.runtime.EDTExecutor;
import saros.intellij.ui.Messages;
import saros.intellij.ui.util.UIProjectUtils;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;

/**
 * Notifies the local user when a session is started or ended, and enforces the {@link
 * IntelliJPreferences#AUTO_STOP_EMPTY_SESSION} policy when the last remote participant leaves a
 * hosted session.
 */
public class SessionStatusChangeHandler {

  private static final Logger log = Logger.getLogger(SessionStatusChangeHandler.class);

  private final ISarosSessionManager sarosSessionManager;
  @Nullable private final Preferences preferences;
  @Nullable private final UIProjectUtils projectUtils;
  private volatile Runnable leaveSessionAction = CollaborationUtils::leaveSessionUnconditionally;

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userLeft(User user) {
          ISarosSession current = sarosSessionManager.getSession();
          if (current == null || !current.isHost() || !current.getRemoteUsers().isEmpty()) {
            return;
          }
          handleHostLeftAlone(current);
        }
      };

  public SessionStatusChangeHandler(@NotNull ISarosSessionManager sarosSessionManager) {
    this(sarosSessionManager, null, null);
  }

  public SessionStatusChangeHandler(
      @NotNull ISarosSessionManager sarosSessionManager,
      @Nullable Preferences preferences,
      @Nullable UIProjectUtils projectUtils) {
    this.sarosSessionManager = sarosSessionManager;
    this.preferences = preferences;
    this.projectUtils = projectUtils;

    ISessionLifecycleListener lifecycleListener =
        new ISessionLifecycleListener() {

          @Override
          public void sessionStarted(ISarosSession session) {
            session.addListener(sessionListener);
            notifySessionStart(session);
          }

          @Override
          public void sessionEnded(ISarosSession session, SessionEndReason reason) {
            session.removeListener(sessionListener);
            notifySessionEnd(reason);
          }
        };

    sarosSessionManager.addSessionLifecycleListener(lifecycleListener);
  }

  void setLeaveSessionAction(@NotNull Runnable leaveSessionAction) {
    this.leaveSessionAction = leaveSessionAction;
  }

  private void handleHostLeftAlone(@NotNull ISarosSession session) {
    String mode = resolveAutoStopMode();
    if (IntelliJPreferences.AUTO_STOP_ALWAYS.equals(mode)) {
      log.info("Auto-stopping empty hosted session per preference.");
      leaveSessionAction.run();
      return;
    }
    if (IntelliJPreferences.AUTO_STOP_NEVER.equals(mode)) {
      log.info("Keeping empty hosted session open per preference.");
      return;
    }

    EDTExecutor.invokeLater(
        () -> {
          ISarosSession current = sarosSessionManager.getSession();
          if (current == null || current != session || !current.isHost() || !current.getRemoteUsers().isEmpty()) {
            return;
          }
          if (projectUtils != null) {
            projectUtils.runWithProject(project -> promptLeaveEmptySession(project, session));
          } else {
            promptLeaveEmptySession(null, session);
          }
        });
  }

  private void promptLeaveEmptySession(
      @Nullable com.intellij.openapi.project.Project project, @NotNull ISarosSession session) {
    EDTExecutor.invokeLater(
        () -> {
          ISarosSession current = sarosSessionManager.getSession();
          if (current == null || current != session || !current.isHost() || !current.getRemoteUsers().isEmpty()) {
            return;
          }
          int choice =
              com.intellij.openapi.ui.Messages.showYesNoDialog(
                  project,
                  "All remote participants have left the session. Leave the empty session?",
                  "Empty Saros Session",
                  "Leave Session",
                  "Stay",
                  com.intellij.openapi.ui.Messages.getQuestionIcon());
          if (choice == com.intellij.openapi.ui.Messages.YES
              && sarosSessionManager.getSession() == session) {
            leaveSessionAction.run();
          }
        });
  }

  String resolveAutoStopMode() {
    if (preferences instanceof IntelliJPreferences) {
      return ((IntelliJPreferences) preferences).getAutoStopEmptySession();
    }
    IntelliJPreferences active = IntelliJPreferences.getActiveInstance();
    return active != null ? active.getAutoStopEmptySession() : IntelliJPreferences.AUTO_STOP_PROMPT;
  }

  /**
   * Notifies the user that a new session has started. If the local user is the host, this message
   * includes a list of the current participants in the session (if present). If the local user is a
   * client, this message includes the host whose session the user joined.
   *
   * @param session the session that was started
   */
  private void notifySessionStart(@NotNull ISarosSession session) {

    String sessionStartMessage;

    if (session.isHost()) {
      List<User> participants = session.getRemoteUsers();

      if (participants.isEmpty()) {
        sessionStartMessage =
            Messages.SessionStatusChangeHandler_session_started_host_empty_message;

      } else {
        sessionStartMessage =
            MessageFormat.format(
                Messages.SessionStatusChangeHandler_session_started_host_message, participants);
      }

    } else {
      sessionStartMessage =
          MessageFormat.format(
              Messages.SessionStatusChangeHandler_session_started_client_message,
              session.getHost());
    }

    log.info(sessionStartMessage);
  }

  /**
   * Notifies the local user that the current session has ended. The displayed message is dependent
   * on the reason the session ended.
   *
   * @param reason the reason the session ended
   */
  private void notifySessionEnd(@NotNull SessionEndReason reason) {

    String sessionEndExplanation;

    switch (reason) {
      case LOCAL_USER_LEFT:
        sessionEndExplanation = Messages.SessionStatusChangeHandler_local_user_left;
        break;
      case HOST_LEFT:
        sessionEndExplanation = Messages.SessionStatusChangeHandler_host_left;
        break;
      case KICKED:
        sessionEndExplanation = Messages.SessionStatusChangeHandler_kicked;
        break;
      case CONNECTION_LOST:
        sessionEndExplanation = Messages.SessionStatusChangeHandler_connection_lost;
        break;
      default:
        sessionEndExplanation = reason.name();
    }

    String message =
        MessageFormat.format(
            Messages.SessionStatusChangeHandler_session_ended_message, sessionEndExplanation);

    log.info(message);
  }
}
