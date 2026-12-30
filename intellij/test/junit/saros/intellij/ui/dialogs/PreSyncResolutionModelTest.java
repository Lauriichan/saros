package saros.intellij.ui.dialogs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import org.junit.Test;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.SyncBaseline;

public class PreSyncResolutionModelTest {

  private static PreSyncAnalysis sampleAnalysis() {
    PreSyncFileEntry conflict =
        new PreSyncFileEntry(
            "src/Conflict.java",
            FileSyncStatus.CONFLICT,
            120,
            140,
            Collections.singletonList("Alice"),
            false,
            FileSyncResolution.PULL,
            true,
            true);
    PreSyncFileEntry localOnly =
        new PreSyncFileEntry(
            "src/Local.java",
            FileSyncStatus.LOCAL_ONLY_CHANGED,
            50,
            0,
            Collections.emptyList(),
            false,
            FileSyncResolution.PUSH,
            true,
            false);
    PreSyncFileEntry remoteOnly =
        new PreSyncFileEntry(
            "docs/Remote.md",
            FileSyncStatus.REMOTE_ONLY_CHANGED,
            10,
            25,
            Collections.emptyList(),
            false,
            FileSyncResolution.PULL,
            true,
            true);
    return new PreSyncAnalysis(
        "rp-1",
        "demo",
        true,
        SyncBaseline.none(),
        Arrays.asList(conflict, localOnly, remoteOnly));
  }

  @Test
  public void testFilteringCountsGlobalActionsAndPlansWithWriteAccess() {
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(sampleAnalysis()), true);

    assertEquals(1, model.getConflictCount());
    assertEquals(1, model.getLocalCount());
    assertEquals(1, model.getRemoteCount());
    assertEquals(3, model.getVisibleRows().size());

    model.setStatusFilter(PreSyncResolutionModel.StatusFilter.CONFLICTS);
    assertEquals(1, model.getVisibleRows().size());
    assertEquals("src/Conflict.java", model.getVisibleRows().get(0).getEntry().getRelativePath());

    model.setStatusFilter(PreSyncResolutionModel.StatusFilter.ALL);
    model.setSearchQuery("remote");
    assertEquals(1, model.getVisibleRows().size());
    assertEquals("docs/Remote.md", model.getVisibleRows().get(0).getEntry().getRelativePath());

    model.setSearchQuery("");
    model.pushAll();
    Map<String, PreSyncPlan> plans = model.buildPlans();
    PreSyncPlan plan = plans.get("rp-1");
    assertTrue(plan.getPushPaths().contains(Paths.get("src/Conflict.java")));
    assertTrue(plan.getPushPaths().contains(Paths.get("src/Local.java")));
    assertTrue(plan.getPullPaths().contains(Paths.get("docs/Remote.md")));

    // Remote open warning appears when CONFLICT is set to PUSH (entries sorted alphabetically).
    PreSyncResolutionModel.Row conflictRow =
        model.getAllRows().stream()
            .filter(r -> "src/Conflict.java".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);
    assertEquals("Open by Alice", model.getWarningText(conflictRow));

    model.setResolution("rp-1", "src/Local.java", FileSyncResolution.EXCLUDE_LOCAL);
    assertTrue(model.buildPlans().get("rp-1").getExcludeLocalPaths().contains(Paths.get("src/Local.java")));

