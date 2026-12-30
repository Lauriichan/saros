package saros.communication;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.jivesoftware.smack.packet.IQ;
import org.junit.Test;
import saros.communication.extensions.InfoExchangeExtension;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.ContactStatusTestHelper;
import saros.net.xmpp.contact.IContactsUpdate;
import saros.net.xmpp.contact.IContactsUpdate.UpdateType;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.preferences.PreferenceStore;
import saros.preferences.Preferences;
import saros.test.fakes.net.FakeConnectionFactory;
import saros.test.fakes.net.FakeConnectionFactory.FakeConnectionFactoryResult;
import saros.test.mocks.SarosMocks;

public class InfoManagerTest {

  @Test
  public void testInfoListenerNotifiedOnRemoteChanges() {
    JID aliceJID = new JID("alice@example.com/Saros");
    JID bobJID = new JID("bob@example.com/Saros");

    FakeConnectionFactoryResult result =
        FakeConnectionFactory.createConnections(aliceJID, bobJID).get();
    IReceiver aliceReceiver = result.getReceiver(aliceJID);
    ITransmitter aliceTransmitter = result.getTransmitter(aliceJID);
    XMPPContactsService contactsService = SarosMocks.contactsServiceMockFor(bobJID);
    XMPPContact bobContact = contactsService.getContact(bobJID.getRAW()).get();

    InfoManager infoManager = new InfoManager(aliceReceiver, aliceTransmitter, contactsService);
    List<String> events = new ArrayList<>();
    InfoManager.InfoListener listener =
        (contact, key, value) -> events.add((contact == bobContact) + ":" + key + "=" + value);
    infoManager.addInfoListener(listener);

    // First update -> fires
    sendInfo(aliceReceiver, aliceJID, PreferenceConstants.USER_COLOR_HEX_KEY, "#11AA22");
    assertEquals(1, events.size());
    assertEquals("true:color_hex=#11AA22", events.get(0));

    // Same value again -> does not fire duplicate
    sendInfo(aliceReceiver, aliceJID, PreferenceConstants.USER_COLOR_HEX_KEY, "#11AA22");
    assertEquals(1, events.size());

    // Changed value -> fires
    sendInfo(aliceReceiver, aliceJID, PreferenceConstants.USER_COLOR_HEX_KEY, "#FF5500");
    assertEquals(2, events.size());
    assertEquals("true:color_hex=#FF5500", events.get(1));

    // After removing listener -> does not fire
    infoManager.removeInfoListener(listener);
    sendInfo(aliceReceiver, aliceJID, PreferenceConstants.USER_COLOR_HEX_KEY, "#0000FF");
    assertEquals(2, events.size());
  }

  @Test
  public void testInitialColorHexFromPreferencesAndBroadcastToOnlineContacts() {
    JID aliceJID = new JID("alice@example.com/Saros");
    JID bobJID = new JID("bob@example.com/Saros");

    FakeConnectionFactoryResult result =
        FakeConnectionFactory.createConnections(aliceJID, bobJID).get();
    IReceiver aliceReceiver = result.getReceiver(aliceJID);
    ITransmitter aliceTransmitter = result.getTransmitter(aliceJID);
    IReceiver bobReceiver = result.getReceiver(bobJID);

    List<Map<String, String>> receivedByBob = new ArrayList<>();
    bobReceiver.addPacketListener(
        packet -> {
          InfoExchangeExtension payload = InfoExchangeExtension.PROVIDER.getPayload(packet);
          if (payload != null) {
            receivedByBob.add(payload.getData());
          }
        },
        InfoExchangeExtension.PROVIDER.getIQFilter());

    XMPPContact bobContact = EasyMock.createNiceMock(XMPPContact.class);
    EasyMock.expect(bobContact.getBareJid()).andStubReturn(bobJID.getBareJID());
    EasyMock.expect(bobContact.getSarosJid()).andStubReturn(Optional.of(bobJID));
    EasyMock.expect(bobContact.getStatus()).andStubReturn(ContactStatusTestHelper.available());
    EasyMock.replay(bobContact);

    Capture<IContactsUpdate> updateListener = EasyMock.newCapture();
    XMPPContactsService contactsService = EasyMock.createNiceMock(XMPPContactsService.class);
    contactsService.addListener(EasyMock.capture(updateListener));
    EasyMock.expectLastCall();
    EasyMock.expect(contactsService.getAllContacts())
        .andStubReturn(Collections.singletonList(bobContact));
    EasyMock.expect(contactsService.getContact(EasyMock.anyObject(String.class)))
        .andStubReturn(Optional.of(bobContact));
    EasyMock.replay(contactsService);

    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};
    prefs.setFavoriteColorHex("#ff00aa");

    InfoManager infoManager =
        new InfoManager(aliceReceiver, aliceTransmitter, contactsService, prefs);

    // Contact coming online immediately receives eagerly initialized color_hex
    updateListener.getValue().update(Optional.of(bobContact), UpdateType.STATUS);
    assertEquals(1, receivedByBob.size());
    assertEquals("#FF00AA", receivedByBob.get(0).get(PreferenceConstants.USER_COLOR_HEX_KEY));

    // setLocalInfo broadcasts to online contacts even before they send us info first
    infoManager.setLocalInfo("extra", "value");
    assertEquals(2, receivedByBob.size());
    assertEquals("#FF00AA", receivedByBob.get(1).get(PreferenceConstants.USER_COLOR_HEX_KEY));
    assertEquals("value", receivedByBob.get(1).get("extra"));
  }

  @Test
  public void testGetRemoteInfoByBareJidForNonRosterParticipant() {
    JID aliceJID = new JID("alice@example.com/Saros");
    JID strangerJID = new JID("Stranger@Example.COM/Saros");

    FakeConnectionFactoryResult result =
        FakeConnectionFactory.createConnections(aliceJID, strangerJID).get();
    IReceiver aliceReceiver = result.getReceiver(aliceJID);
    ITransmitter aliceTransmitter = result.getTransmitter(aliceJID);

    XMPPContactsService contactsService = EasyMock.createNiceMock(XMPPContactsService.class);
    EasyMock.expect(contactsService.getContact(EasyMock.anyObject(String.class)))
        .andStubReturn(Optional.empty());
    EasyMock.expect(contactsService.getAllContacts()).andStubReturn(Collections.emptyList());
    EasyMock.replay(contactsService);

    InfoManager infoManager = new InfoManager(aliceReceiver, aliceTransmitter, contactsService);

    IQ iq =
        InfoExchangeExtension.PROVIDER.createIQ(
            new InfoExchangeExtension(
                Collections.singletonMap(PreferenceConstants.USER_COLOR_HEX_KEY, "#AA00FF")));
    iq.setType(IQ.Type.SET);
    iq.setFrom(strangerJID.getRAW());
    iq.setTo(aliceJID.getRAW());
    aliceReceiver.processPacket(iq);

    assertEquals(
        Optional.of("#AA00FF"),
        infoManager.getRemoteInfo(
            new JID("stranger@example.com/Other"), PreferenceConstants.USER_COLOR_HEX_KEY));
  }

  private static void sendInfo(IReceiver receiver, JID to, String key, String value) {
    IQ iq =
        InfoExchangeExtension.PROVIDER.createIQ(
            new InfoExchangeExtension(Collections.singletonMap(key, value)));
    iq.setType(IQ.Type.SET);
    iq.setTo(to.getRAW());
    receiver.processPacket(iq);
  }
}
