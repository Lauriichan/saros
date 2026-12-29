package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.components.JBLabel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.account.XMPPAccount;

/** Modal dialog allowing the user to select a stored XMPP account to remove. */
public class RemoveAccountDialog extends DialogWrapper {

  private final ComboBox<XMPPAccount> accountComboBox;
  private final @Nullable XMPPAccount defaultAccount;
  private final @Nullable String connectedBareJid;

  public RemoveAccountDialog(
      @NotNull Project project,
      @NotNull List<XMPPAccount> accounts,
      @Nullable XMPPAccount defaultAccount,
      @Nullable String connectedBareJid) {
    super(project, true);
    this.defaultAccount = defaultAccount;
    this.connectedBareJid = connectedBareJid;

    setTitle("Remove XMPP Account");
    setOKButtonText("Remove");

    accountComboBox = new ComboBox<>(accounts.toArray(new XMPPAccount[0]));
    accountComboBox.setRenderer(
        new SimpleListCellRenderer<XMPPAccount>() {
          @Override
          public void customize(
              @NotNull JList<? extends XMPPAccount> list,
              XMPPAccount value,
              int index,
              boolean selected,
              boolean hasFocus) {
            if (value == null) {
              setText("");
              return;
            }
            setText(
                formatAccountLabel(value, RemoveAccountDialog.this.defaultAccount, RemoveAccountDialog.this.connectedBareJid));
          }
        });

    init();
  }

  @Nullable
  public XMPPAccount getSelectedAccount() {
    return (XMPPAccount) accountComboBox.getSelectedItem();
  }

  static String formatAccountLabel(
      @NotNull XMPPAccount account,
      @Nullable XMPPAccount defaultAccount,
      @Nullable String connectedBareJid) {
    String bareJid = account.getUsername() + "@" + account.getDomain();
    StringBuilder label = new StringBuilder(bareJid);
    boolean isConnected = connectedBareJid != null && connectedBareJid.equalsIgnoreCase(bareJid);
    boolean isDefault = account.equals(defaultAccount);
    if (isConnected) {
      label.append(" (connected)");
    } else if (isDefault) {
      label.append(" (default)");
    }
    return label.toString();
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    panel.setPreferredSize(new Dimension(380, 72));
    panel.add(new JBLabel("Select the XMPP account to remove:"), BorderLayout.NORTH);
    panel.add(accountComboBox, BorderLayout.CENTER);
    return panel;
  }
}
