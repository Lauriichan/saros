package saros.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.jivesoftware.smack.packet.PacketExtension;
import org.junit.Test;
import saros.communication.connection.ConnectionHandler;
import saros.communication.extensions.LeaveSessionExtension;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.context.IContainerContext;
import saros.negotiation.NegotiationTools.CancelOption;
import saros.negotiation.StubResourceNegotiation;
import saros.net.IConnectionManager;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;
import saros.preferences.PreferenceStore;
import saros.repackaged.picocontainer.MutablePicoContainer;
import saros.session.internal.ActivityHandler;
import saros.session.internal.ActivitySequencer;
import saros.session.internal.ChangeColorManager;
import saros.session.internal.PermissionManager;
import saros.session.internal.SarosSession;
import saros.session.internal.UserInformationHandler;
import saros.synchronize.StopManager;
import saros.synchronize.UISynchronizer;

public class SessionStopCleanupTest {

  private static final String SESSION_ID = "stop-cleanup-session";
  private static final JID HOST_JID = new JID("host@example.com/Saros");
  private static final JID CLIENT_JID = new JID("client@example.com/Saros");
  private static final JID BOB_SAROS = new JID("bob@example.com/Saros");
  private static final JID BOB_OTHER = new JID("bob@example.com/Other");

  private static IContainerContext createContainerContext(
      ITransmitter transmitter, IConnectionManager connectionManager, boolean syncExecInline) {
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    UISynchronizer synchronizer = EasyMock.createNiceMock(UISynchronizer.class);
    if (syncExecInline) {
      synchronizer.syncExec(EasyMock.anyObject(Runnable.class));
      EasyMock.expectLastCall()
          .andAnswer(
              () -> {
                ((Runnable) EasyMock.getCurrentArguments()[0]).run();
                return null;
              })
          .anyTimes();
    }
    ISarosSessionContextFactory factory = EasyMock.createNiceMock(ISarosSessionContextFactory.class);
    ISarosSession dummySession = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(dummySession.getID()).andStubReturn(SESSION_ID);
    IActivityHandlerCallback dummyCallback = EasyMock.createNiceMock(IActivityHandlerCallback.class);

    EasyMock.replay(receiver, synchronizer, factory, dummySession, dummyCallback);

    ConcurrentDocumentClient cdc = new ConcurrentDocumentClient(dummySession);
    ActivityHandler activityHandler =
        new ActivityHandler(dummySession, dummyCallback, null, cdc, synchronizer);
    StopManager stopManager = new StopManager(dummySession);
    ChangeColorManager changeColorManager = new ChangeColorManager(null, null);
    PermissionManager permissionManager = new PermissionManager(null, synchronizer);
    ActivitySequencer sequencer = new ActivitySequencer(dummySession, transmitter, receiver, null);
    UserInformationHandler userInformationHandler =
        new UserInformationHandler(dummySession, transmitter, receiver);

    Map<Class<?>, Object> components = new HashMap<>();
    components.put(UISynchronizer.class, synchronizer);
    components.put(ITransmitter.class, transmitter);
    components.put(IConnectionManager.class, connectionManager);
    components.put(ConcurrentDocumentClient.class, cdc);
    components.put(ActivityHandler.class, activityHandler);
    components.put(StopManager.class, stopManager);
    components.put(ChangeColorManager.class, changeColorManager);
    components.put(PermissionManager.class, permissionManager);
    components.put(ActivitySequencer.class, sequencer);
    components.put(UserInformationHandler.class, userInformationHandler);

    MutablePicoContainer container = EasyMock.createNiceMock(MutablePicoContainer.class);
    EasyMock.expect(container.getComponent(EasyMock.anyObject(Class.class)))
        .andStubAnswer(() -> components.get(EasyMock.getCurrentArguments()[0]));

    IContainerContext context = EasyMock.createNiceMock(IContainerContext.class);
    EasyMock.expect(context.createChildContainer()).andStubReturn(container);
    EasyMock.expect(context.getComponent(ISarosSessionContextFactory.class)).andStubReturn(factory);

    EasyMock.replay(container, context);
    return context;
  }

  private static SarosSession createStartedClientSession(
      ITransmitter transmitter, IConnectionManager connectionManager) {
    IContainerContext context = createContainerContext(transmitter, connectionManager, false);
    SarosSession session =
        new SarosSession(
            SESSION_ID, CLIENT_JID, HOST_JID, new PreferenceStore(), new PreferenceStore(), context);
    session.start();
    return session;
  }

  private static SarosSessionManager newManager(JID localJid, IContainerContext context)
      throws Exception {
    XMPPConnectionService connectionService = new XMPPConnectionService(null, null);
    setField(connectionService, "localJID", localJid);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(connectionManager, transmitter, receiver);
    ConnectionHandler connectionHandler =
        new ConnectionHandler(connectionService, connectionManager, null);
    return new SarosSessionManager(context, null, null, connectionHandler, transmitter, receiver);
  }

  private static ISarosSession dummySession() {
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn(SESSION_ID);
    EasyMock.replay(session);
    return session;
  }

