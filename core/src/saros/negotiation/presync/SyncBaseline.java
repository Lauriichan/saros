package saros.negotiation.presync;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Optional timeline context supplied by a Standalone Server session alongside a 3-way Pre-Sync
 * comparison. Standard P2P sessions use {@link #none()}.
 */
public final class SyncBaseline {

  public enum State {
    NONE,
    UP_TO_DATE,
    FAST_FORWARD_LOCAL_AHEAD,
    REMOTE_AHEAD,
    DIVERGED
  }

  private static final SyncBaseline NONE =
      new SyncBaseline(State.NONE, null, null, false, null, Collections.emptySet());

  private final State state;
  private final String serverLastEventId;
  private final String currentGeneration;
  private final boolean timelineChanged;
  private final Long serverChangesSince;
  private final Set<Path> activeOpenFiles;

  public SyncBaseline(
      State state,
      String serverLastEventId,
      String currentGeneration,
      boolean timelineChanged,
      Long serverChangesSince,
      Set<Path> activeOpenFiles) {
    this.state = state == null ? State.NONE : state;
    this.serverLastEventId = serverLastEventId;
    this.currentGeneration = currentGeneration;
    this.timelineChanged = timelineChanged;
    this.serverChangesSince = serverChangesSince;
    if (activeOpenFiles == null || activeOpenFiles.isEmpty()) {
      this.activeOpenFiles = Collections.emptySet();
    } else {
      Set<Path> copy = new LinkedHashSet<>();
      for (Path p : activeOpenFiles) {
        if (p != null) {
          copy.add(p.normalize());
        }
      }
      this.activeOpenFiles = Collections.unmodifiableSet(copy);
    }
  }

  /** Returns the empty baseline used for standard P2P sessions. */
  public static SyncBaseline none() {
    return NONE;
  }

  public State getState() {
    return state;
  }

  public String getServerLastEventId() {
    return serverLastEventId;
  }

  public String getCurrentGeneration() {
    return currentGeneration;
  }

  public boolean isTimelineChanged() {
    return timelineChanged;
  }

  public Long getServerChangesSince() {
    return serverChangesSince;
  }

  public Set<Path> getActiveOpenFiles() {
    return activeOpenFiles;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof SyncBaseline)) return false;
    SyncBaseline other = (SyncBaseline) obj;
    return timelineChanged == other.timelineChanged
        && state == other.state
        && Objects.equals(serverLastEventId, other.serverLastEventId)
        && Objects.equals(currentGeneration, other.currentGeneration)
        && Objects.equals(serverChangesSince, other.serverChangesSince)
        && Objects.equals(activeOpenFiles, other.activeOpenFiles);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        state,
        serverLastEventId,
        currentGeneration,
        timelineChanged,
        serverChangesSince,
        activeOpenFiles);
  }

  @Override
  public String toString() {
    return "SyncBaseline[state="
        + state
        + ", serverLastEventId="
        + serverLastEventId
        + ", currentGeneration="
        + currentGeneration
        + ", timelineChanged="
        + timelineChanged
        + ", serverChangesSince="
        + serverChangesSince
        + ", activeOpenFiles="
        + activeOpenFiles.size()
        + "]";
  }
}
