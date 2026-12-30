package saros.filesystem;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.easymock.EasyMock;
import org.junit.Test;

public class LocalBackupUtilTest {

  @Test
  public void testContentDiffersHandlesCrlfLfAndBinary() {
    assertFalse(
        LocalBackupUtil.contentDiffers(
            "a\nb\n".getBytes(StandardCharsets.UTF_8),
            "a\r\nb\r\n".getBytes(StandardCharsets.UTF_8)));
    assertFalse(
        LocalBackupUtil.contentDiffers(
            "a\rb\n".getBytes(StandardCharsets.UTF_8), "a\nb\n".getBytes(StandardCharsets.UTF_8)));
    assertTrue(
        LocalBackupUtil.contentDiffers(
            "a\nb\n".getBytes(StandardCharsets.UTF_8), "a\nc\n".getBytes(StandardCharsets.UTF_8)));
    assertFalse(LocalBackupUtil.contentDiffers(new byte[] {0, 1, 2}, new byte[] {0, 1, 2}));
    assertTrue(LocalBackupUtil.contentDiffers(new byte[] {0, 13, 10}, new byte[] {0, 10}));
    assertTrue(LocalBackupUtil.contentDiffers(null, new byte[] {1}));
    assertFalse(LocalBackupUtil.contentDiffers(null, null));
  }

  @Test
  public void testCreateLocalBackupNumbersAndExcludesBeforeWrite() throws IOException {
    Path tempDir = Files.createTempDirectory("local-backup-util-test");
    IReferencePoint refPoint = EasyMock.createMock(IReferencePoint.class);
    EasyMock.replay(refPoint);
    try {
      Path subDir = tempDir.resolve("src");
      Files.createDirectories(subDir);

      Path rel = Paths.get("src/App.java");
      Path first =
          LocalBackupUtil.createLocalBackup(
              refPoint, tempDir, rel, "old-1\n".getBytes(StandardCharsets.UTF_8));
      assertEquals(tempDir.resolve("src/App.java.backup"), first);
      assertEquals("old-1\n", Files.readString(first, StandardCharsets.UTF_8));
      assertTrue(
          ShareSelectionRegistry.applyFilter(refPoint, Paths.get("src/App.java.backup"), false));

      Path second =
          LocalBackupUtil.createLocalBackup(
              refPoint, tempDir, rel, "old-2\n".getBytes(StandardCharsets.UTF_8));
      assertEquals(tempDir.resolve("src/App.java.backup.1"), second);
      assertEquals("old-2\n", Files.readString(second, StandardCharsets.UTF_8));
      assertTrue(
          ShareSelectionRegistry.applyFilter(refPoint, Paths.get("src/App.java.backup.1"), false));

      ShareSelectionFilter saved = ShareSelectionFilter.load(tempDir);
      assertNotNull(saved);
      assertTrue(saved.apply(Paths.get("src/App.java.backup"), false));
      assertTrue(saved.apply(Paths.get("src/App.java.backup.1"), false));
    } finally {
      ShareSelectionRegistry.clearFilter(refPoint);
      deleteRecursive(tempDir);
    }
  }

  private static void deleteRecursive(Path root) throws IOException {
    if (!Files.exists(root)) {
      return;
    }
    try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
      walk.sorted(java.util.Comparator.reverseOrder())
          .forEach(
              p -> {
                try {
                  Files.deleteIfExists(p);
                } catch (IOException ignored) {
                  // best effort cleanup
                }
              });
    }
  }
}
