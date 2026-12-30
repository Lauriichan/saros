package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.net.xmpp.JID;

/**
 * Native IntelliJ dialog for accepting or declining an incoming XMPP contact request while
 * optionally assigning a nickname.
 */
public class AcceptContactDialog extends DialogWrapper {

  private final JBTextField nicknameField;

  public AcceptContactDialog(@Nullable Project project, @NotNull JID requesterJid) {
    super(project, false);
    setTitle("Incoming Contact Request");
    setOKButtonText("Accept");
    setCancelButtonText("Decline");

    nicknameField = new JBTextField(20);
    nicknameField.getEmptyText().setText("Optional nickname");
    String name = requesterJid.getName();
    if (name != null && !name.isEmpty()) {
      nicknameField.setText(name);
      nicknameField.selectAll();
    }

    init();
  }

  @Override
  public @Nullable JComponent getPreferredFocusedComponent() {
    return nicknameField;
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel panel =
        FormBuilder.createFormBuilder()
            .addComponent(new JBLabel("Accept contact request?"))
            .addLabeledComponent("Nickname:", nicknameField)
            .getPanel();
    panel.setBorder(JBUI.Borders.empty(4));
    return panel;
  }

  /** Returns the trimmed nickname entered by the user (empty string if blank). */
  @NotNull
  public String getNickname() {
    String text = nicknameField.getText();
    return text != null ? text.trim() : "";
  }
}
