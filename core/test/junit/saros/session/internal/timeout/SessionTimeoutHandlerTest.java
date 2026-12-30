package saros.session.internal.timeout;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.jivesoftware.smack.PacketListener;
import org.jivesoftware.smack.filter.PacketFilter;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.Packet;
import org.jivesoftware.smack.packet.PacketExtension;
import org.jivesoftware.smack.packet.Presence;
import org.junit.Test;
import saros.communication.extensions.PingExtension;
import saros.communication.extensions.PongExtension;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.session.internal.ActivitySequencer;

public class SessionTimeoutHandlerTest {

  private static final String SESSION_ID = "timeout-test-session";

  private static class ListenerEntry {
    final PacketListener listener;
    final PacketFilter filter;

    ListenerEntry(PacketListener listener, PacketFilter filter) {
      this.listener = listener;
      this.filter = filter;
    }
  }

  private static class TestReceiver {
    final List<ListenerEntry> entries = new CopyOnWriteArrayList<>();
    final IReceiver mock;

    TestReceiver() {
      mock = EasyMock.createNiceMock(IReceiver.class);
      mock.addPacketListener(EasyMock.anyObject(), EasyMock.anyObject());
      EasyMock.expectLastCall()
          .andAnswer(
              () -> {
                PacketListener listener = (PacketListener) EasyMock.getCurrentArguments()[0];
                PacketFilter filter = (PacketFilter) EasyMock.getCurrentArguments()[1];
                entries.add(new ListenerEntry(listener, filter));
                return null;
              })
          .anyTimes();
      mock.removePacketListener(EasyMock.anyObject());
      EasyMock.expectLastCall()
          .andAnswer(
              () -> {
                PacketListener listener = (PacketListener) EasyMock.getCurrentArguments()[0];
                entries.removeIf(e -> e.listener == listener);
                return null;
              })
          .anyTimes();
      EasyMock.replay(mock);
    }

    void dispatch(Packet packet) {
      for (ListenerEntry entry : entries) {
        if (entry.filter == null || entry.filter.accept(packet)) {
          entry.listener.processPacket(packet);
        }
      }
    }
  }

  private static Presence presence(Presence.Type type, String from) {
    Presence p = new Presence(type);
    p.setFrom(from);
    return p;
  }

  private static Message pingFrom(JID from) {
    Message msg = new Message();
    msg.setFrom(from.getRAW());
    msg.addExtension(PingExtension.PROVIDER.create(new PingExtension(SESSION_ID)));
    return msg;
  }

  private static Message pongFrom(JID from) {
    Message msg = new Message();
    msg.setFrom(from.getRAW());
    msg.addExtension(PongExtension.PROVIDER.create(new PongExtension(SESSION_ID)));
    return msg;
  }

  @Test
  public void testDefaultTimeoutConstantsUpdated() {
    assertEquals(60_000L, SessionTimeoutHandler.PING_PONG_TIMEOUT);
    assertEquals(10_000L, SessionTimeoutHandler.PING_PONG_UPDATE_DELAY);
    assertEquals(2_000L, SessionTimeoutHandler.PRESENCE_OFFLINE_GRACE_MS);
  }

