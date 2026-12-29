package saros.negotiation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.Test;
import saros.filesystem.ShareSelectionFilter;

public class IncomingFileListFilterTest {

  @Test
  public void testFilterRemoteFileListDropsExcludedAndKeepsIncluded() {
    FileList remote = FileListFactory.createEmptyFileList();
    remote.setReferencePointID("rp-1");
    remote.addEncoding("UTF-8");
    remote.addPath("build.gradle.kts");
    remote.addPath("README.md");
    remote.addPath("src/Main.java");
    remote.addPath("src/secret.txt");
    remote.addPath("out/generated.class");
    remote.addPath("out/keep.txt");
    remote.addPath("empty-allowed", null, true);
    remote.addPath("empty-dropped", null, true);

    ShareSelectionFilter filter =
        new ShareSelectionFilter(
            new HashSet<>(
                Arrays.asList(
                    Paths.get("build.gradle.kts"),
                    Paths.get("src"),
                    Paths.get("out/keep.txt"),
                    Paths.get("empty-allowed"))),
            new HashSet<>(
                Arrays.asList(
                    Paths.get("README.md"),
                    Paths.get("src/secret.txt"),
                    Paths.get("out"),
                    Paths.get("empty-dropped"))),
            true);

    FileList filtered = AbstractIncomingResourceNegotiation.filterRemoteFileList(remote, filter);

    assertEquals("rp-1", filtered.getReferencePointID());
    assertEquals(Collections.singleton("UTF-8"), filtered.getEncodings());

    List<String> paths = filtered.getPaths();
    assertTrue(paths.contains("build.gradle.kts"));
    assertTrue(paths.contains("src/Main.java"));
    assertTrue(paths.contains("out/keep.txt"));
    assertTrue(paths.contains("empty-allowed/"));

    assertFalse(paths.contains("README.md"));
    assertFalse(paths.contains("src/secret.txt"));
    assertFalse(paths.contains("out/generated.class"));
    assertFalse(paths.contains("empty-dropped/"));
  }

  @Test
  public void testFilterRemoteFileListReturnsOriginalWhenFilterNullOrEmpty() {
    FileList remote = FileListFactory.createFileList(Arrays.asList("a.txt", "src/b.java"));

    assertEquals(remote, AbstractIncomingResourceNegotiation.filterRemoteFileList(remote, null));
    assertEquals(
        remote,
        AbstractIncomingResourceNegotiation.filterRemoteFileList(
            remote, ShareSelectionFilter.empty()));
  }
}
