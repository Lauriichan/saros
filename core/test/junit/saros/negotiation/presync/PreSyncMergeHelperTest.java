package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import saros.negotiation.presync.PreSyncMergeHelper.HunkChoice;
import saros.negotiation.presync.PreSyncMergeHelper.MergeHunk;

public class PreSyncMergeHelperTest {

  @Test
  public void testCanMergeChecksWriteAccessExistenceAndBinary() {
    PreSyncFileEntry textBoth =
        new PreSyncFileEntry(
            "src/App.java",
            FileSyncStatus.CONFLICT,
            10,
            10,
            Collections.emptyList(),
            false,
            FileSyncResolution.PULL,
            true,
            true);
    assertTrue(PreSyncMergeHelper.canMerge(textBoth, true));
    assertFalse(PreSyncMergeHelper.canMerge(textBoth, false));
    assertFalse(PreSyncMergeHelper.canMerge(null, true));

    PreSyncFileEntry binary =
        new PreSyncFileEntry(
            "img/a.png",
            FileSyncStatus.CONFLICT,
            10,
            10,
            Collections.emptyList(),
            true,
            FileSyncResolution.PULL,
            true,
            true);
    assertFalse(PreSyncMergeHelper.canMerge(binary, true));

    PreSyncFileEntry localOnly =
        new PreSyncFileEntry(
            "src/New.java",
            FileSyncStatus.LOCAL_ONLY,
            10,
            -1,
            Collections.emptyList(),
            false,
            FileSyncResolution.PUSH,
            true,
            false);
    assertFalse(PreSyncMergeHelper.canMerge(localOnly, true));
  }

  @Test
  public void testComputeHunksCommonBaseAndBuildMergedText() {
    // Identical across CRLF vs LF
    List<MergeHunk> eq = PreSyncMergeHelper.computeHunks("a\r\nb\r\n", "a\nb\n");
    assertEquals(1, eq.size());
    assertFalse(eq.get(0).isDiff());

    // Local-only insertion
    List<MergeHunk> localIns = PreSyncMergeHelper.computeHunks("a\nlocal\nb", "a\nb");
    assertEquals(3, localIns.size());
    assertTrue(localIns.get(1).isDiff());
    assertEquals(Collections.singletonList("local"), localIns.get(1).getLocalLines());
    assertTrue(localIns.get(1).getRemoteLines().isEmpty());

    // Remote-only insertion
    List<MergeHunk> remoteIns = PreSyncMergeHelper.computeHunks("a\nb", "a\nremote\nb");
    assertEquals(3, remoteIns.size());
    assertTrue(remoteIns.get(1).isDiff());
    assertTrue(remoteIns.get(1).getLocalLines().isEmpty());
    assertEquals(Collections.singletonList("remote"), remoteIns.get(1).getRemoteLines());

    // Conflict hunk + choices LOCAL / REMOTE / BOTH
    String local = "header\nlocal-1\nmid\nlocal-2\nfooter";
    String remote = "header\nremote-1\nmid\nremote-2\nfooter";
    List<MergeHunk> hunks = PreSyncMergeHelper.computeHunks(local, remote);
    assertEquals(5, hunks.size());
    assertEquals("header\nmid\nfooter", PreSyncMergeHelper.computeCommonBaseText(local, remote));
    assertEquals(
        "header\nmid\nfooter",
        new String(
            PreSyncMergeHelper.computeCommonBaseBytes(
                local.getBytes(StandardCharsets.UTF_8),
                remote.getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8),
            StandardCharsets.UTF_8));

    assertEquals(
        "header\nlocal-1\nmid\nremote-2\nfooter",
        PreSyncMergeHelper.buildMergedText(hunks, Arrays.asList(HunkChoice.LOCAL, HunkChoice.REMOTE)));
    assertEquals(
        "header\nlocal-1\nremote-1\nmid\nremote-2\nfooter",
        PreSyncMergeHelper.buildMergedText(hunks, Arrays.asList(HunkChoice.BOTH, null)));
  }

  @Test
  public void testHugeFileFallsBackToSingleDiffHunk() {
    StringBuilder local = new StringBuilder();
    StringBuilder remote = new StringBuilder();
    for (int i = 0; i < 1500; i++) {
      local.append("L").append(i).append('\n');
      remote.append("R").append(i).append('\n');
    }
    List<MergeHunk> hunks = PreSyncMergeHelper.computeHunks(local.toString(), remote.toString());
    // Trailing empty element after final '\n' is trimmed as a common suffix EQUAL hunk
    assertEquals(2, hunks.size());
    assertTrue(hunks.get(0).isDiff());
    assertEquals(1500, hunks.get(0).getLocalLines().size());
    assertEquals(1500, hunks.get(0).getRemoteLines().size());
    assertFalse(hunks.get(1).isDiff());
    assertEquals(Collections.singletonList(""), hunks.get(1).getLines());
  }
}
