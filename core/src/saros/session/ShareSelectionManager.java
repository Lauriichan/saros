package saros.session;

import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.apache.log4j.Logger;
import saros.activities.ShareSelectionActivity;
import saros.annotations.Component;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.concurrent.watchdog.ConsistencyWatchdogClient;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.IResource.Type;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.negotiation.presync.SyncStateTracker;
import saros.repackaged.picocontainer.Startable;
import saros.util.PathUtils;

/**
 * Coordinates session-wide {@code "Add to Session"} / {@code "Remove from Session"} operations via
 * {@link ShareSelectionActivity}, enforcing write access on both sender and receiver sides,
 * cleaning up Jupiter / editor / watchdog / sync-state caches on exclude, and tracking pending
 * remote includes for safe local backup handling.
 */
@Component(module = "core")
public class ShareSelectionManager extends AbstractActivityProducer implements Startable {

  private static final Logger log = Logger.getLogger(ShareSelectionManager.class);

  static final long PENDING_INCLUDE_TTL_MS = 120_000L;

  public interface IShareSelectionListener {
    default void resourceIncluded(IResource resource, User source, boolean isLocal) {
      // NOP
    }

    default void resourceExcluded(IResource resource, User source, boolean isLocal) {
      // NOP
    }
  }

  private static final class PendingKey {
    final IReferencePoint referencePoint;
    final String portablePath;
    final boolean directory;

