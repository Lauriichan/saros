package saros.intellij.ui.dialogs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.negotiation.presync.PreSyncMergeHelper;
import saros.negotiation.presync.PreSyncPlan;
import saros.util.PathUtils;

/**
 * Pure-Java headless model backing {@link PreSyncResolutionDialog} for filtering, editing, and
 * enforcing write-access rules on {@link PreSyncAnalysis} entries.
 */
public final class PreSyncResolutionModel {

  public enum StatusFilter {
    ALL,
    CONFLICTS,
    LOCAL,
    REMOTE
  }

  public static final class Row {
    private final String referencePointId;
    private final String referencePointName;
    @Nullable private final Path localRootPath;
    private final PreSyncFileEntry entry;
    private final boolean hasWriteAccess;
    private FileSyncResolution resolution;

    Row(
        @NotNull String referencePointId,
        @NotNull String referencePointName,
        @Nullable Path localRootPath,
        @NotNull PreSyncFileEntry entry,
        boolean hasWriteAccess,
        @NotNull FileSyncResolution resolution) {
      this.referencePointId = referencePointId;
      this.referencePointName = referencePointName;
      this.localRootPath = localRootPath;
      this.entry = entry;
      this.hasWriteAccess = hasWriteAccess;
      this.resolution = resolution;
    }

    public boolean canMerge() {
      return PreSyncMergeHelper.canMerge(entry, hasWriteAccess);
    }

    @NotNull
    public FileSyncResolution[] getAllowedResolutions() {
      List<FileSyncResolution> allowed = new ArrayList<>(4);
      allowed.add(FileSyncResolution.PULL);
      if (hasWriteAccess) {
        allowed.add(FileSyncResolution.PUSH);
        if (canMerge()) {
          allowed.add(FileSyncResolution.MERGE);
        }
      }
      allowed.add(FileSyncResolution.EXCLUDE_LOCAL);
      return allowed.toArray(new FileSyncResolution[0]);
    }

    @NotNull
    public String getReferencePointId() {
      return referencePointId;
    }

    @NotNull
    public String getReferencePointName() {
      return referencePointName;
    }

    @Nullable
    public Path getLocalRootPath() {
      return localRootPath;
    }

    @NotNull
    public PreSyncFileEntry getEntry() {
      return entry;
    }

    @NotNull
    public FileSyncResolution getResolution() {
      return resolution;
    }

    @NotNull
    public String getKey() {
      return referencePointId + "\0" + entry.getRelativePath();
    }
  }

  private static final Set<FileSyncStatus> CONFLICT_STATUSES =
      EnumSet.of(FileSyncStatus.CONFLICT, FileSyncStatus.MODIFIED);
  private static final Set<FileSyncStatus> LOCAL_STATUSES =
      EnumSet.of(FileSyncStatus.LOCAL_ONLY_CHANGED, FileSyncStatus.LOCAL_ONLY);
  private static final Set<FileSyncStatus> REMOTE_STATUSES =
      EnumSet.of(FileSyncStatus.REMOTE_ONLY_CHANGED, FileSyncStatus.REMOTE_ONLY);

  private final List<PreSyncAnalysis> analyses;
  private final List<Row> allRows = new ArrayList<>();
  private final Map<String, Row> rowsByKey = new LinkedHashMap<>();
  private final boolean hasWriteAccess;
  private final boolean multiProject;

  private String searchQuery = "";
  private StatusFilter statusFilter = StatusFilter.ALL;

  public PreSyncResolutionModel(
      @NotNull List<PreSyncAnalysis> analyses, boolean hasWriteAccess) {
    this(analyses, Collections.emptyMap(), hasWriteAccess);
  }

  public PreSyncResolutionModel(
      @NotNull List<PreSyncAnalysis> analyses,
      @NotNull Map<String, Path> localRootPaths,
      boolean hasWriteAccess) {
    this.analyses = Collections.unmodifiableList(new ArrayList<>(analyses));
    this.hasWriteAccess = hasWriteAccess;
    this.multiProject = analyses.size() > 1;

    for (PreSyncAnalysis analysis : this.analyses) {
      Path root = localRootPaths.get(analysis.getReferencePointId());
      for (PreSyncFileEntry entry : analysis.getEntries()) {
        FileSyncResolution effective = enforceResolution(entry, entry.getDefaultResolution());
        Row row =
            new Row(
                analysis.getReferencePointId(),
                analysis.getReferencePointName(),
                root,
                entry,
                hasWriteAccess,
                effective);
        allRows.add(row);
        rowsByKey.put(row.getKey(), row);
      }
    }
  }

  public boolean hasWriteAccess() {
    return hasWriteAccess;
  }

  public boolean isMultiProject() {
    return multiProject;
  }

  @NotNull
  public FileSyncResolution[] getAllowedResolutions() {
    if (hasWriteAccess) {
      return new FileSyncResolution[] {
        FileSyncResolution.PULL, FileSyncResolution.PUSH, FileSyncResolution.EXCLUDE_LOCAL
      };
    }
    return new FileSyncResolution[] {FileSyncResolution.PULL, FileSyncResolution.EXCLUDE_LOCAL};
  }

  @NotNull
  public List<Row> getAllRows() {
    return Collections.unmodifiableList(allRows);
  }

  @NotNull
  public String getSearchQuery() {
    return searchQuery;
  }

  public void setSearchQuery(@Nullable String searchQuery) {
    this.searchQuery = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
  }

  @NotNull
  public StatusFilter getStatusFilter() {
    return statusFilter;
  }

  public void setStatusFilter(@NotNull StatusFilter statusFilter) {
    this.statusFilter = statusFilter;
  }

