package saros.intellij.ui.util;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.runtime.EDTExecutor;
import saros.repackaged.picocontainer.annotations.Inject;

/** Class uses Intellij API to show notifications */
public class NotificationPanel {
  private static final Logger log = Logger.getLogger(NotificationPanel.class);

  private static final String GROUP_NOTIFICATION_ID = "sarosNotification";

  @Inject private static UIProjectUtils projectUtils;

  private static void ensureInjected() {
    if (projectUtils == null) {
      SarosPluginContext.initComponent(new NotificationPanel());
    }
  }

  private NotificationPanel() {}

  // TODO: Move to core
  /**
   * Displays a notification of the given type. Notifications support html formatting, including
   * hyperlinks, by using html tags.
   *
   * <p>The notifications are displayed in all projects that are part of the session or in all open
   * projects if there is no running session.
   *
   * <p>Possible types are {@link NotificationType#INFORMATION}, {@link NotificationType#WARNING}
   * and {@link NotificationType#ERROR}.
   *
   * @param notificationType type of the notification
   * @param message content of the notification
   * @param title title of the notification
   */
  private static void showNotification(
      NotificationType notificationType, String message, String title) {
    if (!shouldShowNotification(notificationType, IntelliJPreferences.getActiveInstance())) {
      log.info(
          "Suppressing notification (popup notifications disabled) - "
              + notificationType
              + ": "
              + title
              + " - "
              + message);
      return;
    }

    ensureInjected();
    projectUtils.runWithProject(
        (project) -> {
          log.info("Showing notification - " + notificationType + ": " + title + " - " + message);

          NotificationGroup group =
              NotificationGroupManager.getInstance().getNotificationGroup(GROUP_NOTIFICATION_ID);
          final Notification notification =
              group.createNotification(title, message, notificationType);

          EDTExecutor.invokeLater(() -> Notifications.Bus.notify(notification, project));
        });
  }

  static boolean shouldShowNotification(
      NotificationType notificationType, @Nullable IntelliJPreferences prefs) {
    if (notificationType == NotificationType.ERROR) {
      return true;
    }
    return prefs == null || prefs.isBalloonNotificationEnabled();
  }

  /**
   * Display an information notification to the user.
   *
   * @param message content of the notification
   * @param title title of the notification
   * @see NotificationPanel#showNotification(NotificationType, String, String)
   */
  public static void showInformation(String message, String title) {
    showNotification(NotificationType.INFORMATION, message, title);
  }

  /**
   * Display a warning notification to the user.
   *
   * @param message content of the notification
   * @param title title of the notification
   * @see NotificationPanel#showNotification(NotificationType, String, String)
   */
  public static void showWarning(String message, String title) {
    showNotification(NotificationType.WARNING, message, title);
  }

  /**
   * Display an error notification to the user.
   *
   * @param message content of the notification
   * @param title title of the notification
   * @see NotificationPanel#showNotification(NotificationType, String, String)
   */
  public static void showError(String message, String title) {
    showNotification(NotificationType.ERROR, message, title);
  }
}
