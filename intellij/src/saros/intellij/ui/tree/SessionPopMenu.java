package saros.intellij.ui.tree;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import org.jetbrains.annotations.Nullable;
import saros.editor.FollowModeManager;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.ui.Messages;
import saros.intellij.ui.dialogs.ChangeColorDialog;
import saros.intellij.ui.util.IconManager;
import saros.session.ISarosSession;
import saros.session.User;

/**
 * Session pop-up menu displaying options to follow/kick a remote participant or change the local
 * participant's color.
 */
class SessionPopMenu extends JPopupMenu {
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
    } else {
      createMenuItemToFollowParticipant();

      if (sarosSession.isHost()) {
        createMenuItemToKickParticipant();
      }
    }
  }

  private void createMenuItemToChangeColor() {
    JMenuItem menuItemChangeColor =
        new JMenuItem("Change Color...", ColorManager.createColorSwatchIcon(ColorManager.getUserColor(user)));

    menuItemChangeColor.addActionListener(
        actionEvent ->
            ChangeColorDialog.showAndApply(
                treeView != null ? treeView.getProject() : null,
                treeView,
                user,
                () -> {
                  if (treeView != null) {
                    treeView.repaint();
                  }
                }));

    add(menuItemChangeColor);
  }

  private void createMenuItemToFollowParticipant() {
    FollowModeManager followModeManager = sarosSession.getComponent(FollowModeManager.class);
    boolean alreadyFollowing =
        followModeManager != null && user.equals(followModeManager.getFollowedUser());

    JMenuItem menuItemFollowParticipant =
        new JMenuItem(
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
    JMenuItem menuItemKickParticipant =
        new JMenuItem(Messages.SessionPopMenu_kick_user, IconManager.REMOVE_USER_FROM_SESSION);

    menuItemKickParticipant.addActionListener(
        actionEvent -> {
          sarosSession.kickUser(user);
        });

    add(menuItemKickParticipant);
  }
}
