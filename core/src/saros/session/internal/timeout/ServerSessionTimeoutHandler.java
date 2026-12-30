package saros.session.internal.timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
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
import saros.session.ISessionListener;
import saros.session.User;
import saros.session.internal.ActivitySequencer;
import saros.util.NamedThreadFactory;
import saros.util.ThreadUtils;

/** Component for detecting network errors on the server side of a session. */
public final class ServerSessionTimeoutHandler extends SessionTimeoutHandler {

  private static final Logger log = Logger.getLogger(ServerSessionTimeoutHandler.class);

  private Thread workerThread;

  private volatile ExecutorService pingExecutor;

  private final Set<JID> inFlightPings = ConcurrentHashMap.newKeySet();

  private boolean shutdown;

  private boolean userAdded;

  private static final ThreadFactory PING_THREAD_FACTORY = createDaemonPingThreadFactory();

  private static ThreadFactory createDaemonPingThreadFactory() {
    final NamedThreadFactory delegate = new NamedThreadFactory("server-ping-sender-", true);
    return new ThreadFactory() {
      @Override
      public Thread newThread(Runnable r) {
        Thread thread = delegate.newThread(r);
        thread.setDaemon(true);
        return thread;
      }
    };
  }

  /** List containing the current users of the session including their last pong response time. */
  private final List<UserPongStatus> currentUsers = new ArrayList<UserPongStatus>();

  private static class UserPongStatus {

    private final User user;
    private volatile long lastPongReceivedTime;
    private volatile long offlineDetectedAt;

    private UserPongStatus(User user) {
      this.user = user;
      this.lastPongReceivedTime = System.currentTimeMillis();
    }
  }

  private static class TimedOutUser {
    private final User user;
    private final String reason;

    private TimedOutUser(User user, String reason) {
      this.user = user;
      this.reason = reason;
    }
  }

  private final PacketListener pongPacketListener =
      new PacketListener() {

        @Override
        public void processPacket(Packet packet) {
          String fromRaw = packet.getFrom();
          if (fromRaw == null || fromRaw.isEmpty()) return;

          JID jid = new JID(fromRaw);
          synchronized (ServerSessionTimeoutHandler.this) {
            for (UserPongStatus status : currentUsers) {
              if (status.user.getJID().strictlyEquals(jid)) {
                status.lastPongReceivedTime = System.currentTimeMillis();
                status.offlineDetectedAt = 0L;
              }
            }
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

          JID from = new JID(fromRaw);
          Presence presence = (Presence) packet;
          synchronized (ServerSessionTimeoutHandler.this) {
            for (UserPongStatus status : currentUsers) {
              if (status.user.getJID().strictlyEquals(from)) {
                if (presence.getType() == Presence.Type.unavailable) {
                  if (status.offlineDetectedAt == 0L) {
                    status.offlineDetectedAt = System.currentTimeMillis();
                    ServerSessionTimeoutHandler.this.notifyAll();
                  }
                } else if (presence.isAvailable()) {
                  status.offlineDetectedAt = 0L;
                }
              }
            }
          }
        }
      };

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userJoined(User user) {
          synchronized (ServerSessionTimeoutHandler.this) {
            if (!user.isLocal()) {
              currentUsers.add(new UserPongStatus(user));
              userAdded = true;
              ServerSessionTimeoutHandler.this.notifyAll();
            }
          }
        }
      };

  private final Runnable serverSessionTimeoutWatchdog =
      new Runnable() {

        @Override
        public void run() {
          while (true) {

            removeInactiveUsers();

            handleTimedOutOrOfflineUsers(getTimedOutOrOfflineUsers(System.currentTimeMillis()));

            final long pingUserStartTime = System.currentTimeMillis();

            final List<User> usersToPing = getCurrentUsers();

            for (final User user : usersToPing) {
              final ExecutorService executor;
              synchronized (ServerSessionTimeoutHandler.this) {
                if (shutdown || pingExecutor == null) return;
                executor = pingExecutor;
              }

              final JID userJid = user.getJID();
              if (!inFlightPings.add(userJid)) continue;

              try {
                executor.execute(
                    ThreadUtils.wrapSafe(
                        log,
                        () -> {
                          try {
                            transmitter.send(
                                ISarosSession.SESSION_CONNECTION_ID,
                                userJid,
                                PingExtension.PROVIDER.create(new PingExtension(currentSessionID)));
                          } catch (IOException e) {
                            removeUsers(Collections.singletonList(user));

                            boolean isShutdown;
                            synchronized (ServerSessionTimeoutHandler.this) {
                              isShutdown = shutdown;
                            }

                            if (!user.isInSession() || isShutdown) return;

                            log.error("failed to send ping to: " + user, e);
                            handleNetworkError(userJid, "tx");
                          } finally {
                            inFlightPings.remove(userJid);
                          }
                        }));
              } catch (RejectedExecutionException e) {
                inFlightPings.remove(userJid);
              }
            }

            long pingUserDurationTime = System.currentTimeMillis() - pingUserStartTime;

            handleTimedOutOrOfflineUsers(getTimedOutOrOfflineUsers(System.currentTimeMillis()));

            if (pingUserDurationTime > pingPongUpdateDelay) continue;

            synchronized (ServerSessionTimeoutHandler.this) {
              if (shutdown) return;
              if (userAdded) continue;

              long waitDelay = computeWaitDelay(System.currentTimeMillis());

              try {
                ServerSessionTimeoutHandler.this.wait(waitDelay);
              } catch (InterruptedException e) {
                if (!shutdown) log.error("watchdog shutdown prematurely", e);

                return;
              }
            }
          }
        }
      };

