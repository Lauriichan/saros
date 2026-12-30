package saros.intellij.ui.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.notification.NotificationType;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import saros.intellij.preferences.IntelliJPreferences;
import saros.preferences.PreferenceStore;

public class NotificationPanelTest {

  private static IntelliJPreferences createInMemoryPreferences() {
    Map<String, String> values = new HashMap<>();
    return IntelliJPreferences.createForTesting(
        new PreferenceStore() {
          @Override
          protected void setPreference(String name, String value) {
            values.put(name, value);
          }

          @Override
          protected String getPreference(String name) {
            return values.get(name);
          }
        });
  }

  @Test
  public void testBalloonNotificationPreferenceSuppressesNonErrorsOnly() {
    IntelliJPreferences prefs = createInMemoryPreferences();
    assertTrue(NotificationPanel.shouldShowNotification(NotificationType.INFORMATION, prefs));
    assertTrue(NotificationPanel.shouldShowNotification(NotificationType.WARNING, prefs));
    assertTrue(NotificationPanel.shouldShowNotification(NotificationType.ERROR, prefs));

    prefs.setBalloonNotificationEnabled(false);
    assertFalse(NotificationPanel.shouldShowNotification(NotificationType.INFORMATION, prefs));
    assertFalse(NotificationPanel.shouldShowNotification(NotificationType.WARNING, prefs));
    assertTrue(NotificationPanel.shouldShowNotification(NotificationType.ERROR, prefs));

    assertTrue(NotificationPanel.shouldShowNotification(NotificationType.INFORMATION, null));
  }
}
