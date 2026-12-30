package saros.ui.actions;

import java.util.List;
import org.apache.log4j.Logger;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.ISelectionListener;
import org.eclipse.ui.IWorkbenchPart;
import saros.SarosPluginContext;
import saros.communication.connection.ConnectionHandler;
import saros.communication.connection.IConnectionStateListener;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.User;
import saros.ui.ImageManager;
import saros.ui.Messages;
import saros.ui.util.SWTUtils;
import saros.ui.util.selection.SelectionUtils;
import saros.ui.util.selection.retriever.SelectionRetrieverFactory;
import saros.util.ThreadUtils;

/**
 * Sets a local nickname override for any selected XMPP contact or remote session participant
 * (without sending a friend/subscription request). If the user is on the XMPP roster and connected,
 * updates the roster alias as well.
 */
public class RenameContactAction extends Action {

  public static final String ACTION_ID = RenameContactAction.class.getName();

  private static final Logger log = Logger.getLogger(RenameContactAction.class);

  private final Runnable afterChange;

  private IConnectionStateListener connectionListener = (state, error) -> updateEnablement();

  protected ISelectionListener selectionListener =
      new ISelectionListener() {
        @Override
        public void selectionChanged(IWorkbenchPart part, ISelection selection) {
          updateEnablement();
        }
      };

  @Inject private ConnectionHandler connectionHandler;
  @Inject private XMPPContactsService contactsService;
  @Inject private Preferences preferences;

  public RenameContactAction() {
    this(null);
  }

  public RenameContactAction(Runnable afterChange) {
    super("Change Nickname\u2026");
    this.afterChange = afterChange;

    setId(ACTION_ID);
    setToolTipText("Set a local nickname for this user (no contact request required)");
    setImageDescriptor(ImageManager.ETOOL_EDIT);

    SarosPluginContext.initComponent(this);

    connectionHandler.addConnectionStateListener(connectionListener);

    SelectionUtils.getSelectionService().addSelectionListener(selectionListener);
    updateEnablement();
  }

  private boolean isLocalJid(JID jid) {
    if (jid == null) {
      return false;
    }
    JID local = connectionHandler != null ? connectionHandler.getLocalJID() : null;
    return local != null && jid.getBareJID().equals(local.getBareJID());
  }

  protected void updateEnablement() {
    List<XMPPContact> contacts =
        SelectionRetrieverFactory.getSelectionRetriever(XMPPContact.class).getSelection();
    if (contacts.size() == 1 && !isLocalJid(contacts.get(0).getBareJid())) {
      setEnabled(true);
      return;
    }

    List<User> users = SelectionRetrieverFactory.getSelectionRetriever(User.class).getSelection();
    setEnabled(users.size() == 1 && !users.get(0).isLocal());
  }

  @Override
  public void run() {
    ThreadUtils.runSafeSync(
        log,
        () -> {
          XMPPContact contact = null;
          JID targetJid = null;

          List<XMPPContact> selectedRosterEntries =
              SelectionRetrieverFactory.getSelectionRetriever(XMPPContact.class).getSelection();
          if (selectedRosterEntries.size() == 1) {
            contact = selectedRosterEntries.get(0);
            targetJid = contact.getBareJid();
          } else {
            List<User> selectedUsers =
                SelectionRetrieverFactory.getSelectionRetriever(User.class).getSelection();
            if (selectedUsers.size() == 1 && !selectedUsers.get(0).isLocal()) {
              targetJid = selectedUsers.get(0).getJID().getBareJID();
              if (contactsService != null) {
                contact = contactsService.getContact(targetJid.getBase()).orElse(null);
              }
            }
          }

          if (targetJid == null || isLocalJid(targetJid)) {
            log.warn("No valid remote user selected for nickname change.");
            return;
          }

          Shell shell = SWTUtils.getShell();
          assert shell != null : "Action should not be run if the display is disposed";

          String override = preferences != null ? preferences.getRemoteNickname(targetJid) : "";
          String initial =
              !override.isEmpty()
                  ? override
                  : (contact != null ? contact.getNickname().orElse("") : "");

          String message =
              "Enter a local nickname for "
                  + targetJid.getBase()
                  + " (leave empty to reset; no contact request will be sent):";

          InputDialog dialog =
              new InputDialog(
                  shell, Messages.RenameContactAction_new_nickname_dialog_title, message, initial, null);

          if (dialog.open() != Window.OK) {
            return;
          }

          String newNickname = dialog.getValue() != null ? dialog.getValue().trim() : "";
          if (preferences != null) {
            preferences.setRemoteNickname(targetJid, newNickname);
          }
          if (contact != null && connectionHandler.isConnected() && contactsService != null) {
            try {
              contactsService.renameContact(contact, newNickname);
            } catch (RuntimeException e) {
              log.warn("Could not update XMPP roster nickname for " + targetJid.getBase(), e);
            }
          }
          if (afterChange != null) {
            SWTUtils.runSafeSWTAsync(log, afterChange);
          }
        });
  }

  public void dispose() {
    SelectionUtils.getSelectionService().removeSelectionListener(selectionListener);
    connectionHandler.removeConnectionStateListener(connectionListener);
  }
}
