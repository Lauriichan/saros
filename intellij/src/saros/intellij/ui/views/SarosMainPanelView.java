package saros.intellij.ui.views;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.ImageIcon;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.communication.connection.ConnectionHandler;
import saros.communication.connection.IConnectionStateListener;
import saros.net.ConnectionState;
import saros.net.xmpp.JID;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.SarosChatToolWindowFactory;
import saros.intellij.ui.dialogs.ChangeColorDialog;
import saros.intellij.ui.preferences.SarosConfigurable;
import saros.intellij.ui.tree.SessionAndContactsTreeView;
import saros.intellij.ui.views.buttons.AddContactButton;
import saros.intellij.ui.views.buttons.ConnectButton;
import saros.intellij.ui.views.buttons.ConsistencyButton;
import saros.intellij.ui.views.buttons.FollowButton;
import saros.intellij.ui.views.buttons.LeaveSessionButton;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

/**
 * Native IntelliJ IDEA main tool window panel using {@link SimpleToolWindowPanel}, an {@link
 * ActionToolbar}, a vertical {@link JBSplitter} with the Contacts &amp; Session tree on top, and
 * the {@link SarosChatPanel} below.
 *
 * <p><b>NOTE:</b> Any component added to the main view must be correctly torn down when the project
 * is disposed. See {@link Disposer#register(Disposable, Disposable)}.
 */
public class SarosMainPanelView extends SimpleToolWindowPanel implements Disposable {

  private static final Color STATUS_CONNECTED =
      new JBColor(new Color(0x2E, 0x9E, 0x4F), new Color(0x4C, 0xAF, 0x50));
  private static final Color STATUS_CONNECTING =
      new JBColor(new Color(0xD9, 0x82, 0x00), new Color(0xFF, 0xB3, 0x00));
  private static final Color STATUS_ERROR =
      new JBColor(new Color(0xC6, 0x28, 0x28), new Color(0xEF, 0x53, 0x50));
  private static final Color STATUS_OFFLINE = JBColor.GRAY;

  private final Project project;
  private final SessionAndContactsTreeView sarosTree;
  private final JBLabel connectionStatusLabel;

  @Inject private IntelliJPreferences intellijPreferences;
  @Inject private ISarosSessionManager sessionManager;
  @Inject private ConnectionHandler connectionHandler;

  private final IConnectionStateListener connectionStateListener =
      (state, error) -> updateConnectionStatus(state, error);

  public SarosMainPanelView(@NotNull Project project) {
    super(true, true);
    this.project = project;

    SarosPluginContext.initComponent(this);

    connectionStatusLabel = new JBLabel();
    connectionStatusLabel.setFont(connectionStatusLabel.getFont().deriveFont(Font.PLAIN));
    JPanel statusBar = new JPanel(new BorderLayout());
    statusBar.setBackground(UIUtil.getPanelBackground());
    statusBar.setBorder(
        JBUI.Borders.compound(
            JBUI.Borders.customLineBottom(JBColor.border()), JBUI.Borders.empty(4, 8)));
    statusBar.add(connectionStatusLabel, BorderLayout.CENTER);

    sarosTree = new SessionAndContactsTreeView(project);
    Disposer.register(this, sarosTree);

    JScrollPane treeScrollPane = new JBScrollPane(sarosTree);
    treeScrollPane.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
    treeScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);

    JPanel contentPanel = new JPanel(new BorderLayout());
    contentPanel.add(statusBar, BorderLayout.NORTH);
    contentPanel.add(treeScrollPane, BorderLayout.CENTER);
    setContent(contentPanel);

    ActionToolbar toolbar = createNativeToolbar();
    toolbar.setTargetComponent(this);
    setToolbar(toolbar.getComponent());

