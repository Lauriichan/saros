package saros.ui.views;

import org.apache.log4j.Logger;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;
import saros.communication.chat.IChat;
import saros.net.xmpp.JID;
import saros.ui.util.SWTUtils;
import saros.ui.widgets.chat.ChatRoomsComposite;

/**
 * Dedicated dockable Eclipse View for Saros session and 1-on-1 contact chats. Hosts {@link
 * ChatRoomsComposite} with zero outer margins so the top tabs sit flush with the view frame.
 */
public class SarosChatView extends ViewPart {

  public static final String ID = "saros.ui.views.SarosChatView";

  private static final Logger log = Logger.getLogger(SarosChatView.class);

  private ChatRoomsComposite chatRooms;

  @Override
  public void createPartControl(Composite parent) {
    FillLayout layout = new FillLayout();
    layout.marginWidth = 0;
    layout.marginHeight = 0;
    parent.setLayout(layout);

    chatRooms = new ChatRoomsComposite(parent, SWT.NONE);
  }

  @Override
  public void setFocus() {
    if (chatRooms != null && !chatRooms.isDisposed()) {
      chatRooms.setFocus();
    }
  }

  @Override
  public void dispose() {
    if (chatRooms != null && !chatRooms.isDisposed()) {
      chatRooms.dispose();
    }
    chatRooms = null;
    super.dispose();
  }

  public void openChat(JID jid, boolean activate) {
    if (chatRooms != null && !chatRooms.isDisposed() && jid != null) {
      chatRooms.openChat(jid, activate);
    }
  }

  public void openChat(IChat chat, boolean activate) {
    if (chatRooms != null && !chatRooms.isDisposed() && chat != null) {
      chatRooms.openChat(chat, activate);
    }
  }

  public ChatRoomsComposite getChatRooms() {
    return chatRooms;
  }

  /**
   * Ensures the {@link SarosChatView} is opened on the active workbench page. Must be called on the
   * SWT UI thread.
   */
  public static SarosChatView showView(boolean activate) {
    IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
    if (window == null) {
      return null;
    }
    IWorkbenchPage page = window.getActivePage();
    if (page == null) {
      return null;
    }
    try {
      int mode = activate ? IWorkbenchPage.VIEW_ACTIVATE : IWorkbenchPage.VIEW_VISIBLE;
      IViewPart part = page.showView(ID, null, mode);
      return part instanceof SarosChatView ? (SarosChatView) part : null;
    } catch (PartInitException e) {
      log.error("Could not open Saros Chat view", e);
      return null;
    }
  }

  /** Opens {@link SarosChatView} asynchronously and selects/creates the 1-on-1 chat tab. */
  public static void showAndOpenChat(JID jid, boolean activate) {
    if (jid == null) {
      return;
    }
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          SarosChatView view = showView(activate);
          if (view != null) {
            view.openChat(jid, activate);
          }
        });
  }

  /** Opens {@link SarosChatView} asynchronously and selects/creates the given chat tab. */
  public static void showAndOpenChat(IChat chat, boolean activate) {
    if (chat == null) {
      return;
    }
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          SarosChatView view = showView(activate);
          if (view != null) {
            view.openChat(chat, activate);
          }
        });
  }
}
