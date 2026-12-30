package saros.lsp.filesystem;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import saros.exceptions.OperationCanceledException;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.IWorkspace;
import saros.filesystem.IWorkspaceRunnable;
import saros.monitoring.NullProgressMonitor;

/**
 * {@link IWorkspace} implementation backed directly by {@link java.nio.file.Path} directories on
 * disk. Tracks registered {@link LspReferencePoint} instances for session sharing and URI lookup.
 */
public class LspWorkspace implements IWorkspace {

  private final ReentrantLock lock = new ReentrantLock();
  private final Map<String, LspReferencePoint> referencePointsByName = new ConcurrentHashMap<>();

  public LspReferencePoint registerReferencePoint(String name, Path path) {
    Path normalized = path.toAbsolutePath().normalize();
    for (LspReferencePoint existing : referencePointsByName.values()) {
      if (existing.getLocation().equals(normalized)) {
        existing.reloadShareSelectionFilter();
        return existing;
      }
    }
    Path fileName = normalized.getFileName();
    String key =
        (name != null && !name.isBlank())
            ? name
            : (fileName != null ? fileName.toString() : normalized.toString());
    LspReferencePoint refPoint = new LspReferencePoint(key, normalized);
    referencePointsByName.put(key, refPoint);
    return refPoint;
  }

  public void removeReferencePoint(String name) {
    referencePointsByName.remove(name);
  }

  public LspReferencePoint getReferencePoint(String name) {
    return referencePointsByName.get(name);
  }

  public Collection<LspReferencePoint> getReferencePoints() {
    return Collections.unmodifiableCollection(referencePointsByName.values());
  }

  /** Finds the {@link LspFile} corresponding to an absolute path inside a registered reference point. */
  public LspFile findFile(Path absolutePath) {
    if (absolutePath == null) {
      return null;
    }
    Path normalized = absolutePath.toAbsolutePath().normalize();
    for (LspReferencePoint refPoint : referencePointsByName.values()) {
      Path root = refPoint.getLocation();
      if (normalized.startsWith(root) && !normalized.equals(root)) {
        Path rel = root.relativize(normalized);
        return (LspFile) refPoint.getFile(rel);
      }
    }
    return null;
  }

  @Override
  public void run(IWorkspaceRunnable runnable) throws IOException, OperationCanceledException {
    lock.lock();
    try {
      runnable.run(new NullProgressMonitor());
    } finally {
      lock.unlock();
    }
  }

  @Override
  public void run(IWorkspaceRunnable runnable, IResource[] resources)
      throws IOException, OperationCanceledException {
    run(runnable);
  }
}
