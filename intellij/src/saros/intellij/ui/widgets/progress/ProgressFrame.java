package saros.intellij.ui.widgets.progress;

import com.intellij.openapi.wm.WindowManager;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.WindowConstants;
import saros.SarosPluginContext;
import saros.intellij.ui.util.UIProjectUtils;
import saros.monitoring.IProgressMonitor;
import saros.repackaged.picocontainer.annotations.Inject;

/** Theme-aware progress monitor window matching IntelliJ's active Look &amp; Feel. */
public class ProgressFrame implements IProgressMonitor {

  private static final String TITLE = "Progress monitor";
  private static final String BUTTON_CANCEL = "Cancel";

  private final MonitorProgressBar monitorProgressBar;

  @Inject private UIProjectUtils projectUtils;

  private final JFrame frmMain;

  public ProgressFrame() {
    this(TITLE);
  }

  public ProgressFrame(String title) {
    SarosPluginContext.initComponent(this);

    frmMain = new JFrame(title);
    frmMain.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    frmMain.setResizable(false);

    JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(10)));
    root.setBackground(UIUtil.getPanelBackground());
    root.setBorder(JBUI.Borders.empty(14, 18));

    JBLabel infoLabel = new JBLabel(title);
    infoLabel.setForeground(UIUtil.getLabelForeground());

    JProgressBar progressBar =
        new JProgressBar(MonitorProgressBar.MIN_VALUE, MonitorProgressBar.MAX_VALUE);
    progressBar.setPreferredSize(new Dimension(JBUI.scale(420), JBUI.scale(20)));
    monitorProgressBar = new MonitorProgressBar(progressBar, infoLabel);

    JButton btnCancel = new JButton(BUTTON_CANCEL);
    btnCancel.addActionListener(actionEvent -> setCanceled(true));
    JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
    buttonRow.setOpaque(false);
    buttonRow.add(btnCancel);

    root.add(infoLabel, BorderLayout.NORTH);
    root.add(progressBar, BorderLayout.CENTER);
    root.add(buttonRow, BorderLayout.SOUTH);

    frmMain.setContentPane(root);
    frmMain.setMinimumSize(new Dimension(JBUI.scale(460), JBUI.scale(140)));
    frmMain.pack();

    projectUtils.runWithProject(
        project -> frmMain.setLocationRelativeTo(WindowManager.getInstance().getFrame(project)));

    frmMain.setVisible(true);
    frmMain.repaint();
  }

  @Override
  public void done() {
    monitorProgressBar.done();
    frmMain.dispose();
  }

  @Override
  public void subTask(String name) {
    monitorProgressBar.subTask(name);
  }

  @Override
  public void setTaskName(String name) {
    monitorProgressBar.setTaskName(name);
  }

  @Override
  public void worked(int amount) {
    monitorProgressBar.worked(amount);
  }

  @Override
  public void setCanceled(boolean canceled) {
    monitorProgressBar.setCanceled(canceled);
  }

  @Override
  public boolean isCanceled() {
    return monitorProgressBar.isCanceled();
  }

  @Override
  public void beginTask(String name, int size) {
    monitorProgressBar.beginTask(name, size);
  }

  public void setFinishListener(MonitorProgressBar.FinishListener finishListener) {
    monitorProgressBar.setFinishListener(finishListener);
  }
}
