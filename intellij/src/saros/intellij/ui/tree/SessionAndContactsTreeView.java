package saros.intellij.ui.tree;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.TreeUIHelper;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import javax.swing.Icon;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.communication.InfoManager;
import saros.communication.connection.ConnectionHandler;
import saros.communication.connection.IConnectionStateListener;
import saros.intellij.editor.annotations.AnnotationManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.chat.SarosChatPanel;
import saros.intellij.ui.util.IconManager;
import saros.intellij.ui.util.IntellijDisplayNames;
import saros.intellij.ui.views.SarosMainPanelView;
import saros.net.ConnectionState;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.ContactStatus;
import saros.net.xmpp.contact.IContactsUpdate;
import saros.net.xmpp.contact.IContactsUpdate.UpdateType;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.util.CoreUtils;

/**
 * Native IntelliJ tree view for Saros contacts and sessions.
 *
 * <p><b>NOTE:</b>This component and any component added here must be correctly torn down when the
 * project the components belong to is closed. See {@link SarosMainPanelView}.
 */
public class SessionAndContactsTreeView extends Tree implements Disposable {

  private static final Set<SessionAndContactsTreeView> OPEN_VIEWS =
      Collections.newSetFromMap(new WeakHashMap<>());

  private final SessionTreeRootNode sessionTreeRootNode;
  private final ContactTreeRootNode contactTreeRootNode;

  private final Project project;
  @Nullable private final SarosChatPanel chatPanel;

  @Inject private ConnectionHandler connectionHandler;
  @Inject private XMPPContactsService xmppContactsService;
  @Inject private InfoManager infoManager;
  @Inject private ISarosSessionManager sessionManager;
  @Inject private IntelliJPreferences intellijPreferences;

