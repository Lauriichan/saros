package saros.intellij.ui.wizards.pages;

import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.JBColor;
import com.intellij.ui.SideBorder;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import saros.intellij.ui.util.IconManager;

/** Theme-aware native IntelliJ header panel for Saros wizards. */
public class HeaderPanel extends JPanel {
  private JTextArea textMain;
  private JBLabel textTitle;

  public HeaderPanel(String title, String text) {
    create(title, text);
  }

  private void create(String title, String text) {
    Color bg = UIUtil.getPanelBackground();
    Color fg = UIUtil.getLabelForeground();

    setLayout(new BorderLayout(JBUI.scale(12), 0));
    setBackground(bg);
    setBorder(
        JBUI.Borders.compound(
            IdeBorderFactory.createBorder(SideBorder.BOTTOM),
            JBUI.Borders.empty(12, 16)));

    textTitle = new JBLabel(convertTextToJLabelHTML(title));
    textTitle.setForeground(fg);
    textTitle.setFont(textTitle.getFont().deriveFont(Font.BOLD, textTitle.getFont().getSize2D() + 2f));

    textMain = new JTextArea(text);
    textMain.setEditable(false);
    textMain.setFocusable(false);
    textMain.setOpaque(false);
    textMain.setBackground(bg);
    textMain.setForeground(JBColor.GRAY);
    textMain.setWrapStyleWord(true);
    textMain.setLineWrap(true);
    textMain.setBorder(JBUI.Borders.empty());

    JPanel textPanel = new JPanel();
    textPanel.setOpaque(false);
    textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
    textPanel.add(textTitle);
    textPanel.add(Box.createVerticalStrut(JBUI.scale(4)));
    textPanel.add(textMain);

    add(textPanel, BorderLayout.CENTER);

    Icon icon = IconManager.SESSION_INVITATION_ICON;
    JBLabel lblIcon = new JBLabel(icon);
    add(lblIcon, BorderLayout.EAST);
  }

  private String convertTextToJLabelHTML(String text) {
    return "<html>" + text.replace("\n", "<br>") + "</html>";
  }

  public String getTitle() {
    return textTitle.getText();
  }

  public void setTitle(String title) {
    this.textTitle.setText(title);
  }

  public String getText() {
    return textTitle.getText();
  }

  public void setText(String text) {
    this.textMain.setText(text);
  }
}
