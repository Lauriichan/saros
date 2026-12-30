package saros.ui.actions;

import org.eclipse.jface.action.Action;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.window.Window;
import saros.SarosPluginContext;
import saros.annotations.Component;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.internal.SarosSession;
import saros.ui.util.SWTUtils;

/** Context-menu action allowing the local user to edit their local display nickname. */
@Component(module = "action")
public final class ChangeNicknameAction extends Action {

  public static final String ACTION_ID = ChangeNicknameAction.class.getName();

  @Inject private Preferences preferences;

  @Inject private ISarosSessionManager sessionManager;

  private final Runnable afterChange;

  public ChangeNicknameAction(Runnable afterChange) {
    super("Change Nickname\u2026");
    this.afterChange = afterChange;
    SarosPluginContext.initComponent(this);
    setId(ACTION_ID);
    setToolTipText("Change your local display nickname (defaults to \"Me\")");
  }

  @Override
  public void run() {
    String current = preferences != null ? preferences.getLocalNickname() : "";
    InputDialog dialog =
        new InputDialog(
            SWTUtils.getShell(),
            "Change Nickname",
            "Enter your local display nickname (leave empty for \"Me\"):",
            current,
            null);
    if (dialog.open() != Window.OK) {
      return;
    }

    String value = dialog.getValue() != null ? dialog.getValue().trim() : "";
    if (preferences != null) {
      preferences.setLocalNickname(value);
    }

    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session instanceof SarosSession) {
      ((SarosSession) session).userColorChanged(session.getLocalUser());
    }
    if (afterChange != null) {
      afterChange.run();
    }
  }
}
