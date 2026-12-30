package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.activities.FileActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.TextEditActivity;
import saros.editor.text.TextPosition;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.net.xmpp.JID;
import saros.session.IActivityConsumer;
import saros.session.ISarosSession;
import saros.session.User;

public class SyncStateTrackerTest {

  @Test
  public void testDebouncedUpdatesFolderDeleteAndStopFlushAndUnregister() throws IOException {
    Path tempDir = Files.createTempDirectory("sync-state-tracker-test");
    Path projectDir = tempDir.resolve("proj");
    Path storeDir = tempDir.resolve("store");
    try {
      Files.createDirectories(projectDir.resolve("src/pkg"));
      Path appPath = projectDir.resolve("src/pkg/App.java");
      Files.writeString(appPath, "v1\n", StandardCharsets.UTF_8);

      LocalSyncStateStore store = new LocalSyncStateStore(storeDir);
      IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
      EasyMock.replay(refPoint);

      IFile appFile = EasyMock.createNiceMock(IFile.class);
      EasyMock.expect(appFile.getReferencePoint()).andStubReturn(refPoint);
      EasyMock.expect(appFile.getReferencePointRelativePath())
          .andStubReturn(Paths.get("src/pkg/App.java"));
      EasyMock.replay(appFile);

      IFolder pkgFolder = EasyMock.createNiceMock(IFolder.class);
      EasyMock.expect(pkgFolder.getReferencePoint()).andStubReturn(refPoint);
      EasyMock.expect(pkgFolder.getReferencePointRelativePath())
          .andStubReturn(Paths.get("src/pkg"));
      EasyMock.replay(pkgFolder);

      AtomicReference<IActivityConsumer> consumerRef = new AtomicReference<>();
      ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
      session.addActivityConsumer(EasyMock.anyObject(), EasyMock.eq(IActivityConsumer.Priority.PASSIVE));
      EasyMock.expectLastCall()
          .andAnswer(
              () -> {
                consumerRef.set((IActivityConsumer) EasyMock.getCurrentArguments()[0]);
                return null;
              })
          .anyTimes();
      EasyMock.expect(session.getReferencePoints())
          .andStubReturn(Collections.singleton(refPoint));
      EasyMock.replay(session);

      LocalSyncStateStore.Binding binding =
          new LocalSyncStateStore.Binding("bob@example.com", "proj-1", projectDir);
      store.registerBinding(refPoint, binding);

      User alice = new User(new JID("alice@example.com/Saros"), true, true, null);
      SyncStateTracker tracker = new SyncStateTracker(session, store, 60_000L);
      tracker.start();
      assertNotNull(consumerRef.get());

      // TextEdit + FileActivity CREATED persist on flush/stop
      Files.writeString(appPath, "v2\n", StandardCharsets.UTF_8);
      consumerRef
          .get()
          .exec(
              TextEditActivity.buildTextEditActivity(
                  alice, new TextPosition(0, 0), "v2", "v1", appFile));
      tracker.flushPending();
      assertEquals(
          SyncChecksumUtil.compute(appPath).getLfChecksum(),
          store.load(binding).getChecksums().get("src/pkg/App.java").getLf());

      Files.writeString(appPath, "v3\n", StandardCharsets.UTF_8);
      consumerRef
          .get()
          .exec(
              new FileActivity(
                  alice,
                  FileActivity.Type.CREATED,
                  FileActivity.Purpose.ACTIVITY,
                  appFile,
                  null,
                  "v3\n".getBytes(StandardCharsets.UTF_8),
                  "UTF-8"));
      tracker.stop();
      assertEquals(
          SyncChecksumUtil.compute(appPath).getLfChecksum(),
          store.load(binding).getChecksums().get("src/pkg/App.java").getLf());
      assertNull(store.getBinding(refPoint));

      // FolderDeleted removes nested entries
      store.registerBinding(refPoint, binding);
      SyncStateTracker tracker2 = new SyncStateTracker(session, store, 60_000L);
      tracker2.start();
      consumerRef.get().exec(new FolderDeletedActivity(alice, pkgFolder));
      tracker2.stop();
      assertTrue(store.load(binding).getChecksums().isEmpty());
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
