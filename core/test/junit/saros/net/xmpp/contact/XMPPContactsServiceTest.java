package saros.net.xmpp.contact;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.jivesoftware.smack.Connection;
import org.jivesoftware.smack.Roster;
import org.jivesoftware.smack.RosterEntry;
import org.jivesoftware.smack.packet.Presence;
import org.jivesoftware.smack.packet.RosterPacket.ItemStatus;
import org.jivesoftware.smack.packet.RosterPacket.ItemType;
import org.junit.Test;
import saros.net.ConnectionState;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;
import saros.net.xmpp.contact.ContactStatus.Type;
import saros.net.xmpp.contact.IContactsUpdate.UpdateType;
import saros.net.xmpp.subscription.SubscriptionHandler;

public class XMPPContactsServiceTest {

  private static class Fixture {
    final ItemType[] itemType = {ItemType.both};
    final ItemStatus[] itemStatus = {null};
    final AtomicInteger requestCalls = new AtomicInteger();
    final AtomicReference<Type> statusBeforeSecondCall = new AtomicReference<>();
    boolean failFirstCall;
    final XMPPContactsService service;
    final List<UpdateType> updates = new ArrayList<>();
    final XMPPContact bob;
    final SubscriptionHandler subscriptionHandler;

    Fixture() {
      this(false);
    }

    Fixture(boolean failFirstCall) {
      this.failFirstCall = failFirstCall;
      XMPPConnectionService connectionService =
          EasyMock.createNiceMock(XMPPConnectionService.class);
      EasyMock.replay(connectionService);

      subscriptionHandler = EasyMock.createNiceMock(SubscriptionHandler.class);
      EasyMock.expect(subscriptionHandler.requestSubscription(new JID("bob@example.com")))
          .andAnswer(
              () -> {
                int call = requestCalls.incrementAndGet();
                if (this.failFirstCall && call == 1) {
                  return false;
                }
                if (call == 2) {
                  statusBeforeSecondCall.set(bobStatus());
                }
                return true;
              })
          .anyTimes();
      EasyMock.replay(subscriptionHandler);

      RosterEntry bobEntry = EasyMock.createNiceMock(RosterEntry.class);
      EasyMock.expect(bobEntry.getUser()).andStubReturn("bob@example.com");
      EasyMock.expect(bobEntry.getName()).andStubReturn("Bob");
      EasyMock.expect(bobEntry.getGroups()).andStubReturn(Collections.emptyList());
      EasyMock.expect(bobEntry.getType()).andAnswer(() -> itemType[0]).anyTimes();
      EasyMock.expect(bobEntry.getStatus()).andAnswer(() -> itemStatus[0]).anyTimes();
      EasyMock.replay(bobEntry);

      Roster roster = EasyMock.createNiceMock(Roster.class);
      EasyMock.expect(roster.getEntry("bob@example.com")).andStubReturn(bobEntry);
      EasyMock.replay(roster);

      Connection connection = EasyMock.createNiceMock(Connection.class);
      EasyMock.expect(connection.getRoster()).andStubReturn(roster);
      EasyMock.replay(connection);

      service = new XMPPContactsService(connectionService, subscriptionHandler);
      service.addListener((contact, updateType) -> updates.add(updateType));
      service.connectionChanged(connection, ConnectionState.CONNECTING);
      service.contactsAdded(Collections.singletonList("bob@example.com"));
      bob = service.getContact("bob@example.com").get();
      updates.clear();
    }

    Type bobStatus() {
      return bob.getStatus().getType();
    }

    void bringBobOnline() {
      Presence available = new Presence(Presence.Type.available);
      available.setFrom("bob@example.com/Saros");
      service.contactResourceChangedPresence(available);
      assertEquals(Type.AVAILABLE, bob.getStatus().getType());
      updates.clear();
    }
  }

  @Test
  public void testContactsUpdatedSubscriptionTransitions() {
    Fixture f = new Fixture();
    try {
      f.bringBobOnline();

      // ItemType.from clears online resources and sets SUBSCRIPTION_CANCELED
      f.itemType[0] = ItemType.from;
      f.service.contactsUpdated(Collections.singletonList("bob@example.com"));
      assertEquals(Type.SUBSCRIPTION_CANCELED, f.bob.getStatus().getType());
      assertFalse(f.bob.getOnlineJid().isPresent());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);

      // ItemType.to restores subscribed base status (OFFLINE)
      f.updates.clear();
      f.itemType[0] = ItemType.to;
      f.service.contactsUpdated(Collections.singletonList("bob@example.com"));
      assertEquals(Type.OFFLINE, f.bob.getStatus().getType());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);

