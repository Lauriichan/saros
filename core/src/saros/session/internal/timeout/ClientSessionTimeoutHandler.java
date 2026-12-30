package saros.session.internal.timeout;

import java.io.IOException;
import org.apache.log4j.Logger;
import org.jivesoftware.smack.PacketListener;
import org.jivesoftware.smack.filter.PacketTypeFilter;
import org.jivesoftware.smack.packet.Packet;
import org.jivesoftware.smack.packet.Presence;
import saros.communication.extensions.PingExtension;
import saros.communication.extensions.PongExtension;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;
import saros.session.internal.ActivitySequencer;
import saros.util.ThreadUtils;

/** Component for detecting network errors on the client side of a session. */
public final class ClientSessionTimeoutHandler extends SessionTimeoutHandler {

  private static final Logger log = Logger.getLogger(ClientSessionTimeoutHandler.class);

  private boolean shutdown;

  private boolean pingReceived;

  private long lastPingReceived;

  private long hostOfflineDetectedAt;

  private Thread workerThread;

  private final PacketListener pingPacketListener =
      new PacketListener() {

        @Override
        public void processPacket(Packet packet) {
          synchronized (ClientSessionTimeoutHandler.this) {
            lastPingReceived = System.currentTimeMillis();
            hostOfflineDetectedAt = 0L;
            pingReceived = true;
            ClientSessionTimeoutHandler.this.notifyAll();
          }
        }
      };

  private final PacketListener presencePacketListener =
      new PacketListener() {

        @Override
        public void processPacket(Packet packet) {
          if (!(packet instanceof Presence)) return;
          String fromRaw = packet.getFrom();
          if (fromRaw == null || fromRaw.isEmpty()) return;

          User host = session.getHost();
          if (host == null) return;

          JID from = new JID(fromRaw);
          if (!from.strictlyEquals(host.getJID())) return;

          Presence presence = (Presence) packet;
          synchronized (ClientSessionTimeoutHandler.this) {
            if (presence.getType() == Presence.Type.unavailable) {
              if (hostOfflineDetectedAt == 0L) {
                hostOfflineDetectedAt = System.currentTimeMillis();
                ClientSessionTimeoutHandler.this.notifyAll();
              }
            } else if (presence.isAvailable()) {
              hostOfflineDetectedAt = 0L;
            }
          }
        }
      };

  private final Runnable clientSessionTimeoutWatchdog =
      new Runnable() {

        @Override
        public void run() {
          while (true) {

            boolean abort = false;
            String abortReason = null;

            synchronized (ClientSessionTimeoutHandler.this) {
              while (!pingReceived && !shutdown) {
                long waitMs = pingPongUpdateDelay;
                if (hostOfflineDetectedAt > 0L) {
                  long elapsed = System.currentTimeMillis() - hostOfflineDetectedAt;
                  if (elapsed >= presenceOfflineGraceMs) {
                    abort = true;
                    abortReason = "presence-offline";
                    break;
                  }
                  waitMs = Math.min(pingPongUpdateDelay, Math.max(1L, presenceOfflineGraceMs - elapsed));
                }

                try {
                  ClientSessionTimeoutHandler.this.wait(waitMs);
                } catch (InterruptedException e) {
                  if (!shutdown) log.error("watchdog shutdown prematurely", e);

                  return;
                }

                if ((System.currentTimeMillis() - lastPingReceived) > pingPongTimeout) {
                  abort = true;
                  abortReason = "rx";
                  break;
                }
              }

              if (shutdown) return;

              pingReceived = false;
            }

            if (abort) {
              if ("presence-offline".equals(abortReason)) {
                log.error(
                    "host went offline, reached presence grace period = " + presenceOfflineGraceMs);
              } else {
                log.error("no ping received, reached timeout = " + pingPongTimeout);
              }
              handleNetworkError(session.getHost().getJID(), abortReason);
              return;
            }

            try {
              transmitter.send(
                  ISarosSession.SESSION_CONNECTION_ID,
                  session.getHost().getJID(),
                  PongExtension.PROVIDER.create(new PongExtension(currentSessionID)));
            } catch (IOException e) {
              log.error("failed to send pong", e);
              handleNetworkError(session.getHost().getJID(), "tx");
            }
          }
        }
      };

  public ClientSessionTimeoutHandler(
      ISarosSession session,
      ISarosSessionManager sessionManager,
      ActivitySequencer sequencer,
      ITransmitter transmitter,
      IReceiver receiver) {
    super(session, sessionManager, sequencer, transmitter, receiver);
  }

  ClientSessionTimeoutHandler(
      ISarosSession session,
      ISarosSessionManager sessionManager,
      ActivitySequencer sequencer,
      ITransmitter transmitter,
      IReceiver receiver,
      long pingPongTimeout,
      long pingPongUpdateDelay,
      long presenceOfflineGraceMs) {
    super(
        session,
        sessionManager,
        sequencer,
        transmitter,
        receiver,
        pingPongTimeout,
        pingPongUpdateDelay,
        presenceOfflineGraceMs);
  }

  @Override
  public void start() {

    if (session.isHost())
      throw new IllegalStateException("component cannot be started in host mode");

    super.start();

    synchronized (this) {
      lastPingReceived = System.currentTimeMillis();
      hostOfflineDetectedAt = 0L;
      pingReceived = false;
      shutdown = false;
    }

    receiver.addPacketListener(
        pingPacketListener, PingExtension.PROVIDER.getPacketFilter(currentSessionID));
    receiver.addPacketListener(presencePacketListener, new PacketTypeFilter(Presence.class));

    workerThread =
        ThreadUtils.runSafeAsync("client-network-watchdog", log, clientSessionTimeoutWatchdog);
  }

  @Override
  public void stop() {
    super.stop();

    receiver.removePacketListener(pingPacketListener);
    receiver.removePacketListener(presencePacketListener);

    synchronized (this) {
      shutdown = true;
      notifyAll();
    }

    if (workerThread == null) return;

    try {
      workerThread.join(TIMEOUT);
    } catch (InterruptedException e) {
      log.warn("interrupted while waiting for " + workerThread.getName() + " thread to terminate");

      Thread.currentThread().interrupt();
    }

    if (workerThread.isAlive()) log.error(workerThread.getName() + " thread is still running");
  }
}
