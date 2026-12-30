package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import java.awt.Component;
import java.awt.FlowLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.net.xmpp.JID;

/**
 * Single native IntelliJ dialog for creating an XMPP account, replacing the previous sequence of
 * separate input dialogs.
 */
public class AddAccountDialog extends DialogWrapper {

  public enum Field {
    JID,
    PASSWORD,
    PORT
  }

  public static final class ValidationError {
    public final Field field;
    public final String message;

    public ValidationError(@NotNull Field field, @NotNull String message) {
      this.field = field;
      this.message = message;
    }
  }

  private final XMPPAccountStore accountStore;
  @Nullable private final XMPPAccount editingAccount;
  private final JBTextField jidField = new JBTextField(24);
  private final JBPasswordField passwordField = new JBPasswordField();
  private final JBCheckBox setActiveCheckBox = new JBCheckBox("Set as active account", true);
  private final JBTextField serverField = new JBTextField(24);
  private final JBTextField portField = new JBTextField(8);
  private final JBCheckBox useTlsCheckBox = new JBCheckBox("Use TLS", true);
  private final JBCheckBox useSaslCheckBox = new JBCheckBox("Use SASL", true);

  public AddAccountDialog(
      @Nullable Project project,
      @Nullable Component parent,
      @NotNull XMPPAccountStore accountStore) {
    this(project, parent, accountStore, null);
  }

  public AddAccountDialog(
      @Nullable Project project,
      @Nullable Component parent,
      @NotNull XMPPAccountStore accountStore,
      @Nullable XMPPAccount editingAccount) {
    super(project, parent, false, IdeModalityType.IDE);
    this.accountStore = accountStore;
    this.editingAccount = editingAccount;

    if (editingAccount != null) {
      setTitle("Edit XMPP Account");
      setOKButtonText("Save Account");
      jidField.setText(editingAccount.getUsername() + "@" + editingAccount.getDomain());
      passwordField.getEmptyText().setText("Leave blank to keep existing password");
      serverField.setText(editingAccount.getServer() == null ? "" : editingAccount.getServer());
      portField.setText(
          editingAccount.getPort() > 0 ? String.valueOf(editingAccount.getPort()) : "");
      useTlsCheckBox.setSelected(editingAccount.useTLS());
      useSaslCheckBox.setSelected(editingAccount.useSASL());
      setActiveCheckBox.setSelected(editingAccount.equals(accountStore.getDefaultAccount()));
    } else {
      setTitle("Add XMPP Account");
      setOKButtonText("Add Account");
    }

    jidField.getEmptyText().setText("alice@example.org");
    serverField.getEmptyText().setText("Leave blank for DNS lookup");
    portField.getEmptyText().setText("0 (default)");

    init();
  }

