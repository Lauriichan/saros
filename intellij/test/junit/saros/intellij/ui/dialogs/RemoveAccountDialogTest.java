package saros.intellij.ui.dialogs;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Constructor;
import org.junit.Test;
import saros.account.XMPPAccount;

public class RemoveAccountDialogTest {

  @Test
  public void testFormatAccountLabel() throws Exception {
    Constructor<XMPPAccount> ctor =
        XMPPAccount.class.getDeclaredConstructor(
            String.class, String.class, String.class, String.class, int.class, boolean.class,
            boolean.class);
    ctor.setAccessible(true);
    XMPPAccount alice = ctor.newInstance("alice", "pw", "example.org", "", 0, true, true);

    assertEquals("alice@example.org", RemoveAccountDialog.formatAccountLabel(alice, null, null));
    assertEquals(
        "alice@example.org (default)", RemoveAccountDialog.formatAccountLabel(alice, alice, null));
    assertEquals(
        "alice@example.org (connected)",
        RemoveAccountDialog.formatAccountLabel(alice, alice, "alice@example.org"));
  }
}
