package saros.intellij.ui.tree;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Iconable;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.IconUtil;
import com.intellij.util.ui.UIUtil;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.editor.FollowModeManager;
import saros.editor.IEditorManager;
import saros.editor.IFollowModeListener;
import saros.editor.ISharedEditorListener;
import saros.editor.remote.EditorState;
import saros.editor.remote.UserEditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.filesystem.VirtualFileConverter;
import saros.intellij.ui.util.IconManager;
import saros.intellij.ui.views.SarosMainPanelView;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.util.CoreUtils;

/**
 * Session tree root node.
 *
 * <p><b>NOTE:</b>This component and any component added here must be correctly torn down when the
 * project the components belong to is closed. See {@link SarosMainPanelView}.
 */
public class SessionTreeRootNode extends DefaultMutableTreeNode implements Disposable {
  public static final String TREE_TITLE = "Session";
  public static final String TREE_TITLE_NO_SESSIONS = "No Session Running";

  private final SessionAndContactsTreeView treeView;
  private final Map<ISarosSession, DefaultMutableTreeNode> sessionNodeList =
      new HashMap<ISarosSession, DefaultMutableTreeNode>();
  private final Map<User, DefaultMutableTreeNode> userNodeList =
      new HashMap<User, DefaultMutableTreeNode>();
  private final DefaultTreeModel treeModel;

  @Inject private ISarosSessionManager sessionManager;
  @Inject private IEditorManager editorManager;

  private volatile ISarosSession session;
  private volatile FollowModeManager followModeManager;
  private volatile User followedUser;

  private final IFollowModeListener followModeListener =
      new IFollowModeListener() {
        @Override
        public void startedFollowing(User target) {
          followedUser = target;
          UIUtil.invokeLaterIfNeeded(treeView::repaint);
        }

        @Override
        public void stoppedFollowing(Reason reason) {
          followedUser = null;
          UIUtil.invokeLaterIfNeeded(treeView::repaint);
        }
      };

  private final ISharedEditorListener sharedEditorListener =
      new ISharedEditorListener() {
        @Override
        public void editorActivated(User user, IFile file) {
          if (user == null || user.isLocal()) {
            return;
          }
          UIUtil.invokeLaterIfNeeded(() -> updateActiveEditorNode(user, file));
        }

        @Override
        public void editorClosed(User user, IFile file) {
          if (user == null || user.isLocal()) {
            return;
          }
          UIUtil.invokeLaterIfNeeded(
              () -> {
                DefaultMutableTreeNode nUser = userNodeList.get(user);
                if (nUser != null && nUser.getChildCount() > 0) {
                  DefaultMutableTreeNode child = (DefaultMutableTreeNode) nUser.getChildAt(0);
                  if (child.getUserObject() instanceof ActiveEditorInfo) {
                    ActiveEditorInfo info = (ActiveEditorInfo) child.getUserObject();
                    if (file != null && file.equals(info.file)) {
                      updateActiveEditorNode(user, null);
                    }
                  }
                }
              });
        }
      };

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userLeft(final User user) {
          UIUtil.invokeLaterIfNeeded(
              new Runnable() {
                @Override
                public void run() {
                  removeUserNode(user);
                }
              });
        }

        @Override
        public void userJoined(final User user) {
          UIUtil.invokeLaterIfNeeded(
              new Runnable() {
                @Override
                public void run() {
                  addUserNode(user);
                }
              });
        }

