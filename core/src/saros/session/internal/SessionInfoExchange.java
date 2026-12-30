package saros.session.internal;

import saros.annotations.Component;
import saros.communication.InfoManager;
import saros.repackaged.picocontainer.Startable;
import saros.session.ISarosSession;
import saros.session.ISessionListener;
import saros.session.User;

/**
 * Registers remote session participants with {@link InfoManager} so local metadata (such as custom
 * {@code color_hex} values) is exchanged even with participants who are not on the local XMPP
 * roster.
 */
@Component(module = "core")
public class SessionInfoExchange implements Startable {

  private final ISarosSession session;
  private final InfoManager infoManager;

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userJoined(User user) {
          if (user != null && !user.isLocal()) {
            infoManager.registerSessionPeer(user.getJID());
          }
        }

        @Override
        public void userLeft(User user) {
          if (user != null && !user.isLocal()) {
            infoManager.unregisterSessionPeer(user.getJID());
          }
        }
      };

  public SessionInfoExchange(ISarosSession session, InfoManager infoManager) {
    this.session = session;
    this.infoManager = infoManager;
  }

  @Override
  public void start() {
    session.addListener(sessionListener);
    for (User remoteUser : session.getRemoteUsers()) {
      if (remoteUser != null && !remoteUser.isLocal()) {
        infoManager.registerSessionPeer(remoteUser.getJID());
      }
    }
  }

  @Override
  public void stop() {
    session.removeListener(sessionListener);
    infoManager.clearSessionPeers();
  }
}