      // ItemType.none marks SUBSCRIPTION_CANCELED
      f.updates.clear();
      f.itemType[0] = ItemType.none;
      f.service.contactsUpdated(Collections.singletonList("bob@example.com"));
      assertEquals(Type.SUBSCRIPTION_CANCELED, f.bob.getStatus().getType());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);

      // ItemStatus.SUBSCRIPTION_PENDING marks SUBSCRIPTION_PENDING
      f.updates.clear();
      f.itemStatus[0] = ItemStatus.SUBSCRIPTION_PENDING;
      f.service.contactsUpdated(Collections.singletonList("bob@example.com"));
      assertEquals(Type.SUBSCRIPTION_PENDING, f.bob.getStatus().getType());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);

      // ItemType.both with cleared status restores subscribed base status (OFFLINE)
      f.updates.clear();
      f.itemStatus[0] = null;
      f.itemType[0] = ItemType.both;
      f.service.contactsUpdated(Collections.singletonList("bob@example.com"));
      assertEquals(Type.OFFLINE, f.bob.getStatus().getType());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);
    } finally {
      f.service.dispose();
    }
  }

  @Test
  public void testContactCanceledSubscriptionWithFullJid() {
    Fixture f = new Fixture();
    try {
      f.bringBobOnline();

      f.service.contactCanceledSubscription(new JID("bob@example.com/Saros"));
      assertEquals(Type.SUBSCRIPTION_CANCELED, f.bob.getStatus().getType());
      assertFalse(f.bob.getOnlineJid().isPresent());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);
    } finally {
      f.service.dispose();
    }
  }

  @Test
  public void testRequestSubscriptionUpdatesStatusToPending() throws InterruptedException {
    Fixture f = new Fixture();
    try {
      f.service.contactCanceledSubscription(new JID("bob@example.com"));
      assertEquals(Type.SUBSCRIPTION_CANCELED, f.bob.getStatus().getType());

      CountDownLatch statusUpdated = new CountDownLatch(1);
      f.service.addListener(
          (contact, updateType) -> {
            if (updateType == UpdateType.STATUS
                && contact.isPresent()
                && contact.get().equals(f.bob)
                && contact.get().getStatus().getType() == Type.SUBSCRIPTION_PENDING) {
              statusUpdated.countDown();
            }
          });

      f.service.requestSubscription(f.bob);
      assertTrue(statusUpdated.await(5, TimeUnit.SECONDS));
      assertEquals(Type.SUBSCRIPTION_PENDING, f.bob.getStatus().getType());
    } finally {
      f.service.dispose();
    }
  }

  @Test
  public void testRequestSubscriptionFailureLeavesStatusCanceled() throws InterruptedException {
    Fixture f = new Fixture(true);
    try {
      f.service.contactCanceledSubscription(new JID("bob@example.com"));
      f.updates.clear();

      CountDownLatch statusUpdated = new CountDownLatch(1);
      f.service.addListener(
          (contact, updateType) -> {
            if (updateType == UpdateType.STATUS) statusUpdated.countDown();
          });

      // Call 1 fails -> must not flip status to PENDING or emit STATUS
      f.service.requestSubscription(f.bob);
      // Call 2 runs sequentially on the same single-threaded executor after call 1 completes
      f.service.requestSubscription(f.bob);
      assertTrue(statusUpdated.await(5, TimeUnit.SECONDS));
      assertEquals(2, f.requestCalls.get());
      assertEquals(Type.SUBSCRIPTION_CANCELED, f.statusBeforeSecondCall.get());
      assertEquals(Collections.singletonList(UpdateType.STATUS), f.updates);
      assertEquals(Type.SUBSCRIPTION_PENDING, f.bob.getStatus().getType());
    } finally {
      f.service.dispose();
    }
  }

  @Test
  public void testGetContactHandlesNullAndEmptyJid() {
    Fixture f = new Fixture();
    try {
      assertFalse(f.service.getContact(null).isPresent());
      assertFalse(f.service.getContact("").isPresent());
    } finally {
      f.service.dispose();
    }
  }
}
