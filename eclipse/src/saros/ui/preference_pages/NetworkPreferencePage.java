package saros.ui.preference_pages;

import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import saros.Saros;
import saros.SarosPluginContext;
import saros.annotations.Component;
import saros.preferences.PreferenceConstants;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.ui.Messages;

@Component(module = "prefs")
public final class NetworkPreferencePage extends PreferencePage
    implements IWorkbenchPreferencePage {

  @Inject private Saros saros;

  private Button buttonOnlyAllowIBB;

  public NetworkPreferencePage() {
    SarosPluginContext.initComponent(this);

    setPreferenceStore(saros.getPreferenceStore());
    setDescription(Messages.NetworkPreferencePage_network_settings);
  }

  @Override
  public void init(IWorkbench workbench) {
    // No init necessary
  }

  @Override
  public boolean performOk() {
    getPreferenceStore()
        .setValue(PreferenceConstants.FORCE_IBB_CONNECTIONS, buttonOnlyAllowIBB.getSelection());

    return super.performOk();
  }

  @Override
  protected Control createContents(Composite parent) {
    Composite composite = new Composite(parent, SWT.NONE);
    GridLayout layout = new GridLayout(1, true);
    layout.verticalSpacing = 12;
    composite.setLayout(layout);

    Label infoLabel = new Label(composite, SWT.WRAP);
    infoLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    infoLabel.setText(
        "Saros routes all session traffic via the XMPP server's SOCKS5 proxy when available, falling back to XMPP IBB otherwise.");

    createConnectionOptionsGroup(composite);

    initialize();
    return composite;
  }

  private void initialize() {
    buttonOnlyAllowIBB.setSelection(
        getPreferenceStore().getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));
  }

  @Override
  protected void performDefaults() {
    buttonOnlyAllowIBB.setSelection(
        getPreferenceStore().getDefaultBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));

    super.performDefaults();
  }

  private Group createConnectionOptionsGroup(Composite parent) {
    Group group = new Group(parent, SWT.NONE);
    group.setText(Messages.NetworkPreferencePage_connection_established);

    GridLayout gridLayout = new GridLayout();
    gridLayout.numColumns = 1;

    group.setLayout(gridLayout);
    group.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    buttonOnlyAllowIBB = new Button(group, SWT.CHECK);
    buttonOnlyAllowIBB.setText(Messages.NetworkPreferencePage_button_establish_connection);
    buttonOnlyAllowIBB.setToolTipText(Messages.NetworkPreferencePage_tooltip_establish_connection);

    return group;
  }
}