  public ServerSessionTimeoutHandler(
      ISarosSession session,
      ISarosSessionManager sessionManager,
      ActivitySequencer sequencer,
      ITransmitter transmitter,
      IReceiver receiver) {
    super(session, sessionManager, sequencer, transmitter, receiver);
  }

  ServerSessionTimeoutHandler(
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

    if (!session.isHost())
      throw new IllegalStateException("component cannot be started in client mode");

    super.start();

    synchronized (this) {
      shutdown = false;
      userAdded = false;
      inFlightPings.clear();
      pingExecutor = Executors.newCachedThreadPool(PING_THREAD_FACTORY);
    }

    receiver.addPacketListener(
        pongPacketListener, PongExtension.PROVIDER.getPacketFilter(currentSessionID));
    receiver.addPacketListener(presencePacketListener, new PacketTypeFilter(Presence.class));

    session.addListener(sessionListener);

    workerThread =
        ThreadUtils.runSafeAsync("server-network-watchdog", log, serverSessionTimeoutWatchdog);
  }

  @Override
  public void stop() {
    super.stop();

    receiver.removePacketListener(pongPacketListener);
    receiver.removePacketListener(presencePacketListener);

    session.removeListener(sessionListener);

    ExecutorService executorToStop;
    synchronized (this) {
      shutdown = true;
      executorToStop = pingExecutor;
      pingExecutor = null;
      inFlightPings.clear();
      notifyAll();
    }

    if (executorToStop != null) {
      executorToStop.shutdownNow();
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

  private void handleTimedOutOrOfflineUsers(final List<TimedOutUser> usersToRemove) {
    for (TimedOutUser timedOut : usersToRemove) {
      if ("presence-offline".equals(timedOut.reason)) {
        log.error(
            "user "
                + timedOut.user
                + " went offline, reached presence grace period = "
                + presenceOfflineGraceMs);
      } else {
        log.error(
            "no pong received from user "
                + timedOut.user
                + ", reached timeout = "
                + pingPongTimeout);
      }
      handleNetworkError(timedOut.user.getJID(), timedOut.reason);
    }
  }

  private synchronized List<TimedOutUser> getTimedOutOrOfflineUsers(final long currentTime) {
    List<TimedOutUser> users = new ArrayList<TimedOutUser>();

    for (Iterator<UserPongStatus> it = currentUsers.iterator(); it.hasNext(); ) {

      UserPongStatus status = it.next();

      if (status.offlineDetectedAt > 0L
          && (currentTime - status.offlineDetectedAt) >= presenceOfflineGraceMs) {
        users.add(new TimedOutUser(status.user, "presence-offline"));
        it.remove();
      } else if (currentTime - status.lastPongReceivedTime > pingPongTimeout) {
        users.add(new TimedOutUser(status.user, "rx"));
        it.remove();
      }
    }

    return users;
  }

  private synchronized long computeWaitDelay(final long now) {
    long waitDelay = pingPongUpdateDelay;
    for (UserPongStatus status : currentUsers) {
      long offlineAt = status.offlineDetectedAt;
      if (offlineAt > 0L) {
        long remaining = presenceOfflineGraceMs - (now - offlineAt);
        waitDelay = Math.min(waitDelay, Math.max(1L, remaining));
      }
    }
    return waitDelay;
  }

  /**
   * Returns all users that are currently marked as <tt>inSession</tt> from the {@link
   * #currentUsers} list.
   */
  private synchronized List<User> getCurrentUsers() {
    userAdded = false;
    List<User> users = new ArrayList<User>();

    for (Iterator<UserPongStatus> it = currentUsers.iterator(); it.hasNext(); ) {

      UserPongStatus status = it.next();

      if (status.user.isInSession()) users.add(status.user);
    }

    return users;
  }

  /**
   * Removes the all users from the {@link #currentUsers} list that are no longer marked as
   * <tt>inSession</tt>.
   */
  private synchronized void removeInactiveUsers() {
    for (Iterator<UserPongStatus> it = currentUsers.iterator(); it.hasNext(); ) {

      UserPongStatus status = it.next();

      if (!status.user.isInSession()) it.remove();
    }
  }

  /** Removes the given users from the {@link #currentUsers} list. */
  private synchronized void removeUsers(final Collection<User> users) {
    for (User user : users) {
      for (Iterator<UserPongStatus> it = currentUsers.iterator(); it.hasNext(); ) {
        UserPongStatus status = it.next();

        if (status.user == user) {
          it.remove();
          break;
        }
      }
    }
  }
}
