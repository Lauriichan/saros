package saros.intellij.ui.dialogs;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import org.junit.Test;
import saros.filesystem.ShareSelectionFilter;

public class ShareResourcesDialogFilterTest {

  @Test
  public void testDefaultIgnoredFolderStaysIgnoredEvenInsideIncludedParent() {
    ShareSelectionFilter filter =
        new ShareSelectionFilter(
            new HashSet<>(Arrays.asList(Paths.get("src"), Paths.get("build.gradle.kts"))),
            Collections.emptySet(),
            true);

    // Checked root file and normal files inside checked folder are shared
    assertFalse(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("build.gradle.kts"), false));
    assertFalse(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("src", "Main.java"), false));

    // Default-ignored child inside a checked folder MUST stay ignored
    assertTrue(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("src", "temp.log"), true));

    // Unchecked/default-ignored top-level folder and its children stay ignored
    assertTrue(ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("build"), true));
    assertTrue(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("build", "out.jar"), false));

    // Newly created unlisted root file stays unshared
    assertTrue(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("newRootFile.txt"), false));
  }

  @Test
  public void testExplicitlyExcludedFolderOverridesChildren() {
    ShareSelectionFilter filter =
        new ShareSelectionFilter(
            Collections.singleton(Paths.get("src")),
            Collections.singleton(Paths.get("src", "generated")),
            true);

    assertFalse(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("src", "Main.java"), false));
    assertTrue(
        ShareResourcesDialog.isEffectivelyIgnored(filter, Paths.get("src", "generated"), false));
    assertTrue(
        ShareResourcesDialog.isEffectivelyIgnored(
            filter, Paths.get("src", "generated", "Gen.java"), false));
  }
}