  @NotNull
  public List<Row> getVisibleRows() {
    List<Row> visible = new ArrayList<>();
    for (Row row : allRows) {
      if (!matchesStatusFilter(row.entry.getStatus(), statusFilter)) {
        continue;
      }
      if (!searchQuery.isEmpty()) {
        String path = row.entry.getRelativePath().toLowerCase(Locale.ROOT);
        String project = row.referencePointName.toLowerCase(Locale.ROOT);
        if (!path.contains(searchQuery) && !project.contains(searchQuery)) {
          continue;
        }
      }
      visible.add(row);
    }
    return visible;
  }

  public void setResolution(@NotNull Row row, @NotNull FileSyncResolution resolution) {
    row.resolution = enforceResolution(row.entry, resolution);
  }

  public void setResolution(
      @NotNull String referencePointId,
      @NotNull String portablePath,
      @NotNull FileSyncResolution resolution) {
    Row row = rowsByKey.get(referencePointId + "\0" + portablePath);
    if (row != null) {
      row.resolution = enforceResolution(row.entry, resolution);
    }
  }

  public void acceptAllRemote() {
    for (Row row : allRows) {
      row.resolution = FileSyncResolution.PULL;
    }
  }

  public void pushAll() {
    if (!hasWriteAccess) {
      return;
    }
    for (Row row : allRows) {
      FileSyncStatus status = row.entry.getStatus();
      if (LOCAL_STATUSES.contains(status) || CONFLICT_STATUSES.contains(status)) {
        row.resolution = FileSyncResolution.PUSH;
      } else {
        row.resolution = FileSyncResolution.PULL;
      }
    }
  }

  @NotNull
  public Map<String, PreSyncPlan> buildPlans() {
    Map<String, Map<Path, FileSyncResolution>> byRefPoint = new LinkedHashMap<>();
    for (PreSyncAnalysis analysis : analyses) {
      byRefPoint.put(analysis.getReferencePointId(), new LinkedHashMap<>());
    }
    for (Row row : allRows) {
      Map<Path, FileSyncResolution> map =
          byRefPoint.computeIfAbsent(row.referencePointId, k -> new LinkedHashMap<>());
      map.put(
          PathUtils.fromPortableString(row.entry.getRelativePath()),
          enforceResolution(row.entry, row.resolution));
    }

    Map<String, PreSyncPlan> plans = new LinkedHashMap<>();
    for (Map.Entry<String, Map<Path, FileSyncResolution>> entry : byRefPoint.entrySet()) {
      plans.put(entry.getKey(), new PreSyncPlan(entry.getValue()).withWriteAccess(hasWriteAccess));
    }
    return plans;
  }

  public int getConflictCount() {
    return countStatuses(CONFLICT_STATUSES);
  }

  public int getLocalCount() {
    return countStatuses(LOCAL_STATUSES);
  }

  public int getRemoteCount() {
    return countStatuses(REMOTE_STATUSES);
  }

  public boolean hasTimelineChanged() {
    for (PreSyncAnalysis analysis : analyses) {
      if (analysis.getBaseline().isTimelineChanged()) {
        return true;
      }
    }
    return false;
  }

  @Nullable
  public Long getMaxServerChangesSince() {
    Long result = null;
    for (PreSyncAnalysis analysis : analyses) {
      Long count = analysis.getBaseline().getServerChangesSince();
      if (count != null && (result == null || count > result)) {
        result = count;
      }
    }
    return result;
  }

  public boolean hasRemoteOpenOverwriteWarning() {
    for (Row row : allRows) {
      if ((row.resolution == FileSyncResolution.PUSH
              || row.resolution == FileSyncResolution.MERGE)
          && !row.entry.getOpenByRemoteUsers().isEmpty()) {
        return true;
      }
    }
    return false;
  }

  @NotNull
  public String getWarningText(@NotNull Row row) {
    if ((row.resolution == FileSyncResolution.PUSH
            || row.resolution == FileSyncResolution.MERGE)
        && !row.entry.getOpenByRemoteUsers().isEmpty()) {
      return "Open by " + String.join(", ", row.entry.getOpenByRemoteUsers());
    }
    return "";
  }

  @NotNull
  public static String formatStatusLabel(@NotNull FileSyncStatus status) {
    switch (status) {
      case CONFLICT:
        return "Conflict";
      case LOCAL_ONLY_CHANGED:
        return "Local only changed";
      case REMOTE_ONLY_CHANGED:
        return "Remote only changed";
      case MODIFIED:
        return "Modified";
      case LOCAL_ONLY:
        return "Local only";
      case REMOTE_ONLY:
        return "Remote only";
      case IDENTICAL:
      default:
        return "Identical";
    }
  }

  private FileSyncResolution enforceResolution(
      @NotNull PreSyncFileEntry entry, @NotNull FileSyncResolution resolution) {
    if (!hasWriteAccess
        && (resolution == FileSyncResolution.PUSH || resolution == FileSyncResolution.MERGE)) {
      return FileSyncResolution.PULL;
    }
    if (resolution == FileSyncResolution.MERGE
        && !PreSyncMergeHelper.canMerge(entry, hasWriteAccess)) {
      return FileSyncResolution.PULL;
    }
    return resolution;
  }

  private int countStatuses(@NotNull Set<FileSyncStatus> statuses) {
    int count = 0;
    for (Row row : allRows) {
      if (statuses.contains(row.entry.getStatus())) {
        count++;
      }
    }
    return count;
  }

  private static boolean matchesStatusFilter(
      @NotNull FileSyncStatus status, @NotNull StatusFilter filter) {
    switch (filter) {
      case CONFLICTS:
        return CONFLICT_STATUSES.contains(status);
      case LOCAL:
        return LOCAL_STATUSES.contains(status);
      case REMOTE:
        return REMOTE_STATUSES.contains(status);
      case ALL:
      default:
        return true;
    }
  }
}
