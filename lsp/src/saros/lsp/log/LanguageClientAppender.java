package saros.lsp.log;

import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Level;
import org.apache.log4j.spi.LoggingEvent;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.MessageType;
import org.eclipse.lsp4j.services.LanguageClient;

/** Appender that forwards log events to the connected language client via {@code window/logMessage}. */
public class LanguageClientAppender extends AppenderSkeleton {

  private final LanguageClient client;

  public LanguageClientAppender(LanguageClient client) {
    this.client = client;
  }

  @Override
  public void close() {
    // nothing to close
  }

  @Override
  public boolean requiresLayout() {
    return false;
  }

  @Override
  protected void append(LoggingEvent event) {
    if (client == null || event == null || event.getMessage() == null) {
      return;
    }

    MessageType type;
    switch (event.getLevel().toInt()) {
      case Level.FATAL_INT:
      case Level.ERROR_INT:
        type = MessageType.Error;
        break;
      case Level.WARN_INT:
        type = MessageType.Warning;
        break;
      case Level.INFO_INT:
        type = MessageType.Info;
        break;
      default:
        return;
    }

    MessageParams mp = new MessageParams();
    mp.setType(type);
    mp.setMessage(event.getRenderedMessage());
    try {
      client.logMessage(mp);
    } catch (RuntimeException ignored) {
      // avoid recursive logging failure during shutdown
    }
  }
}
