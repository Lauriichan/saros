package saros.intellij.ui.wizards.pages;

import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.SideBorder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import javax.swing.JButton;
import javax.swing.JPanel;
import saros.intellij.ui.wizards.Wizard;

/** Theme-aware navigation panel with Back, Next/Finish, and Cancel buttons. */
public class NavigationPanel extends JPanel {
  public enum Position {
    FIRST,
    MIDDLE,
    LAST
  }

  public static final String NEXT_ACTION = "next";
  public static final String BACK_ACTION = "back";
  public static final String CANCEL_ACTION = "cancel";

  public static final String TITLE_NEXT = "Next";
  public static final String TITLE_BACK = "Back";
  public static final String TITLE_CANCEL = "Cancel";
  public static final String TITLE_FINISH = "Finish";

  private final JButton backButton;
  private final JButton nextButton;
  private final JButton cancelButton;

  public NavigationPanel() {
    backButton = new JButton(TITLE_BACK);
    nextButton = new JButton(TITLE_NEXT);
    cancelButton = new JButton(TITLE_CANCEL);
    createUIComponents();
  }

  private void createUIComponents() {
    setLayout(new BorderLayout());
    setBackground(UIUtil.getPanelBackground());
    setBorder(
        JBUI.Borders.compound(
            IdeBorderFactory.createBorder(SideBorder.TOP),
            JBUI.Borders.empty(6, 12)));

    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0));
    buttons.setOpaque(false);

    backButton.setActionCommand(BACK_ACTION);
    nextButton.setActionCommand(NEXT_ACTION);
    cancelButton.setActionCommand(CANCEL_ACTION);

    buttons.add(backButton);
    buttons.add(nextButton);
    buttons.add(cancelButton);

    add(buttons, BorderLayout.EAST);
  }

  public void addActionListener(ActionListener actionListener) {
    backButton.addActionListener(actionListener);
    nextButton.addActionListener(actionListener);
    cancelButton.addActionListener(actionListener);
  }

  public void setPosition(Position position, boolean backButtonEnabled, boolean nextButtonEnabled) {
    switch (position) {
      case FIRST:
        backButton.setEnabled(false);
        nextButton.setEnabled(nextButtonEnabled);
        break;
      case MIDDLE:
        backButton.setEnabled(backButtonEnabled);
        nextButton.setEnabled(nextButtonEnabled);
        break;
      case LAST:
        backButton.setEnabled(backButtonEnabled);
        nextButton.setEnabled(nextButtonEnabled);
        nextButton.setText(TITLE_FINISH);
        nextButton.repaint();
        break;
      default:
        backButton.setEnabled(false);
        nextButton.setEnabled(false);
    }
  }

  public void disableNextButton() {
    nextButton.setEnabled(false);
  }

  public void enableNextButton() {
    nextButton.setEnabled(true);
  }

  public void setNextButtonText(String nextButtonTitle) {
    nextButton.setText(nextButtonTitle);
  }
}
