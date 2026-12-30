package saros.intellij.ui.wizards.pages.referencepointselection;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import saros.filesystem.ShareSelectionFilter;

public class SelectIncomingResourcesPageTest {

  @Test
  public void testBuildFilterUsesTopLevelFoldersAndExcludesUnlistedRootFiles() {
    Path srcApp = Paths.get("src/main/java/App.java");
    Path srcIgnored = Paths.get("src/main/java/LocalOnly.java");
    Path docsReadme = Paths.get("docs/guide.md");
    Path rootPom = Paths.get("pom.xml");
    Path rootNotes = Paths.get("notes.txt");

    Set<Path> all = new HashSet<>(Arrays.asList(srcApp, srcIgnored, docsReadme, rootPom, rootNotes));
    Set<Path> checked = new HashSet<>(Arrays.asList(srcApp, rootPom));

    ShareSelectionFilter filter =
        SelectIncomingResourcesPage.buildFilterForProject(all, checked::contains);

    assertTrue(filter.isExcludeUnlistedRootFiles());
    assertFalse(filter.isEmpty());

    // Top-level folder with at least one checked file is included as a folder, not leaf-only.
    assertTrue(filter.getExplicitlyIncluded().contains(Paths.get("src")));
    assertFalse(filter.getExplicitlyIncluded().contains(srcApp));
    assertTrue(filter.getExplicitlyExcluded().contains(srcIgnored));

    // Top-level folder with no checked files is excluded entirely.
    assertFalse(filter.getExplicitlyIncluded().contains(Paths.get("docs")));
    assertTrue(filter.getExplicitlyExcluded().contains(Paths.get("docs")));

    // Root-level files are recorded individually.
    assertTrue(filter.getExplicitlyIncluded().contains(rootPom));
    assertTrue(filter.getExplicitlyExcluded().contains(rootNotes));
  }

  @Test
  public void testBuildFilterForEmptyProjectStillExcludesUnlistedRootFiles() {
    ShareSelectionFilter filter =
        SelectIncomingResourcesPage.buildFilterForProject(Collections.emptyList(), p -> true);

    assertTrue(filter.isExcludeUnlistedRootFiles());
    assertFalse(filter.isEmpty());
    assertTrue(filter.getExplicitlyIncluded().isEmpty());
    assertTrue(filter.getExplicitlyExcluded().isEmpty());
  }
}
