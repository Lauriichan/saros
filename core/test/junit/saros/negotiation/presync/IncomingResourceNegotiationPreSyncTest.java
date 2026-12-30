package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.jivesoftware.smack.packet.Message;
import org.junit.Test;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IWorkspace;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.monitoring.IProgressMonitor;
import saros.monitoring.NullProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.FileList;
import saros.negotiation.FileListFactory;
import saros.negotiation.ResourceNegotiation;
import saros.negotiation.ResourceNegotiationData;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.PacketCollector;
import saros.net.xmpp.JID;
import saros.observables.FileReplacementInProgressObservable;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

public class IncomingResourceNegotiationPreSyncTest {

  private static final class TestIncomingNegotiation extends AbstractIncomingResourceNegotiation {
    final AtomicReference<List<FileList>> capturedMissing = new AtomicReference<>();

    TestIncomingNegotiation(
        JID peer,
        String id,
        List<ResourceNegotiationData> data,
        ISarosSessionManager sessionManager,
        ISarosSession session,
        FileReplacementInProgressObservable observable,
        IWorkspace workspace,
        ITransmitter transmitter,
        IReceiver receiver) {
      super(peer, id, data, sessionManager, session, observable, workspace, null, null, transmitter, receiver);
    }

    @Override
    protected void setup(IProgressMonitor monitor) {
      // NOP (avoid XMPPFileTransferManager in headless unit test)
    }

    @Override
    protected void transfer(
        IProgressMonitor monitor,
        Map<String, IReferencePoint> referencePointMapping,
        List<FileList> missingFiles) {
      capturedMissing.set(missingFiles);
      if (onTransfer != null) {
        onTransfer.run();
      }
    }

    Runnable onTransfer;
  }

