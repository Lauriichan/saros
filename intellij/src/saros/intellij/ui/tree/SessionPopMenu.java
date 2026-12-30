package saros.intellij.ui.tree;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.ui.JBMenuItem;
import com.intellij.openapi.ui.JBPopupMenu;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.File;
import java.io.IOException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.editor.FollowModeManager;
import saros.editor.IEditorManager;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.preferences.Preferences;
import saros.intellij.ui.Messages;
import saros.intellij.ui.SarosChatToolWindowFactory;
import saros.intellij.ui.dialogs.ChangeColorDialog;
import saros.intellij.ui.eventhandler.IncomingFileTransferHandler;
import saros.intellij.ui.util.IconManager;
import saros.intellij.ui.util.NotificationPanel;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.net.xmpp.filetransfer.XMPPFileTransfer;
import saros.net.xmpp.filetransfer.XMPPFileTransferManager;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;
import saros.util.ThreadUtils;

/**
 * Native IntelliJ session pop-up menu displaying options to follow/kick a remote participant or
 * change the local participant's color.
 */
class SessionPopMenu extends JBPopupMenu {
  private final User user;
  private final ISarosSession sarosSession;
  @Nullable private final SessionAndContactsTreeView treeView;

  SessionPopMenu(final User user, ISarosSession sarosSession) {
    this(user, sarosSession, null);
  }

  SessionPopMenu(
      final User user,
      ISarosSession sarosSession,
      @Nullable SessionAndContactsTreeView treeView) {
    this.user = user;
    this.sarosSession = sarosSession;
    this.treeView = treeView;

    if (user.equals(sarosSession.getLocalUser())) {
      createMenuItemToChangeColor();
      createMenuItemToChangeNickname();
    } else {
      if (sarosSession.isHost()) {
        createPermissionMenuItems();
        createMenuItemToKickParticipant();
        addSeparator();
      }

      createMenuItemToFollowParticipant();
      createMenuItemToJumpToUser();
      addSeparator();

      createMenuItemToOpenChat();
      createMenuItemToSendFile(user.getJID());
      createMenuItemToRenameRemoteContact(user.getJID());
    }
  }

  private void createPermissionMenuItems() {
    boolean hasWrite = user.hasWriteAccess();

    JBMenuItem grantWrite = new JBMenuItem("Grant Write Access", AllIcons.Actions.Edit);
    grantWrite.setEnabled(!hasWrite);
    grantWrite.addActionListener(
        e ->
            ThreadUtils.runSafeAsync(
                "saros-grant-write",
                org.apache.log4j.Logger.getLogger(SessionPopMenu.class),
                () -> {
                  try {
                    sarosSession.changePermission(user, User.Permission.WRITE_ACCESS);
                  } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                  } catch (Exception ex) {
                    NotificationPanel.showError(
                        "Failed to grant write access: " + ex.getMessage(), "Permissions");
                  }
                }));
    add(grantWrite);

