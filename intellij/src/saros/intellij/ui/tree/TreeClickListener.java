package saros.intellij.ui.tree;

import com.intellij.icons.AllIcons;
import com.intellij.ide.impl.ProjectUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.JBMenuItem;
import com.intellij.openapi.ui.JBPopupMenu;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Paths;
import javax.swing.JPopupMenu;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import saros.SarosPluginContext;
import saros.editor.IEditorManager;
import saros.filesystem.IReferencePoint;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.ui.SarosChatToolWindowFactory;
import saros.intellij.ui.util.NotificationPanel;
import saros.net.xmpp.contact.ContactStatus;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

/** Tree click listener for showing {@link StartSessionContactPopMenu} or {@link SessionPopMenu}. */
public class TreeClickListener extends MouseAdapter {
  private final SessionAndContactsTreeView treeView;
  private JTree tree;

  @Inject private ISarosSessionManager sessionManager;
  @Inject private XMPPContactsService contactsService;

  public TreeClickListener(SessionAndContactsTreeView treeView) {
    SarosPluginContext.initComponent(this);
    this.treeView = treeView;
    tree = treeView;
  }

  @Override
  public void mouseClicked(MouseEvent e) {
    if (e.getClickCount() == 2 && !e.isPopupTrigger()) {
      handleDoubleClick(e);
    }
  }

  private void handleDoubleClick(MouseEvent e) {
    TreePath selPath = tree.getPathForLocation(e.getX(), e.getY());
    if (selPath == null || !(selPath.getLastPathComponent() instanceof DefaultMutableTreeNode)) {
      return;
    }
    DefaultMutableTreeNode node = (DefaultMutableTreeNode) selPath.getLastPathComponent();
    if (node.getUserObject() instanceof SessionTreeRootNode.ReferencePointInfo) {
      IReferencePoint refPoint =
          ((SessionTreeRootNode.ReferencePointInfo) node.getUserObject()).getReferencePoint();
      if (refPoint instanceof IntellijReferencePoint) {
        String path = ((IntellijReferencePoint) refPoint).getVirtualFile().getPath();
        ApplicationManager.getApplication()
            .invokeLater(
                () -> ProjectUtil.openOrImport(Paths.get(path), null, true));
      }
    } else if (node.getUserObject() instanceof SessionTreeRootNode.ActiveEditorInfo) {
      SessionTreeRootNode.ActiveEditorInfo editorInfo =
          (SessionTreeRootNode.ActiveEditorInfo) node.getUserObject();
      if (!editorInfo.isSharedFile()) {
        return;
      }
      ISarosSession session = sessionManager.getSession();
      IEditorManager editorManager =
          session != null ? session.getComponent(IEditorManager.class) : null;
      if (editorManager == null) {
        return;
      }
      ApplicationManager.getApplication()
          .invokeLater(
              () -> {
                if (editorInfo.user != null && !editorInfo.user.isLocal()) {
                  editorManager.jumpToUser(editorInfo.user);
                } else {
                  editorManager.openEditor(editorInfo.file, true);
                }
              });
    }
  }

  @Override
  public void mousePressed(MouseEvent e) {
    if (e.isPopupTrigger()) {
      doPop(e);
    }
  }

  @Override
  public void mouseReleased(MouseEvent e) {
    if (e.isPopupTrigger()) {
      doPop(e);
    }
  }

  private void doPop(MouseEvent e) {
    TreePath selPath = tree.getPathForLocation(e.getX(), e.getY());
    if (selPath == null || selPath.getParentPath() == null) {
      return;
    }

    tree.setSelectionPath(selPath);

    if (selPath.getLastPathComponent() instanceof DefaultMutableTreeNode) {
      DefaultMutableTreeNode node = (DefaultMutableTreeNode) selPath.getLastPathComponent();
      if (node.getUserObject() instanceof ContactTreeRootNode.ContactInfo) {
        ContactTreeRootNode.ContactInfo contactInfo =
            (ContactTreeRootNode.ContactInfo) node.getUserObject();
        JPopupMenu menu = null;

        if (contactInfo.isOnline()) {
          ISarosSession sarosSession = sessionManager.getSession();
          boolean isSessionRunning = sarosSession != null;
          boolean isHost = isSessionRunning && sarosSession.isHost();

          if (!isSessionRunning) {
            menu = new StartSessionContactPopMenu(contactInfo);
          } else if (isHost) {
            menu = new InviteToSessionContactPopMenu(contactInfo);
          }

          if (menu == null) {
            menu = new JBPopupMenu();
          } else {
            menu.addSeparator();
          }
          JBMenuItem openChatItem =
              new JBMenuItem("Open Chat", AllIcons.Toolwindows.ToolWindowMessages);
          openChatItem.addActionListener(
              ev ->
                  SarosChatToolWindowFactory.openSingleUserChat(
                      treeView.getProject(), contactInfo.getJid(), true));
          menu.add(openChatItem);

          JBMenuItem sendFileItem = new JBMenuItem("Send File...", AllIcons.Actions.Upload);
          sendFileItem.addActionListener(
              ev -> SessionPopMenu.showSendFileDialog(contactInfo.getJid(), treeView));
          menu.add(sendFileItem);
        }

        if (menu == null) {
          menu = new JBPopupMenu();
        } else {
          menu.addSeparator();
        }
        ContactStatus.Type statusType = contactInfo.getStatusType();
        if (statusType == ContactStatus.Type.SUBSCRIPTION_CANCELED
            || statusType == ContactStatus.Type.SUBSCRIPTION_PENDING) {
          JBMenuItem requestSubscriptionItem =
              new JBMenuItem("Send Contact Request", AllIcons.General.Add);
          requestSubscriptionItem.addActionListener(
              ev -> {
                if (contactsService != null) {
                  contactsService.requestSubscription(contactInfo.getXmppContact());
                  NotificationPanel.showInformation(
                      "Sent contact request to " + contactInfo.getJid() + ".",
                      "Contact Request Sent");
                }
              });
          menu.add(requestSubscriptionItem);
          menu.addSeparator();
        }
        JBMenuItem renameItem = new JBMenuItem("Change Nickname...", AllIcons.Actions.Edit);
        renameItem.addActionListener(
            ev -> SessionPopMenu.showRenameContactDialog(contactInfo.getJid(), treeView));
        menu.add(renameItem);

        JBMenuItem deleteItem = new JBMenuItem("Delete Contact...", AllIcons.General.Remove);
        deleteItem.addActionListener(
            ev -> SessionPopMenu.showDeleteContactDialog(contactInfo.getJid(), treeView));
        menu.add(deleteItem);

        menu.show(e.getComponent(), e.getX(), e.getY());

      } else if (node.getUserObject() instanceof SessionTreeRootNode.UserInfo) {
        SessionTreeRootNode.UserInfo userInfo = (SessionTreeRootNode.UserInfo) node.getUserObject();
        User user = userInfo.getUser();
        ISarosSession sarosSession = sessionManager.getSession();

        if (sarosSession != null) {
          SessionPopMenu menu = new SessionPopMenu(user, sarosSession, treeView);
          menu.show(e.getComponent(), e.getX(), e.getY());
        }

      } else if (node.getUserObject() instanceof SessionTreeRootNode.SessionInfo) {

        // TODO implement behavior when clicking on session entry
      }
    }
  }
}