  @Test
  public void testPreSyncPlanProtectsPushAndExcludeLocalAndPersistsBaseline() throws IOException {
    Path tempDir = Files.createTempDirectory("incoming-presync-test");
    Path projectDir = tempDir.resolve("proj");
    Path storeDir = tempDir.resolve("store");
    PreSyncPlannerTest.MapReferencePoint localRp = new PreSyncPlannerTest.MapReferencePoint("proj");
    try {
      Files.createDirectories(projectDir.resolve("src/local"));
      Files.writeString(
          projectDir.resolve("src/local/push.java"), "local-push\n", StandardCharsets.UTF_8);
      Files.writeString(
          projectDir.resolve("exclude.txt"), "local-exclude\n", StandardCharsets.UTF_8);
      Files.writeString(projectDir.resolve("pull.txt"), "old-remote\n", StandardCharsets.UTF_8);

      localRp.put("src/local/push.java", "local-push\n");
      localRp.put("exclude.txt", "local-exclude\n");
      localRp.put("pull.txt", "old-remote\n");
      localRp.put("delete-me.txt", "stale\n");

      PreSyncPlannerTest.MapReferencePoint remoteRp =
          new PreSyncPlannerTest.MapReferencePoint("proj");
      remoteRp.put("pull.txt", "new-remote\n");
      remoteRp.put("added.txt", "brand-new\n");
      remoteRp.put("exclude.txt", "remote-exclude\n");
      FileList remoteFileList = FileListFactory.createFileList(remoteRp, null, null);

      assertNotNull(remoteFileList.getChecksum("pull.txt"));
      assertNull(remoteFileList.getChecksum("does-not-exist.txt"));

      ResourceNegotiationData data =
          new ResourceNegotiationData("rp-1", "proj", remoteFileList, Collections.emptyMap());

      ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
      EasyMock.expect(session.getID()).andStubReturn("sess-1");
      EasyMock.expect(session.isHost()).andStubReturn(false);
      EasyMock.replay(session);

      ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
      EasyMock.replay(sessionManager);

      IWorkspace workspace = EasyMock.createNiceMock(IWorkspace.class);
      EasyMock.replay(workspace);

      ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
      EasyMock.replay(transmitter);

      PacketCollector collector = EasyMock.createNiceMock(PacketCollector.class);
      EasyMock.expect(collector.nextResult(EasyMock.anyLong())).andStubReturn(new Message());
      EasyMock.replay(collector);

      IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
      EasyMock.expect(receiver.createCollector(EasyMock.anyObject())).andStubReturn(collector);
      EasyMock.replay(receiver);

      TestIncomingNegotiation neg =
          new TestIncomingNegotiation(
              new JID("host@example.com/Saros"),
              "neg-1",
              Collections.singletonList(data),
              sessionManager,
              session,
              new FileReplacementInProgressObservable(),
              workspace,
              transmitter,
              receiver);

      Map<Path, FileSyncResolution> resolutions = new LinkedHashMap<>();
      resolutions.put(Paths.get("src/local/push.java"), FileSyncResolution.PUSH);
      resolutions.put(Paths.get("exclude.txt"), FileSyncResolution.EXCLUDE_LOCAL);
      resolutions.put(Paths.get("pull.txt"), FileSyncResolution.PULL);
      PreSyncPlan plan = new PreSyncPlan(resolutions);

      LocalSyncStateStore store = new LocalSyncStateStore(storeDir);
      LocalSyncStateStore.Binding binding =
          new LocalSyncStateStore.Binding("host@example.com", "rp-1", projectDir);

      neg.setPreSyncPlans(Collections.singletonMap("rp-1", plan));
      neg.setSyncStateBindings(Collections.singletonMap("rp-1", binding));
      neg.setSyncStateStore(store);

      ResourceNegotiation.Status status =
          neg.run(Collections.singletonMap("rp-1", localRp), new NullProgressMonitor());
      assertEquals(ResourceNegotiation.Status.OK, status);

      // PUSH and EXCLUDE_LOCAL (and ancestor folders src/, src/local/) were NOT deleted
      assertFalse(localRp.deleted.contains("src/local/push.java"));
      assertFalse(localRp.deleted.contains("src/local/"));
      assertFalse(localRp.deleted.contains("src/"));
      assertFalse(localRp.deleted.contains("exclude.txt"));
      // Unprotected stale file WAS deleted
      assertTrue(localRp.deleted.contains("delete-me.txt"));

      // Missing files list contains pull.txt and added.txt, NOT push.java or exclude.txt
      List<String> missingPaths = neg.capturedMissing.get().get(0).getPaths();
      assertTrue(missingPaths.contains("pull.txt"));
      assertTrue(missingPaths.contains("added.txt"));
      assertFalse(missingPaths.contains("src/local/push.java"));
      assertFalse(missingPaths.contains("exclude.txt"));

      // EXCLUDE_LOCAL persisted in .sarosignore and registered in ShareSelectionRegistry
      ShareSelectionFilter savedFilter = ShareSelectionFilter.load(projectDir);
      assertNotNull(savedFilter);
      assertTrue(savedFilter.apply(Paths.get("exclude.txt"), false));

      // Initial sync state persisted for pull.txt (skipping PUSH and EXCLUDE_LOCAL) and binding registered
      LocalSyncStateStore.SyncStateSnapshot snapshot = store.load(binding);
      assertTrue(snapshot.getChecksums().containsKey("pull.txt"));
      assertFalse(snapshot.getChecksums().containsKey("src/local/push.java"));
      assertFalse(snapshot.getChecksums().containsKey("exclude.txt"));
      assertEquals(binding, store.getBinding(localRp));
    } finally {
      ShareSelectionRegistry.clearFilter(localRp);
      deleteRecursive(tempDir);
    }
  }

