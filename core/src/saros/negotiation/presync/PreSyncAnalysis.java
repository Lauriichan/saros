package saros.negotiation.presync;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import saros.util.PathUtils;

/** Result of analyzing one incoming reference point before file transfer. */
public final class PreSyncAnalysis {

  private final String referencePointId;
  private final String referencePointName;
  private final boolean hasBaseline;
  private final SyncBaseline baseline;
  private final List<PreSyncFileEntry> entries;
  private final Map<FileSyncStatus, Integer> statusCounts;
  private final boolean requiresUserDecision;

  public PreSyncAnalysis(
      String referencePointId,
      String referencePointName,
      boolean hasBaseline,
      SyncBaseline baseline,
      List<PreSyncFileEntry> entries) {
    this.referencePointId = Objects.requireNonNull(referencePointId, "referencePointId is null");
    this.referencePointName = referencePointName == null ? referencePointId : referencePointName;
    this.hasBaseline = hasBaseline;
    this.baseline = baseline == null ? SyncBaseline.none() : baseline;

    List<PreSyncFileEntry> filtered = new ArrayList<>();
    EnumMap<FileSyncStatus, Integer> counts = new EnumMap<>(FileSyncStatus.class);
    boolean needsDecision = this.baseline.isTimelineChanged();

    if (entries != null) {
      for (PreSyncFileEntry entry : entries) {
        if (entry == null || entry.getStatus() == FileSyncStatus.IDENTICAL) {
          continue;
        }
        filtered.add(entry);
        FileSyncStatus status = entry.getStatus();
        counts.merge(status, 1, Integer::sum);
        if (status == FileSyncStatus.CONFLICT
            || status == FileSyncStatus.LOCAL_ONLY_CHANGED
            || status == FileSyncStatus.MODIFIED
            || status == FileSyncStatus.LOCAL_ONLY) {
          needsDecision = true;
        }
      }
    }

    filtered.sort(Comparator.comparing(PreSyncFileEntry::getRelativePath));
    this.entries = Collections.unmodifiableList(filtered);
    this.statusCounts = Collections.unmodifiableMap(counts);
    this.requiresUserDecision = needsDecision;
  }

  public String getReferencePointId() {
    return referencePointId;
  }

  public String getReferencePointName() {
    return referencePointName;
  }

  public boolean hasBaseline() {
    return hasBaseline;
  }

  public SyncBaseline getBaseline() {
    return baseline;
  }

  /** Diverging entries sorted by portable path (never contains {@link FileSyncStatus#IDENTICAL}). */
  public List<PreSyncFileEntry> getEntries() {
    return entries;
  }

  public int getCount(FileSyncStatus status) {
    return statusCounts.getOrDefault(status, 0);
  }

  public Map<FileSyncStatus, Integer> getStatusCounts() {
    return statusCounts;
  }

  /**
   * Returns {@code true} when at least one entry has status {@code CONFLICT}, {@code
   * LOCAL_ONLY_CHANGED}, {@code MODIFIED}, or {@code LOCAL_ONLY}, or when {@link
   * SyncBaseline#isTimelineChanged()} is {@code true}.
   */
  public boolean requiresUserDecision() {
    return requiresUserDecision;
  }

  /** Builds a default {@link PreSyncPlan} honoring {@code hasWriteAccess}. */
  public PreSyncPlan buildDefaultPlan(boolean hasWriteAccess) {
    if (entries.isEmpty()) {
      return PreSyncPlan.empty();
    }
    Map<Path, FileSyncResolution> resolutions = new LinkedHashMap<>(entries.size());
    for (PreSyncFileEntry entry : entries) {
      resolutions.put(
          PathUtils.fromPortableString(entry.getRelativePath()), entry.getDefaultResolution());
    }
    return new PreSyncPlan(resolutions).withWriteAccess(hasWriteAccess);
  }
}
