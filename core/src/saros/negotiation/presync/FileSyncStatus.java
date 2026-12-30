package saros.negotiation.presync;

/** Classification of a single file during Pre-Sync comparison. */
public enum FileSyncStatus {
  /** Local and remote content match (or both are absent). */
  IDENTICAL,
  /** 3-way: local matches base while remote changed, was created, or was deleted. */
  REMOTE_ONLY_CHANGED,
  /** 3-way: remote matches base while local changed, was created, or was deleted. */
  LOCAL_ONLY_CHANGED,
  /** 3-way: both local and remote diverged from base. */
  CONFLICT,
  /** 2-way fallback (no base): file exists on both sides with different content. */
  MODIFIED,
  /** 2-way fallback (no base): file exists only locally. */
  LOCAL_ONLY,
  /** 2-way fallback (no base): file exists only remotely. */
  REMOTE_ONLY
}
