package saros.intellij.ui.views.buttons;

import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.JBMenuItem;
import com.intellij.openapi.ui.JBPopupMenu;
import java.text.MessageFormat;
import java.util.List;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import saros.SarosPluginContext;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.communication.connection.ConnectionHandler;
import saros.communication.connection.IConnectionStateListener;
import saros.exceptions.IllegalAWTContextException;
import saros.net.ConnectionState;
import saros.intellij.ui.Messages;
import saros.intellij.ui.actions.AbstractSarosAction;
import saros.intellij.ui.actions.ConnectServerAction;
import saros.intellij.ui.actions.DisconnectServerAction;
import saros.intellij.ui.dialogs.AddAccountDialog;
import saros.intellij.ui.dialogs.RemoveAccountDialog;
import saros.intellij.ui.preferences.SarosConfigurable;
import saros.intellij.ui.util.IconManager;
import saros.intellij.ui.util.SafeDialogUtils;
import saros.net.xmpp.JID;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSessionManager;
import saros.util.ThreadUtils;

/** Implementation of connect XMPP/jabber server button */
public class ConnectButton extends AbstractToolbarButton {
  private static final Logger log = Logger.getLogger(ConnectButton.class);

  private static final String USER_ID_SEPARATOR = "@";

  private final JPopupMenu popupMenu;

  private final JMenuItem addAccountItem;
  private final JMenuItem removeAccountItem;
  private final JMenuItem manageAccountsItem;
  private final JMenuItem createAccountItem;
  private final JMenuItem disconnectItem;

  private final AbstractSarosAction disconnectAction;
  private final ConnectServerAction connectAction;

  @Inject private XMPPAccountStore accountStore;
  @Inject private ConnectionHandler connectionHandler;
  @Inject private ISarosSessionManager sarosSessionManager;

  private final IConnectionStateListener connectionStateListener =
      (state, error) -> updateConnectionTooltip(state);

  public ConnectButton(@NotNull Project project) {
    super(
        project,
        ConnectServerAction.NAME,
        Messages.ConnectButton_tooltip,
        IconManager.CONNECT_ICON);

    SarosPluginContext.initComponent(this);

    disconnectAction = new DisconnectServerAction(project);
    connectAction = new ConnectServerAction(project);

    popupMenu = new JBPopupMenu();

    addAccountItem = createAddAccountMenuItem();
    removeAccountItem = createRemoveAccountMenuItem();
    manageAccountsItem = createManageAccountsMenuItem();
    createAccountItem = createCreateAccountMenuItem();
    disconnectItem = createDisconnectMenuItem();

    popupMenu.setForeground(FOREGROUND_COLOR);
    popupMenu.setBackground(BACKGROUND_COLOR);

    addMenuItems();

    if (connectionHandler != null) {
      connectionHandler.addConnectionStateListener(connectionStateListener);
      updateConnectionTooltip(connectionHandler.getConnectionState());
    }

    addActionListener(actionEvent -> performPrimaryAction());
  }

  /**
   * Eclipse-style primary Connect click: disconnects when connected/connecting, otherwise connects
   * immediately with this IDE's default account (or prompts to create one when none exist).
   */
  public void performPrimaryAction() {
    ConnectionState state =
        connectionHandler != null
            ? connectionHandler.getConnectionState()
            : ConnectionState.NOT_CONNECTED;
    if (state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING) {
      disconnectAction.execute();
      return;
    }

    if (accountStore.isEmpty()) {
      XMPPAccount account = createNewAccount();
      if (account != null) {
        addMenuItems();
        askToConnectToAccount(account);
      }
      return;
    }

    XMPPAccount target = accountStore.getDefaultAccount();
    if (target == null) {
      List<XMPPAccount> all = accountStore.getAllAccounts();
      if (!all.isEmpty()) {
        target = all.get(0);
      }
    }
    if (target != null) {
      connectAction.executeWithUser(target.getUsername() + USER_ID_SEPARATOR + target.getDomain());
    }
  }

  public void showPopupMenu(@NotNull java.awt.Component invoker, int x, int y) {
    addMenuItems();
    popupMenu.show(invoker, x, y);
  }

  private JMenuItem createAddAccountMenuItem() {
    JMenuItem addAccountItem = getPreconfiguredMenuItem(Messages.ConnectButton_add_account);

    addAccountItem.addActionListener(
        actionEvent -> {
          XMPPAccount account = createNewAccount();

          if (account == null) {
            return;
          }

          addMenuItems();

          askToConnectToAccount(account);
        });

    return addAccountItem;
  }

