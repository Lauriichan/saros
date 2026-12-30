package saros.intellij.ui.dialogs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;

public class AddAccountDialogTest {

  @Test
  public void testValidationRules() {
    XMPPAccountStore store = new XMPPAccountStore();
    store.createAccount("existing", "pw", "example.org", "", 0, true, true);

    // Empty / invalid / duplicate JID
    assertEquals(
        AddAccountDialog.Field.JID,
        AddAccountDialog.validateInput("", "pw", "", store).field);
    assertEquals(
        AddAccountDialog.Field.JID,
        AddAccountDialog.validateInput("not-a-jid", "pw", "", store).field);
    assertEquals(
        AddAccountDialog.Field.JID,
        AddAccountDialog.validateInput("existing@example.org", "pw", "", store).field);

    // Empty password
    assertEquals(
        AddAccountDialog.Field.PASSWORD,
        AddAccountDialog.validateInput("alice@example.org", "", "", store).field);

    // Invalid port
    assertEquals(
        AddAccountDialog.Field.PORT,
        AddAccountDialog.validateInput("alice@example.org", "pw", "abc", store).field);
    assertEquals(
        AddAccountDialog.Field.PORT,
        AddAccountDialog.validateInput("alice@example.org", "pw", "70000", store).field);

    // Valid inputs (blank port or explicit port)
    assertNull(AddAccountDialog.validateInput("alice@example.org", "secret", "", store));
    assertNull(AddAccountDialog.validateInput("alice@example.org", "secret", "5222", store));
  }

  @Test
  public void testCreateAccountInStoreAndSetActive() {
    XMPPAccountStore store = new XMPPAccountStore();

    XMPPAccount result =
        AddAccountDialog.createAccountInStore(
            store, "alice@example.org", "secret", "xmpp.example.org", "5222", true, false, true);
    assertNotNull(result);
    assertEquals("alice", result.getUsername());
    assertEquals("example.org", result.getDomain());
    assertEquals("xmpp.example.org", result.getServer());
    assertEquals(5222, result.getPort());
    assertEquals(true, result.useTLS());
    assertEquals(false, result.useSASL());
    assertEquals(result, store.getDefaultAccount());
    assertEquals(0, AddAccountDialog.parsePort(""));
    assertEquals(5222, AddAccountDialog.parsePort("5222"));
  }
}
