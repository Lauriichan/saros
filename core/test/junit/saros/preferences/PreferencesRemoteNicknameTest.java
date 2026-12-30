package saros.preferences;

import static org.junit.Assert.assertEquals;

import java.util.Optional;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;

public class PreferencesRemoteNicknameTest {

  @Test
  public void testSetGetUpdateClearAndCaseInsensitiveSortedStorage() {
    PreferenceStore store = new PreferenceStore();
    PreferenceInitializer.initialize(store);
    Preferences prefs = new Preferences(store) {};

    assertEquals("", store.getString(PreferenceConstants.REMOTE_NICKNAMES));
    assertEquals("", prefs.getRemoteNickname(null));
    prefs.setRemoteNickname(null, "Ignored");
    assertEquals("", store.getString(PreferenceConstants.REMOTE_NICKNAMES));

    JID bobMixed = new JID("Bob@Example.COM/Saros");
    JID bobLower = new JID("bob@example.com");
    JID alice = new JID("alice@example.com/IDE");

    assertEquals("", prefs.getRemoteNickname(bobMixed));

    prefs.setRemoteNickname(bobMixed, "  Bob  ");
    prefs.setRemoteNickname(alice, "Alice");
    assertEquals("Bob", prefs.getRemoteNickname(bobLower));
    assertEquals("Bob", prefs.getRemoteNickname(new JID("BOB@EXAMPLE.COM/Other")));
    assertEquals("Alice", prefs.getRemoteNickname(alice));
    assertEquals(
        "alice@example.com=Alice\nbob@example.com=Bob",
        store.getString(PreferenceConstants.REMOTE_NICKNAMES));

    // Update existing override
    prefs.setRemoteNickname(bobLower, "Bobby");
    assertEquals("Bobby", prefs.getRemoteNickname(bobMixed));

    // Clear with blank / null
    prefs.setRemoteNickname(alice, "   ");
    assertEquals("", prefs.getRemoteNickname(alice));
    assertEquals("bob@example.com=Bobby", store.getString(PreferenceConstants.REMOTE_NICKNAMES));

    prefs.setRemoteNickname(bobMixed, null);
    assertEquals("", prefs.getRemoteNickname(bobLower));
    assertEquals("", store.getString(PreferenceConstants.REMOTE_NICKNAMES));
  }

  @Test
  public void testSpecialCharactersRoundTripAndMalformedLinesIgnored() {
    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};

    JID alice = new JID("alice@example.com");
    JID bob = new JID("bob@example.com");
    String special = "A=B\\C\nD\rE";
    prefs.setRemoteNickname(alice, special);
    prefs.setRemoteNickname(bob, "=\\x");

    assertEquals(special, prefs.getRemoteNickname(alice));
    assertEquals("=\\x", prefs.getRemoteNickname(bob));

    // Malformed lines alongside valid entries are ignored safely
    store.setValue(
        PreferenceConstants.REMOTE_NICKNAMES,
        "brokenline\n=noname\nempty=\n\ncarol@example.com=Carol\\=1\r");
    assertEquals("Carol=1", prefs.getRemoteNickname(new JID("carol@example.com")));
    assertEquals("", prefs.getRemoteNickname(alice));
  }

  @Test
  public void testDisplayNamePrecedence() {
    PreferenceStore store = new PreferenceStore();
    Preferences prefs = new Preferences(store) {};

    XMPPContact bobContact = EasyMock.createNiceMock(XMPPContact.class);
    EasyMock.expect(bobContact.getNickname()).andStubReturn(Optional.of("RosterBob"));
    EasyMock.replay(bobContact);

    XMPPContact blankContact = EasyMock.createNiceMock(XMPPContact.class);
    EasyMock.expect(blankContact.getNickname()).andStubReturn(Optional.of("   "));
    EasyMock.replay(blankContact);

    XMPPContactsService contactsService = EasyMock.createNiceMock(XMPPContactsService.class);
    EasyMock.expect(contactsService.getContact("bob@example.com"))
        .andStubReturn(Optional.of(bobContact));
    EasyMock.expect(contactsService.getContact("blank@example.com"))
        .andStubReturn(Optional.of(blankContact));
    EasyMock.expect(contactsService.getContact("stranger@example.com"))
        .andStubReturn(Optional.empty());
    EasyMock.replay(contactsService);

    assertEquals("", prefs.getDisplayName(null, contactsService));

    JID bob = new JID("bob@example.com/Saros");
    JID blank = new JID("blank@example.com/Saros");
    JID stranger = new JID("stranger@example.com/Saros");

    // No contactsService -> override or bare JID
    assertEquals("bob@example.com", prefs.getDisplayName(bob, null));

    // Roster nickname beats bare JID; blank roster nickname falls back to bare JID
    assertEquals("RosterBob", prefs.getDisplayName(bob, contactsService));
    assertEquals("blank@example.com", prefs.getDisplayName(blank, contactsService));
    assertEquals("stranger@example.com", prefs.getDisplayName(stranger, contactsService));

    // Local override beats roster nickname and works for non-roster participants
    prefs.setRemoteNickname(bob, "LocalBob");
    prefs.setRemoteNickname(stranger, "Guest");
    assertEquals("LocalBob", prefs.getDisplayName(bob, contactsService));
    assertEquals("LocalBob", prefs.getDisplayName(bob, null));
    assertEquals("Guest", prefs.getDisplayName(stranger, contactsService));

    // Clearing override falls back to roster nickname
    prefs.setRemoteNickname(bob, "");
    assertEquals("RosterBob", prefs.getDisplayName(bob, contactsService));
  }
}
