package saros.negotiation.presync;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.apache.log4j.Logger;
import saros.activities.FileActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.TextEditActivity;
import saros.annotations.Component;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.repackaged.picocontainer.Startable;
import saros.session.AbstractActivityConsumer;
import saros.session.IActivityConsumer.Priority;
import saros.session.ISarosSession;
import saros.util.NamedThreadFactory;
import saros.util.PathUtils;

/**
 * Session-scoped passive activity consumer that keeps {@link LocalSyncStateStore} baselines updated
 * incrementally with debounced per-file checksum writes. Completely no-op when no binding is
 * registered for a reference point.
 */
@Component(module = "core")
public final class SyncStateTracker implements Startable {

  private static final Logger log = Logger.getLogger(SyncStateTracker.class);

  static final long DEFAULT_DEBOUNCE_MS = 500L;
  private static final long STOP_TIMEOUT_MS = 1_000L;

  private final ISarosSession session;
  private final LocalSyncStateStore store;
  private final long debounceMs;

  private final ConcurrentHashMap<PendingKey, PendingOp> pending = new ConcurrentHashMap<>();
  private ScheduledExecutorService executor;
  private ScheduledFuture<?> flushFuture;

  private final AbstractActivityConsumer activityConsumer =
      new AbstractActivityConsumer() {
        @Override
        public void receive(TextEditActivity textEditActivity) {
          scheduleUpdate(textEditActivity.getResource());
        }

        @Override
        public void receive(FileActivity fileActivity) {
          switch (fileActivity.getType()) {
            case CREATED:
              scheduleUpdate(fileActivity.getResource());
              break;
            case MOVED:
              scheduleRemove(fileActivity.getOldResource());
              scheduleUpdate(fileActivity.getResource());
              break;
            case REMOVED:
              scheduleRemove(fileActivity.getResource());
              break;
          }
        }

        @Override
        public void receive(FolderDeletedActivity folderDeletedActivity) {
          scheduleRemoveFolder(folderDeletedActivity.getResource());
        }
      };

  public SyncStateTracker(ISarosSession session) {
    this(session, LocalSyncStateStore.getDefaultInstance(), DEFAULT_DEBOUNCE_MS);
  }

  SyncStateTracker(ISarosSession session, LocalSyncStateStore store, long debounceMs) {
    this.session = Objects.requireNonNull(session, "session is null");
    this.store = Objects.requireNonNull(store, "store is null");
    this.debounceMs = Math.max(0L, debounceMs);
  }

  @Override
  public synchronized void start() {
    executor =
        Executors.newSingleThreadScheduledExecutor(
            new NamedThreadFactory("Saros-SyncStateTracker", true));
    session.addActivityConsumer(activityConsumer, Priority.PASSIVE);
  }