  @Test
  public void testMergeSnapshotsLocalBytesAllowsTransferAndExposesPendingMergeItem()
      throws IOException {
    Path tempDir = Files.createTempDirectory("incoming-presync-merge-test");
    Path projectDir = tempDir.resolve("proj");
    Path storeDir = tempDir.resolve("store");
    PreSyncPlannerTest.MapReferencePoint localRp = new PreSyncPlannerTest.MapReferencePoint("proj");
    try {
      Files.createDirectories(projectDir.resolve("src"));
      Path localMergeFile = projectDir.resolve("src/Merge.java");
      Files.writeString(localMergeFile, "line1\nlocal\nline3\n", StandardCharsets.UTF_8);
      localRp.put("src/Merge.java", "line1\nlocal\nline3\n");

      PreSyncPlannerTest.MapReferencePoint remoteRp =
          new PreSyncPlannerTest.MapReferencePoint("proj");
      remoteRp.put("src/Merge.java", "line1\nremote\nline3\n");
      FileList remoteFileList = FileListFactory.createFileList(remoteRp, null, null);

      ResourceNegotiationData data =
          new ResourceNegotiationData("rp-1", "proj", remoteFileList, Collections.emptyMap());

      ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
      EasyMock.expect(session.getID()).andStubReturn("sess-1");
      EasyMock.expect(session.isHost()).andStubReturn(false);
      EasyMock.replay(session);
      ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
      EasyMock.replay(sessionManager);
      IWorkspace workspace = EasyMock.createNiceMock(IWorkspace.class);
      EasyMock.replay(workspace);
      ITransmitter transmitter = EasyMock.createNiceMock(ITransmitter.class);
      EasyMock.replay(transmitter);
      PacketCollector collector = EasyMock.createNiceMock(PacketCollector.class);
      EasyMock.expect(collector.nextResult(EasyMock.anyLong())).andStubReturn(new Message());
      EasyMock.replay(collector);
      IReceiver receiver = EasyMock.createNiceMock(IReceiver.class);
      EasyMock.expect(receiver.createCollector(EasyMock.anyObject())).andStubReturn(collector);
      EasyMock.replay(receiver);

      TestIncomingNegotiation neg =
          new TestIncomingNegotiation(
              new JID("host@example.com/Saros"),
              "neg-merge",
              Collections.singletonList(data),
              sessionManager,
              session,
              new FileReplacementInProgressObservable(),
              workspace,
              transmitter,
              receiver);
      neg.onTransfer =
          () -> {
            try {
              Files.writeString(localMergeFile, "line1\nremote\nline3\n", StandardCharsets.UTF_8);
              localRp.put("src/Merge.java", "line1\nremote\nline3\n");
            } catch (IOException e) {
              throw new RuntimeException(e);
            }
          };

      PreSyncPlan plan =
          new PreSyncPlan(
              Collections.singletonMap(Paths.get("src/Merge.java"), FileSyncResolution.MERGE));
      assertEquals(Collections.singleton(Paths.get("src/Merge.java")), plan.getMergePaths());
      assertTrue(plan.hasInteractiveChanges());
      assertEquals(
          FileSyncResolution.PULL,
          plan.withWriteAccess(false).getResolution(Paths.get("src/Merge.java")));

      LocalSyncStateStore store = new LocalSyncStateStore(storeDir);
      LocalSyncStateStore.Binding binding =
          new LocalSyncStateStore.Binding("host@example.com", "rp-1", projectDir);
      neg.setPreSyncPlans(Collections.singletonMap("rp-1", plan));
      neg.setSyncStateBindings(Collections.singletonMap("rp-1", binding));
      neg.setSyncStateStore(store);

      ResourceNegotiation.Status status =
          neg.run(Collections.singletonMap("rp-1", localRp), new NullProgressMonitor());
      assertEquals(ResourceNegotiation.Status.OK, status);

      // MERGE path is NOT protected, so it IS requested from the host
      assertTrue(neg.capturedMissing.get().get(0).getPaths().contains("src/Merge.java"));

      List<PreSyncMergeItem> items = neg.getPendingMergeItems();
      assertEquals(1, items.size());
      PreSyncMergeItem item = items.get(0);
      assertEquals("rp-1", item.getReferencePointId());
      assertEquals("src/Merge.java", item.getPortablePath());
      assertEquals("line1\nlocal\nline3\n", item.getLocalText(StandardCharsets.UTF_8));
      assertEquals("line1\nremote\nline3\n", item.getRemoteText(StandardCharsets.UTF_8));
    } finally {
      ShareSelectionRegistry.clearFilter(localRp);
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
