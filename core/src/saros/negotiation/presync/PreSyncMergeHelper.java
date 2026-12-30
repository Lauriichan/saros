package saros.negotiation.presync;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java line-based diff/merge helper backing {@link FileSyncResolution#MERGE} in Pre-Sync
 * dialogs across Eclipse, IntelliJ, and VS Code / VSCodium.
 */
public final class PreSyncMergeHelper {

  static final long MAX_LCS_CELLS = 2_000_000L;

  private PreSyncMergeHelper() {
    // utility class
  }

  /** Choice applied to a {@link MergeHunk.Type#DIFF} hunk when building merged output. */
  public enum HunkChoice {
    LOCAL,
    REMOTE,
    BOTH
  }

  /** Immutable hunk produced by {@link #computeHunks(String, String)}. */
  public static final class MergeHunk {
    public enum Type {
      EQUAL,
      DIFF
    }

    private final Type type;
    private final List<String> localLines;
    private final List<String> remoteLines;

    public MergeHunk(Type type, List<String> localLines, List<String> remoteLines) {
      this.type = type;
      this.localLines =
          localLines == null || localLines.isEmpty()
              ? Collections.emptyList()
              : Collections.unmodifiableList(new ArrayList<>(localLines));
      this.remoteLines =
          remoteLines == null || remoteLines.isEmpty()
              ? Collections.emptyList()
              : Collections.unmodifiableList(new ArrayList<>(remoteLines));
    }

    public Type getType() {
      return type;
    }

    public boolean isDiff() {
      return type == Type.DIFF;
    }

    public List<String> getLocalLines() {
      return localLines;
    }

    public List<String> getRemoteLines() {
      return remoteLines;
    }

    /** Returns the shared lines for {@link Type#EQUAL} hunks (or local lines for {@link Type#DIFF}). */
    public List<String> getLines() {
      return localLines;
    }
  }

  /**
   * Returns {@code true} when {@code entry} is eligible for manual merge: user has write access,
   * the file exists on both sides, and it is not binary.
   */
  public static boolean canMerge(PreSyncFileEntry entry, boolean hasWriteAccess) {
    return hasWriteAccess
        && entry != null
        && entry.isLocalExists()
        && entry.isRemoteExists()
        && !entry.isBinary();
  }

  /**
   * Computes coalesced {@link MergeHunk.Type#EQUAL} and {@link MergeHunk.Type#DIFF} hunks between
   * {@code localText} and {@code remoteText} after normalizing {@code \r\n} / {@code \r} to {@code
   * \n}. Falls back cleanly to a single {@code DIFF} hunk for the changed middle window when {@code
   * m * n > 2,000,000}.
   */
  public static List<MergeHunk> computeHunks(String localText, String remoteText) {
    List<String> localLines = splitLines(normalizeLineEndings(localText));
    List<String> remoteLines = splitLines(normalizeLineEndings(remoteText));

    int prefix = 0;
    int maxPrefix = Math.min(localLines.size(), remoteLines.size());
    while (prefix < maxPrefix && localLines.get(prefix).equals(remoteLines.get(prefix))) {
      prefix++;
    }

    int localEnd = localLines.size();
    int remoteEnd = remoteLines.size();
    while (localEnd > prefix
        && remoteEnd > prefix
        && localLines.get(localEnd - 1).equals(remoteLines.get(remoteEnd - 1))) {
      localEnd--;
      remoteEnd--;
    }

    List<MergeHunk> hunks = new ArrayList<>();
    if (prefix > 0) {
      List<String> common = localLines.subList(0, prefix);
      hunks.add(new MergeHunk(MergeHunk.Type.EQUAL, common, common));
    }

    List<String> localMid = localLines.subList(prefix, localEnd);
    List<String> remoteMid = remoteLines.subList(prefix, remoteEnd);
    int m = localMid.size();
    int n = remoteMid.size();

    if (m > 0 || n > 0) {
      if (m == 0 || n == 0 || (long) m * n > MAX_LCS_CELLS) {
        hunks.add(new MergeHunk(MergeHunk.Type.DIFF, localMid, remoteMid));
      } else {
        appendLcsHunks(localMid, remoteMid, hunks);
      }
    }

    if (localEnd < localLines.size()) {
      List<String> common = localLines.subList(localEnd, localLines.size());
      hunks.add(new MergeHunk(MergeHunk.Type.EQUAL, common, common));
    }

    return Collections.unmodifiableList(hunks);
  }

  /** Computes a synthetic common ancestor containing all {@link MergeHunk.Type#EQUAL} lines. */
  public static String computeCommonBaseText(String localText, String remoteText) {
    List<MergeHunk> hunks = computeHunks(localText, remoteText);
    List<String> baseLines = new ArrayList<>();
    for (MergeHunk hunk : hunks) {
      if (!hunk.isDiff()) {
        baseLines.addAll(hunk.getLines());
      }
    }
    return String.join("\n", baseLines);
  }

  public static byte[] computeCommonBaseBytes(
      byte[] localBytes, byte[] remoteBytes, Charset charset) {
    Charset cs = charset == null ? StandardCharsets.UTF_8 : charset;
    String localText = localBytes == null ? "" : new String(localBytes, cs);
    String remoteText = remoteBytes == null ? "" : new String(remoteBytes, cs);
    return computeCommonBaseText(localText, remoteText).getBytes(cs);
  }

  /**
   * Builds merged text from {@code hunks}. {@code choices} provides one {@link HunkChoice} per
   * {@link MergeHunk.Type#DIFF} hunk in order (defaulting to {@link HunkChoice#REMOTE} when absent
   * or {@code null}).
   */
  public static String buildMergedText(List<MergeHunk> hunks, List<HunkChoice> choices) {
    if (hunks == null || hunks.isEmpty()) {
      return "";
    }
    List<String> out = new ArrayList<>();
    int diffIndex = 0;
    for (MergeHunk hunk : hunks) {
      if (!hunk.isDiff()) {
        out.addAll(hunk.getLines());
        continue;
      }
      HunkChoice choice =
          (choices != null && diffIndex < choices.size() && choices.get(diffIndex) != null)
              ? choices.get(diffIndex)
              : HunkChoice.REMOTE;
      diffIndex++;
      switch (choice) {
        case LOCAL:
          out.addAll(hunk.getLocalLines());
          break;
        case BOTH:
          out.addAll(hunk.getLocalLines());
          out.addAll(hunk.getRemoteLines());
          break;
        case REMOTE:
        default:
          out.addAll(hunk.getRemoteLines());
          break;
      }
    }
    return String.join("\n", out);
  }

  private static void appendLcsHunks(
      List<String> localMid, List<String> remoteMid, List<MergeHunk> out) {
    int m = localMid.size();
    int n = remoteMid.size();
    int[][] dp = new int[m + 1][n + 1];

    for (int i = m - 1; i >= 0; i--) {
      String localLine = localMid.get(i);
      for (int j = n - 1; j >= 0; j--) {
        if (localLine.equals(remoteMid.get(j))) {
          dp[i][j] = dp[i + 1][j + 1] + 1;
        } else {
          dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
        }
      }
    }

    List<String> eqBuf = new ArrayList<>();
    List<String> locBuf = new ArrayList<>();
    List<String> remBuf = new ArrayList<>();

    int i = 0;
    int j = 0;
    while (i < m && j < n) {
      if (localMid.get(i).equals(remoteMid.get(j))) {
        flushDiff(locBuf, remBuf, out);
        eqBuf.add(localMid.get(i));
        i++;
        j++;
      } else {
        flushEqual(eqBuf, out);
        if (dp[i + 1][j] >= dp[i][j + 1]) {
          locBuf.add(localMid.get(i));
          i++;
        } else {
          remBuf.add(remoteMid.get(j));
          j++;
        }
      }
    }

    while (i < m) {
      flushEqual(eqBuf, out);
      locBuf.add(localMid.get(i++));
    }
    while (j < n) {
      flushEqual(eqBuf, out);
      remBuf.add(remoteMid.get(j++));
    }

    flushEqual(eqBuf, out);
    flushDiff(locBuf, remBuf, out);
  }

  private static void flushEqual(List<String> eqBuf, List<MergeHunk> out) {
    if (!eqBuf.isEmpty()) {
      out.add(new MergeHunk(MergeHunk.Type.EQUAL, eqBuf, eqBuf));
      eqBuf.clear();
    }
  }

  private static void flushDiff(
      List<String> locBuf, List<String> remBuf, List<MergeHunk> out) {
    if (!locBuf.isEmpty() || !remBuf.isEmpty()) {
      out.add(new MergeHunk(MergeHunk.Type.DIFF, locBuf, remBuf));
      locBuf.clear();
      remBuf.clear();
    }
  }

  private static String normalizeLineEndings(String text) {
    if (text == null || text.isEmpty()) {
      return "";
    }
    if (text.indexOf('\r') < 0) {
      return text;
    }
    return text.replace("\r\n", "\n").replace("\r", "\n");
  }

  private static List<String> splitLines(String normalized) {
    if (normalized.isEmpty()) {
      return Collections.emptyList();
    }
    return Arrays.asList(normalized.split("\n", -1));
  }
}