  private final ColoredTreeCellRenderer renderer =
      new ColoredTreeCellRenderer() {
        @Override
        public void customizeCellRenderer(
            @NotNull JTree tree,
            Object value,
            boolean selected,
            boolean expanded,
            boolean leaf,
            int row,
            boolean hasFocus) {
          setIpad(JBUI.insets(2, 4));
          if (!(value instanceof DefaultMutableTreeNode)) {
            return;
          }
          DefaultMutableTreeNode node = (DefaultMutableTreeNode) value;

          if (node instanceof SarosTreeRootNode) {
            append(String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
          } else if (node instanceof SessionTreeRootNode) {
            setIcon(IconManager.SESSIONS_ICON);
            append(String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
          } else if (node instanceof ContactTreeRootNode) {
            setIcon(IconManager.CONTACTS_ICON);
            append(String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
          } else if (node.getUserObject() instanceof SessionTreeRootNode.UserInfo) {
            SessionTreeRootNode.UserInfo userInfo =
                (SessionTreeRootNode.UserInfo) node.getUserObject();
            setIcon(userInfo.getIcon());
            if (userInfo.getUser().isHost()) {
              append("Host ", SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
            }
            if (userInfo.getUser().isLocal()) {
              String localName =
                  intellijPreferences != null ? intellijPreferences.getLocalDisplayName() : "Me";
              append(localName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
            } else {
              String displayName =
                  intellijPreferences != null
                      ? intellijPreferences.getDisplayName(
                          userInfo.getUser().getJID(), xmppContactsService)
                      : CoreUtils.determineUserDisplayName(userInfo.getUser());
              append(displayName, SimpleTextAttributes.REGULAR_ATTRIBUTES);
              String suffix =
                  IntellijDisplayNames.getSuffix(
                      userInfo.getUser().getJID(),
                      intellijPreferences,
                      xmppContactsService,
                      sessionManager != null ? sessionManager.getSession() : null);
              if (!suffix.isEmpty()) {
                append(" " + suffix, SimpleTextAttributes.GRAYED_ATTRIBUTES);
              }
            }
            if (sessionTreeRootNode.isFollowed(userInfo.getUser())) {
              append(" (following)", SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES);
            }
          } else if (node.getUserObject() instanceof SessionTreeRootNode.ActiveEditorInfo) {
            SessionTreeRootNode.ActiveEditorInfo editorInfo =
                (SessionTreeRootNode.ActiveEditorInfo) node.getUserObject();
            setIcon(resolveFileIcon(editorInfo));
            append(
                editorInfo.toString(),
                editorInfo.isSharedFile()
                    ? SimpleTextAttributes.REGULAR_ATTRIBUTES
                    : SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
          } else if (node.getUserObject() instanceof SessionTreeRootNode.SessionInfo) {
            setIcon(AllIcons.Nodes.ModuleGroup);
            append(
                String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
          } else if (node.getUserObject() instanceof SessionTreeRootNode.ReferencePointInfo) {
            setIcon(AllIcons.Nodes.Module);
            append(
                String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
          } else if (node.getUserObject() instanceof ContactTreeRootNode.ContactInfo) {
            ContactTreeRootNode.ContactInfo contactInfo =
                (ContactTreeRootNode.ContactInfo) node.getUserObject();
            setIcon(contactInfo.getIcon());
            append(
                contactInfo.toString(),
                contactInfo.isOnline()
                    ? SimpleTextAttributes.REGULAR_ATTRIBUTES
                    : SimpleTextAttributes.GRAYED_ATTRIBUTES);
            String contactSuffix =
                IntellijDisplayNames.getSuffix(
                    contactInfo.getJid(),
                    intellijPreferences,
                    xmppContactsService,
                    sessionManager != null ? sessionManager.getSession() : null);
            if (!contactSuffix.isEmpty()) {
              append(" " + contactSuffix, SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
            ContactStatus.Type statusType = contactInfo.getStatusType();
            if (statusType == ContactStatus.Type.SUBSCRIPTION_CANCELED) {
              append(" (subscription canceled)", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
            } else if (statusType == ContactStatus.Type.SUBSCRIPTION_PENDING) {
              append(" (request pending)", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
            }
          } else if (node.getUserObject() instanceof LeafInfo) {
            LeafInfo info = (LeafInfo) node.getUserObject();
            if (info.getIcon() != null) {
              setIcon(info.getIcon());
            }
            append(String.valueOf(info), SimpleTextAttributes.REGULAR_ATTRIBUTES);
          } else {
            append(String.valueOf(node.getUserObject()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
          }
        }
      };

  private final IConnectionStateListener connectionStateListener =
      (state, error) -> renderConnectionState(state);

  private final IContactsUpdate contactsUpdateListener =
      (contact, updateType) -> {
        // TODO react to other update types once the corresponding information is actually displayed
        if (updateType == UpdateType.ADDED || updateType == UpdateType.REMOVED) {
          renderConnected();
        }
      };

  private final InfoManager.JidInfoListener infoListener =
      (jid, key, value) -> {
        if (!PreferenceConstants.USER_COLOR_HEX_KEY.equals(key)) {
          return;
        }
        UIUtil.invokeLaterIfNeeded(
            () -> {
              if (SessionAndContactsTreeView.this.project.isDisposed()) {
                return;
              }
              ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
              if (session != null) {
                AnnotationManager annotationManager = session.getComponent(AnnotationManager.class);
                if (annotationManager != null) {
                  annotationManager.reloadAnnotations();
                }
              }
              reloadModel();
              repaint();
              saros.intellij.ui.SarosChatToolWindowFactory.refreshAllOpenChatPanels();
            });
      };

  public SessionAndContactsTreeView(@NotNull Project project) {
    this(project, null);
  }

  public SessionAndContactsTreeView(@NotNull Project project, @Nullable SarosChatPanel chatPanel) {
    super(new SarosTreeRootNode());

    this.project = project;
    this.chatPanel = chatPanel;

    Disposer.register(project, this);

    SarosPluginContext.initComponent(this);

    sessionTreeRootNode = new SessionTreeRootNode(this);
    ((SarosTreeRootNode) getModel().getRoot()).add(sessionTreeRootNode);
    contactTreeRootNode = new ContactTreeRootNode(this);
    ((SarosTreeRootNode) getModel().getRoot()).add(contactTreeRootNode);

    addMouseListener(new TreeClickListener(this));

    getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
    setCellRenderer(renderer);
    setRootVisible(false);
    setShowsRootHandles(true);
    setRowHeight(JBUI.scale(24));
    TreeUIHelper.getInstance().installTreeSpeedSearch(this);

    connectionHandler.addConnectionStateListener(connectionStateListener);
    xmppContactsService.addListener(contactsUpdateListener);
    if (infoManager != null) {
      infoManager.addJidInfoListener(infoListener);
    }

    /* show correct initial state */
    renderConnectionState(connectionHandler.getConnectionState());
    // contact tree must be set up first as it is adjusted as part of session tree setup
    contactTreeRootNode.setInitialState();
    sessionTreeRootNode.setInitialState();

    synchronized (OPEN_VIEWS) {
      OPEN_VIEWS.add(this);
    }
  }

  /**
   * Resolves the native IntelliJ file-type icon for a participant's active editor node without
   * blocking Swing painting on VFS/read-action lookups.
   */
  @NotNull
  static Icon resolveFileIcon(@NotNull SessionTreeRootNode.ActiveEditorInfo editorInfo) {
    if (!editorInfo.isSharedFile()) {
      return AllIcons.General.Information;
    }
    Icon resolved = editorInfo.getResolvedIcon();
    if (resolved != null) {
      return resolved;
    }
    String fileName = editorInfo.file.getName();
    if (fileName == null || fileName.isEmpty()) {
      return AllIcons.FileTypes.Any_type;
    }
    try {
      FileType fileType = FileTypeManager.getInstance().getFileTypeByFileName(fileName);
      if (fileType == UnknownFileType.INSTANCE) {
        return AllIcons.FileTypes.Text;
      }
      Icon icon = fileType != null ? fileType.getIcon() : null;
      if (icon == AllIcons.FileTypes.Unknown) {
        return AllIcons.FileTypes.Text;
      }
      return icon != null ? icon : AllIcons.FileTypes.Any_type;
    } catch (RuntimeException ignored) {
      return AllIcons.FileTypes.Any_type;
    }
  }

  /** Reloads and repaints all open Saros trees (e.g. after nickname or color changes). */
  public static void refreshAllOpenViews() {
    List<SessionAndContactsTreeView> snapshot;
    synchronized (OPEN_VIEWS) {
      snapshot = new ArrayList<>(OPEN_VIEWS);
    }
    UIUtil.invokeLaterIfNeeded(
        () -> {
          for (SessionAndContactsTreeView view : snapshot) {
            if (view.project.isDisposed()) {
              continue;
            }
            view.reloadModel();
            view.repaint();
          }
        });
  }

  @Override
  public void dispose() {
    synchronized (OPEN_VIEWS) {
      OPEN_VIEWS.remove(this);
    }
    connectionHandler.removeConnectionStateListener(connectionStateListener);
    xmppContactsService.removeListener(contactsUpdateListener);
    if (infoManager != null) {
      infoManager.removeJidInfoListener(infoListener);
    }
  }

  private void renderConnectionState(ConnectionState state) {

    switch (state) {
      case CONNECTED:
        renderConnected();
        break;
      case ERROR:
      case NOT_CONNECTED:
        renderDisconnected();
        break;
      default:
        return;
    }
  }

  /**
   * Displays the 'user@domain (connected)' string and populates the contact list.
   *
   * <p>Called after a connection was made.
   */
  private void renderConnected() {
    UIUtil.invokeLaterIfNeeded(
        () -> {
          if (project.isDisposed()) {
            return;
          }

          JID userJID = connectionHandler.getLocalJID();
          if (userJID == null) return;

          getSarosTreeRootNode().setTitle(userJID.getBareJID().toString());
          updateTree();
        });
  }

  /**
   * Clears the contact list and title.
   *
   * <p>Called after a connection was disconnected.
   */
  private void renderDisconnected() {
    UIUtil.invokeLaterIfNeeded(
        new Runnable() {
          @Override
          public void run() {
            getSarosTreeRootNode().setTitleDefault();

            contactTreeRootNode.removeContacts();
            sessionTreeRootNode.removeAllChildren();

            updateTree();
          }
        });
  }

  private void updateTree() {
    reloadModel();

    expandPath(new TreePath(contactTreeRootNode.getPath()));
  }

  @NotNull
  Project getProject() {
    return project;
  }

  @Nullable
  SarosChatPanel getChatPanel() {
    return chatPanel;
  }

  protected ContactTreeRootNode getContactTreeRootNode() {
    return contactTreeRootNode;
  }

  private SarosTreeRootNode getSarosTreeRootNode() {
    return (SarosTreeRootNode) getModel().getRoot();
  }

  /** Reloads the entire tree model, trying to preserve the current tree expansion. */
  void reloadModel() {
    List<TreePath> paths = collectExpandedPaths();

    ((DefaultTreeModel) getModel()).reload();

    expandPaths(paths);
  }

  /**
   * Reloads the given tree node, trying to preserve the current tree expansion.
   *
   * @param node the tree node to reload
   */
  void reloadModelNode(DefaultMutableTreeNode node) {
    List<TreePath> paths = collectExpandedPaths(node);

    ((DefaultTreeModel) getModel()).reload(node);

    expandPaths(paths);
  }

  /**
   * Returns the paths of all currently expanded elements of the tree.
   *
   * @return the paths of all currently expanded elements of the tree
   */
  private List<TreePath> collectExpandedPaths() {
    List<TreePath> expandedPaths = new ArrayList<>();

    expandedPaths.addAll(collectExpandedPaths(sessionTreeRootNode));
    expandedPaths.addAll(collectExpandedPaths(contactTreeRootNode));

    return expandedPaths;
  }

  /**
   * Returns the paths of all currently expanded elements under the given node.
   *
   * @param node the node whose expanded paths to return
   * @return the paths of all currently expanded elements under the given node
   */
  private List<TreePath> collectExpandedPaths(DefaultMutableTreeNode node) {
    List<TreePath> expandedPaths = new ArrayList<>();

    Enumeration<TreePath> expandedSessionPaths =
        getExpandedDescendants(new TreePath(node.getPath()));

    if (expandedSessionPaths != null) {
      while (expandedSessionPaths.hasMoreElements()) {
        expandedPaths.add(expandedSessionPaths.nextElement());
      }
    }

    return expandedPaths;
  }

  /**
   * Expands all given paths.
   *
   * @param pathsToExpand the paths to expand
   */
  private void expandPaths(List<TreePath> pathsToExpand) {
    for (TreePath pathToExpand : pathsToExpand) {
      expandPath(pathToExpand);
    }
  }
}
