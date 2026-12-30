package saros.ui.dialogs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.negotiation.presync.PreSyncMergeHelper;
import saros.negotiation.presync.PreSyncPlan;
import saros.util.PathUtils;

/**
 * Pure Java (SWT-free) presentation model backing {@link PreSyncResolutionDialog} so filtering,
 * read-only enforcement, merge eligibility, bulk actions, and {@link PreSyncPlan} construction can
 * be tested headless.
 */
public final class PreSyncResolutionModel {

  public enum FilterMode {
    ALL,
    CONFLICTS,
    LOCAL,
    REMOTE
  }

  public static final class Row {
    private final String referencePointId;
    private final String referencePointName;
    private final PreSyncFileEntry entry;
    private final boolean hasWriteAccess;
    private final boolean mergeEligible;
    private FileSyncResolution resolution;

    Row(
        String referencePointId,
        String referencePointName,
        PreSyncFileEntry entry,
        boolean hasWriteAccess,
        FileSyncResolution resolution) {
      this.referencePointId = referencePointId;
      this.referencePointName = referencePointName;
      this.entry = entry;
      this.hasWriteAccess = hasWriteAccess;
      this.mergeEligible = PreSyncMergeHelper.canMerge(entry, hasWriteAccess);
      this.resolution = resolution;
    }

    public String getReferencePointId() {
      return referencePointId;
    }

    public String getReferencePointName() {
      return referencePointName;
    }

    public PreSyncFileEntry getEntry() {
      return entry;
    }

    public String getRelativePath() {
      return entry.getRelativePath();
    }

    public FileSyncStatus getStatus() {
      return entry.getStatus();
    }

    public FileSyncResolution getResolution() {
      return resolution;
    }

    void setResolution(FileSyncResolution resolution) {
      this.resolution = resolution;
    }

    public boolean canMerge() {
      return mergeEligible;
    }

    public FileSyncResolution[] getAllowedResolutions() {
      if (mergeEligible) {
        return new FileSyncResolution[] {
          FileSyncResolution.PULL,
          FileSyncResolution.PUSH,
          FileSyncResolution.MERGE,
          FileSyncResolution.EXCLUDE_LOCAL
        };
      }
      if (hasWriteAccess) {
        return new FileSyncResolution[] {
          FileSyncResolution.PULL, FileSyncResolution.PUSH, FileSyncResolution.EXCLUDE_LOCAL
        };
      }
      return new FileSyncResolution[] {FileSyncResolution.PULL, FileSyncResolution.EXCLUDE_LOCAL};
    }

    public boolean isConflict() {
      FileSyncStatus status = entry.getStatus();
      return status == FileSyncStatus.CONFLICT || status == FileSyncStatus.MODIFIED;
    }

    public boolean isLocal() {
      FileSyncStatus status = entry.getStatus();
      return status == FileSyncStatus.LOCAL_ONLY_CHANGED || status == FileSyncStatus.LOCAL_ONLY;
    }

    public boolean isRemote() {
      FileSyncStatus status = entry.getStatus();
      return status == FileSyncStatus.REMOTE_ONLY_CHANGED || status == FileSyncStatus.REMOTE_ONLY;
    }

    public boolean hasRemoteOpenOverwriteWarning() {
      return (resolution == FileSyncResolution.PUSH || resolution == FileSyncResolution.MERGE)
          && !entry.getOpenByRemoteUsers().isEmpty();
    }

    public boolean hasRemoteOpenPushWarning() {
      return hasRemoteOpenOverwriteWarning();
    }

    public String getKey() {
      return keyFor(referencePointId, entry.getRelativePath());
    }
  }

  private final List<PreSyncAnalysis> analyses;
  private final boolean hasWriteAccess;
  private final List<Row> allRows = new ArrayList<>();
  private final Map<String, Row> rowsByKey = new LinkedHashMap<>();

  private final int conflictCount;
  private final int localCount;
  private final int remoteCount;
  private final boolean timelineChanged;

  private String searchQuery = "";
  private FilterMode filterMode = FilterMode.ALL;

  public PreSyncResolutionModel(List<PreSyncAnalysis> analyses, boolean hasWriteAccess) {
    this.analyses =
        analyses == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(analyses));
    this.hasWriteAccess = hasWriteAccess;

    int conflicts = 0;
    int locals = 0;
    int remotes = 0;
    boolean timeline = false;

    for (PreSyncAnalysis analysis : this.analyses) {
      if (analysis == null) {
        continue;
      }
      if (analysis.getBaseline() != null && analysis.getBaseline().isTimelineChanged()) {
        timeline = true;
      }
      for (PreSyncFileEntry entry : analysis.getEntries()) {
        boolean mergeEligible = PreSyncMergeHelper.canMerge(entry, hasWriteAccess);
        FileSyncResolution initial =
            sanitizeResolution(entry.getDefaultResolution(), mergeEligible);
        Row row =
            new Row(
                analysis.getReferencePointId(),
                analysis.getReferencePointName(),
                entry,
                hasWriteAccess,
                initial);
        allRows.add(row);
        rowsByKey.put(row.getKey(), row);
        if (row.isConflict()) {
          conflicts++;
        } else if (row.isLocal()) {
          locals++;
        } else if (row.isRemote()) {
          remotes++;
        }
      }
    }

