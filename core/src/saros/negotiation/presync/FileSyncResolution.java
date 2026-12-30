package saros.negotiation.presync;

/** User-selected resolution action for a file in a {@link PreSyncPlan}. */
public enum FileSyncResolution {
  /** Accept the remote version (overwrites or deletes the local copy). */
  PULL,
  /** Keep the local version during incoming sync and upload it afterwards (requires write access). */
  PUSH,
  /** Keep the local file untouched and add it to the local {@code .sarosignore}. */
  EXCLUDE_LOCAL,
  /**
   * Download the remote version during incoming sync while keeping a local snapshot so the user can
   * manually merge both versions afterwards (requires write access, non-binary files present on
   * both sides).
   */
  MERGE
}
