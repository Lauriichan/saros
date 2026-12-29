package saros.filesystem;

import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Thread-safe registry mapping {@link IReferencePoint reference points} to user-selected {@link
 * ShareSelectionFilter share selection overrides}.
 */
public final class ShareSelectionRegistry {

  private static final ConcurrentMap<IReferencePoint, ShareSelectionFilter> FILTERS =
      new ConcurrentHashMap<>();

  private ShareSelectionRegistry() {
    // utility class
  }

  /**
   * Registers or replaces the {@link ShareSelectionFilter} for the given reference point. If {@code
   * filter} is {@code null} or empty, any existing entry is removed.
   */
  public static void setFilter(IReferencePoint referencePoint, ShareSelectionFilter filter) {
    if (referencePoint == null) {
      return;
    }

    if (filter == null || filter.isEmpty()) {
      FILTERS.remove(referencePoint);
    } else {
      FILTERS.put(referencePoint, filter);
    }
  }

  /** Returns the registered {@link ShareSelectionFilter} for the reference point, or {@code null}. */
  public static ShareSelectionFilter getFilter(IReferencePoint referencePoint) {
    if (referencePoint == null) {
      return null;
    }
    return FILTERS.get(referencePoint);
  }

  /** Removes any registered {@link ShareSelectionFilter} for the given reference point. */
  public static void clearFilter(IReferencePoint referencePoint) {
    if (referencePoint == null) {
      return;
    }
    FILTERS.remove(referencePoint);
  }

  /**
   * Applies the registered filter for {@code referencePoint} to {@code relativePath}. Always
   * returns {@code true} for {@link ShareSelectionFilter#CONFIG_FILE_NAME .sarosignore}. If no
   * filter is registered, returns {@code defaultIgnored}.
   */
  public static boolean applyFilter(
      IReferencePoint referencePoint, Path relativePath, boolean defaultIgnored) {
    if (ShareSelectionFilter.isConfigFile(relativePath)) {
      return true;
    }

    if (referencePoint == null || relativePath == null) {
      return defaultIgnored;
    }

    ShareSelectionFilter filter = FILTERS.get(referencePoint);
    if (filter == null) {
      return defaultIgnored;
    }
    return filter.apply(relativePath, defaultIgnored);
  }
}
