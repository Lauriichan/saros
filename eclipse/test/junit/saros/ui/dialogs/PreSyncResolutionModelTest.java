package saros.ui.dialogs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.SyncBaseline;
import saros.ui.dialogs.PreSyncResolutionModel.FilterMode;
import saros.ui.dialogs.PreSyncResolutionModel.Row;

public class PreSyncResolutionModelTest {

  private static PreSyncAnalysis sampleAnalysis(boolean hasWriteAccess, boolean timelineChanged) {
    List<PreSyncFileEntry> entries =
        Arrays.asList(
            new PreSyncFileEntry(
                "src/Conflict.java",
                FileSyncStatus.CONFLICT,
                100,
                120,
                Collections.singletonList("Alice"),
                false,
                FileSyncResolution.PULL,
                true,
                true),
            new PreSyncFileEntry(
                "src/LocalOnly.java",
                FileSyncStatus.LOCAL_ONLY_CHANGED,
                50,
                -1,
                Collections.singletonList("Bob"),
                false,
                hasWriteAccess ? FileSyncResolution.PUSH : FileSyncResolution.PULL,
                true,
                false),
            new PreSyncFileEntry(
                "src/RemoteOnly.java",
                FileSyncStatus.REMOTE_ONLY_CHANGED,
                40,
                80,
                Collections.emptyList(),
                false,
                FileSyncResolution.PULL,
                true,
                true));
    SyncBaseline baseline =
        new SyncBaseline(
            timelineChanged ? SyncBaseline.State.DIVERGED : SyncBaseline.State.REMOTE_AHEAD,
            "10",
            "2",
            timelineChanged,
            3L,
            Collections.emptySet());
    return new PreSyncAnalysis("rp-1", "demo", true, baseline, entries);
  }

  private static Row findRow(PreSyncResolutionModel model, String portablePath) {
    for (Row row : model.getAllRows()) {
      if (portablePath.equals(row.getRelativePath())) {
        return row;
      }
    }
    throw new AssertionError("Missing row: " + portablePath);
  }

  @Test
  public void testCountsFilteringAndRemoteOpenWarnings() {
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(sampleAnalysis(true, true)), true);

    assertTrue(model.hasTimelineChanged());
    assertEquals(1, model.getConflictCount());
    assertEquals(1, model.getLocalCount());
    assertEquals(1, model.getRemoteCount());
    assertEquals(3, model.getTotalCount());
    assertEquals(1, model.getRemoteOpenPushWarningCount());

    model.setFilterMode(FilterMode.CONFLICTS);
    assertEquals(1, model.getFilteredRows().size());
    assertEquals("src/Conflict.java", model.getFilteredRows().get(0).getRelativePath());

    model.setFilterMode(FilterMode.LOCAL);
    assertEquals(1, model.getFilteredRows().size());
    assertEquals("src/LocalOnly.java", model.getFilteredRows().get(0).getRelativePath());

    model.setFilterMode(FilterMode.REMOTE);
    assertEquals(1, model.getFilteredRows().size());
    assertEquals("src/RemoteOnly.java", model.getFilteredRows().get(0).getRelativePath());