  private JMenuItem createRemoveAccountMenuItem() {
    JMenuItem removeItem = getPreconfiguredMenuItem("Remove account...");
    removeItem.addActionListener(actionEvent -> removeAccount());
    return removeItem;
  }

  private void removeAccount() {
    List<XMPPAccount> accounts = accountStore.getAllAccounts();
    if (accounts.isEmpty()) {
      return;
    }

    JID localJid = connectionHandler.getLocalJID();
    String connectedBareJid = localJid != null ? localJid.getBareJID().toString() : null;

    RemoveAccountDialog dialog =
        new RemoveAccountDialog(
            project, accounts, accountStore.getDefaultAccount(), connectedBareJid);
    if (!dialog.showAndGet()) {
      return;
    }

    XMPPAccount selected = dialog.getSelectedAccount();
    if (selected == null) {
      return;
    }

    String selectedBareJid = selected.getUsername() + USER_ID_SEPARATOR + selected.getDomain();
    boolean isConnected =
        connectedBareJid != null && connectedBareJid.equalsIgnoreCase(selectedBareJid);

    if (isConnected && sarosSessionManager.getSession() != null) {
      SafeDialogUtils.showError(
          project,
          "Cannot remove account '"
              + selectedBareJid
              + "' while it is connected in an active session. Leave the session first.",
          "Remove XMPP Account");
      return;
    }

    try {
      boolean confirmed =
          SafeDialogUtils.showYesNoDialog(
              project,
              "Remove XMPP account '"
                  + selectedBareJid
                  + "'?"
                  + (isConnected ? "\n\nThis will disconnect the active connection first." : ""),
              "Remove XMPP Account");
      if (!confirmed) {
        return;
      }
    } catch (IllegalAWTContextException e) {
      log.error("Failed to show account removal confirmation dialog.", e);
      return;
    }

    if (isConnected) {
      ThreadUtils.runSafeAsync(
          "Disconnecting before removing account " + selectedBareJid,
          log,
          () -> {
            connectionHandler.disconnect();
            accountStore.deleteAccount(selected);
            javax.swing.SwingUtilities.invokeLater(this::addMenuItems);
          });
    } else {
      accountStore.deleteAccount(selected);
      addMenuItems();
    }
  }

  private JMenuItem createCreateAccountMenuItem() {
    JMenuItem createAccountItem = getPreconfiguredMenuItem(Messages.ConnectButton_create_account);

    createAccountItem.addActionListener(
        (actionEvent) ->
            SafeDialogUtils.showInfo(
                project,
                Messages.ConnectButton_create_account_message,
                Messages.ConnectButton_create_account_title));

    return createAccountItem;
  }

  private JMenuItem createManageAccountsMenuItem() {
    JMenuItem manageItem = getPreconfiguredMenuItem("Manage Accounts...");
    manageItem.addActionListener(
        actionEvent ->
            ShowSettingsUtil.getInstance().showSettingsDialog(project, SarosConfigurable.class));
    return manageItem;
  }

  private JMenuItem createDisconnectMenuItem() {
    JMenuItem disconnectItem = getPreconfiguredMenuItem(Messages.ConnectButton_disconnect);

    disconnectItem.addActionListener(actionEvent -> disconnectAction.execute());

    return disconnectItem;
  }

