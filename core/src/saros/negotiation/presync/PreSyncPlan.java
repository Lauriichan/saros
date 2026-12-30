package saros.negotiation.presync;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import saros.util.PathUtils;

/** Immutable per-file resolution plan applied during incoming resource negotiation. */
public final class PreSyncPlan {

  private static final PreSyncPlan EMPTY = new PreSyncPlan(Collections.emptyMap());

  private final Map<Path, FileSyncResolution> resolutions;
  private final Set<Path> pullPaths;
  private final Set<Path> pushPaths;
  private final Set<Path> excludeLocalPaths;
  private final Set<Path> mergePaths;

  public PreSyncPlan(Map<Path, FileSyncResolution> resolutions) {
    Map<Path, FileSyncResolution> sorted =
        new TreeMap<>(Comparator.comparing(PathUtils::toPortableString));
    if (resolutions != null) {
      for (Map.Entry<Path, FileSyncResolution> entry : resolutions.entrySet()) {
        if (entry.getKey() == null || entry.getValue() == null) {
          continue;
        }
        sorted.put(PathUtils.normalize(entry.getKey()), entry.getValue());
      }
    }

    Map<Path, FileSyncResolution> ordered = new LinkedHashMap<>(sorted);
    Set<Path> pull = new LinkedHashSet<>();
    Set<Path> push = new LinkedHashSet<>();
    Set<Path> exclude = new LinkedHashSet<>();
    Set<Path> merge = new LinkedHashSet<>();

    for (Map.Entry<Path, FileSyncResolution> entry : ordered.entrySet()) {
      switch (entry.getValue()) {
        case PULL:
          pull.add(entry.getKey());
          break;
        case PUSH:
          push.add(entry.getKey());
          break;
        case EXCLUDE_LOCAL:
          exclude.add(entry.getKey());
          break;
        case MERGE:
          merge.add(entry.getKey());
          break;
      }
    }

    this.resolutions = Collections.unmodifiableMap(ordered);
    this.pullPaths = Collections.unmodifiableSet(pull);
    this.pushPaths = Collections.unmodifiableSet(push);
    this.excludeLocalPaths = Collections.unmodifiableSet(exclude);
    this.mergePaths = Collections.unmodifiableSet(merge);
  }

  public static PreSyncPlan empty() {
    return EMPTY;
  }

  public Map<Path, FileSyncResolution> getResolutions() {
    return resolutions;
  }

  public Set<Path> getPullPaths() {
    return pullPaths;
  }

  public Set<Path> getPushPaths() {
    return pushPaths;
  }

  public Set<Path> getExcludeLocalPaths() {
    return excludeLocalPaths;
  }

  public Set<Path> getMergePaths() {
    return mergePaths;
  }

  public FileSyncResolution getResolution(Path relativePath) {
    if (relativePath == null) {
      return null;
    }
    return resolutions.get(PathUtils.normalize(relativePath));
  }

  public boolean hasInteractiveChanges() {
    return !pushPaths.isEmpty() || !excludeLocalPaths.isEmpty() || !mergePaths.isEmpty();
  }

  public boolean isEmpty() {
    return resolutions.isEmpty();
  }

  /**
   * Returns a plan honoring {@code hasWriteAccess}: when {@code false}, every {@link
   * FileSyncResolution#PUSH} and {@link FileSyncResolution#MERGE} entry is downgraded to {@link
   * FileSyncResolution#PULL}.
   */
  public PreSyncPlan withWriteAccess(boolean hasWriteAccess) {
    if (hasWriteAccess || (pushPaths.isEmpty() && mergePaths.isEmpty())) {
      return this;
    }
    Map<Path, FileSyncResolution> adjusted = new LinkedHashMap<>(resolutions.size());
    for (Map.Entry<Path, FileSyncResolution> entry : resolutions.entrySet()) {
      FileSyncResolution value = entry.getValue();
      FileSyncResolution resolution =
          (value == FileSyncResolution.PUSH || value == FileSyncResolution.MERGE)
              ? FileSyncResolution.PULL
              : value;
      adjusted.put(entry.getKey(), resolution);
    }
    return new PreSyncPlan(adjusted);
  }

  /** Convenience helper downgrading all {@link FileSyncResolution#PUSH} entries to {@code PULL}. */
  public static PreSyncPlan enforceReadOnly(PreSyncPlan plan) {
    return plan == null ? EMPTY : plan.withWriteAccess(false);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof PreSyncPlan)) return false;
    return Objects.equals(resolutions, ((PreSyncPlan) obj).resolutions);
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(resolutions);
  }

  @Override
  public String toString() {
    return "PreSyncPlan[pull="
        + pullPaths.size()
        + ", push="
        + pushPaths.size()
        + ", excludeLocal="
        + excludeLocalPaths.size()
        + ", merge="
        + mergePaths.size()
        + "]";
  }
}