  @Test
  public void testClientStopsSessionOnExactHostPresenceUnavailableAndIgnoresOtherResources()
      throws InterruptedException {
    JID hostJid = new JID("host@example.com/Saros");
    JID hostMobileJid = new JID("host@example.com/Mobile");
    JID otherJid = new JID("other@example.com/Saros");
    User host = new User(hostJid, true, false, null);

    CountDownLatch stopped = new CountDownLatch(1);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(false);
    EasyMock.expect(session.getHost()).andStubReturn(host);
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    sessionManager.stopSession(SessionEndReason.CONNECTION_LOST);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              stopped.countDown();
              return null;
            })
        .once();
    EasyMock.replay(sessionManager);

    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    EasyMock.replay(transmitter);
    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ClientSessionTimeoutHandler handler =
        new ClientSessionTimeoutHandler(
            session, sessionManager, sequencer, transmitter, receiver.mock, 5_000L, 400L, 150L);
    handler.start();
    try {
      // Secondary resource and non-host JIDs must be ignored
      receiver.dispatch(presence(Presence.Type.unavailable, hostMobileJid.getRAW()));
      receiver.dispatch(presence(Presence.Type.unavailable, otherJid.getRAW()));
      Thread.sleep(300L);
      assertEquals(1, stopped.getCount());

      // Exact host full JID triggers quick disconnect after grace period
      receiver.dispatch(presence(Presence.Type.unavailable, hostJid.getRAW()));
      assertTrue(stopped.await(3, TimeUnit.SECONDS));
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testClientCancelsOfflineDisconnectOnPingDuringGrace() throws InterruptedException {
    JID hostJid = new JID("host@example.com/Saros");
    User host = new User(hostJid, true, false, null);

    CountDownLatch stopped = new CountDownLatch(1);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(false);
    EasyMock.expect(session.getHost()).andStubReturn(host);
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    sessionManager.stopSession(SessionEndReason.CONNECTION_LOST);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              stopped.countDown();
              return null;
            })
        .anyTimes();
    EasyMock.replay(sessionManager);

    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    EasyMock.replay(transmitter);
    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ClientSessionTimeoutHandler handler =
        new ClientSessionTimeoutHandler(
            session, sessionManager, sequencer, transmitter, receiver.mock, 5_000L, 400L, 150L);
    handler.start();
    try {
      receiver.dispatch(presence(Presence.Type.unavailable, hostJid.getRAW()));
      Thread.sleep(30L);
      receiver.dispatch(pingFrom(hostJid));
      Thread.sleep(300L);
      assertEquals(1, stopped.getCount());
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testClientCancelsOfflineDisconnectOnAvailableDuringGrace()
      throws InterruptedException {
    JID hostJid = new JID("host@example.com/Saros");
    User host = new User(hostJid, true, false, null);

    CountDownLatch stopped = new CountDownLatch(1);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(false);
    EasyMock.expect(session.getHost()).andStubReturn(host);
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    sessionManager.stopSession(SessionEndReason.CONNECTION_LOST);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              stopped.countDown();
              return null;
            })
        .anyTimes();
    EasyMock.replay(sessionManager);

    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    EasyMock.replay(transmitter);
    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ClientSessionTimeoutHandler handler =
        new ClientSessionTimeoutHandler(
            session, sessionManager, sequencer, transmitter, receiver.mock, 5_000L, 400L, 150L);
    handler.start();
    try {
      receiver.dispatch(presence(Presence.Type.unavailable, hostJid.getRAW()));
      Thread.sleep(30L);
      receiver.dispatch(presence(Presence.Type.available, hostJid.getRAW()));
      Thread.sleep(300L);
      assertEquals(1, stopped.getCount());
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testServerRemovesGuestOnExactPresenceUnavailableAndIgnoresOtherResource()
      throws InterruptedException {
    JID guestJid = new JID("guest@example.com/Saros");
    JID guestMobileJid = new JID("guest@example.com/Mobile");
    User guest = new User(guestJid, false, false, null);
    guest.setInSession(true);

    CountDownLatch removed = new CountDownLatch(1);
    Capture<ISessionListener> listenerCapture = EasyMock.newCapture();
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    session.addListener(EasyMock.capture(listenerCapture));
    EasyMock.expectLastCall().once();
    EasyMock.expect(session.getUser(guestJid)).andStubReturn(guest);
    session.removeUser(guest);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              removed.countDown();
              return null;
            })
        .once();
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    EasyMock.replay(sessionManager);
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    EasyMock.replay(transmitter);
    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ServerSessionTimeoutHandler handler =
        new ServerSessionTimeoutHandler(
            session, sessionManager, sequencer, transmitter, receiver.mock, 5_000L, 400L, 150L);
    handler.start();
    try {
      listenerCapture.getValue().userJoined(guest);

      // Different resource must be ignored
      receiver.dispatch(presence(Presence.Type.unavailable, guestMobileJid.getRAW()));
      Thread.sleep(300L);
      assertEquals(1, removed.getCount());

      // Exact guest full JID triggers removal shortly after grace expires
      receiver.dispatch(presence(Presence.Type.unavailable, guestJid.getRAW()));
      assertTrue(removed.await(3, TimeUnit.SECONDS));
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testServerCancelsOfflineRemovalOnPongAndAvailableDuringGrace()
      throws InterruptedException {
    JID guestJid = new JID("guest@example.com/Saros");
    User guest = new User(guestJid, false, false, null);
    guest.setInSession(true);

    CountDownLatch removed = new CountDownLatch(1);
    Capture<ISessionListener> listenerCapture = EasyMock.newCapture();
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    session.addListener(EasyMock.capture(listenerCapture));
    EasyMock.expectLastCall().once();
    EasyMock.expect(session.getUser(guestJid)).andStubReturn(guest);
    session.removeUser(guest);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              removed.countDown();
              return null;
            })
        .anyTimes();
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    EasyMock.replay(sessionManager);
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    EasyMock.replay(transmitter);
    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ServerSessionTimeoutHandler handler =
        new ServerSessionTimeoutHandler(
            session, sessionManager, sequencer, transmitter, receiver.mock, 5_000L, 400L, 150L);
    handler.start();
    try {
      listenerCapture.getValue().userJoined(guest);

      // Pong cancels pending offline removal
      receiver.dispatch(presence(Presence.Type.unavailable, guestJid.getRAW()));
      Thread.sleep(30L);
      receiver.dispatch(pongFrom(guestJid));
      Thread.sleep(300L);
      assertEquals(1, removed.getCount());

      // Available presence cancels pending offline removal
      receiver.dispatch(presence(Presence.Type.unavailable, guestJid.getRAW()));
      Thread.sleep(30L);
      receiver.dispatch(presence(Presence.Type.available, guestJid.getRAW()));
      Thread.sleep(300L);
      assertEquals(1, removed.getCount());
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testServerSendsPingPromptlyAfterUserJoined() throws Exception {
    JID guestJid = new JID("guest@example.com/Saros");
    User guest = new User(guestJid, false, false, null);
    guest.setInSession(true);

    CountDownLatch pingSent = new CountDownLatch(1);
    Capture<ISessionListener> listenerCapture = EasyMock.newCapture();
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    session.addListener(EasyMock.capture(listenerCapture));
    EasyMock.expectLastCall().once();
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    EasyMock.replay(sessionManager);

    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    transmitter.send(
        EasyMock.eq(ISarosSession.SESSION_CONNECTION_ID),
        EasyMock.eq(guestJid),
        EasyMock.anyObject(PacketExtension.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              pingSent.countDown();
              return null;
            })
        .anyTimes();
    EasyMock.replay(transmitter);

    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ServerSessionTimeoutHandler handler =
        new ServerSessionTimeoutHandler(
            session,
            sessionManager,
            sequencer,
            transmitter,
            receiver.mock,
            60_000L,
            10_000L,
            2_000L);
    handler.start();
    try {
      Thread.sleep(100L);
      listenerCapture.getValue().userJoined(guest);
      assertTrue(
          "Expected initial ping shortly after userJoined", pingSent.await(2, TimeUnit.SECONDS));
    } finally {
      handler.stop();
    }
  }

  @Test
  public void testServerBlockingPingForOneUserDoesNotStarveOtherUser() throws Exception {
    JID userAJid = new JID("alice@example.com/Saros");
    JID userBJid = new JID("bob@example.com/Saros");
    User userA = new User(userAJid, false, false, null);
    userA.setInSession(true);
    User userB = new User(userBJid, false, false, null);
    userB.setInSession(true);

    CountDownLatch userAStarted = new CountDownLatch(1);
    CountDownLatch releaseUserA = new CountDownLatch(1);
    CountDownLatch userBPinged = new CountDownLatch(1);
    AtomicBoolean userBSeenWhileABlocked = new AtomicBoolean(false);

    Capture<ISessionListener> listenerCapture = EasyMock.newCapture();
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    session.addListener(EasyMock.capture(listenerCapture));
    EasyMock.expectLastCall().once();
    EasyMock.replay(session);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    EasyMock.replay(sessionManager);

    ITransmitter transmitter =
        new ITransmitter() {
          @Override
          public void sendPacket(Packet packet) {
            // NOP
          }

          @Override
          public void sendPacketExtension(JID jid, PacketExtension extension) {
            // NOP
          }

          @Override
          public void send(JID recipient, PacketExtension extension) {
            // NOP
          }

          @Override
          public void send(String connectionID, JID target, PacketExtension extension) {
            if (!ISarosSession.SESSION_CONNECTION_ID.equals(connectionID)) {
              return;
            }
            if (userAJid.strictlyEquals(target)) {
              userAStarted.countDown();
              try {
                releaseUserA.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            } else if (userBJid.strictlyEquals(target)) {
              if (releaseUserA.getCount() > 0) {
                userBSeenWhileABlocked.set(true);
              }
              userBPinged.countDown();
            }
          }
        };

    TestReceiver receiver = new TestReceiver();
    ActivitySequencer sequencer = new ActivitySequencer(session, transmitter, receiver.mock, null);

    ServerSessionTimeoutHandler handler =
        new ServerSessionTimeoutHandler(
            session,
            sessionManager,
            sequencer,
            transmitter,
            receiver.mock,
            60_000L,
            10_000L,
            2_000L);
    handler.start();
    try {
      listenerCapture.getValue().userJoined(userA);
      assertTrue("Expected ping attempt for user A", userAStarted.await(2, TimeUnit.SECONDS));

      listenerCapture.getValue().userJoined(userB);
      assertTrue(
          "Expected ping for user B while user A ping is blocked",
          userBPinged.await(2, TimeUnit.SECONDS));
      assertTrue(userBSeenWhileABlocked.get());
    } finally {
      releaseUserA.countDown();
      handler.stop();
    }
  }
}