    PendingKey(IReferencePoint referencePoint, String portablePath, boolean directory) {
      this.referencePoint = referencePoint;
      this.portablePath = portablePath;
      this.directory = directory;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof PendingKey)) return false;
      PendingKey other = (PendingKey) obj;
      return directory == other.directory
          && Objects.equals(referencePoint, other.referencePoint)
          && Objects.equals(portablePath, other.portablePath);
    }

    @Override
    public int hashCode() {
      return Objects.hash(referencePoint, portablePath, directory);
    }
  }

  private static final class PendingRemoteInclude {
    final User source;
    final long expiresAtMs;

    PendingRemoteInclude(User source, long expiresAtMs) {
      this.source = source;
      this.expiresAtMs = expiresAtMs;
    }
  }

  private final ISarosSession session;
  private final UserEditorStateManager userEditorStateManager;
  private final SyncStateTracker syncStateTracker;

  private final List<IShareSelectionListener> listeners = new CopyOnWriteArrayList<>();
  private final ConcurrentHashMap<PendingKey, PendingRemoteInclude> pendingRemoteIncludes =
      new ConcurrentHashMap<>();

  private volatile Function<IReferencePoint, Path> referencePointRootResolver;

  private final AbstractActivityConsumer consumer =
      new AbstractActivityConsumer() {
        @Override
        public void receive(ShareSelectionActivity activity) {
          handleRemoteActivity(activity);
        }
      };

  public ShareSelectionManager(
      ISarosSession session,
      UserEditorStateManager userEditorStateManager,
      SyncStateTracker syncStateTracker) {
    this.session = Objects.requireNonNull(session, "session is null");
    this.userEditorStateManager = userEditorStateManager;
    this.syncStateTracker = syncStateTracker;
  }

  @Override
  public void start() {
    session.addActivityProducer(this);
    session.addActivityConsumer(consumer, IActivityConsumer.Priority.ACTIVE);
  }

  @Override
  public void stop() {
    session.removeActivityConsumer(consumer);
    session.removeActivityProducer(this);
    pendingRemoteIncludes.clear();
  }

  public void addListener(IShareSelectionListener listener) {
    if (listener != null) {
      listeners.add(listener);
    }
  }

  public void removeListener(IShareSelectionListener listener) {
    listeners.remove(listener);
  }

  public void setReferencePointRootResolver(Function<IReferencePoint, Path> resolver) {
    this.referencePointRootResolver = resolver;
  }

  /**
   * Returns the remote user responsible for a pending {@link ShareSelectionActivity.Action#INCLUDE}
   * covering {@code file}. Exact file entries are consumed on match; ancestor folder entries are
   * kept until TTL expiry so every file inside an added folder matches.
   */
  public Optional<User> findPendingRemoteIncludeSource(IFile file) {
    if (file == null) {
      return Optional.empty();
    }
    IReferencePoint refPoint = file.getReferencePoint();
    Path relPath = file.getReferencePointRelativePath();
    if (refPoint == null || relPath == null || PathUtils.isEmpty(relPath)) {
      return Optional.empty();
    }

    long now = System.currentTimeMillis();
    pruneExpiredPendingIncludes(now);

    String portable = PathUtils.toPortableString(relPath);
    PendingKey exactKey = new PendingKey(refPoint, portable, false);
    PendingRemoteInclude exact = pendingRemoteIncludes.remove(exactKey);
    if (exact != null && exact.expiresAtMs > now) {
      return Optional.ofNullable(exact.source);
    }

    Path parent = PathUtils.normalize(relPath).getParent();
    while (parent != null && !PathUtils.isEmpty(parent)) {
      PendingKey dirKey = new PendingKey(refPoint, PathUtils.toPortableString(parent), true);
      PendingRemoteInclude dirEntry = pendingRemoteIncludes.get(dirKey);
      if (dirEntry != null && dirEntry.expiresAtMs > now) {
        return Optional.ofNullable(dirEntry.source);
      }
      parent = parent.getParent();
    }

    return Optional.empty();
  }

  public boolean includeResource(IReferencePoint refPoint, Path rootPath, IResource resource) {
    if (!session.hasWriteAccess()) {
      log.warn("Rejected local includeResource without write access: " + resource);
      return false;
    }
    if (!isValidTarget(refPoint, resource)) {
      return false;
    }

    Path relPath = PathUtils.normalize(resource.getReferencePointRelativePath());
    ShareSelectionRegistry.includeResource(refPoint, rootPath, relPath);

    ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
    if (cdc != null) {
      cdc.resetResource(resource);
    }

    User localUser = session.getLocalUser();
    fireActivity(
        new ShareSelectionActivity(localUser, resource, ShareSelectionActivity.Action.INCLUDE));
    notifyIncluded(resource, localUser, true);
    return true;
  }

  public boolean excludeResource(IReferencePoint refPoint, Path rootPath, IResource resource) {
    if (!session.hasWriteAccess()) {
      log.warn("Rejected local excludeResource without write access: " + resource);
      return false;
    }
    if (!isValidTarget(refPoint, resource)) {
      return false;
    }

    Path relPath = PathUtils.normalize(resource.getReferencePointRelativePath());
    ShareSelectionRegistry.excludeResource(refPoint, rootPath, relPath);

    cleanupExcludedResource(resource, true);

    User localUser = session.getLocalUser();
    fireActivity(
        new ShareSelectionActivity(localUser, resource, ShareSelectionActivity.Action.EXCLUDE));
    notifyExcluded(resource, localUser, true);
    return true;
  }

  private void handleRemoteActivity(ShareSelectionActivity activity) {
    if (activity == null || !activity.isValid()) {
      log.warn("Ignoring invalid ShareSelectionActivity: " + activity);
      return;
    }
    User source = activity.getSource();
    if (source == null || !source.hasWriteAccess()) {
      log.warn("Ignoring ShareSelectionActivity from user without write access: " + activity);
      return;
    }

    IResource resource = activity.getResource();
    IReferencePoint refPoint = resource.getReferencePoint();
    if (!isValidTarget(refPoint, resource)) {
      log.warn("Ignoring ShareSelectionActivity with invalid target: " + activity);
      return;
    }

    Path relPath = PathUtils.normalize(resource.getReferencePointRelativePath());
    Path rootPath = resolveRootPath(refPoint);

    if (activity.getAction() == ShareSelectionActivity.Action.INCLUDE) {
      ShareSelectionRegistry.includeResource(refPoint, rootPath, relPath);
      recordPendingRemoteInclude(refPoint, relPath, resource.getType() == Type.FOLDER, source);
      notifyIncluded(resource, source, false);
    } else if (activity.getAction() == ShareSelectionActivity.Action.EXCLUDE) {
      ShareSelectionRegistry.excludeResource(refPoint, rootPath, relPath);
      cleanupExcludedResource(resource, false);
      notifyExcluded(resource, source, false);
    }
  }

  private void cleanupExcludedResource(IResource resource, boolean resetJupiter) {
    if (userEditorStateManager != null) {
      userEditorStateManager.removeResource(resource);
    }
    if (syncStateTracker != null) {
      syncStateTracker.removeResource(resource);
    }
    if (resetJupiter) {
      ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
      if (cdc != null) {
        cdc.resetResource(resource);
      }
    }
    ConsistencyWatchdogClient watchdogClient =
        session.getComponent(ConsistencyWatchdogClient.class);
    if (watchdogClient != null) {
      watchdogClient.clearExcludedResource(resource);
    }
    clearPendingIncludes(resource);
  }

  private Path resolveRootPath(IReferencePoint refPoint) {
    Function<IReferencePoint, Path> resolver = this.referencePointRootResolver;
    return resolver != null ? resolver.apply(refPoint) : null;
  }

  private void recordPendingRemoteInclude(
      IReferencePoint refPoint, Path relPath, boolean directory, User source) {
    long now = System.currentTimeMillis();
    pruneExpiredPendingIncludes(now);
    PendingKey key = new PendingKey(refPoint, PathUtils.toPortableString(relPath), directory);
    pendingRemoteIncludes.put(key, new PendingRemoteInclude(source, now + PENDING_INCLUDE_TTL_MS));
  }

  private void clearPendingIncludes(IResource resource) {
    IReferencePoint refPoint = resource.getReferencePoint();
    Path relPath = resource.getReferencePointRelativePath();
    if (refPoint == null || relPath == null || PathUtils.isEmpty(relPath)) {
      return;
    }
    String portable = PathUtils.toPortableString(relPath);
    String prefix = portable + "/";
    boolean isFolder = resource.getType() == Type.FOLDER;

    for (Iterator<Map.Entry<PendingKey, PendingRemoteInclude>> it =
            pendingRemoteIncludes.entrySet().iterator();
        it.hasNext(); ) {
      PendingKey key = it.next().getKey();
      if (!Objects.equals(key.referencePoint, refPoint)) {
        continue;
      }
      if (key.portablePath.equals(portable) || (isFolder && key.portablePath.startsWith(prefix))) {
        it.remove();
      }
    }
  }

  private void pruneExpiredPendingIncludes(long now) {
    for (Iterator<Map.Entry<PendingKey, PendingRemoteInclude>> it =
            pendingRemoteIncludes.entrySet().iterator();
        it.hasNext(); ) {
      if (it.next().getValue().expiresAtMs <= now) {
        it.remove();
      }
    }
  }

  private static boolean isValidTarget(IReferencePoint refPoint, IResource resource) {
    if (refPoint == null || resource == null) {
      return false;
    }
    if (resource.getType() != Type.FILE && resource.getType() != Type.FOLDER) {
      return false;
    }
    Path relPath = resource.getReferencePointRelativePath();
    return relPath != null
        && !PathUtils.isEmpty(relPath)
        && !ShareSelectionFilter.isConfigFile(relPath);
  }

  private void notifyIncluded(IResource resource, User source, boolean isLocal) {
    for (IShareSelectionListener listener : listeners) {
      try {
        listener.resourceIncluded(resource, source, isLocal);
      } catch (RuntimeException e) {
        log.error("Error notifying IShareSelectionListener.resourceIncluded", e);
      }
    }
  }

  private void notifyExcluded(IResource resource, User source, boolean isLocal) {
    for (IShareSelectionListener listener : listeners) {
      try {
        listener.resourceExcluded(resource, source, isLocal);
      } catch (RuntimeException e) {
        log.error("Error notifying IShareSelectionListener.resourceExcluded", e);
      }
    }
  }
}
