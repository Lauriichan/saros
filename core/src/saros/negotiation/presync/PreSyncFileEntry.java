package saros.negotiation.presync;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Immutable description of a single diverging file reported by {@link PreSyncPlanner}. */
public final class PreSyncFileEntry {

  private final String relativePath;
  private final FileSyncStatus status;
  private final long localSize;
  private final long remoteSize;
  private final List<String> openByRemoteUsers;
  private final boolean binary;
  private final FileSyncResolution defaultResolution;
  private final boolean localExists;
  private final boolean remoteExists;

  public PreSyncFileEntry(
      String relativePath,
      FileSyncStatus status,
      long localSize,
      long remoteSize,
      List<String> openByRemoteUsers,
      boolean binary,
      FileSyncResolution defaultResolution,
      boolean localExists,
      boolean remoteExists) {
    this.relativePath = Objects.requireNonNull(relativePath, "relativePath is null");
    this.status = Objects.requireNonNull(status, "status is null");
    this.localSize = localSize;
    this.remoteSize = remoteSize;
    if (openByRemoteUsers == null || openByRemoteUsers.isEmpty()) {
      this.openByRemoteUsers = Collections.emptyList();
    } else {
      this.openByRemoteUsers = Collections.unmodifiableList(new ArrayList<>(openByRemoteUsers));
    }
    this.binary = binary;
    this.defaultResolution = Objects.requireNonNull(defaultResolution, "defaultResolution is null");
    this.localExists = localExists;
    this.remoteExists = remoteExists;
  }

  /** Portable {@code /}-separated path relative to the reference point root. */
  public String getRelativePath() {
    return relativePath;
  }

  public FileSyncStatus getStatus() {
    return status;
  }

  public long getLocalSize() {
    return localSize;
  }

  public long getRemoteSize() {
    return remoteSize;
  }

  public List<String> getOpenByRemoteUsers() {
    return openByRemoteUsers;
  }

  public boolean isBinary() {
    return binary;
  }

  public FileSyncResolution getDefaultResolution() {
    return defaultResolution;
  }

  public boolean isLocalExists() {
    return localExists;
  }

  public boolean isRemoteExists() {
    return remoteExists;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof PreSyncFileEntry)) return false;
    PreSyncFileEntry other = (PreSyncFileEntry) obj;
    return localSize == other.localSize
        && remoteSize == other.remoteSize
        && binary == other.binary
        && localExists == other.localExists
        && remoteExists == other.remoteExists
        && Objects.equals(relativePath, other.relativePath)
        && status == other.status
        && Objects.equals(openByRemoteUsers, other.openByRemoteUsers)
        && defaultResolution == other.defaultResolution;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        relativePath,
        status,
        localSize,
        remoteSize,
        openByRemoteUsers,
        binary,
        defaultResolution,
        localExists,
        remoteExists);
  }

  @Override
  public String toString() {
    return "PreSyncFileEntry[path="
        + relativePath
        + ", status="
        + status
        + ", defaultResolution="
        + defaultResolution
        + ", binary="
        + binary
        + ", localExists="
        + localExists
        + ", remoteExists="
        + remoteExists
        + "]";
  }
}
