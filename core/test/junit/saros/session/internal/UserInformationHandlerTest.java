package saros.session.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.jivesoftware.smack.PacketListener;
import org.jivesoftware.smack.filter.PacketFilter;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.PacketExtension;
import org.junit.Before;
import org.junit.Test;
import saros.communication.extensions.UserListExtension;
import saros.communication.extensions.UserListExtension.UserListEntry;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.PacketCollector;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.User;

public class UserInformationHandlerTest {

  private final List<User> emptyUserList = Collections.emptyList();

  private ITransmitter transmitter;
  private IReceiver receiver;
  private ISarosSession session;
  private PacketCollector dummyCollector;

  @Before
  public void setUp() {
    transmitter = EasyMock.createNiceMock(ITransmitter.class);
    receiver = EasyMock.createNiceMock(IReceiver.class);
    dummyCollector = EasyMock.createNiceMock(PacketCollector.class);

    EasyMock.expect(receiver.createCollector(EasyMock.isA(PacketFilter.class)))
        .andStubReturn(dummyCollector);
    EasyMock.replay(transmitter, receiver, dummyCollector);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testSynchronizeWithEmptyRemoteUsersCollection() {
    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.replay(session);

    UserInformationHandler handler = new UserInformationHandler(session, transmitter, receiver);

    User alice = new User(new JID("alice@test/Saros"), false, false, null);

    handler.start();

    handler.synchronizeUserList(Collections.singletonList(alice), null, emptyUserList);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testSynchronizeWithEmptyUserData() {
    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.replay(session);

    UserInformationHandler handler = new UserInformationHandler(session, transmitter, receiver);

    User alice = new User(new JID("alice@test/Saros"), false, false, null);

    handler.start();

    handler.synchronizeUserList(emptyUserList, emptyUserList, Collections.singletonList(alice));
  }

  @Test(expected = IllegalArgumentException.class)
  public void testSynchronizeWithNullUserData() {
    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.replay(session);

    UserInformationHandler handler = new UserInformationHandler(session, transmitter, receiver);

    User alice = new User(new JID("alice@test/Saros"), false, false, null);

    handler.start();

    handler.synchronizeUserList(null, null, Collections.singletonList(alice));
  }

  @Test(expected = IllegalArgumentException.class)
  public void testSynchronizeWithEmptyAndNullUserData() {
    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.replay(session);

    UserInformationHandler handler = new UserInformationHandler(session, transmitter, receiver);

    User alice = new User(new JID("alice@test/Saros"), false, false, null);

    handler.start();

    handler.synchronizeUserList(emptyUserList, null, Collections.singletonList(alice));
  }

  @Test(timeout = 30000)
  public void testSynchronizeWhileUserLeavesSession() {
    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.expect(session.getRemoteUsers()).andStubReturn(emptyUserList);
    EasyMock.replay(session);

    UserInformationHandler handler = new UserInformationHandler(session, transmitter, receiver);

    User alice = new User(new JID("alice@test/Saros"), false, false, null);
    User bob = new User(new JID("bob@test/Saros"), false, false, null);

    alice.setInSession(false);

    handler.start();

    List<User> notResponded =
        handler.synchronizeUserList(
            Collections.singletonList(bob), null, Collections.singletonList(alice));

    assertEquals(
        "notResponded must be empty as the user left the session while synchronizing",
        emptyUserList,
        notResponded);
  }

  @Test
  public void testHandleUserListUpdateContinuesAndConfirmsWhenListenerThrows() throws IOException {
    JID hostJid = new JID("host@test/Saros");
    JID bobJid = new JID("bob@test/Saros");
    JID carolJid = new JID("carol@test/Saros");
    JID daveJid = new JID("dave@test/Saros");

    User host = new User(hostJid, true, false, null);
    User bob = new User(bobJid, false, false, null);
    User carol = new User(carolJid, false, false, null);
    User dave = new User(daveJid, false, false, null);

    List<String> added = new ArrayList<>();
    List<String> sentConfirmations = new ArrayList<>();

    ITransmitter localTransmitter = EasyMock.createNiceMock(ITransmitter.class);
    localTransmitter.send(
        EasyMock.eq(ISarosSession.SESSION_CONNECTION_ID),
        EasyMock.eq(hostJid),
        EasyMock.anyObject(PacketExtension.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              sentConfirmations.add(((PacketExtension) EasyMock.getCurrentArguments()[2]).getElementName());
              return null;
            })
        .anyTimes();
    EasyMock.replay(localTransmitter);

    Capture<PacketListener> userListListener = EasyMock.newCapture();
    IReceiver localReceiver = EasyMock.createNiceMock(IReceiver.class);
    localReceiver.addPacketListener(
        EasyMock.capture(userListListener), EasyMock.isA(PacketFilter.class));
    EasyMock.expectLastCall().once();
    localReceiver.addPacketListener(
        EasyMock.isA(PacketListener.class), EasyMock.isA(PacketFilter.class));
    EasyMock.expectLastCall().once();
    EasyMock.replay(localReceiver);

    session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andStubReturn("sess-1");
    EasyMock.expect(session.getUser(hostJid)).andStubReturn(host);
    EasyMock.expect(session.getUser(bobJid)).andStubReturn(null);
    EasyMock.expect(session.getUser(carolJid)).andStubReturn(null);
    EasyMock.expect(session.getUser(daveJid)).andStubReturn(dave);
    session.addUser(EasyMock.anyObject(User.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              User u = (User) EasyMock.getCurrentArguments()[0];
              added.add(u.getJID().getRAW());
              if (u.getJID().strictlyEquals(bobJid)) {
                throw new RuntimeException("simulated add listener error");
              }
              return null;
            })
        .anyTimes();
    session.removeUser(dave);
    EasyMock.expectLastCall()
        .andThrow(new RuntimeException("simulated remove listener error"))
        .once();
    EasyMock.replay(session);

    UserInformationHandler handler =
        new UserInformationHandler(session, localTransmitter, localReceiver);
    handler.start();

    UserListExtension ext = new UserListExtension("sess-1");
    ext.addUser(bob, UserListEntry.USER_ADDED);
    ext.addUser(carol, UserListEntry.USER_ADDED);
    ext.addUser(dave, UserListEntry.USER_REMOVED);

    Message msg = new Message();
    msg.setFrom(hostJid.getRAW());
    msg.addExtension(UserListExtension.PROVIDER.create(ext));

    userListListener.getValue().processPacket(msg);

    assertEquals(2, added.size());
    assertTrue(added.contains(bobJid.getRAW()));
    assertTrue(added.contains(carolJid.getRAW()));
    assertEquals(1, sentConfirmations.size());
  }
}