    if (connectionHandler != null) {
      connectionHandler.addConnectionStateListener(connectionStateListener);
      updateConnectionStatus(connectionHandler.getConnectionState(), null);
    } else {
      updateConnectionStatus(ConnectionState.NOT_CONNECTED, null);
    }
  }

  private void updateConnectionStatus(
      @Nullable ConnectionState state, @Nullable IConnectionStateListener.ErrorType errorType) {
    UIUtil.invokeLaterIfNeeded(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          ConnectionState effective = state != null ? state : ConnectionState.NOT_CONNECTED;
          switch (effective) {
            case CONNECTED:
              JID localJid = connectionHandler != null ? connectionHandler.getLocalJID() : null;
              String jidText = localJid != null ? localJid.getBareJID().toString() : "XMPP";
              connectionStatusLabel.setIcon(createStatusDotIcon(STATUS_CONNECTED));
              connectionStatusLabel.setText(jidText + " (connected)");
              connectionStatusLabel.setForeground(UIUtil.getLabelForeground());
              connectionStatusLabel.setToolTipText("Connected as " + jidText);
              break;
            case CONNECTING:
              connectionStatusLabel.setIcon(createStatusDotIcon(STATUS_CONNECTING));
              connectionStatusLabel.setText("Connecting...");
              connectionStatusLabel.setForeground(UIUtil.getLabelForeground());
              connectionStatusLabel.setToolTipText("Connecting to XMPP server...");
              break;
            case DISCONNECTING:
              connectionStatusLabel.setIcon(createStatusDotIcon(STATUS_OFFLINE));
              connectionStatusLabel.setText("Disconnecting...");
              connectionStatusLabel.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
              connectionStatusLabel.setToolTipText("Disconnecting from XMPP server...");
              break;
            case ERROR:
              String errMsg;
              if (errorType == IConnectionStateListener.ErrorType.RESOURCE_CONFLICT) {
                errMsg = "Another client logged on with the same resource";
              } else if (errorType == IConnectionStateListener.ErrorType.CONNECTION_LOST) {
                errMsg = "Connection lost";
              } else {
                errMsg = "Connection error";
              }
              connectionStatusLabel.setIcon(createStatusDotIcon(STATUS_ERROR));
              connectionStatusLabel.setText("Connection error");
              connectionStatusLabel.setForeground(STATUS_ERROR);
              connectionStatusLabel.setToolTipText(errMsg);
              break;
            case NOT_CONNECTED:
            default:
              connectionStatusLabel.setIcon(createStatusDotIcon(STATUS_OFFLINE));
              connectionStatusLabel.setText("Not connected");
              connectionStatusLabel.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
              connectionStatusLabel.setToolTipText("Not connected to any XMPP server");
              break;
          }
        });
  }

  private static ImageIcon createStatusDotIcon(@NotNull Color color) {
    int size = JBUI.scale(10);
    BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g2 = image.createGraphics();
    try {
      g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g2.setColor(color);
      g2.fillOval(1, 1, size - 2, size - 2);
      g2.setColor(new Color(0, 0, 0, 50));
      g2.drawOval(1, 1, size - 2, size - 2);
    } finally {
      g2.dispose();
    }
    return new ImageIcon(image);
  }

  @NotNull
  private ActionToolbar createNativeToolbar() {
    ConnectButton connectDelegate = new ConnectButton(project);
    AddContactButton addContactDelegate = new AddContactButton(project);
    FollowButton followDelegate = new FollowButton(project);
    ConsistencyButton consistencyDelegate = new ConsistencyButton(project);
    LeaveSessionButton leaveDelegate = new LeaveSessionButton(project);

    Disposer.register(this, connectDelegate);
    Disposer.register(this, addContactDelegate);
    Disposer.register(this, followDelegate);
    Disposer.register(this, consistencyDelegate);
    Disposer.register(this, leaveDelegate);

    DefaultActionGroup group = new DefaultActionGroup();
    group.add(
        new DelegateButtonAction(
            "Connect", "Connect or disconnect default XMPP account", connectDelegate));
    group.add(
        new AnAction(
            "Switch Account / Manage Accounts",
            "Switch Account / Manage Accounts",
            AllIcons.General.ArrowDown) {
          @Override
          public void actionPerformed(@NotNull AnActionEvent e) {
            Component src = e.getInputEvent() != null ? e.getInputEvent().getComponent() : null;
            if (src != null && src.isShowing()) {
              connectDelegate.showPopupMenu(src, 0, src.getHeight());
            }
          }

          @Override
          public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
          }
        });
    group.add(
        new DelegateButtonAction(
            "Add Contact", "Add a contact to your contact list", addContactDelegate));
    group.addSeparator();
    group.add(new ChangeColorAction());
    group.addSeparator();
    group.add(
        new DelegateButtonAction(
            "Follow", "Follow a session participant", followDelegate));
    group.add(
        new DelegateButtonAction(
            "Consistency", "Check or recover session consistency", consistencyDelegate));
    group.add(
        new DelegateButtonAction(
            "Leave Session", "Leave or terminate the current session", leaveDelegate));
    group.addSeparator();
    group.add(
        new AnAction("Settings", "Open Saros settings", AllIcons.General.Settings) {
          @Override
          public void actionPerformed(@NotNull AnActionEvent e) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, SarosConfigurable.class);
          }

          @Override
          public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
          }
        });

    return ActionManager.getInstance().createActionToolbar("SarosToolbar", group, true);
  }

  @Override
  public void dispose() {
    if (connectionHandler != null) {
      connectionHandler.removeConnectionStateListener(connectionStateListener);
    }
    // Child disposables (sarosTree, toolbar buttons) are disposed via Disposer.
  }

  private Color resolveLocalColor() {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session != null) {
      return ColorManager.getUserColor(session.getLocalUser());
    }
    if (intellijPreferences != null) {
      Color custom = ColorManager.parseHexColor(intellijPreferences.getFavoriteColorHex());
      if (custom != null) {
        return custom;
      }
    }
    return ColorManager.getDefaultPaletteColor(0);
  }

  private final class ChangeColorAction extends AnAction {
    private ChangeColorAction() {
      super(
          "Change Color",
          "Change your Saros highlight and session color",
          ColorManager.createColorSwatchIcon(resolveLocalColor()));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      User localUser = session != null ? session.getLocalUser() : null;
      ChangeColorDialog.showAndApply(
          project,
          SarosMainPanelView.this,
          localUser,
          () -> {
            sarosTree.repaint();
            SarosChatToolWindowFactory.refreshAllOpenChatPanels();
          });
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
      e.getPresentation().setIcon(ColorManager.createColorSwatchIcon(resolveLocalColor()));
      e.getPresentation().setEnabled(true);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
      return ActionUpdateThread.EDT;
    }
  }

  private static final class DelegateButtonAction extends AnAction {
    private final javax.swing.JButton delegate;

    private DelegateButtonAction(
        @NotNull String text,
        @NotNull String description,
        @NotNull javax.swing.JButton delegate) {
      super(text, description, delegate.getIcon());
      this.delegate = delegate;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
      Component src = e.getInputEvent() != null ? e.getInputEvent().getComponent() : null;
      if (delegate instanceof ConnectButton) {
        ((ConnectButton) delegate).performPrimaryAction();
        return;
      }
      if (src != null && src.isShowing() && delegate instanceof FollowButton) {
        ((FollowButton) delegate).showPopupMenu(src, 0, src.getHeight());
        return;
      }
      delegate.doClick();
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
      e.getPresentation().setEnabled(delegate.isEnabled());
      e.getPresentation().setIcon(delegate.getIcon());
      e.getPresentation().setDisabledIcon(delegate.getDisabledIcon());
      String tip = delegate.getToolTipText();
      if (tip != null && !tip.isEmpty()) {
        e.getPresentation().setDescription(tip);
        if (delegate instanceof ConnectButton) {
          e.getPresentation().setText(tip);
        }
      }
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
      return ActionUpdateThread.EDT;
    }
  }
}
