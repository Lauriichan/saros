package saros.core.ui.eventhandler;

import org.apache.log4j.Logger;
import saros.intellij.ui.Messages;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.util.CoreUtils;

/**
 * Simple handler that informs the local user of the status changes for users in the current
 * session.
 */
public class UserStatusChangeHandler {

  private static final Logger log = Logger.getLogger(UserStatusChangeHandler.class);

  private final ISessionListener sessionListener =
      new ISessionListener() {

        @Override
        public void permissionChanged(User user) {

          if (user.isLocal()) {
            log.info(
                CoreUtils.format(
                    Messages.UserStatusChangeHandler_you_have_now_access_message,
                    user,
                    user.hasWriteAccess()
                        ? Messages.UserStatusChangeHandler_write
                        : Messages.UserStatusChangeHandler_read_only));
          } else {
            log.info(
                CoreUtils.format(
                    Messages.UserStatusChangeHandler_he_has_now_access_message,
                    user,
                    user.hasWriteAccess()
                        ? Messages.UserStatusChangeHandler_write
                        : Messages.UserStatusChangeHandler_read_only));
          }
        }

        @Override
        public void userJoined(User user) {

          log.info(CoreUtils.format(Messages.UserStatusChangeHandler_user_joined_message, user));
        }

        @Override
        public void userLeft(User user) {
          log.info(CoreUtils.format(Messages.UserStatusChangeHandler_user_left_message, user));
        }
      };
  private final ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {
        @Override
        public void sessionStarting(ISarosSession session) {
          session.addListener(sessionListener);
        }

        @Override
        public void sessionEnded(ISarosSession session, SessionEndReason reason) {
          session.removeListener(sessionListener);
        }
      };

  public UserStatusChangeHandler(ISarosSessionManager sessionManager) {
    sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
  }
}