  @Override
  public void stop() {
    session.removeActivityConsumer(activityConsumer);

    ScheduledExecutorService exec;
    synchronized (this) {
      if (flushFuture != null) {
        flushFuture.cancel(false);
        flushFuture = null;
      }
      exec = executor;
      executor = null;
    }

    if (exec != null) {
      if (!pending.isEmpty()) {
        try {
          exec.submit(this::flushPending).get(STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
          log.warn("Could not flush pending sync state updates on stop: " + e.getMessage());
        }
      }
      exec.shutdown();
      try {
        if (!exec.awaitTermination(STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
          exec.shutdownNow();
        }
      } catch (InterruptedException e) {
        exec.shutdownNow();
        Thread.currentThread().interrupt();
      }
    }

    for (IReferencePoint refPoint : session.getReferencePoints()) {
      store.unregisterBinding(refPoint);
    }
  }

  /** Removes an excluded file or folder from the local Pre-Sync baseline store (debounced). */
  public void removeResource(IResource resource) {
    if (resource == null) {
      return;
    }
    if (resource.getType() == IResource.Type.FILE) {
      scheduleRemove((IFile) resource);
    } else if (resource.getType() == IResource.Type.FOLDER) {
      scheduleRemoveFolder((IFolder) resource);
    }
  }

  private void scheduleUpdate(IFile file) {
    if (file == null) {
      return;
    }
    IReferencePoint refPoint = file.getReferencePoint();
    LocalSyncStateStore.Binding binding = store.getBinding(refPoint);
    if (binding == null) {
      return;
    }
    Path rel = PathUtils.normalize(file.getReferencePointRelativePath());
    if (PreSyncPlanner.isHardExcluded(rel) || PathUtils.isEmpty(rel)) {
      return;
    }
    String portable = PathUtils.toPortableString(rel);
    pending.put(new PendingKey(binding, portable), PendingOp.update(file, rel));
    scheduleFlush();
  }

  private void scheduleRemove(IFile file) {
    if (file == null) {
      return;
    }
    IReferencePoint refPoint = file.getReferencePoint();
    LocalSyncStateStore.Binding binding = store.getBinding(refPoint);
    if (binding == null) {
      return;
    }
    Path rel = PathUtils.normalize(file.getReferencePointRelativePath());
    if (PreSyncPlanner.isHardExcluded(rel) || PathUtils.isEmpty(rel)) {
      return;
    }
    String portable = PathUtils.toPortableString(rel);
    pending.put(new PendingKey(binding, portable), PendingOp.removeFile(rel));
    scheduleFlush();
  }

  private void scheduleRemoveFolder(IFolder folder) {
    if (folder == null) {
      return;
    }
    IReferencePoint refPoint = folder.getReferencePoint();
    LocalSyncStateStore.Binding binding = store.getBinding(refPoint);
    if (binding == null) {
      return;
    }
    Path rel = PathUtils.normalize(folder.getReferencePointRelativePath());
    if (PreSyncPlanner.isHardExcluded(rel) || PathUtils.isEmpty(rel)) {
      return;
    }
    String portable = PathUtils.toPortableString(rel);
    pending.put(new PendingKey(binding, portable + "/"), PendingOp.removeFolder(rel));
    scheduleFlush();
  }

  private synchronized void scheduleFlush() {
    if (executor == null || executor.isShutdown()) {
      return;
    }
    if (flushFuture != null && !flushFuture.isDone()) {
      return;
    }
    flushFuture =
        executor.schedule(this::flushPending, debounceMs, TimeUnit.MILLISECONDS);
  }

  void flushPending() {
    while (!pending.isEmpty()) {
      Map<PendingKey, PendingOp> batch = new java.util.LinkedHashMap<>(pending);
      for (Map.Entry<PendingKey, PendingOp> entry : batch.entrySet()) {
        pending.remove(entry.getKey(), entry.getValue());
        PendingKey key = entry.getKey();
        PendingOp op = entry.getValue();
        try {
          applyOp(key.binding, key.portablePath, op);
        } catch (RuntimeException e) {
          log.warn("Failed to apply sync state update for " + key.portablePath, e);
        }
      }
    }
  }

  private void applyOp(LocalSyncStateStore.Binding binding, String portable, PendingOp op) {
    if (op.type == OpType.REMOVE_FOLDER) {
      store.removeFolder(binding, op.relativePath);
      return;
    }
    if (op.type == OpType.REMOVE_FILE) {
      store.removeFile(binding, op.relativePath);
      return;
    }

    Path root = binding.getLocalRootPath();
    if (root != null) {
      Path localFile = root.resolve(op.relativePath);
      if (Files.isRegularFile(localFile)) {
        store.updateFile(binding, op.relativePath, localFile);
      } else {
        store.removeFile(binding, op.relativePath);
      }
      return;
    }

    if (op.file != null && op.file.exists()) {
      try {
        SyncChecksumUtil.FileChecksums computed = SyncChecksumUtil.compute(op.file);
        store.updateChecksum(binding, portable, LocalSyncStateStore.StoredChecksum.from(computed));
      } catch (IOException e) {
        log.warn("Could not compute sync checksum for " + op.file + ": " + e.getMessage());
      }
    } else {
      store.removeFile(binding, op.relativePath);
    }
  }

  private enum OpType {
    UPDATE_FILE,
    REMOVE_FILE,
    REMOVE_FOLDER
  }

  private static final class PendingKey {
    final LocalSyncStateStore.Binding binding;
    final String portablePath;

    PendingKey(LocalSyncStateStore.Binding binding, String portablePath) {
      this.binding = binding;
      this.portablePath = portablePath;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof PendingKey)) return false;
      PendingKey other = (PendingKey) obj;
      return Objects.equals(binding, other.binding)
          && Objects.equals(portablePath, other.portablePath);
    }

    @Override
    public int hashCode() {
      return Objects.hash(binding, portablePath);
    }
  }

  private static final class PendingOp {
    final OpType type;
    final IFile file;
    final Path relativePath;

    private PendingOp(OpType type, IFile file, Path relativePath) {
      this.type = type;
      this.file = file;
      this.relativePath = relativePath;
    }

    static PendingOp update(IFile file, Path rel) {
      return new PendingOp(OpType.UPDATE_FILE, file, rel);
    }

    static PendingOp removeFile(Path rel) {
      return new PendingOp(OpType.REMOVE_FILE, null, rel);
    }

    static PendingOp removeFolder(Path rel) {
      return new PendingOp(OpType.REMOVE_FOLDER, null, rel);
    }
  }
}
