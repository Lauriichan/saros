package saros.ui.dialogs;

import java.text.MessageFormat;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import saros.net.xmpp.JID;
import saros.ui.Messages;

/**
 * Dialog shown when accepting or declining an incoming XMPP contact subscription request, allowing
 * the user to optionally assign a nickname on accept.
 */
public class AcceptContactDialog extends TitleAreaDialog {

  private final JID fromJid;
  private Text nicknameText;
  private String nickname = "";

  public AcceptContactDialog(Shell parentShell, JID fromJid) {
    super(parentShell);
    this.fromJid = fromJid;
    setHelpAvailable(false);
  }

  @Override
  public void create() {
    super.create();
    setTitle(Messages.SubscriptionManager_incoming_subscription_request_title);
    setMessage(
        MessageFormat.format(
            Messages.SubscriptionManager_incoming_subscription_request_message,
            fromJid.getBareJID()));
  }

  @Override
  protected void configureShell(Shell newShell) {
    super.configureShell(newShell);
    newShell.setText(Messages.SubscriptionManager_incoming_subscription_request_title);
  }

  @Override
  protected Control createDialogArea(Composite parent) {
    Composite area = (Composite) super.createDialogArea(parent);

    Composite container = new Composite(area, SWT.NONE);
    GridLayout layout = new GridLayout(2, false);
    layout.marginWidth = 12;
    layout.marginHeight = 10;
    layout.horizontalSpacing = 10;
    layout.verticalSpacing = 8;
    container.setLayout(layout);
    container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

    Label jidLabel = new Label(container, SWT.NONE);
    jidLabel.setText("Contact JID:");

    Label jidValue = new Label(container, SWT.NONE);
    jidValue.setText(fromJid.getBareJID().getBase());
    jidValue.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label nicknameLabel = new Label(container, SWT.NONE);
    nicknameLabel.setText("Nickname (optional):");

    nicknameText = new Text(container, SWT.SINGLE | SWT.BORDER);
    nicknameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    nicknameText.setMessage("Leave empty to use full JID");
    nicknameText.setFocus();

    return area;
  }

  @Override
  protected void createButtonsForButtonBar(Composite parent) {
    createButton(parent, IDialogConstants.OK_ID, "Accept", true);
    createButton(parent, IDialogConstants.CANCEL_ID, "Decline", false);
  }

  @Override
  protected void okPressed() {
    nickname = nicknameText != null ? nicknameText.getText().trim() : "";
    super.okPressed();
  }

  public String getNickname() {
    return nickname;
  }
}
