package saros.lsp.session;

import saros.activities.ProgressActivity;
import saros.monitoring.remote.IRemoteProgressIndicator;
import saros.monitoring.remote.IRemoteProgressIndicatorFactory;
import saros.monitoring.remote.RemoteProgressManager;
import saros.session.User;

/** No-op {@link IRemoteProgressIndicatorFactory} for headless Language Server operation. */
public class LspRemoteProgressIndicatorFactory implements IRemoteProgressIndicatorFactory {

  @Override
  public IRemoteProgressIndicator create(
      RemoteProgressManager remoteProgressManager, String remoteProgressID, User remoteUser) {
    return new IRemoteProgressIndicator() {
      @Override
      public String getRemoteProgressID() {
        return remoteProgressID;
      }

      @Override
      public User getRemoteUser() {
        return remoteUser;
      }

      @Override
      public void start() {}

      @Override
      public void stop() {}

      @Override
      public void handleProgress(ProgressActivity activity) {}
    };
  }
}
