package saros.intellij.ui.actions;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import org.jetbrains.annotations.NotNull;
import saros.concurrent.watchdog.ConsistencyWatchdogClient;
import saros.intellij.runtime.EDTExecutor;
import saros.intellij.ui.Messages;
import saros.intellij.ui.widgets.progress.ProgressMonitorAdapter;
import saros.monitoring.IProgressMonitor;

/** Performs a resource recovery to resolve detected inconsistencies using native IDEA progress. */
public class ConsistencyAction extends AbstractSarosAction {
  public static final String NAME = "consistency";

  private final ConsistencyWatchdogClient watchdogClient;

  @Override
  public String getActionName() {
    return NAME;
  }

  public ConsistencyAction(ConsistencyWatchdogClient watchdogClient) {
    this.watchdogClient = watchdogClient;
  }

  @Override
  public void execute() {
    log.debug("user activated CW recovery.");

    ProgressManager.getInstance()
        .run(
            new Task.Backgroundable(
                null, Messages.ConsistencyAction_progress_perform_recovery, true) {
              @Override
              public void run(@NotNull ProgressIndicator indicator) {
                ProgressMonitorAdapter progress = new ProgressMonitorAdapter(indicator);
                progress.beginTask(
                    Messages.ConsistencyAction_progress_perform_recovery, IProgressMonitor.UNKNOWN);
                watchdogClient.runRecovery(progress);
              }

              @Override
              public void onFinished() {
                EDTExecutor.invokeLater(ConsistencyAction.this::actionPerformed);
              }
            });
  }
}