    this.conflictCount = conflicts;
    this.localCount = locals;
    this.remoteCount = remotes;
    this.timelineChanged = timeline;
  }

  public List<PreSyncAnalysis> getAnalyses() {
    return analyses;
  }

  public boolean hasMultipleProjects() {
    return analyses.size() > 1;
  }

  public boolean hasWriteAccess() {
    return hasWriteAccess;
  }

  public boolean hasTimelineChanged() {
    return timelineChanged;
  }

  public int getConflictCount() {
    return conflictCount;
  }

  public int getLocalCount() {
    return localCount;
  }

  public int getRemoteCount() {
    return remoteCount;
  }

  public int getTotalCount() {
    return allRows.size();
  }

  public int getRemoteOpenPushWarningCount() {
    int warnings = 0;
    for (Row row : allRows) {
      if (row.hasRemoteOpenOverwriteWarning()) {
        warnings++;
      }
    }
    return warnings;
  }

  public List<Row> getAllRows() {
    return Collections.unmodifiableList(allRows);
  }

  public String getSearchQuery() {
    return searchQuery;
  }

  public void setSearchQuery(String searchQuery) {
    this.searchQuery = searchQuery == null ? "" : searchQuery.trim();
  }

  public FilterMode getFilterMode() {
    return filterMode;
  }

  public void setFilterMode(FilterMode filterMode) {
    this.filterMode = filterMode == null ? FilterMode.ALL : filterMode;
  }

  public List<Row> getFilteredRows() {
    String needle = searchQuery.toLowerCase(Locale.ROOT);
    List<Row> filtered = new ArrayList<>();
    for (Row row : allRows) {
      if (!matchesFilterMode(row)) {
        continue;
      }
      if (!needle.isEmpty()) {
        String path = row.getRelativePath().toLowerCase(Locale.ROOT);
        String project = row.getReferencePointName().toLowerCase(Locale.ROOT);
        if (!path.contains(needle) && !project.contains(needle)) {
          continue;
        }
      }
      filtered.add(row);
    }
    return filtered;
  }

  public FileSyncResolution getResolution(String referencePointId, String portablePath) {
    Row row = rowsByKey.get(keyFor(referencePointId, portablePath));
    return row == null ? null : row.getResolution();
  }

  public void setResolution(
      String referencePointId, String portablePath, FileSyncResolution resolution) {
    if (resolution == null) {
      return;
    }
    Row row = rowsByKey.get(keyFor(referencePointId, portablePath));
    if (row == null) {
      return;
    }
    row.setResolution(sanitizeResolution(resolution, row.canMerge()));
  }

  public void acceptAllRemote() {
    for (Row row : allRows) {
      row.setResolution(FileSyncResolution.PULL);
    }
  }

  public void pushAll() {
    if (!hasWriteAccess) {
      return;
    }
    for (Row row : allRows) {
      row.setResolution(FileSyncResolution.PUSH);
    }
  }

  public Map<String, PreSyncPlan> buildPlans() {
    Map<String, Map<Path, FileSyncResolution>> byRefPoint = new LinkedHashMap<>();
    for (PreSyncAnalysis analysis : analyses) {
      if (analysis != null) {
        byRefPoint.put(analysis.getReferencePointId(), new LinkedHashMap<>());
      }
    }
    for (Row row : allRows) {
      byRefPoint
          .computeIfAbsent(row.getReferencePointId(), k -> new LinkedHashMap<>())
          .put(PathUtils.fromPortableString(row.getRelativePath()), row.getResolution());
    }
    Map<String, PreSyncPlan> plans = new LinkedHashMap<>();
    for (Map.Entry<String, Map<Path, FileSyncResolution>> entry : byRefPoint.entrySet()) {
      plans.put(entry.getKey(), new PreSyncPlan(entry.getValue()).withWriteAccess(hasWriteAccess));
    }
    return plans;
  }

  public FileSyncResolution[] getAllowedResolutions() {
    if (hasWriteAccess) {
      return new FileSyncResolution[] {
        FileSyncResolution.PULL, FileSyncResolution.PUSH, FileSyncResolution.EXCLUDE_LOCAL
      };
    }
    return new FileSyncResolution[] {FileSyncResolution.PULL, FileSyncResolution.EXCLUDE_LOCAL};
  }

  public static String formatSize(long bytes) {
    if (bytes < 0) {
      return "-";
    }
    if (bytes < 1024) {
      return bytes + " B";
    }
    if (bytes < 1024 * 1024) {
      return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
    }
    return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
  }

  private FileSyncResolution sanitizeResolution(
      FileSyncResolution requested, boolean mergeEligible) {
    if (requested == null) {
      return FileSyncResolution.PULL;
    }
    if (!hasWriteAccess
        && (requested == FileSyncResolution.PUSH || requested == FileSyncResolution.MERGE)) {
      return FileSyncResolution.PULL;
    }
    if (requested == FileSyncResolution.MERGE && !mergeEligible) {
      return FileSyncResolution.PULL;
    }
    return requested;
  }

  private boolean matchesFilterMode(Row row) {
    switch (filterMode) {
      case CONFLICTS:
        return row.isConflict();
      case LOCAL:
        return row.isLocal();
      case REMOTE:
        return row.isRemote();
      case ALL:
      default:
        return true;
    }
  }

  private static String keyFor(String referencePointId, String portablePath) {
    return (referencePointId == null ? "" : referencePointId)
        + "\0"
        + (portablePath == null ? "" : portablePath);
  }
}