    model.acceptAllRemote();
    assertFalse(model.buildPlans().get("rp-1").hasInteractiveChanges());
  }

  @Test
  public void testReadOnlyEnforcesNoPush() {
    PreSyncResolutionModel model =
        new PreSyncResolutionModel(Collections.singletonList(sampleAnalysis()), false);

    assertEquals(2, model.getAllowedResolutions().length);
    for (PreSyncResolutionModel.Row row : model.getAllRows()) {
      assertFalse(row.getResolution() == FileSyncResolution.PUSH);
    }

    PreSyncResolutionModel.Row localRow =
        model.getAllRows().stream()
            .filter(r -> "src/Local.java".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);
    model.setResolution("rp-1", "src/Local.java", FileSyncResolution.PUSH);
    assertEquals(FileSyncResolution.PULL, localRow.getResolution());

    model.pushAll();
    assertTrue(model.buildPlans().get("rp-1").getPushPaths().isEmpty());

    model.setResolution("rp-1", "src/Local.java", FileSyncResolution.EXCLUDE_LOCAL);
    assertTrue(
        model.buildPlans().get("rp-1").getExcludeLocalPaths().contains(Paths.get("src/Local.java")));
  }

  @Test
  public void testMergeEligibilityRejectionAndRemoteOpenWarning() {
    PreSyncFileEntry textConflict =
        new PreSyncFileEntry(
            "src/Conflict.java",
            FileSyncStatus.CONFLICT,
            120,
            140,
            Collections.singletonList("Alice"),
            false,
            FileSyncResolution.PULL,
            true,
            true);
    PreSyncFileEntry binaryConflict =
        new PreSyncFileEntry(
            "assets/logo.png",
            FileSyncStatus.CONFLICT,
            200,
            240,
            Collections.singletonList("Bob"),
            true,
            FileSyncResolution.PULL,
            true,
            true);
    PreSyncFileEntry localOnly =
        new PreSyncFileEntry(
            "src/Local.java",
            FileSyncStatus.LOCAL_ONLY_CHANGED,
            50,
            0,
            Collections.emptyList(),
            false,
            FileSyncResolution.PUSH,
            true,
            false);
    PreSyncAnalysis analysis =
        new PreSyncAnalysis(
            "rp-1",
            "demo",
            true,
            SyncBaseline.none(),
            Arrays.asList(textConflict, binaryConflict, localOnly));

    PreSyncResolutionModel rwModel =
        new PreSyncResolutionModel(Collections.singletonList(analysis), true);

    PreSyncResolutionModel.Row conflictRow =
        rwModel.getAllRows().stream()
            .filter(r -> "src/Conflict.java".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);
    PreSyncResolutionModel.Row binaryRow =
        rwModel.getAllRows().stream()
            .filter(r -> "assets/logo.png".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);
    PreSyncResolutionModel.Row localRow =
        rwModel.getAllRows().stream()
            .filter(r -> "src/Local.java".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);

    // Eligible text conflict with write access allows MERGE.
    assertTrue(conflictRow.canMerge());
    assertTrue(Arrays.asList(conflictRow.getAllowedResolutions()).contains(FileSyncResolution.MERGE));
    assertFalse(rwModel.hasRemoteOpenOverwriteWarning());
    rwModel.setResolution(conflictRow, FileSyncResolution.MERGE);
    assertEquals(FileSyncResolution.MERGE, conflictRow.getResolution());
    assertEquals("Open by Alice", rwModel.getWarningText(conflictRow));
    assertTrue(rwModel.hasRemoteOpenOverwriteWarning());
    assertTrue(rwModel.buildPlans().get("rp-1").getMergePaths().contains(Paths.get("src/Conflict.java")));

    // Binary conflict and one-sided local-only file reject MERGE and downgrade to PULL.
    assertFalse(binaryRow.canMerge());
    assertFalse(Arrays.asList(binaryRow.getAllowedResolutions()).contains(FileSyncResolution.MERGE));
    rwModel.setResolution(binaryRow, FileSyncResolution.MERGE);
    assertEquals(FileSyncResolution.PULL, binaryRow.getResolution());

    assertFalse(localRow.canMerge());
    assertFalse(Arrays.asList(localRow.getAllowedResolutions()).contains(FileSyncResolution.MERGE));
    rwModel.setResolution(localRow, FileSyncResolution.MERGE);
    assertEquals(FileSyncResolution.PULL, localRow.getResolution());

    // Clearing MERGE back to PULL clears remote-open overwrite warning.
    rwModel.setResolution(conflictRow, FileSyncResolution.PULL);
    assertFalse(rwModel.hasRemoteOpenOverwriteWarning());

    // Read-only user cannot select MERGE even for eligible text conflict.
    PreSyncResolutionModel roModel =
        new PreSyncResolutionModel(Collections.singletonList(analysis), false);
    PreSyncResolutionModel.Row roConflict =
        roModel.getAllRows().stream()
            .filter(r -> "src/Conflict.java".equals(r.getEntry().getRelativePath()))
            .findFirst()
            .orElseThrow(AssertionError::new);
    assertFalse(roConflict.canMerge());
    assertEquals(
        Arrays.asList(FileSyncResolution.PULL, FileSyncResolution.EXCLUDE_LOCAL),
        Arrays.asList(roConflict.getAllowedResolutions()));
    roModel.setResolution(roConflict, FileSyncResolution.MERGE);
    assertEquals(FileSyncResolution.PULL, roConflict.getResolution());
    assertTrue(roModel.buildPlans().get("rp-1").getMergePaths().isEmpty());
    assertFalse(roModel.hasRemoteOpenOverwriteWarning());
  }
}