        @Override
        public void resourcesAdded(final IReferencePoint referencePoint) {
          UIUtil.invokeLaterIfNeeded(
              new Runnable() {
                @Override
                public void run() {
                  addReferencePointNode(referencePoint);
                }
              });
        }
      };

  private final ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {
        @Override
        public void sessionStarted(final ISarosSession newSarosSession) {
          SessionTreeRootNode.this.sessionStarted(newSarosSession);
        }

        @Override
        public void sessionEnded(final ISarosSession oldSarosSession, SessionEndReason reason) {

          UIUtil.invokeLaterIfNeeded(
              new Runnable() {
                @Override
                public void run() {
                  oldSarosSession.removeListener(sessionListener);
                  detachFollowModeListener();
                  removeSessionNode(oldSarosSession);

                  session = null;
                }
              });
        }
      };

  public SessionTreeRootNode(SessionAndContactsTreeView treeView) {
    super(treeView);

    Disposer.register(treeView, this);

    SarosPluginContext.initComponent(this);
    this.treeView = treeView;
    treeModel = (DefaultTreeModel) this.treeView.getModel();
    setUserObject(TREE_TITLE_NO_SESSIONS);

    sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
    if (editorManager != null) {
      editorManager.addSharedEditorListener(sharedEditorListener);
    }
  }

  @Override
  public void dispose() {
    sessionManager.removeSessionLifecycleListener(sessionLifecycleListener);
    if (editorManager != null) {
      editorManager.removeSharedEditorListener(sharedEditorListener);
    }
    detachFollowModeListener();

    ISarosSession currentSession = session;

    if (currentSession != null) {
      currentSession.removeListener(sessionListener);
    }
  }

  boolean isFollowed(User user) {
    User current = followedUser;
    return current != null && current.equals(user);
  }

  private void attachFollowModeListener(ISarosSession newSession) {
    detachFollowModeListener();
    FollowModeManager mgr = newSession.getComponent(FollowModeManager.class);
    if (mgr != null) {
      followModeManager = mgr;
      followedUser = mgr.getFollowedUser();
      mgr.addListener(followModeListener);
    }
  }

  private void detachFollowModeListener() {
    FollowModeManager mgr = followModeManager;
    followModeManager = null;
    followedUser = null;
    if (mgr != null) {
      mgr.removeListener(followModeListener);
    }
  }

  @Nullable
  static IFile resolveInitialActiveFile(
      @Nullable ISarosSession currentSession, @NotNull User user) {
    if (currentSession == null) {
      return null;
    }
    UserEditorStateManager stateManager =
        currentSession.getComponent(UserEditorStateManager.class);
    if (stateManager == null) {
      return null;
    }
    UserEditorState userState = stateManager.getState(user);
    if (userState == null) {
      return null;
    }
    EditorState activeState = userState.getActiveEditorState();
    return activeState != null ? activeState.getFile() : null;
  }

  static void applyActiveEditorUpdate(
      @NotNull DefaultTreeModel treeModel,
      @NotNull DefaultMutableTreeNode nUser,
      @NotNull User user,
      @Nullable IFile file) {
    boolean hasExistingChild =
        nUser.getChildCount() > 0
            && ((DefaultMutableTreeNode) nUser.getChildAt(0)).getUserObject()
                instanceof ActiveEditorInfo;
    if (user.isLocal()) {
      if (hasExistingChild) {
        treeModel.removeNodeFromParent((DefaultMutableTreeNode) nUser.getChildAt(0));
      }
      return;
    }
    ActiveEditorInfo info = new ActiveEditorInfo(user, file);
    if (hasExistingChild) {
      DefaultMutableTreeNode child = (DefaultMutableTreeNode) nUser.getChildAt(0);
      child.setUserObject(info);
      treeModel.nodeChanged(child);
    } else {
      DefaultMutableTreeNode child = new DefaultMutableTreeNode(info);
      treeModel.insertNodeInto(child, nUser, 0);
    }
  }

  private void updateActiveEditorNode(User user, IFile file) {
    DefaultMutableTreeNode nUser = userNodeList.get(user);
    if (nUser == null) {
      return;
    }
    applyActiveEditorUpdate(treeModel, nUser, user, file);
    if (nUser.getChildCount() > 0) {
      DefaultMutableTreeNode child = (DefaultMutableTreeNode) nUser.getChildAt(0);
      if (child.getUserObject() instanceof ActiveEditorInfo) {
        resolveFileIconAsync(child, (ActiveEditorInfo) child.getUserObject());
      }
      treeView.expandPath(new TreePath(nUser.getPath()));
    }
  }

  private void resolveFileIconAsync(
      @NotNull DefaultMutableTreeNode child, @NotNull ActiveEditorInfo info) {
    if (!info.isSharedFile()) {
      return;
    }
    Application app = ApplicationManager.getApplication();
    Project project = treeView != null ? treeView.getProject() : null;
    if (app == null || project == null || project.isDisposed()) {
      return;
    }
    IFile file = info.file;
    app.executeOnPooledThread(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          Icon icon;
          try {
            icon =
                ReadAction.compute(
                    () -> {
                      if (project.isDisposed()) {
                        return null;
                      }
                      VirtualFile vf = VirtualFileConverter.convertToVirtualFile(file);
                      if (vf == null || !vf.isValid()) {
                        return null;
                      }
                      Icon computed = IconUtil.getIcon(vf, Iconable.ICON_FLAG_VISIBILITY, project);
                      if (computed == null
                          || (computed == AllIcons.FileTypes.Unknown
                              && !vf.getFileType().isBinary())) {
                        return AllIcons.FileTypes.Text;
                      }
                      return computed;
                    });
          } catch (RuntimeException ignored) {
            return;
          }
          if (icon == null) {
            return;
          }
          UIUtil.invokeLaterIfNeeded(
              () -> {
                if (project.isDisposed() || child.getUserObject() != info) {
                  return;
                }
                info.setResolvedIcon(icon);
                treeModel.nodeChanged(child);
              });
        });
  }

  /** Sets up the view in cases where there already is a running session when it is initialized. */
  void setInitialState() {
    ISarosSession session = sessionManager.getSession();

    if (session != null) {
      sessionStarted(session);
      populateInitialState();
    }
  }

  /** Adds components to session node that would otherwise be added by the state listeners. */
  private void populateInitialState() {
    session.getReferencePoints().forEach(this::addReferencePointNode);

    User host = session.getHost();
    User localUser = session.getLocalUser();

    session
        .getUsers()
        .stream()
        .filter(user -> !user.equals(host) && !user.equals(localUser))
        .forEach(this::addUserNode);
  }

  private void sessionStarted(final ISarosSession newSarosSession) {
    session = newSarosSession;

    UIUtil.invokeLaterIfNeeded(
        () -> {
          newSarosSession.addListener(sessionListener);
          attachFollowModeListener(newSarosSession);
          createSessionNode(newSarosSession);
        });
  }

  private void createSessionNode(ISarosSession newSarosSession) {

    DefaultMutableTreeNode newSession =
        new DefaultMutableTreeNode(new SessionInfo(newSarosSession));

    sessionNodeList.put(newSarosSession, newSession);

    treeModel.insertNodeInto(newSession, this, getChildCount());
    treeView.reloadModelNode(this);

    add(newSession);

    setUserObject(TREE_TITLE);

    // userJoined is not fired for the host
    if (!newSarosSession.isHost()) {
      addUserNode(newSarosSession.getHost());
    }

    addUserNode(newSarosSession.getLocalUser());

    treeView.expandPath(new TreePath(getPath()));
    treeView.expandPath(new TreePath(newSession.getPath()));
  }

  private void removeSessionNode(ISarosSession oldSarosSession) {

    DefaultMutableTreeNode nSession = sessionNodeList.get(oldSarosSession);
    if (nSession != null) {
      treeModel.removeNodeFromParent(nSession);
      sessionNodeList.remove(oldSarosSession);
      removeAllUserNodes();
    }

    if (sessionNodeList.isEmpty()) {
      setUserObject(TREE_TITLE_NO_SESSIONS);
    }

    treeView.reloadModelNode(this);
  }

  private void addReferencePointNode(IReferencePoint referencePoint) {
    for (DefaultMutableTreeNode sessionNode : sessionNodeList.values()) {
      ReferencePointInfo referencePointInfo = new ReferencePointInfo(referencePoint);

      DefaultMutableTreeNode referencePointNode = new DefaultMutableTreeNode(referencePointInfo);
      treeModel.insertNodeInto(referencePointNode, sessionNode, sessionNode.getChildCount());

      treeView.reloadModelNode(sessionNode);
      treeView.expandPath(new TreePath(sessionNode.getPath()));
    }
  }

  private void addUserNode(User user) {
    DefaultMutableTreeNode nUser = new DefaultMutableTreeNode(new UserInfo(user));
    userNodeList.put(user, nUser);
    DefaultMutableTreeNode activeChild = null;
    ActiveEditorInfo activeInfo = null;
    if (!user.isLocal()) {
      activeInfo = new ActiveEditorInfo(user, resolveInitialActiveFile(session, user));
      activeChild = new DefaultMutableTreeNode(activeInfo);
      nUser.add(activeChild);
    }
    treeModel.insertNodeInto(nUser, this, getChildCount());

    sortNodes();

    treeView.getContactTreeRootNode().hideContact(user.getJID());

    treeView.reloadModelNode(this);
    if (!user.isLocal()) {
      if (activeChild != null && activeInfo != null) {
        resolveFileIconAsync(activeChild, activeInfo);
      }
      treeView.expandPath(new TreePath(nUser.getPath()));
    }
  }

  /**
   * Sorts the nodes displayed in the session view.
   *
   * <p>Any non-user node displayed as part of the session tree is sorted to the front. The relative
   * position between such nodes is preserved.
   *
   * <p>Sorts the user nodes so that the session host is always displayed first. Sorts the remaining
   * user nodes alphabetically.
   */
  private void sortNodes() {
    ((Vector<?>) this.children)
        .sort(
            (Comparator<Object>)
                (o1, o2) -> {
                  DefaultMutableTreeNode n1 = (DefaultMutableTreeNode) o1;
                  DefaultMutableTreeNode n2 = (DefaultMutableTreeNode) o2;

                  Object u1 = n1.getUserObject();
                  Object u2 = n2.getUserObject();

                  if (u1 instanceof UserInfo && u2 instanceof UserInfo) {
                    UserInfo i1 = (UserInfo) n1.getUserObject();
                    UserInfo i2 = (UserInfo) n2.getUserObject();

                    if (i1.user.isHost()) {
                      return -1;
                    } else if (i2.user.isHost()) {
                      return 1;
                    }

                    return i1.title.compareTo(i2.title);

                  } else if (u1 instanceof UserInfo) {
                    return 1;

                  } else if (u2 instanceof UserInfo) {
                    return -1;

                  } else {
                    return 0;
                  }
                });
  }

  private void removeUserNode(User user) {
    DefaultMutableTreeNode nUser = userNodeList.remove(user);

    if (nUser == null) return;

    remove(nUser);
    treeView.getContactTreeRootNode().showContact(user.getJID());

    treeView.reloadModelNode(this);
  }

  private void removeAllUserNodes() {
    List<DefaultMutableTreeNode> userNodesToRemove = new ArrayList<>(userNodeList.values());

    for (DefaultMutableTreeNode userNode : userNodesToRemove)
      removeUserNode(((UserInfo) userNode.getUserObject()).getUser());

    assert userNodeList.isEmpty();
  }

  protected class SessionInfo extends LeafInfo {
    private final ISarosSession session;

    private SessionInfo(ISarosSession session) {
      super("Shared Root Directories");
      this.session = session;
    }

    public ISarosSession getSession() {
      return session;
    }
  }

  protected static class UserInfo extends LeafInfo {
    private final User user;

    public UserInfo(User user) {
      super(getUserNodeLabel(user), IconManager.CONTACT_ONLINE_ICON);
      this.user = user;
    }

    public User getUser() {
      return user;
    }

    @Override
    public ImageIcon getIcon() {
      return ColorManager.createUserTreeIcon(
          IconManager.CONTACT_ONLINE_ICON, ColorManager.getUserColor(user));
    }

    /**
     * Returns the label to use for the node of the given user.
     *
     * @param user the user whose node label to return
     * @return the label to use for the node of the given user
     */
    private static String getUserNodeLabel(User user) {
      String userName = resolveRemoteUserDisplayName(user);

      if (!user.isHost()) {
        return userName;

      } else {
        return "<html><i><b>Host</b></i> " + userName + "</html>";
      }
    }

    private static String resolveRemoteUserDisplayName(User user) {
      if (!user.isLocal()) {
        try {
          saros.context.ContainerContext ctx =
              IntellijApplicationLifecycle.getInstance().getSarosContext();
          Preferences prefs = ctx.getComponent(Preferences.class);
          XMPPContactsService contacts = ctx.getComponent(XMPPContactsService.class);
          if (prefs != null) {
            return prefs.getDisplayName(user.getJID(), contacts);
          }
        } catch (RuntimeException ignored) {
          // Fallback when lifecycle is unavailable
        }
      }
      return CoreUtils.determineUserDisplayName(user);
    }
  }

  static class ReferencePointInfo extends LeafInfo {
    private final IReferencePoint referencePoint;

    public ReferencePointInfo(IReferencePoint referencePoint) {
      super(referencePoint.getName());
      this.referencePoint = referencePoint;
    }

    public IReferencePoint getReferencePoint() {
      return referencePoint;
    }

    @Override
    public String toString() {
      return referencePoint.getName();
    }
  }

  static class ActiveEditorInfo extends LeafInfo {
    final User user;
    final IFile file;
    private volatile Icon resolvedIcon;

    ActiveEditorInfo(User user, IFile file) {
      super(
          file != null
              ? file.getReferencePointRelativePath().toString()
              : "non-shared file open");
      this.user = user;
      this.file = file;
    }

    boolean isSharedFile() {
      return file != null;
    }

    @Nullable
    Icon getResolvedIcon() {
      return resolvedIcon;
    }

    void setResolvedIcon(@Nullable Icon resolvedIcon) {
      this.resolvedIcon = resolvedIcon;
    }
  }
}
