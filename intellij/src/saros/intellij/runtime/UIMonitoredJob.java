package saros.intellij.runtime;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import org.jetbrains.annotations.NotNull;
import saros.core.monitoring.IStatus;
import saros.intellij.ui.widgets.progress.ProgressMonitorAdapter;
import saros.monitoring.IProgressMonitor;

/** Runs long-lasting background jobs using IntelliJ's native {@link Task.Backgroundable}. */
public abstract class UIMonitoredJob extends Thread {

  private final IProgressMonitor monitor;

  public UIMonitoredJob(String name, IProgressMonitor monitor) {
    super(name);
    this.monitor = monitor;
    if (this.monitor != null) {
      this.monitor.setTaskName(name);
    }
  }

  public UIMonitoredJob(final String name) {
    this(name, null);
  }

  public void schedule() {
    if (monitor != null) {
      start();
      return;
    }

    ProgressManager.getInstance()
        .run(
            new Task.Backgroundable(null, getName(), true) {
              @Override
              public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                UIMonitoredJob.this.run(new ProgressMonitorAdapter(indicator));
              }
            });
  }

  @Override
  public final void run() {
    run(monitor);
  }

  protected abstract IStatus run(IProgressMonitor monitor);
}
