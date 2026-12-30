package saros.intellij.ui.wizards;

import static saros.negotiation.NegotiationTools.CancelOption;

import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.text.MessageFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.runtime.EDTExecutor;
import saros.intellij.ui.Messages;
import saros.intellij.ui.util.NotificationPanel;
import saros.intellij.ui.wizards.pages.AbstractWizardPage;
import saros.intellij.ui.wizards.pages.HeaderPanel;
import saros.intellij.ui.wizards.pages.InfoPage;
import saros.intellij.ui.wizards.pages.PageActionListener;
import saros.monitoring.IProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.CancelListener;
import saros.negotiation.IncomingSessionNegotiation;
import saros.negotiation.NegotiationTools.CancelLocation;
import saros.negotiation.SessionNegotiation;
import saros.net.xmpp.JID;
import saros.util.ThreadUtils;

/**
 * A wizard that guides the user through an incoming session invitation in a single continuous
 * dialog: Invitation Info -> live Progress Page -> (handed off seamlessly without closing gap to
 * resource selection when the host sends initial resources).
 */
public class JoinSessionWizard extends Wizard {
  private static final String PAGE_INFO_ID = "JoinSessionInfo";
  private static final String PAGE_PROGRESS_ID = "JoinSessionProgress";

  private static final Logger log = Logger.getLogger(JoinSessionWizard.class);

  private static volatile JoinSessionWizard activeWaitingWizard;

  private final IncomingSessionNegotiation negotiation;
  private final JID peer;
  private final ProgressPage progressPage;
  private final AtomicBoolean cancelSent = new AtomicBoolean(false);

  private volatile boolean waitingForResources;

  private final PageActionListener infoActionListener =
      new PageActionListener() {
        @Override
        public void back() {
          // Not applicable
        }

        @Override
        public void next() {
          joinSession();
        }

        @Override
        public void cancel() {
          performCancel();
          close();
        }
      };

  private final PageActionListener progressActionListener =
      new PageActionListener() {
        @Override
        public void back() {
          // Disabled on progress page
        }

        @Override
        public void next() {
          // Disabled on progress page
        }

        @Override
        public void cancel() {
          performCancel();
          close();
        }
      };

  @SuppressWarnings("FieldCanBeLocal")
  private final CancelListener cancelListener =
      new CancelListener() {
        @Override
        public void canceled(final CancelLocation location, final String message) {
          if (location != CancelLocation.LOCAL) {
            showCancelMessage(peer, message, location);
            EDTExecutor.invokeLater(JoinSessionWizard.this::close);
          }
        }
      };

  public JoinSessionWizard(Project project, Window parent, IncomingSessionNegotiation negotiation) {
    super(
        project,
        parent,
        Messages.JoinSessionWizard_title,
        new HeaderPanel(
            Messages.ShowDescriptionPage_title2, Messages.ShowDescriptionPage_description));

    setModal(true);

    this.negotiation = negotiation;
    this.peer = negotiation.getPeer();

    negotiation.addCancelListener(cancelListener);

    InfoPage infoPage = createInfoPage(negotiation);
    registerPage(infoPage);

    progressPage = new ProgressPage(PAGE_PROGRESS_ID, progressActionListener);
    registerPage(progressPage);

    create();
  }

  private InfoPage createInfoPage(IncomingSessionNegotiation negotiation) {
    InfoPage infoPage =
        new InfoPage(PAGE_INFO_ID, Messages.JoinSessionWizard_accept, infoActionListener);
    infoPage.addText(negotiation.getPeer().getName() + " " + Messages.JoinSessionWizard_info);
    infoPage.addText(negotiation.getDescription());
    return infoPage;
  }

  /**
   * Transitions to the embedded {@link ProgressPage} and runs {@link
   * IncomingSessionNegotiation#accept(IProgressMonitor)} asynchronously without closing the dialog.
   */
  private void joinSession() {
    waitingForResources = false;
    activeWaitingWizard = this;
    setTopPanelText("Joining session with " + peer.getBareJID() + "...");
    progressPage.setStatus("Joining session...");
    setNextPage(progressPage);

    IProgressMonitor monitor =
        new IProgressMonitor() {
          private volatile boolean canceled;

          @Override
          public void beginTask(String name, int size) {
            progressPage.setStatus(name != null && !name.isEmpty() ? name : "Joining session...");
          }

          @Override
          public void done() {
            progressPage.setStatus("Waiting for shared resources from host...");
          }

          @Override
          public void setTaskName(String name) {
            if (name != null && !name.isEmpty()) {
              progressPage.setStatus(name);
            }
          }

          @Override
          public void subTask(String name) {
            if (name != null && !name.isEmpty()) {
              progressPage.setStatus(name);
            }
          }

          @Override
          public void worked(int amount) {
            // Indeterminate bar
          }

          @Override
          public boolean isCanceled() {
            return canceled;
          }

          @Override
          public void setCanceled(boolean canceled) {
            this.canceled = canceled;
          }
        };

    ThreadUtils.runSafeAsync(
        "JoinSessionWizard",
        log,
        () -> {
          SessionNegotiation.Status status = negotiation.accept(monitor);
          EDTExecutor.invokeLater(() -> handleAcceptStatus(status));
        });
  }

