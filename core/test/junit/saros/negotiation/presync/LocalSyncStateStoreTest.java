package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.TreeMap;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.filesystem.IReferencePoint;

public class LocalSyncStateStoreTest {

  @Test
  public void testSaveLoadUpdateRemoveRoundTrip() throws IOException {
    Path tempDir = Files.createTempDirectory("sync-state-store-test");
    Path projectDir = tempDir.resolve("proj");
    Path storeDir = tempDir.resolve("store");
    try {
      Files.createDirectories(projectDir.resolve("src"));
      Path appFile = projectDir.resolve("src/App.java");
      Files.writeString(appFile, "class App {}\n", StandardCharsets.UTF_8);

      LocalSyncStateStore store = new LocalSyncStateStore(storeDir);
      LocalSyncStateStore.Binding binding =
          new LocalSyncStateStore.Binding("Alice@Example.COM/Saros", "proj-uuid-1", projectDir);

      // Missing state returns empty snapshot
      assertTrue(store.load(binding).getChecksums().isEmpty());

      Map<String, LocalSyncStateStore.StoredChecksum> checksums = new TreeMap<>();
      checksums.put(
          "src/App.java", LocalSyncStateStore.StoredChecksum.from(SyncChecksumUtil.compute(appFile)));
      checksums.put("assets/logo.bin", new LocalSyncStateStore.StoredChecksum(42L, null));

      LocalSyncStateStore.SyncStateSnapshot initial =
          new LocalSyncStateStore.SyncStateSnapshot(checksums, "1234567890123456789012345", "3");
      store.save(binding, initial);

      // Case-insensitive bare JID resolves to same state file
      LocalSyncStateStore.Binding sameBinding =
          new LocalSyncStateStore.Binding("alice@example.com/Other", "proj-uuid-1", projectDir);
      assertEquals(store.getStateFile(binding), store.getStateFile(sameBinding));

      LocalSyncStateStore.Binding otherProject =
          new LocalSyncStateStore.Binding("alice@example.com", "proj-uuid-2", projectDir);
      assertNotEquals(store.getStateFile(binding), store.getStateFile(otherProject));

      LocalSyncStateStore.SyncStateSnapshot loaded = store.load(sameBinding);
      assertEquals(initial, loaded);
      assertEquals("1234567890123456789012345", loaded.getLastSyncedEventId());
      assertEquals("3", loaded.getLastSyncedAuditGeneration());
      assertNull(loaded.getChecksums().get("assets/logo.bin").getCrlf());

      // Incremental file update preserves timeline fields
      Files.writeString(appFile, "class App { int x; }\n", StandardCharsets.UTF_8);
      store.updateFile(binding, Paths.get("src/App.java"), appFile);
      LocalSyncStateStore.SyncStateSnapshot updated = store.load(binding);
      assertEquals(
          SyncChecksumUtil.compute(appFile).getLfChecksum(),
          updated.getChecksums().get("src/App.java").getLf());
      assertEquals("1234567890123456789012345", updated.getLastSyncedEventId());

      // Remove file entry
      store.removeFile(binding, Paths.get("src/App.java"));
      assertNull(store.load(binding).getChecksums().get("src/App.java"));

      // Binding registry
      IReferencePoint rp = EasyMock.createMock(IReferencePoint.class);
      EasyMock.replay(rp);
      store.registerBinding(rp, binding);
      assertEquals(binding, store.getBinding(rp));
      store.unregisterBinding(rp);
      assertNull(store.getBinding(rp));
    } finally {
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