  @Override
  public @Nullable JComponent getPreferredFocusedComponent() {
    return jidField;
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel securityRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(12), 0));
    securityRow.add(useTlsCheckBox);
    securityRow.add(useSaslCheckBox);

    JPanel panel =
        FormBuilder.createFormBuilder()
            .addLabeledComponent("XMPP JID:", jidField)
            .addLabeledComponent("Password:", passwordField)
            .addComponent(setActiveCheckBox)
            .addVerticalGap(JBUI.scale(6))
            .addComponent(new TitledSeparator("Advanced (Optional)"))
            .addLabeledComponent("Server:", serverField)
            .addLabeledComponent("Port:", portField)
            .addLabeledComponent("Security:", securityRow)
            .getPanel();
    panel.setBorder(JBUI.Borders.empty(4));
    return panel;
  }

  @Override
  protected @Nullable ValidationInfo doValidate() {
    ValidationError error =
        validateInput(
            jidField.getText(),
            new String(passwordField.getPassword()),
            portField.getText(),
            accountStore,
            editingAccount);
    if (error == null) {
      return null;
    }
    JComponent target;
    switch (error.field) {
      case JID:
        target = jidField;
        break;
      case PASSWORD:
        target = passwordField;
        break;
      case PORT:
      default:
        target = portField;
        break;
    }
    return new ValidationInfo(error.message, target);
  }

  /**
   * Validates account creation fields without showing separate popups. Returns {@code null} when
   * all inputs are valid.
   */
  @Nullable
  public static ValidationError validateInput(
      @Nullable String jidRaw,
      @Nullable String password,
      @Nullable String portRaw,
      @NotNull XMPPAccountStore accountStore) {
    return validateInput(jidRaw, password, portRaw, accountStore, null);
  }

  /**
   * Validates account creation or editing fields. When {@code editingAccount} is non-null, a blank
   * password preserves the existing password and duplicates against {@code editingAccount} itself
   * are ignored.
   */
  @Nullable
  public static ValidationError validateInput(
      @Nullable String jidRaw,
      @Nullable String password,
      @Nullable String portRaw,
      @NotNull XMPPAccountStore accountStore,
      @Nullable XMPPAccount editingAccount) {
    String trimmedJid = jidRaw != null ? jidRaw.trim() : "";
    if (trimmedJid.isEmpty()) {
      return new ValidationError(Field.JID, "Enter an XMPP JID (user@domain).");
    }

    JID jid = new JID(trimmedJid);
    if (!jid.isValid() || jid.getName().isEmpty() || jid.getDomain().isEmpty()) {
      return new ValidationError(Field.JID, "Invalid JID. Expected format: user@domain");
    }

    for (XMPPAccount existing : accountStore.getAllAccounts()) {
      if (editingAccount != null && existing.equals(editingAccount)) {
        continue;
      }
      if (existing.getUsername().equalsIgnoreCase(jid.getName())
          && existing.getDomain().equalsIgnoreCase(jid.getDomain())) {
        return new ValidationError(Field.JID, "Account '" + trimmedJid + "' already exists.");
      }
    }

    if (editingAccount == null && (password == null || password.isEmpty())) {
      return new ValidationError(Field.PASSWORD, "Password must not be empty.");
    }

    String trimmedPort = portRaw != null ? portRaw.trim() : "";
    if (!trimmedPort.isEmpty()) {
      try {
        int port = Integer.parseInt(trimmedPort);
        if (port < 0 || port > 65535) {
          return new ValidationError(Field.PORT, "Port must be between 0 and 65535.");
        }
      } catch (NumberFormatException e) {
        return new ValidationError(Field.PORT, "Port must be a valid integer (0-65535).");
      }
    }

    return null;
  }

  /** Parses an optional port string into an integer (`0` when empty). */
  public static int parsePort(@Nullable String portRaw) {
    String trimmed = portRaw != null ? portRaw.trim() : "";
    return trimmed.isEmpty() ? 0 : Integer.parseInt(trimmed);
  }

  /** Creates the account in {@code accountStore} using the current form values. */
  @NotNull
  public static XMPPAccount createAccountInStore(
      @NotNull XMPPAccountStore accountStore,
      @NotNull String jidRaw,
      @NotNull String password,
      @Nullable String serverRaw,
      @Nullable String portRaw,
      boolean useTls,
      boolean useSasl,
      boolean setActive) {
    JID jid = new JID(jidRaw.trim());
    String server = serverRaw != null ? serverRaw.trim() : "";
    int port = parsePort(portRaw);

    XMPPAccount account =
        accountStore.createAccount(
            jid.getName(), password, jid.getDomain(), server, port, useTls, useSasl);
    if (setActive) {
      accountStore.setDefaultAccount(account);
    }
    return account;
  }

  /** Shows the dialog and creates the account if the user confirms with OK. */
  @Nullable
  public static XMPPAccount showAndCreateAccount(
      @Nullable Project project,
      @Nullable Component parent,
      @NotNull XMPPAccountStore accountStore) {
    AddAccountDialog dialog = new AddAccountDialog(project, parent, accountStore);
    if (!dialog.showAndGet()) {
      return null;
    }

    return createAccountInStore(
        accountStore,
        dialog.jidField.getText(),
        new String(dialog.passwordField.getPassword()),
        dialog.serverField.getText(),
        dialog.portField.getText(),
        dialog.useTlsCheckBox.isSelected(),
        dialog.useSaslCheckBox.isSelected(),
        dialog.setActiveCheckBox.isSelected());
  }

  /**
   * Shows the dialog pre-filled with {@code account} and updates it in {@code accountStore}. Leaving
   * the password field blank keeps the existing password unchanged.
   */
  public static boolean showAndEditAccount(
      @Nullable Project project,
      @Nullable Component parent,
      @NotNull XMPPAccountStore accountStore,
      @NotNull XMPPAccount account) {
    AddAccountDialog dialog = new AddAccountDialog(project, parent, accountStore, account);
    if (!dialog.showAndGet()) {
      return false;
    }

    JID jid = new JID(dialog.jidField.getText().trim());
    String enteredPassword = new String(dialog.passwordField.getPassword());
    String effectivePassword =
        enteredPassword.isEmpty() ? account.getPassword() : enteredPassword;
    String server = dialog.serverField.getText().trim();
    int port = parsePort(dialog.portField.getText());
    boolean useTls = dialog.useTlsCheckBox.isSelected();
    boolean useSasl = dialog.useSaslCheckBox.isSelected();
    boolean wasDefault = account.equals(accountStore.getDefaultAccount());

    accountStore.changeAccountData(
        account, jid.getName(), effectivePassword, jid.getDomain(), server, port, useTls, useSasl);

    if (dialog.setActiveCheckBox.isSelected() || wasDefault) {
      for (XMPPAccount candidate : accountStore.getAllAccounts()) {
        if (candidate.getUsername().equals(jid.getName())
            && candidate.getDomain().equals(jid.getDomain())) {
          if (dialog.setActiveCheckBox.isSelected()) {
            accountStore.setDefaultAccount(candidate);
          }
          break;
        }
      }
    }
    return true;
  }
}