    model.setFilterMode(FilterMode.ALL);
    model.setSearchQuery("conflict");
    assertEquals(1, model.getFilteredRows().size());
    assertEquals("src/Conflict.java", model.getFilteredRows().get(0).getRelativePath());
  }

  @Test
  public void testReadOnlyDowngradesAndBlocksPushAndMerge() {
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(sampleAnalysis(false, false)), false);

    assertFalse(model.hasWriteAccess());
    assertEquals(FileSyncResolution.PULL, model.getResolution("rp-1", "src/LocalOnly.java"));
    assertEquals(0, model.getRemoteOpenPushWarningCount());

    Row conflictRow = findRow(model, "src/Conflict.java");
    assertFalse(conflictRow.canMerge());
    assertFalse(Arrays.asList(conflictRow.getAllowedResolutions()).contains(FileSyncResolution.MERGE));

    model.setResolution("rp-1", "src/Conflict.java", FileSyncResolution.PUSH);
    assertEquals(FileSyncResolution.PULL, model.getResolution("rp-1", "src/Conflict.java"));

    model.setResolution("rp-1", "src/Conflict.java", FileSyncResolution.MERGE);
    assertEquals(FileSyncResolution.PULL, model.getResolution("rp-1", "src/Conflict.java"));

    model.pushAll();
    Map<String, PreSyncPlan> plans = model.buildPlans();
    assertTrue(plans.get("rp-1").getPushPaths().isEmpty());
    assertTrue(plans.get("rp-1").getMergePaths().isEmpty());
    assertEquals(3, plans.get("rp-1").getPullPaths().size());

    model.setResolution("rp-1", "src/LocalOnly.java", FileSyncResolution.EXCLUDE_LOCAL);
    assertEquals(
        Set.of(Paths.get("src/LocalOnly.java")),
        model.buildPlans().get("rp-1").getExcludeLocalPaths());
  }

  @Test
  public void testMergeEligibilityPlanAndRemoteOpenWarning() {
    PreSyncFileEntry binaryEntry =
        new PreSyncFileEntry(
            "assets/logo.png",
            FileSyncStatus.CONFLICT,
            200,
            210,
            Collections.emptyList(),
            true,
            FileSyncResolution.PULL,
            true,
            true);
    PreSyncAnalysis analysis =
        new PreSyncAnalysis(
            "rp-1",
            "demo",
            true,
            SyncBaseline.none(),
            Arrays.asList(
                sampleAnalysis(true, false).getEntries().get(0),
                sampleAnalysis(true, false).getEntries().get(1),
                binaryEntry));
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(analysis), true);

    Row conflictRow = findRow(model, "src/Conflict.java");
    Row localOnlyRow = findRow(model, "src/LocalOnly.java");
    Row binaryRow = findRow(model, "assets/logo.png");

    assertTrue(conflictRow.canMerge());
    assertTrue(Arrays.asList(conflictRow.getAllowedResolutions()).contains(FileSyncResolution.MERGE));
    assertFalse(localOnlyRow.canMerge());
    assertFalse(binaryRow.canMerge());

    model.acceptAllRemote();
    assertEquals(0, model.getRemoteOpenPushWarningCount());

    model.setResolution("rp-1", "src/Conflict.java", FileSyncResolution.MERGE);
    model.setResolution("rp-1", "src/LocalOnly.java", FileSyncResolution.MERGE);
    model.setResolution("rp-1", "assets/logo.png", FileSyncResolution.MERGE);

    assertEquals(FileSyncResolution.MERGE, model.getResolution("rp-1", "src/Conflict.java"));
    assertEquals(FileSyncResolution.PULL, model.getResolution("rp-1", "src/LocalOnly.java"));
    assertEquals(FileSyncResolution.PULL, model.getResolution("rp-1", "assets/logo.png"));
    assertTrue(conflictRow.hasRemoteOpenOverwriteWarning());
    assertEquals(1, model.getRemoteOpenPushWarningCount());

    PreSyncPlan plan = model.buildPlans().get("rp-1");
    assertEquals(Set.of(Paths.get("src/Conflict.java")), plan.getMergePaths());
  }

  @Test
  public void testAcceptAllRemotePushAllAndBuildPlans() {
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(sampleAnalysis(true, false)), true);

    model.pushAll();
    assertEquals(3, model.buildPlans().get("rp-1").getPushPaths().size());
    assertEquals(2, model.getRemoteOpenPushWarningCount());

    model.acceptAllRemote();
    assertEquals(3, model.buildPlans().get("rp-1").getPullPaths().size());
    assertEquals(0, model.getRemoteOpenPushWarningCount());

    model.setResolution("rp-1", "src/LocalOnly.java", FileSyncResolution.PUSH);
    model.setResolution("rp-1", "src/Conflict.java", FileSyncResolution.EXCLUDE_LOCAL);
    PreSyncPlan plan = model.buildPlans().get("rp-1");
    assertEquals(Set.of(Paths.get("src/RemoteOnly.java")), plan.getPullPaths());
    assertEquals(Set.of(Paths.get("src/LocalOnly.java")), plan.getPushPaths());
    assertEquals(Set.of(Paths.get("src/Conflict.java")), plan.getExcludeLocalPaths());
  }
}
