package saros.lsp.session;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.log4j.Logger;
import saros.synchronize.UISynchronizer;

/** Single-threaded virtual UI thread {@link UISynchronizer} for the Saros Language Server. */
public class LspUISynchronizer implements UISynchronizer {

  private static final Logger log = Logger.getLogger(LspUISynchronizer.class);

  private final ExecutorService executor;
  private volatile Thread virtualUIThread;

  public LspUISynchronizer() {
    this.executor =
        Executors.newSingleThreadExecutor(
            r -> {
              Thread t = new Thread(r, "saros-lsp-ui");
              t.setDaemon(true);
              virtualUIThread = t;
              return t;
            });
  }

  @Override
  public void asyncExec(Runnable runnable) {
    executor.execute(runnable);
  }

  @Override
  public void syncExec(Runnable runnable) {
    if (Thread.currentThread() == virtualUIThread) {
      runnable.run();
      return;
    }
    try {
      Future<?> f = executor.submit(runnable);
      f.get();
    } catch (InterruptedException e) {
      log.warn("Interrupted while waiting for runnable " + runnable, e);
      Thread.currentThread().interrupt();
    } catch (ExecutionException e) {
      log.error("Execution of runnable " + runnable + " failed", e);
    }
  }

  @Override
  public boolean isUIThread() {
    return Thread.currentThread() == virtualUIThread;
  }
}
