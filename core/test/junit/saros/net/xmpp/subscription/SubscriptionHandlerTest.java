package saros.net.xmpp.subscription;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.jivesoftware.smack.Connection;
import org.jivesoftware.smack.PacketListener;
import org.jivesoftware.smack.Roster;
import org.jivesoftware.smack.RosterEntry;
import org.jivesoftware.smack.packet.Packet;
import org.jivesoftware.smack.packet.Presence;
import org.jivesoftware.smack.packet.RosterPacket;
import org.junit.Test;
import saros.net.ConnectionState;
import saros.net.xmpp.IConnectionListener;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;

public class SubscriptionHandlerTest {

  @Test
  public void testShouldAutoAcceptSubscription() {
    assertFalse(SubscriptionHandler.shouldAutoAcceptSubscription(null));

    // Pending outgoing subscription -> auto-accept reciprocal subscribe
    RosterEntry pending = EasyMock.createMock(RosterEntry.class);
    EasyMock.expect(pending.getType()).andReturn(RosterPacket.ItemType.none).anyTimes();
    EasyMock.expect(pending.getStatus())
        .andReturn(RosterPacket.ItemStatus.SUBSCRIPTION_PENDING)
        .anyTimes();
    EasyMock.replay(pending);
    assertTrue(SubscriptionHandler.shouldAutoAcceptSubscription(pending));

    // ItemType.to (peer just accepted our request) -> auto-accept reciprocal subscribe
    RosterEntry toEntry = EasyMock.createMock(RosterEntry.class);
    EasyMock.expect(toEntry.getType()).andReturn(RosterPacket.ItemType.to).anyTimes();
    EasyMock.expect(toEntry.getStatus()).andReturn(null).anyTimes();
    EasyMock.replay(toEntry);
    assertTrue(SubscriptionHandler.shouldAutoAcceptSubscription(toEntry));

    // ItemType.both -> already mutually subscribed
    RosterEntry bothEntry = EasyMock.createMock(RosterEntry.class);
    EasyMock.expect(bothEntry.getType()).andReturn(RosterPacket.ItemType.both).anyTimes();
    EasyMock.expect(bothEntry.getStatus()).andReturn(null).anyTimes();
    EasyMock.replay(bothEntry);
    assertTrue(SubscriptionHandler.shouldAutoAcceptSubscription(bothEntry));

    // Unknown/unsubscribed contact -> still prompt user
    RosterEntry noneEntry = EasyMock.createMock(RosterEntry.class);
    EasyMock.expect(noneEntry.getType()).andReturn(RosterPacket.ItemType.none).anyTimes();
    EasyMock.expect(noneEntry.getStatus()).andReturn(null).anyTimes();
    EasyMock.replay(noneEntry);
    assertFalse(SubscriptionHandler.shouldAutoAcceptSubscription(noneEntry));
  }

  @Test
  public void testRequestSubscriptionAndReciprocalAutoAcceptThenCancel() {
    XMPPConnectionService connectionService = EasyMock.createNiceMock(XMPPConnectionService.class);
    Capture<IConnectionListener> connListener = EasyMock.newCapture();
    connectionService.addListener(EasyMock.capture(connListener));
    EasyMock.expectLastCall();
    EasyMock.replay(connectionService);

    SubscriptionHandler handler = new SubscriptionHandler(connectionService);
    assertFalse(handler.requestSubscription(new JID("bob@example.com")));

    List<Presence> sentPresences = new ArrayList<>();
    Capture<PacketListener> packetListener = EasyMock.newCapture();

    RosterEntry bobEntry = EasyMock.createNiceMock(RosterEntry.class);
    EasyMock.expect(bobEntry.getType()).andStubReturn(RosterPacket.ItemType.none);
    EasyMock.expect(bobEntry.getStatus()).andStubReturn(null);
    EasyMock.replay(bobEntry);

    Roster roster = EasyMock.createNiceMock(Roster.class);
    EasyMock.expect(roster.getEntry("bob@example.com")).andStubReturn(bobEntry);
    EasyMock.replay(roster);

    Connection connection = EasyMock.createNiceMock(Connection.class);
    EasyMock.expect(connection.getRoster()).andStubReturn(roster);
    EasyMock.expect(connection.getUser()).andStubReturn("alice@example.com/Saros");
    connection.addPacketListener(EasyMock.capture(packetListener), EasyMock.anyObject());
    EasyMock.expectLastCall();
    connection.sendPacket(EasyMock.anyObject(Packet.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              sentPresences.add((Presence) EasyMock.getCurrentArguments()[0]);
              return null;
            })
        .anyTimes();
    EasyMock.replay(connection);

    connListener.getValue().connectionStateChanged(connection, ConnectionState.CONNECTING);

    List<JID> receivedRequests = new ArrayList<>();
    List<JID> canceledSubscriptions = new ArrayList<>();
    handler.addSubscriptionListener(
        new SubscriptionListener() {
          @Override
          public void subscriptionRequestReceived(JID jid) {
            receivedRequests.add(jid);
          }

          @Override
          public void subscriptionCanceled(JID jid) {
            canceledSubscriptions.add(jid);
          }
        });

    // Outgoing request for existing roster entry sends subscribe and tracks pending
    assertTrue(handler.requestSubscription(new JID("bob@example.com")));
    assertEquals(1, sentPresences.size());
    assertEquals(Presence.Type.subscribe, sentPresences.get(0).getType());
    assertEquals("bob@example.com", sentPresences.get(0).getTo());

    // Reciprocal subscribe is auto-accepted without prompting user
    Presence reciprocal = new Presence(Presence.Type.subscribe);
    reciprocal.setFrom("bob@example.com/Saros");
    packetListener.getValue().processPacket(reciprocal);
    assertTrue(receivedRequests.isEmpty());
    assertEquals(2, sentPresences.size());
    assertEquals(Presence.Type.subscribed, sentPresences.get(1).getType());
    assertEquals("bob@example.com", sentPresences.get(1).getTo());

    // Unsubscribed clears pending state and notifies listeners
    Presence unsubscribed = new Presence(Presence.Type.unsubscribed);
    unsubscribed.setFrom("bob@example.com/Saros");
    packetListener.getValue().processPacket(unsubscribed);
    assertEquals(1, canceledSubscriptions.size());
    assertEquals("bob@example.com", canceledSubscriptions.get(0).getBase());

    // Subsequent fresh subscribe prompts user again
    Presence freshRequest = new Presence(Presence.Type.subscribe);
    freshRequest.setFrom("bob@example.com");
    packetListener.getValue().processPacket(freshRequest);
    assertEquals(1, receivedRequests.size());
    assertEquals("bob@example.com", receivedRequests.get(0).getBase());
    assertEquals(2, sentPresences.size());

    // Disconnecting clears the stored connection reference
    connListener.getValue().connectionStateChanged(connection, ConnectionState.NOT_CONNECTED);
    assertFalse(handler.requestSubscription(new JID("bob@example.com")));
    assertEquals(2, sentPresences.size());
  }
}
