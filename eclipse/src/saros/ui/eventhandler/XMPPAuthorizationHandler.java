package saros.ui.eventhandler;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.log4j.Logger;
import org.eclipse.jface.window.Window;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.IContactsUpdate;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.net.xmpp.subscription.SubscriptionHandler;
import saros.net.xmpp.subscription.SubscriptionListener;
import saros.ui.dialogs.AcceptContactDialog;
import saros.ui.util.SWTUtils;

/** Handler for accepting or rejecting incoming XMPP subscription requests. */
public class XMPPAuthorizationHandler {

  private static final Logger log = Logger.getLogger(XMPPAuthorizationHandler.class);

  private final SubscriptionHandler subscriptionHandler;
  private final XMPPContactsService contactsService;

  private final SubscriptionListener subscriptionListener =
      new SubscriptionListener() {

        @Override
        public void subscriptionRequestReceived(final JID jid) {
          SWTUtils.runSafeSWTAsync(log, () -> handleAuthorizationRequest(jid));
        }
      };

  public XMPPAuthorizationHandler(
      final SubscriptionHandler subscriptionHandler, final XMPPContactsService contactsService) {
    this.subscriptionHandler = subscriptionHandler;
    this.contactsService = contactsService;
    this.subscriptionHandler.addSubscriptionListener(subscriptionListener);
  }

  private void handleAuthorizationRequest(final JID jid) {
    AcceptContactDialog dialog = new AcceptContactDialog(SWTUtils.getShell(), jid);
    if (dialog.open() == Window.OK) {
      String nickname = dialog.getNickname();
      subscriptionHandler.addSubscription(jid, true);
      if (nickname != null && !nickname.isEmpty() && contactsService != null) {
        applyNicknameWhenAvailable(jid, nickname);
      }
    } else {
      subscriptionHandler.removeSubscription(jid);
    }
  }

  private void applyNicknameWhenAvailable(final JID jid, final String nickname) {
    final String baseJid = jid.getBareJID().getBase();
    Optional<XMPPContact> existing = contactsService.getContact(baseJid);
    if (existing.isPresent()) {
      contactsService.renameContact(existing.get(), nickname);
      return;
    }

    final AtomicBoolean applied = new AtomicBoolean(false);
    final IContactsUpdate[] listenerHolder = new IContactsUpdate[1];
    listenerHolder[0] =
        (contactOpt, updateType) -> {
          if (updateType != IContactsUpdate.UpdateType.ADDED
              && updateType != IContactsUpdate.UpdateType.STATUS) {
            return;
          }
          if (!contactOpt.isPresent()) {
            return;
          }
          XMPPContact contact = contactOpt.get();
          if (!baseJid.equalsIgnoreCase(contact.getBareJid().getBase())) {
            return;
          }
          if (applied.compareAndSet(false, true)) {
            contactsService.removeListener(listenerHolder[0]);
            contactsService.renameContact(contact, nickname);
          }
        };
    contactsService.addListener(listenerHolder[0]);

    // Re-check in case the contact arrived between getContact and addListener.
    Optional<XMPPContact> recheck = contactsService.getContact(baseJid);
    if (recheck.isPresent() && applied.compareAndSet(false, true)) {
      contactsService.removeListener(listenerHolder[0]);
      contactsService.renameContact(recheck.get(), nickname);
    }
  }
}