  private void updateConnectionTooltip(ConnectionState state) {
    javax.swing.SwingUtilities.invokeLater(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          if (state == ConnectionState.CONNECTED && connectionHandler != null) {
            JID localJid = connectionHandler.getLocalJID();
            String jidText = localJid != null ? localJid.getBareJID().toString() : "XMPP";
            setToolTipText("Disconnect (" + jidText + ")");
          } else if (state == ConnectionState.CONNECTING) {
            setToolTipText("Connecting...");
          } else {
            XMPPAccount defaultAcc = accountStore != null ? accountStore.getDefaultAccount() : null;
            if (defaultAcc == null && accountStore != null && !accountStore.isEmpty()) {
              defaultAcc = accountStore.getAllAccounts().get(0);
            }
            if (defaultAcc != null) {
              setToolTipText(
                  "Connect ("
                      + defaultAcc.getUsername()
                      + USER_ID_SEPARATOR
                      + defaultAcc.getDomain()
                      + ")");
            } else {
              setToolTipText(Messages.ConnectButton_tooltip);
            }
          }
        });
  }

  @Override
  public void dispose() {
    if (connectionHandler != null) {
      connectionHandler.removeConnectionStateListener(connectionStateListener);
    }
  }

  private void addMenuItems() {
    popupMenu.removeAll();
    XMPPAccount defaultAcc = accountStore.getDefaultAccount();
    ConnectionState state =
        connectionHandler != null
            ? connectionHandler.getConnectionState()
            : ConnectionState.NOT_CONNECTED;
    JID localJid = connectionHandler != null ? connectionHandler.getLocalJID() : null;
    String connectedBareJid = localJid != null ? localJid.getBareJID().toString() : null;

    for (XMPPAccount account : accountStore.getAllAccounts()) {
      createAccountMenuItem(account, defaultAcc, state, connectedBareJid);
    }

    popupMenu.addSeparator();
    popupMenu.add(addAccountItem);
    removeAccountItem.setEnabled(!accountStore.isEmpty());
    popupMenu.add(removeAccountItem);
    popupMenu.add(manageAccountsItem);
    popupMenu.add(createAccountItem);
    disconnectItem.setEnabled(
        state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING);
    popupMenu.add(disconnectItem);
  }

  private void createAccountMenuItem(
      XMPPAccount account,
      XMPPAccount defaultAccount,
      ConnectionState state,
      String connectedBareJid) {
    final String bareJid = account.getUsername() + USER_ID_SEPARATOR + account.getDomain();
    boolean isConnected =
        (state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING)
            && connectedBareJid != null
            && connectedBareJid.equalsIgnoreCase(bareJid);
    boolean isDefault = account.equals(defaultAccount);

    StringBuilder label = new StringBuilder(bareJid);
    if (isConnected) {
      label.append(" (connected)");
    }
    if (isDefault) {
      label.append(" (default)");
    }

    JMenuItem accountItem = getPreconfiguredMenuItem(label.toString());
    accountItem.addActionListener(
        actionEvent -> {
          ConnectionState currentState =
              connectionHandler != null
                  ? connectionHandler.getConnectionState()
                  : ConnectionState.NOT_CONNECTED;
          JID currentJid = connectionHandler != null ? connectionHandler.getLocalJID() : null;
          String activeBare = currentJid != null ? currentJid.getBareJID().toString() : null;
          boolean switchingAccount =
              (currentState == ConnectionState.CONNECTED
                      || currentState == ConnectionState.CONNECTING)
                  && activeBare != null
                  && !activeBare.equalsIgnoreCase(bareJid);
          if (switchingAccount) {
            ThreadUtils.runSafeAsync(
                "Switching XMPP account to " + bareJid,
                log,
                () -> {
                  connectionHandler.disconnect();
                  connectAction.executeWithUser(bareJid);
                });
          } else {
            connectAction.executeWithUser(bareJid);
          }
        });
    popupMenu.add(accountItem);
  }

  private void askToConnectToAccount(@NotNull XMPPAccount account) {
    try {
      boolean choseYes =
          SafeDialogUtils.showYesNoDialog(
              project,
              Messages.ConnectButton_connect_to_new_account_message,
              Messages.ConnectButton_connect_to_new_account_title);

      if (choseYes) {
        connectAction.executeWithUser(
            account.getUsername() + USER_ID_SEPARATOR + account.getDomain());
      }

    } catch (IllegalAWTContextException e) {
      log.error("Account creation failed.", e);

      showAccountCreationFailedError(e);
    }
  }

  /**
   * Asks for user id (name@domain), password, and server for a new XMPP account.
   *
   * @return an <code>XMPPAccount</code> with the values entered by the user or <code>null</code> if
   *     the creation was canceled by the user or the user entered at least one illegal value
   */
  private XMPPAccount createNewAccount() {
    try {
      return AddAccountDialog.showAndCreateAccount(project, this, accountStore);
    } catch (IllegalArgumentException e) {
      log.error("Account creation failed", e);
      showAccountCreationFailedError(e);
      return null;
    }
  }

  /**
   * Displays an error notification to the user stating that the account creation failed and
   * displaying the message of the given exception.
   *
   * @param e the exception whose message to display
   */
  private void showAccountCreationFailedError(Exception e) {
    SafeDialogUtils.showError(
        project,
        MessageFormat.format(
            Messages.ConnectButton_account_creation_failed_message, e.getMessage()),
        Messages.ConnectButton_account_creation_failed_title);
  }

  private JMenuItem getPreconfiguredMenuItem(String text) {
    JMenuItem jMenuItem = new JBMenuItem(text);

    jMenuItem.setForeground(FOREGROUND_COLOR);
    jMenuItem.setBackground(BACKGROUND_COLOR);

    return jMenuItem;
  }
}
