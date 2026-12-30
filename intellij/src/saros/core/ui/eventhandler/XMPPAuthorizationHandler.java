package saros.core.ui.eventhandler;

import com.intellij.openapi.project.Project;
import org.apache.log4j.Logger;
import saros.intellij.runtime.EDTExecutor;
import saros.intellij.ui.dialogs.AcceptContactDialog;
import saros.intellij.ui.util.UIProjectUtils;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.net.xmpp.subscription.SubscriptionHandler;
import saros.net.xmpp.subscription.SubscriptionListener;

/** Handler for accepting or rejecting incoming XMPP subscription requests with optional nickname. */
public class XMPPAuthorizationHandler {
  private static final Logger log = Logger.getLogger(XMPPAuthorizationHandler.class);

  private final UIProjectUtils projectUtils;
  private final SubscriptionHandler subscriptionHandler;
  private final XMPPContactsService contactsService;

  @SuppressWarnings("FieldCanBeLocal")
  private final SubscriptionListener subscriptionListener =
      new SubscriptionListener() {

        @Override
        public void subscriptionRequestReceived(final JID jid) {
          projectUtils.runWithProject(
              project -> EDTExecutor.invokeLater(() -> handleAuthorizationRequest(project, jid)));
        }
      };

  public XMPPAuthorizationHandler(
      final SubscriptionHandler subscriptionHandler,
      final XMPPContactsService contactsService,
      UIProjectUtils projectUtils) {
    this.subscriptionHandler = subscriptionHandler;
    this.contactsService = contactsService;
    this.subscriptionHandler.addSubscriptionListener(subscriptionListener);
    this.projectUtils = projectUtils;
  }

  private void handleAuthorizationRequest(Project project, final JID jid) {
    AcceptContactDialog dialog = new AcceptContactDialog(project, jid);
    dialog.setTitle("Contact Request from " + jid.getBareJID());
    if (dialog.showAndGet()) {
      String nickname = dialog.getNickname();
      subscriptionHandler.addSubscription(jid, true);
      if (!nickname.isEmpty() && contactsService != null) {
        contactsService
            .getContact(jid.getBase())
            .ifPresent(
                contact -> {
                  try {
                    contactsService.renameContact(contact, nickname);
                  } catch (RuntimeException e) {
                    log.debug("Could not set nickname for " + jid.getBareJID(), e);
                  }
                });
      }
    } else {
      subscriptionHandler.removeSubscription(jid);
    }
  }
}
