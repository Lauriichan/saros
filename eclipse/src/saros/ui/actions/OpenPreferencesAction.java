package saros.ui.actions;

import org.eclipse.jface.action.Action;
import org.eclipse.ui.dialogs.PreferencesUtil;
import saros.ui.ImageManager;
import saros.ui.Messages;
import saros.ui.util.SWTUtils;

public class OpenPreferencesAction extends Action {

  public static final String ACTION_ID = OpenPreferencesAction.class.getName();

  public OpenPreferencesAction() {
    super(Messages.OpenPreferencesAction_title);

    setId(ACTION_ID);
    setToolTipText(Messages.OpenPreferencesAction_tooltip);
    setImageDescriptor(ImageManager.getImageDescriptor("icons/elcl16/settings_modern.png"));
    setEnabled(true);
  }

  @Override
  public void run() {
    PreferencesUtil.createPreferenceDialogOn(
            SWTUtils.getShell(),
            "saros.preferences", //$NON-NLS-1$
            null,
            null)
        .open();
  }
}
