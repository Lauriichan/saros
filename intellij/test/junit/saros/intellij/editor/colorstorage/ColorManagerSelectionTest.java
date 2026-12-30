package saros.intellij.editor.colorstorage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.dialogs.AddAccountDialog;

public class ColorManagerSelectionTest {

  @Test
  public void testEditAccountValidationAllowsBlankPasswordAndSameJid() {
    XMPPAccountStore store = new XMPPAccountStore();
    XMPPAccount alice =
        store.createAccount("alice", "secret", "example.org", "", 0, true, true);
    store.createAccount("bob", "secret", "example.org", "", 0, true, true);

    assertNull(AddAccountDialog.validateInput("alice@example.org", "", "", store, alice));
    assertEquals(
        AddAccountDialog.Field.JID,
        AddAccountDialog.validateInput("bob@example.org", "", "", store, alice).field);
    assertEquals(
        AddAccountDialog.Field.PASSWORD,
        AddAccountDialog.validateInput("charlie@example.org", "", "", store, null).field);
  }

  @Test
  public void testAlwaysUseSarosSelectionPreferenceConstant() {
    assertTrue(IntelliJPreferences.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS.startsWith("saros."));
  }
}
