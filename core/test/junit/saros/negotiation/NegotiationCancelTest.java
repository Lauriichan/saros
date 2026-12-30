package saros.negotiation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.easymock.EasyMock;
import org.jivesoftware.smack.packet.PacketExtension;
import org.junit.Test;
import saros.exceptions.LocalCancellationException;
import saros.exceptions.SarosCancellationException;
import saros.monitoring.NullProgressMonitor;
import saros.negotiation.Negotiation.Status;
import saros.negotiation.NegotiationTools.CancelOption;
import saros.negotiation.hooks.SessionNegotiationHookManager;
import saros.net.IConnectionManager;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.PacketCollector;
import saros.net.xmpp.JID;
import saros.session.ISarosSessionManager;

public class NegotiationCancelTest {

  @Test
  public void testLocalCancelOnUnstartedIncomingSessionNegotiationNotifiesPeerOnce() {
    JID peer = new JID("alice@example.com/Saros");
    List<PacketExtension> sent = new ArrayList<>();

    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    transmitter.sendPacketExtension(
        EasyMock.eq(peer), EasyMock.anyObject(PacketExtension.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              sent.add((PacketExtension) EasyMock.getCurrentArguments()[1]);
              return null;
            })
        .anyTimes();
    EasyMock.replay(transmitter);

    PacketCollector collector = EasyMock.createNiceMock(PacketCollector.class);
    EasyMock.replay(collector);

    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.expect(receiver.createCollector(EasyMock.anyObject())).andStubReturn(collector);
    EasyMock.replay(receiver);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    EasyMock.replay(sessionManager);

    IConnectionManager connectionManager = EasyMock.createNiceMock(IConnectionManager.class);
    EasyMock.replay(connectionManager);

    IncomingSessionNegotiation isn =
        new IncomingSessionNegotiation(
            peer,
            "neg-42",
            "sess-1",
            "0.2.0",
            "desc",
            sessionManager,
            new SessionNegotiationHookManager(),
            connectionManager,
            transmitter,
            receiver);

    // Cancel before accept() is ever called -> immediately sends CancelInviteExtension once
    assertTrue(isn.localCancel("Declined", CancelOption.NOTIFY_PEER));
    assertEquals(1, sent.size());
    assertEquals("sncl", sent.get(0).getElementName());
    String xml = sent.get(0).toXML();
    assertTrue(xml.contains("neg-42"));
    assertTrue(xml.contains("Declined"));

    // Repeated localCancel and subsequent accept() must NOT send duplicate cancel packets
    assertFalse(isn.localCancel("Again", CancelOption.NOTIFY_PEER));
    assertEquals(1, sent.size());
    assertEquals(Status.ERROR, isn.accept(new NullProgressMonitor()));
    assertEquals(1, sent.size());
  }

  @Test
  public void testBaseNegotiationLocalCancelNotifiesImmediatelyAndDeduplicatesOnTerminate() {
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(transmitter, receiver);

    AtomicInteger notifyCount = new AtomicInteger();
    Negotiation neg =
        new Negotiation("neg-1", new JID("bob@example.com/Saros"), transmitter, receiver) {
          @Override
          protected void executeCancellation() {
            // NOP
          }

          @Override
          protected void notifyCancellation(SarosCancellationException cancellationCause) {
            notifyCount.incrementAndGet();
          }

          @Override
          protected void notifyTerminated(NegotiationListener listener) {
            // NOP
          }
        };

    // Subclass does NOT call terminate() inside localCancel, yet peer is notified immediately
    assertTrue(neg.localCancel("Stop", CancelOption.NOTIFY_PEER));
    assertEquals(1, notifyCount.get());

    // Calling terminate() afterwards must not send a second notification
    assertEquals(Status.ERROR, neg.terminate(null));
    assertEquals(1, notifyCount.get());
  }

  @Test
  public void testLocalCancelDoNotNotifyPeerSkipsNotification() {
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(transmitter, receiver);

    AtomicInteger notifyCount = new AtomicInteger();
    Negotiation neg =
        new Negotiation("neg-2", new JID("bob@example.com/Saros"), transmitter, receiver) {
          @Override
          protected void executeCancellation() {
            // NOP
          }

          @Override
          protected void notifyCancellation(SarosCancellationException cancellationCause) {
            notifyCount.incrementAndGet();
          }

          @Override
          protected void notifyTerminated(NegotiationListener listener) {
            // NOP
          }
        };

    assertTrue(neg.localCancel(null, CancelOption.DO_NOT_NOTIFY_PEER));
    assertEquals(0, notifyCount.get());
    assertEquals(Status.CANCEL, neg.terminate(null));
    assertEquals(0, notifyCount.get());
  }

  @Test
  public void testTerminateDoesNotHoldMonitorDuringCancelListenerOrPeerNotification() {
    ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
    IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(transmitter, receiver);

    AtomicBoolean lockHeldInCancelListener = new AtomicBoolean(true);
    AtomicBoolean lockHeldInNotify = new AtomicBoolean(true);
    AtomicInteger notifyCount = new AtomicInteger();

    Negotiation neg =
        new Negotiation("neg-3", new JID("bob@example.com/Saros"), transmitter, receiver) {
          @Override
          protected void executeCancellation() {
            // NOP
          }

          @Override
          protected void notifyCancellation(SarosCancellationException cancellationCause) {
            lockHeldInNotify.set(Thread.holdsLock(this));
            notifyCount.incrementAndGet();
          }

          @Override
          protected void notifyTerminated(NegotiationListener listener) {
            // NOP
          }
        };

    neg.addCancelListener((location, message) -> lockHeldInCancelListener.set(Thread.holdsLock(neg)));

    assertEquals(
        Status.ERROR, neg.terminate(new LocalCancellationException("boom", CancelOption.NOTIFY_PEER)));
    assertFalse(lockHeldInCancelListener.get());
    assertFalse(lockHeldInNotify.get());
    assertEquals(1, notifyCount.get());
  }
}