  private static void setField(Object target, String name, Object value) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    field.set(target, value);
  }

  private static Object getField(Object target, String name) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  @Test
  public void testSarosSessionStopConnectionLostFallsBackToPacketExtension() throws Exception {
    ITransmitter transmitter = EasyMock.createMock(ITransmitter.class);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    Capture<PacketExtension> sentExtension = EasyMock.newCapture();

    transmitter.send(
        EasyMock.eq(ISarosSession.SESSION_CONNECTION_ID),
        EasyMock.eq(HOST_JID),
        EasyMock.anyObject(PacketExtension.class));
    EasyMock.expectLastCall().andThrow(new IOException("direct stream lost")).once();
    transmitter.sendPacketExtension(EasyMock.eq(HOST_JID), EasyMock.capture(sentExtension));
    EasyMock.expectLastCall().once();
    EasyMock.replay(transmitter, connectionManager);

    SarosSession session = createStartedClientSession(transmitter, connectionManager);
    session.stop(SessionEndReason.CONNECTION_LOST);

    EasyMock.verify(transmitter);
    PacketExtension fallback = sentExtension.getValue();
    assertNotNull(fallback);
    assertEquals(LeaveSessionExtension.PROVIDER.getElementName(), fallback.getElementName());
    assertEquals(LeaveSessionExtension.PROVIDER.getNamespace(), fallback.getNamespace());
    assertEquals(SESSION_ID, LeaveSessionExtension.PROVIDER.getPayload(fallback).getSessionID());
  }

  @Test
  public void testSarosSessionStopHostLeftDoesNotNotify() {
    ITransmitter transmitter = EasyMock.createMock(ITransmitter.class);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    EasyMock.replay(transmitter, connectionManager);

    SarosSession session = createStartedClientSession(transmitter, connectionManager);
    session.stop(SessionEndReason.HOST_LEFT);

    EasyMock.verify(transmitter);
  }

  @Test
  public void testSarosSessionStopKickedDoesNotNotify() {
    ITransmitter transmitter = EasyMock.createMock(ITransmitter.class);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    EasyMock.replay(transmitter, connectionManager);

    SarosSession session = createStartedClientSession(transmitter, connectionManager);
    session.stop(SessionEndReason.KICKED);

    EasyMock.verify(transmitter);
  }

  @Test
  public void testSessionManagerStopConnectionLostCancelsWithMessageAndNotify() throws Exception {
    verifyStopSessionCancel(
        SessionEndReason.CONNECTION_LOST, "Connection lost", CancelOption.NOTIFY_PEER);
  }

  @Test
  public void testSessionManagerStopHostLeftCancelsWithoutNotify() throws Exception {
    verifyStopSessionCancel(SessionEndReason.HOST_LEFT, null, CancelOption.DO_NOT_NOTIFY_PEER);
  }

  @Test
  public void testSessionManagerStopKickedCancelsWithoutNotify() throws Exception {
    verifyStopSessionCancel(SessionEndReason.KICKED, null, CancelOption.DO_NOT_NOTIFY_PEER);
  }

  private static void verifyStopSessionCancel(
      SessionEndReason reason, String expectedMsg, CancelOption expectedOption) throws Exception {
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(transmitter, connectionManager, receiver);

    IContainerContext context = createContainerContext(transmitter, connectionManager, false);
    SarosSessionManager manager = newManager(HOST_JID, context);
    manager.startSession(new HashSet<>());

    ResourceNegotiationObservable observable =
        (ResourceNegotiationObservable) getField(manager, "currentResourceNegotiations");
    AtomicReference<StubResourceNegotiation> ref = new AtomicReference<>();
    StubResourceNegotiation negotiation =
        new StubResourceNegotiation(
            "rn-1",
            BOB_SAROS,
            manager,
            dummySession(),
            transmitter,
            receiver,
            () -> observable.remove(ref.get()));
    ref.set(negotiation);
    observable.add(negotiation);

    manager.stopSession(reason);

    assertEquals(1, negotiation.getCancelCount());
    assertEquals(expectedMsg, negotiation.getLastCancelMessage());
    assertEquals(expectedOption, negotiation.getLastCancelOption());
  }

  @Test
  @SuppressWarnings("unchecked")
  public void testSessionManagerUserLeftCancelsOnlyStrictlyMatchingResourceNegotiation()
      throws Exception {
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(transmitter, connectionManager, receiver);

    IContainerContext context = createContainerContext(transmitter, connectionManager, true);
    SarosSessionManager manager = newManager(HOST_JID, context);
    manager.startSession(new HashSet<>());

    SarosSession realSession = (SarosSession) manager.getSession();
    ResourceNegotiationObservable observable =
        (ResourceNegotiationObservable) getField(manager, "currentResourceNegotiations");
    StubResourceNegotiation matching =
        new StubResourceNegotiation(
            "rn-match", BOB_SAROS, manager, realSession, transmitter, receiver, null);
    StubResourceNegotiation otherResource =
        new StubResourceNegotiation(
            "rn-other", BOB_OTHER, manager, realSession, transmitter, receiver, null);
    observable.add(matching);
    observable.add(otherResource);

    User bob = new User(BOB_SAROS, false, false, null);
    bob.setInSession(true);
    ConcurrentHashMap<JID, User> participants =
        (ConcurrentHashMap<JID, User>) getField(realSession, "participants");
    participants.put(BOB_SAROS, bob);

    // Bob is the only remote user, so removeUser dispatches userLeft inline with no network wait
    realSession.removeUser(bob);

    assertEquals(1, matching.getCancelCount());
    assertNull(matching.getLastCancelMessage());
    assertEquals(CancelOption.DO_NOT_NOTIFY_PEER, matching.getLastCancelOption());
    assertEquals(0, otherResource.getCancelCount());

    observable.remove(matching);
    observable.remove(otherResource);
    manager.stopSession(SessionEndReason.HOST_LEFT);
  }
}