  private void handleAcceptStatus(SessionNegotiation.Status status) {
    if (status == SessionNegotiation.Status.OK) {
      waitingForResources = true;
      setTopPanelText("Connected to session");
      progressPage.setStatus("Waiting for shared resources from host...");
      return;
    }

    clearActiveWaitingWizard();
    cancelSent.set(true);
    switch (status) {
      case CANCEL:
      case ERROR:
        showCancelMessage(
            negotiation.getPeer(), negotiation.getErrorMessage(), CancelLocation.LOCAL);
        break;
      case REMOTE_CANCEL:
      case REMOTE_ERROR:
        showCancelMessage(
            negotiation.getPeer(), negotiation.getErrorMessage(), CancelLocation.REMOTE);
        break;
      default:
        break;
    }
    close();
  }

  /**
   * If a {@link JoinSessionWizard} is currently open waiting on its progress page for the host's
   * initial resource negotiation, hands off cleanly at the same screen location without a gap.
   */
  @Nullable
  public static java.awt.Point consumeActiveWizardLocation(
      @NotNull AbstractIncomingResourceNegotiation incoming) {
    JoinSessionWizard wizard = activeWaitingWizard;
    if (wizard != null && wizard.isDisplayable() && wizard.peer.equals(incoming.getPeer())) {
      java.awt.Point location = wizard.getLocation();
      wizard.cancelSent.set(true);
      wizard.clearActiveWaitingWizard();
      wizard.close();
      return location;
    }
    return null;
  }

  private void clearActiveWaitingWizard() {
    waitingForResources = false;
    if (activeWaitingWizard == this) {
      activeWaitingWizard = null;
    }
  }

  @Override
  public void close() {
    clearActiveWaitingWizard();
    super.close();
  }

  private void performCancel() {
    clearActiveWaitingWizard();
    if (!cancelSent.compareAndSet(false, true)) {
      return;
    }
    ThreadUtils.runSafeAsync(
        "CancelJoinSessionWizard",
        log,
        () -> negotiation.localCancel("Invitation declined by user", CancelOption.NOTIFY_PEER));
  }

  private void showCancelMessage(JID jid, String errorMsg, CancelLocation cancelLocation) {
    String peerJid = jid.getBase();

    if (errorMsg != null) {
      switch (cancelLocation) {
        case LOCAL:
          NotificationPanel.showError(
              Messages.JoinSessionWizard_inv_canceled_text
                  + Messages.JoinSessionWizard_8
                  + errorMsg,
              Messages.JoinSessionWizard_inv_canceled);
          break;
        case REMOTE:
          NotificationPanel.showError(
              MessageFormat.format(Messages.JoinSessionWizard_inv_canceled_text2, peerJid, errorMsg),
              Messages.JoinSessionWizard_inv_canceled);
      }
    } else {
      switch (cancelLocation) {
        case LOCAL:
          break;
        case REMOTE:
          NotificationPanel.showInformation(
              MessageFormat.format(Messages.JoinSessionWizard_inv_canceled_text3, peerJid),
              Messages.JoinSessionWizard_inv_canceled);
      }
    }
  }

  private static final class ProgressPage extends AbstractWizardPage {
    private final JBLabel statusLabel = new JBLabel("Joining session...");
    private final JProgressBar progressBar = new JProgressBar();

    ProgressPage(@NotNull String id, @Nullable PageActionListener listener) {
      super(id, listener);
      setLayout(new BorderLayout());
      setBorder(JBUI.Borders.empty(24, 16));

      JPanel center = new JPanel();
      center.setOpaque(false);
      center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

      progressBar.setIndeterminate(true);
      progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, JBUI.scale(20)));

      center.add(Box.createVerticalGlue());
      center.add(statusLabel);
      center.add(Box.createVerticalStrut(JBUI.scale(12)));
      center.add(progressBar);
      center.add(Box.createVerticalGlue());

      add(center, BorderLayout.CENTER);
    }

    void setStatus(@NotNull String text) {
      EDTExecutor.invokeLater(() -> statusLabel.setText(text));
    }

    @Override
    public boolean isBackButtonEnabled() {
      return false;
    }

    @Override
    public boolean isNextButtonEnabled() {
      return false;
    }

    @Override
    public String getNextButtonTitle() {
      return "Next";
    }
  }
}
