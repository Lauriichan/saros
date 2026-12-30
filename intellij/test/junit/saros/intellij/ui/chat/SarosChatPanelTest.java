package saros.intellij.ui.chat;

import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import org.junit.Test;

public class SarosChatPanelTest {

  @Test
  public void testFormatTimestampRelativeAndDate() {
    Date today = Date.from(LocalDate.now().atTime(10, 20).atZone(ZoneId.systemDefault()).toInstant());
    Date yesterday =
        Date.from(
            LocalDate.now().minusDays(1).atTime(9, 5).atZone(ZoneId.systemDefault()).toInstant());
    Date older =
        Date.from(
            LocalDate.of(2025, 1, 15).atTime(14, 30).atZone(ZoneId.systemDefault()).toInstant());

    assertTrue(SarosChatPanel.formatTimestamp(today).equals("Today 10:20"));
    assertTrue(SarosChatPanel.formatTimestamp(yesterday).equals("Yesterday 09:05"));
    assertTrue(SarosChatPanel.formatTimestamp(older).equals("15.01.2025 14:30"));
  }
}