    JBMenuItem restrictReadOnly =
        new JBMenuItem("Restrict to Read-Only Access", AllIcons.Ide.Readonly);
    restrictReadOnly.setEnabled(hasWrite);
    restrictReadOnly.addActionListener(
        e ->
            ThreadUtils.runSafeAsync(
                "saros-restrict-readonly",
                org.apache.log4j.Logger.getLogger(SessionPopMenu.class),
                () -> {
                  try {
                    sarosSession.changePermission(user, User.Permission.READONLY_ACCESS);
                  } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                  } catch (Exception ex) {
                    NotificationPanel.showError(
                        "Failed to restrict to read-only access: " + ex.getMessage(), "Permissions");
                  }
                }));
    add(restrictReadOnly);
  }

  private void createMenuItemToJumpToUser() {
    IEditorManager editorManager = sarosSession.getComponent(IEditorManager.class);
    JBMenuItem jumpItem = new JBMenuItem("Jump to Editing Position", AllIcons.Actions.Find);
    jumpItem.setEnabled(editorManager != null);
    jumpItem.addActionListener(
        e -> {
          IEditorManager mgr = sarosSession.getComponent(IEditorManager.class);
          if (mgr != null) {
            mgr.jumpToUser(user);
          }
        });
    add(jumpItem);
  }

  private void createMenuItemToOpenChat() {
    if (treeView == null) {
      return;
    }
    JBMenuItem openChat =
        new JBMenuItem("Open Chat", AllIcons.Toolwindows.ToolWindowMessages);
    openChat.addActionListener(
        e ->
            SarosChatToolWindowFactory.openSingleUserChat(
                treeView.getProject(), user.getJID(), true));
    add(openChat);
  }

  private void createMenuItemToSendFile(JID targetJid) {
    JBMenuItem sendFileItem = new JBMenuItem("Send File...", AllIcons.Actions.Upload);
    sendFileItem.addActionListener(actionEvent -> showSendFileDialog(targetJid, treeView));
    add(sendFileItem);
  }

  /**
   * Opens a native IntelliJ file chooser and sends the chosen file to {@code targetJid} over XMPP
   * (works both inside and outside a Saros session).
   */
  static void showSendFileDialog(JID targetJid, @Nullable SessionAndContactsTreeView treeView) {
    XMPPContactsService contactsService;
    XMPPFileTransferManager transferManager;
    try {
      saros.context.ContainerContext ctx =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      contactsService = ctx.getComponent(XMPPContactsService.class);
      transferManager = ctx.getComponent(XMPPFileTransferManager.class);
    } catch (RuntimeException ignored) {
      return;
    }
    if (contactsService == null || transferManager == null) {
      return;
    }

    XMPPContact contact = contactsService.getContact(targetJid.getBase()).orElse(null);
    JID onlineJid =
        contact != null
            ? contact.getSarosJid().orElseGet(() -> contact.getOnlineJid().orElse(null))
            : targetJid;
    if (onlineJid == null) {
      NotificationPanel.showWarning(
          "Contact '" + targetJid.getBareJID() + "' is not online.", "Send File");
      return;
    }

    VirtualFile chosen =
        FileChooser.chooseFile(
            FileChooserDescriptorFactory.createSingleFileDescriptor(),
            treeView != null ? treeView.getProject() : null,
            null);
    if (chosen == null) {
      return;
    }

    File file = new File(chosen.getPath());
    String displayName = contact != null ? contact.getDisplayableName() : onlineJid.getBareJID().toString();
    ProgressManager.getInstance()
        .run(
            new Task.Backgroundable(
                treeView != null ? treeView.getProject() : null,
                "Sending " + file.getName(),
                true) {
              @Override
              public void run(@NotNull ProgressIndicator indicator) {
                try {
                  indicator.setIndeterminate(true);
                  indicator.setText("Waiting for " + displayName + " to accept...");
                  XMPPFileTransfer transfer = transferManager.fileSendStart(onlineJid, file, null);
                  transfer.waitForTransferStart(indicator::isCanceled);
                  if (indicator.isCanceled()) {
                    return;
                  }
                  indicator.setText("Sending " + file.getName());
                  IncomingFileTransferHandler.monitorTransfer(transfer, file.getName(), indicator);
                } catch (IOException | RuntimeException e) {
                  NotificationPanel.showError(
                      "Failed to send '" + file.getName() + "': " + e.getMessage(),
                      "File Transfer Failed");
                }
              }
            });
  }

  private void createMenuItemToRenameRemoteContact(JID targetJid) {
    JBMenuItem renameItem =
        new JBMenuItem("Change Nickname...", AllIcons.Actions.Edit);
    renameItem.addActionListener(
        actionEvent -> showRenameContactDialog(targetJid, treeView));
    add(renameItem);
  }

  /**
   * Opens a native IntelliJ dialog to set or clear a local nickname override for any remote user
   * (without requiring them to be on the XMPP roster or sending a friend request), also updating
   * their roster nickname when present.
   */
  static void showRenameContactDialog(
      JID targetJid, @Nullable SessionAndContactsTreeView treeView) {
    if (targetJid == null) {
      return;
    }
    Preferences preferences = null;
    XMPPContactsService contactsService = null;
    try {
      saros.context.ContainerContext ctx =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      preferences = ctx.getComponent(Preferences.class);
      contactsService = ctx.getComponent(XMPPContactsService.class);
    } catch (RuntimeException ignored) {
      return;
    }
    if (preferences == null) {
      return;
    }
    XMPPContact contact =
        contactsService != null ? contactsService.getContact(targetJid.getBase()).orElse(null) : null;
    String currentNick = preferences.getRemoteNickname(targetJid);
    if (currentNick.isEmpty() && contact != null) {
      currentNick = contact.getNickname().orElse("");
    }
    String entered =
        com.intellij.openapi.ui.Messages.showInputDialog(
            treeView != null ? treeView.getProject() : null,
            "Enter nickname for " + targetJid.getBareJID() + " (leave blank to clear):",
            "Change Nickname",
            com.intellij.openapi.ui.Messages.getQuestionIcon(),
            currentNick,
            null);
    if (entered == null) {
      return;
    }
    String trimmed = entered.trim();
    preferences.setRemoteNickname(targetJid, trimmed);
    if (contact != null && contactsService != null) {
      contactsService.renameContact(contact, trimmed);
    }
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (session != null) {
        saros.intellij.editor.annotations.AnnotationManager annotationManager =
            session.getComponent(saros.intellij.editor.annotations.AnnotationManager.class);
        if (annotationManager != null) {
          annotationManager.reloadAnnotations();
        }
      }
    } catch (RuntimeException ignored) {
      // Ignore if session context unavailable
    }
    if (treeView != null) {
      treeView.reloadModel();
      treeView.repaint();
      SarosChatToolWindowFactory.refreshAllOpenChatPanels();
    }
  }

  /**
   * Opens a native IntelliJ confirmation dialog to remove the given contact from the roster (unless
   * the contact is currently in an active Saros session).
   */
  static void showDeleteContactDialog(
      JID targetJid, @Nullable SessionAndContactsTreeView treeView) {
    XMPPContactsService contactsService;
    ISarosSessionManager sessionManager;
    try {
      saros.context.ContainerContext ctx =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      contactsService = ctx.getComponent(XMPPContactsService.class);
      sessionManager = ctx.getComponent(ISarosSessionManager.class);
    } catch (RuntimeException ignored) {
      return;
    }
    if (contactsService == null) {
      return;
    }

    if (sessionManager != null) {
      ISarosSession session = sessionManager.getSession();
      if (session != null) {
        for (User u : session.getRemoteUsers()) {
          if (u.getJID().getBareJID().equals(targetJid.getBareJID())) {
            com.intellij.openapi.ui.Messages.showWarningDialog(
                treeView != null ? treeView.getProject() : null,
                "Cannot delete '"
                    + targetJid.getBareJID()
                    + "' while they are in the active Saros session.",
                "Delete Contact");
            return;
          }
        }
      }
    }

    XMPPContact contact = contactsService.getContact(targetJid.getBase()).orElse(null);
    if (contact == null) {
      return;
    }

    int choice =
        com.intellij.openapi.ui.Messages.showYesNoDialog(
            treeView != null ? treeView.getProject() : null,
            "Delete contact '" + contact.getDisplayableName() + "' from your contact list?",
            "Delete Contact",
            com.intellij.openapi.ui.Messages.getQuestionIcon());
    if (choice != com.intellij.openapi.ui.Messages.YES) {
      return;
    }

    ThreadUtils.runSafeAsync(
        "saros-delete-contact",
        org.apache.log4j.Logger.getLogger(SessionPopMenu.class),
        () -> {
          try {
            contactsService.removeContact(contact);
            if (treeView != null) {
              com.intellij.util.ui.UIUtil.invokeLaterIfNeeded(treeView::reloadModel);
            }
          } catch (RuntimeException e) {
            NotificationPanel.showError(
                "Could not delete contact '" + targetJid.getBareJID() + "': " + e.getMessage(),
                "Delete Contact");
          }
        });
  }

  private void createMenuItemToChangeColor() {
    JBMenuItem menuItemChangeColor =
        new JBMenuItem(
            "Change Color...",
            ColorManager.createColorSwatchIcon(ColorManager.getUserColor(user)));

    menuItemChangeColor.addActionListener(
        actionEvent ->
            ChangeColorDialog.showAndApply(
                treeView != null ? treeView.getProject() : null,
                treeView,
                user,
                () -> {
                  if (treeView != null) {
                    treeView.repaint();
                    SarosChatToolWindowFactory.refreshAllOpenChatPanels();
                  }
                }));

    add(menuItemChangeColor);
  }

  private void createMenuItemToChangeNickname() {
    JBMenuItem menuItemChangeNickname =
        new JBMenuItem("Change Nickname...", AllIcons.Actions.Edit);

    menuItemChangeNickname.addActionListener(
        actionEvent -> {
          IntelliJPreferences prefs = null;
          try {
            prefs =
                IntellijApplicationLifecycle.getInstance()
                    .getSarosContext()
                    .getComponent(IntelliJPreferences.class);
          } catch (RuntimeException ignored) {
            return;
          }
          if (prefs == null) {
            return;
          }
          String current = prefs.getLocalNickname();
          String entered =
              com.intellij.openapi.ui.Messages.showInputDialog(
                  treeView != null ? treeView.getProject() : null,
                  "Enter your display nickname (leave blank for 'Me'):",
                  "Change Nickname",
                  com.intellij.openapi.ui.Messages.getQuestionIcon(),
                  current,
                  null);
          if (entered == null) {
            return;
          }
          prefs.setLocalNickname(entered.trim());
          if (treeView != null) {
            treeView.repaint();
            SarosChatToolWindowFactory.refreshAllOpenChatPanels();
          }
        });

    add(menuItemChangeNickname);
  }

  private void createMenuItemToFollowParticipant() {
    FollowModeManager followModeManager = sarosSession.getComponent(FollowModeManager.class);
    boolean alreadyFollowing =
        followModeManager != null && user.equals(followModeManager.getFollowedUser());

    JBMenuItem menuItemFollowParticipant =
        new JBMenuItem(
            alreadyFollowing
                ? Messages.FollowButton_leave_follow_mode_entry
                : Messages.SessionPopMenu_follow_user,
            IconManager.FOLLOW_ICON);

    menuItemFollowParticipant.addActionListener(
        actionEvent -> {
          FollowModeManager mgr = sarosSession.getComponent(FollowModeManager.class);
          if (mgr != null) {
            mgr.follow(alreadyFollowing ? null : user);
          }
        });

    add(menuItemFollowParticipant);
  }

  private void createMenuItemToKickParticipant() {
    JBMenuItem menuItemKickParticipant =
        new JBMenuItem("Remove from Session", IconManager.REMOVE_USER_FROM_SESSION);

    menuItemKickParticipant.addActionListener(
        actionEvent -> {
          sarosSession.kickUser(user);
        });

    add(menuItemKickParticipant);
  }
}
