package saros.lsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.activities.FileActivity;
import saros.activities.IActivity;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.filesystem.checksum.NullChecksumCache;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.protocol.SarosProtocol.AcceptResourcesParams;
import saros.lsp.protocol.SarosProtocol.PreSyncEntryInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeApplyParams;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeItemInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncMergePromptNotification;
import saros.lsp.protocol.SarosProtocol.PreSyncProjectInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncPromptNotification;
import saros.lsp.protocol.SarosProtocol.PreSyncResolveParams;
import saros.lsp.protocol.SarosProtocol.SelectionFilterParams;
import saros.lsp.service.SarosRpcService;
import saros.lsp.session.LspClientBridge;
import saros.monitoring.IProgressMonitor;
import saros.monitoring.NullProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.FileList;
import saros.negotiation.FileListFactory;
import saros.negotiation.NegotiationTools;
import saros.negotiation.ResourceNegotiation;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.negotiation.presync.PreSyncMergeItem;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.SyncChecksumUtil;
import saros.net.xmpp.JID;
import saros.preferences.PreferenceStore;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

public class PreSyncRpcTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  private static class CapturingIncomingNegotiation
      extends AbstractIncomingResourceNegotiation {
    final CountDownLatch runLatch = new CountDownLatch(1);
    final AtomicReference<Map<String, IReferencePoint>> seenMapping = new AtomicReference<>();
    final AtomicReference<Map<String, PreSyncPlan>> seenPlans = new AtomicReference<>();
    volatile boolean cancelCalled;
    volatile String cancelReason;
    volatile NegotiationTools.CancelOption cancelOption;
    volatile List<PreSyncMergeItem> pendingMergeItems = Collections.emptyList();

    CapturingIncomingNegotiation(
        String id,
        List<ResourceNegotiationData> data,
        ISarosSessionManager sm,
        ISarosSession session,
        LspWorkspace ws) {
      super(
          new JID("host@example.org"),
          id,
          data,
          sm,
          session,
          null,
          ws,
          null,
          null,
          null,
          null);
    }

    @Override
    public void setPreSyncPlans(Map<String, PreSyncPlan> preSyncPlans) {
      seenPlans.set(preSyncPlans);
      super.setPreSyncPlans(preSyncPlans);
    }

    @Override
    public boolean localCancel(String errorMessage, NegotiationTools.CancelOption cancelOption) {
      this.cancelCalled = true;
      this.cancelReason = errorMessage;
      this.cancelOption = cancelOption;
      return true;
    }

    @Override
    protected void transfer(
        IProgressMonitor monitor,
        Map<String, IReferencePoint> referencePointMapping,
        List<FileList> missingFiles) {}

    @Override
    public List<PreSyncMergeItem> getPendingMergeItems() {
      return pendingMergeItems;
    }

    @Override
    public ResourceNegotiation.Status run(
        Map<String, IReferencePoint> referencePointMapping, IProgressMonitor monitor) {
      seenMapping.set(new HashMap<>(referencePointMapping));
      runLatch.countDown();
      return ResourceNegotiation.Status.OK;
    }
  }

  private ResourceNegotiationData createRemoteOffer(String rpId, String name, Map<String, String> files)
      throws Exception {
    Path src = tempFolder.newFolder("remote-" + rpId + "-" + System.nanoTime()).toPath();
    for (Map.Entry<String, String> e : files.entrySet()) {
      Path file = src.resolve(e.getKey());
      Files.createDirectories(file.getParent());
      Files.writeString(file, e.getValue(), StandardCharsets.UTF_8);
    }
    LspReferencePoint rp = new LspReferencePoint(name, src);
    FileList fl =
        FileListFactory.createFileList(rp, new NullChecksumCache(), new NullProgressMonitor());
    return new ResourceNegotiationData(rpId, name, fl, Collections.emptyMap());
  }

  @Test
  public void testAutoProceedsWithoutPromptOnCleanEmptyFolder() throws Exception {
    ResourceNegotiationData data =
        createRemoteOffer("rp-clean", "demo", Map.of("src/Main.java", "class Main {}\n"));
    Path target = tempFolder.getRoot().toPath().resolve("clean-target");
    List<PreSyncPromptNotification> prompts = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            prompts.add(notification);
          }
        };

    LspWorkspace ws = new LspWorkspace();
    User local = new User(new JID("alice@example.org/res"), true, false, new PreferenceStore());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-clean").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(null).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(new LocalSyncStateStore(tempFolder.newFolder("state-clean").toPath()));

    CapturingIncomingNegotiation neg =
        new CapturingIncomingNegotiation("neg-clean", List.of(data), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-clean", neg);

    AcceptResourcesParams params = new AcceptResourcesParams();
    params.negotiationId = "neg-clean";
    params.folderMappings.put("rp-clean", target.toString());
    assertTrue(rpc.acceptResources(params).get().ok);
    assertTrue(neg.runLatch.await(5, TimeUnit.SECONDS));
    assertTrue(prompts.isEmpty());
    rpc.shutdown();
  }

  @Test
  public void testConflictPromptsAndApplyHandlesPullPushAndExcludeLocal() throws Exception {
    ResourceNegotiationData data =
        createRemoteOffer(
            "rp-app",
            "app",
            Map.of(
                "src/Conflict.java", "remote conflict\n",
                "src/DeletedLocally.java", "remote kept\n",
                "src/PullMe.java", "remote pull\n",
                "src/KeepLocal.java", "remote other\n"));
    Path target = tempFolder.newFolder("existing-app").toPath();
    Files.createDirectories(target.resolve("src"));
    Files.writeString(target.resolve("src/Conflict.java"), "local conflict\n", StandardCharsets.UTF_8);
    Files.writeString(target.resolve("src/PullMe.java"), "local old\n", StandardCharsets.UTF_8);
    Files.writeString(target.resolve("src/KeepLocal.java"), "local private\n", StandardCharsets.UTF_8);

    Path stateDir = tempFolder.newFolder("state-apply").toPath();
    LocalSyncStateStore store = new LocalSyncStateStore(stateDir);
    LocalSyncStateStore.Binding binding =
        new LocalSyncStateStore.Binding("host@example.org", "rp-app", target);
    Map<String, LocalSyncStateStore.StoredChecksum> baseChecksums = new HashMap<>();
    baseChecksums.put(
        "src/Conflict.java",
        LocalSyncStateStore.StoredChecksum.from(
            SyncChecksumUtil.compute("base conflict\n".getBytes(StandardCharsets.UTF_8))));
    baseChecksums.put(
        "src/DeletedLocally.java",
        LocalSyncStateStore.StoredChecksum.from(
            SyncChecksumUtil.compute("remote kept\n".getBytes(StandardCharsets.UTF_8))));
    baseChecksums.put(
        "src/PullMe.java",
        LocalSyncStateStore.StoredChecksum.from(
            SyncChecksumUtil.compute("local old\n".getBytes(StandardCharsets.UTF_8))));
    baseChecksums.put(
        "src/KeepLocal.java",
        LocalSyncStateStore.StoredChecksum.from(
            SyncChecksumUtil.compute("base other\n".getBytes(StandardCharsets.UTF_8))));
    store.save(binding, new LocalSyncStateStore.SyncStateSnapshot(baseChecksums, null, null));

    List<PreSyncPromptNotification> prompts = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            prompts.add(notification);
          }
        };

    User local = new User(new JID("alice@example.org/res"), true, false, new PreferenceStore());
    List<IActivity> emitted = new java.util.concurrent.CopyOnWriteArrayList<>();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    LspEditorManager em = new LspEditorManager(session, bridge);
    em.addActivityListener(emitted::add);
    EasyMock.expect(session.getID()).andReturn("sess-apply").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(null).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    LspWorkspace ws = new LspWorkspace();
    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(store);

    CapturingIncomingNegotiation neg =
        new CapturingIncomingNegotiation("neg-apply", List.of(data), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-apply", neg);

    AcceptResourcesParams accept = new AcceptResourcesParams();
    accept.negotiationId = "neg-apply";
    accept.folderMappings.put("rp-app", target.toString());
    assertTrue(rpc.acceptResources(accept).get().ok);

    assertEquals(1, prompts.size());
    PreSyncProjectInfo proj = prompts.get(0).projects.get(0);
    assertTrue(proj.conflictCount >= 1);
    assertTrue(
        proj.entries.stream()
            .anyMatch(
                e -> "src/Conflict.java".equals(e.relativePath) && "local conflict\n".equals(e.preview)));

    PreSyncResolveParams resolve = new PreSyncResolveParams();
    resolve.negotiationId = "neg-apply";
    resolve.action = "APPLY";
    resolve.resolutions =
        Map.of(
            "rp-app",
            Map.of(
                "src/Conflict.java", "PUSH",
                "src/DeletedLocally.java", "PUSH",
                "src/PullMe.java", "PULL",
                "src/KeepLocal.java", "EXCLUDE_LOCAL"));
    assertTrue(rpc.preSyncResolve(resolve).get().ok);
    assertTrue(neg.runLatch.await(5, TimeUnit.SECONDS));

    // Wait for both post-sync pushes (Conflict.java emits FolderCreatedActivity + FileActivity.CREATED)
    long deadline = System.currentTimeMillis() + 5000L;
    while (System.currentTimeMillis() < deadline) {
      boolean hasConflict =
          emitted.stream()
              .anyMatch(
                  a ->
                      a instanceof FileActivity
                          && ((FileActivity) a).getType() == FileActivity.Type.CREATED
                          && "Conflict.java".equals(((FileActivity) a).getResource().getName()));
      boolean hasDeleted =
          emitted.stream()
              .anyMatch(
                  a ->
                      a instanceof FileActivity
                          && ((FileActivity) a).getType() == FileActivity.Type.REMOVED
                          && "DeletedLocally.java"
                              .equals(((FileActivity) a).getResource().getName()));
      if (hasConflict
          && hasDeleted
          && !store.load(binding).getChecksums().containsKey("src/DeletedLocally.java")) {
        break;
      }
      Thread.sleep(20L);
    }

    PreSyncPlan plan = neg.seenPlans.get().get("rp-app");
    assertNotNull(plan);
    assertEquals(FileSyncResolution.PUSH, plan.getResolution(Paths.get("src/Conflict.java")));
    assertEquals(FileSyncResolution.PUSH, plan.getResolution(Paths.get("src/DeletedLocally.java")));
    assertEquals(FileSyncResolution.PULL, plan.getResolution(Paths.get("src/PullMe.java")));
    assertEquals(FileSyncResolution.EXCLUDE_LOCAL, plan.getResolution(Paths.get("src/KeepLocal.java")));

    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.CREATED
                        && "Conflict.java".equals(((FileActivity) a).getResource().getName())));
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.REMOVED
                        && "DeletedLocally.java".equals(((FileActivity) a).getResource().getName())));

    LocalSyncStateStore.SyncStateSnapshot after = store.load(binding);
    assertTrue(after.getChecksums().containsKey("src/Conflict.java"));
    assertFalse(after.getChecksums().containsKey("src/DeletedLocally.java"));
    rpc.shutdown();
  }

  @Test
  public void testReadOnlyDowngradesPushToPullAndEmitsNoPushActivities() throws Exception {
    ResourceNegotiationData data =
        createRemoteOffer("rp-ro", "ro", Map.of("Main.java", "remote\n"));
    Path target = tempFolder.newFolder("existing-ro").toPath();
    Files.writeString(target.resolve("Main.java"), "local\n", StandardCharsets.UTF_8);

    List<PreSyncPromptNotification> prompts = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            prompts.add(notification);
          }
        };

    List<IActivity> emitted = new ArrayList<>();
    User local = new User(new JID("alice@example.org/res"), true, false, new PreferenceStore());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    LspEditorManager em = new LspEditorManager(session, bridge);
    em.addActivityListener(emitted::add);
    EasyMock.expect(session.getID()).andReturn("sess-ro").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(null).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(false).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    LspWorkspace ws = new LspWorkspace();
    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(new LocalSyncStateStore(tempFolder.newFolder("state-ro").toPath()));

    CapturingIncomingNegotiation neg =
        new CapturingIncomingNegotiation("neg-ro", List.of(data), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-ro", neg);

    AcceptResourcesParams accept = new AcceptResourcesParams();
    accept.negotiationId = "neg-ro";
    accept.folderMappings.put("rp-ro", target.toString());
    assertTrue(rpc.acceptResources(accept).get().ok);
    assertEquals(1, prompts.size());
    assertFalse(prompts.get(0).hasWriteAccess);

    PreSyncResolveParams resolve = new PreSyncResolveParams();
    resolve.negotiationId = "neg-ro";
    resolve.action = "APPLY";
    resolve.resolutions = Map.of("rp-ro", Map.of("Main.java", "PUSH"));
    assertTrue(rpc.preSyncResolve(resolve).get().ok);
    assertTrue(neg.runLatch.await(5, TimeUnit.SECONDS));

    PreSyncPlan plan = neg.seenPlans.get().get("rp-ro");
    assertEquals(FileSyncResolution.PULL, plan.getResolution(Paths.get("Main.java")));
    assertTrue(plan.getPushPaths().isEmpty());
    assertTrue(emitted.isEmpty());
    rpc.shutdown();
  }

  @Test
  public void testCancelAndCheckoutNewFolder() throws Exception {
    // 1. CANCEL
    ResourceNegotiationData cancelData =
        createRemoteOffer("rp-cancel", "c", Map.of("a.txt", "remote\n"));
    Path cancelTarget = tempFolder.newFolder("existing-cancel").toPath();
    Files.writeString(cancelTarget.resolve("a.txt"), "local\n", StandardCharsets.UTF_8);

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-cancel").anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    LspWorkspace ws = new LspWorkspace();
    List<PreSyncPromptNotification> prompts = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            prompts.add(notification);
          }
        };
    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(new LocalSyncStateStore(tempFolder.newFolder("state-c").toPath()));

    CapturingIncomingNegotiation cancelNeg =
        new CapturingIncomingNegotiation("neg-cancel", List.of(cancelData), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-cancel", cancelNeg);

    AcceptResourcesParams cancelAccept = new AcceptResourcesParams();
    cancelAccept.negotiationId = "neg-cancel";
    cancelAccept.folderMappings.put("rp-cancel", cancelTarget.toString());
    assertTrue(rpc.acceptResources(cancelAccept).get().ok);
    assertEquals(1, prompts.size());

    PreSyncResolveParams cancelResolve = new PreSyncResolveParams();
    cancelResolve.negotiationId = "neg-cancel";
    cancelResolve.action = "CANCEL";
    assertTrue(rpc.preSyncResolve(cancelResolve).get().ok);
    assertTrue(cancelNeg.cancelCalled);
    assertNull(cancelNeg.cancelReason);
    assertEquals(NegotiationTools.CancelOption.NOTIFY_PEER, cancelNeg.cancelOption);
    assertEquals(1, cancelNeg.runLatch.getCount());

    // 2. CHECKOUT_NEW_FOLDER preserves filter and proceeds immediately on clean fresh dir
    prompts.clear();
    ResourceNegotiationData freshData =
        createRemoteOffer("rp-fresh", "f", Map.of("src/A.java", "remote\n", "skip.txt", "skip\n"));
    Path conflictDir = tempFolder.newFolder("existing-fresh").toPath();
    Files.createDirectories(conflictDir.resolve("src"));
    Files.writeString(conflictDir.resolve("src/A.java"), "local\n", StandardCharsets.UTF_8);
    Path newDir = tempFolder.getRoot().toPath().resolve("brand-new-dir");

    CapturingIncomingNegotiation freshNeg =
        new CapturingIncomingNegotiation("neg-fresh", List.of(freshData), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-fresh", freshNeg);

    AcceptResourcesParams freshAccept = new AcceptResourcesParams();
    freshAccept.negotiationId = "neg-fresh";
    freshAccept.folderMappings.put("rp-fresh", conflictDir.toString());
    freshAccept.filters =
        Collections.singletonMap(
            "rp-fresh", new SelectionFilterParams(List.of("src"), List.of("skip.txt"), true));
    assertTrue(rpc.acceptResources(freshAccept).get().ok);
    assertEquals(1, prompts.size());

    PreSyncResolveParams checkout = new PreSyncResolveParams();
    checkout.negotiationId = "neg-fresh";
    checkout.action = "CHECKOUT_NEW_FOLDER";
    checkout.newFolderMappings = Map.of("rp-fresh", newDir.toString());
    assertTrue(rpc.preSyncResolve(checkout).get().ok);
    assertTrue(freshNeg.runLatch.await(5, TimeUnit.SECONDS));
    assertEquals(1, prompts.size());

    IReferencePoint mapped = freshNeg.seenMapping.get().get("rp-fresh");
    assertNotNull(mapped);
    assertEquals(newDir.toAbsolutePath().normalize(), ((LspReferencePoint) mapped).getLocation());
    ShareSelectionFilter preserved = ShareSelectionRegistry.getFilter(mapped);
    assertNotNull(preserved);
    assertTrue(preserved.isExcludeUnlistedRootFiles());
    assertTrue(preserved.apply(Paths.get("skip.txt"), false));
    rpc.shutdown();
  }

  @Test
  public void testCanMergeAndMergePromptApply() throws Exception {
    ResourceNegotiationData data =
        createRemoteOffer(
            "rp-merge",
            "m",
            Map.of(
                "App.java", "header\nremote-line\nfooter",
                "img.bin", "bin-remote"));
    Path targetDir = tempFolder.newFolder("merge-target").toPath();
    Files.writeString(
        targetDir.resolve("App.java"), "header\nlocal-line\nfooter", StandardCharsets.UTF_8);
    Files.write(targetDir.resolve("img.bin"), new byte[] {0, 1, 2, 3});
    Files.writeString(targetDir.resolve("OnlyLocal.txt"), "local only", StandardCharsets.UTF_8);

    User local = new User(new JID("alice@example.org/res"), false, true, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();
    LspEditorManager em = new LspEditorManager(null, new LspClientBridge());
    em.addActivityListener(emitted::add);

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-merge").anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();
    EasyMock.expect(session.getConcurrentDocumentClient()).andReturn(null).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    LspWorkspace ws = new LspWorkspace();
    List<PreSyncPromptNotification> prompts = new ArrayList<>();
    List<PreSyncMergePromptNotification> mergePrompts = new ArrayList<>();
    CountDownLatch mergePromptLatch = new CountDownLatch(1);
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            prompts.add(notification);
          }

          @Override
          public void notifyPreSyncMergePrompt(PreSyncMergePromptNotification notification) {
            mergePrompts.add(notification);
            mergePromptLatch.countDown();
          }
        };

    LocalSyncStateStore store = new LocalSyncStateStore(tempFolder.newFolder("state-m").toPath());
    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(store);

    CapturingIncomingNegotiation neg =
        new CapturingIncomingNegotiation("neg-merge", List.of(data), sm, session, ws);
    rpc.putIncomingResourceNegotiation("neg-merge", neg);

    AcceptResourcesParams accept = new AcceptResourcesParams();
    accept.negotiationId = "neg-merge";
    accept.folderMappings.put("rp-merge", targetDir.toString());
    // Explicit non-empty filter so acceptResources does not fall back to default excludeUnlistedRootFiles=true
    accept.filters =
        Collections.singletonMap(
            "rp-merge",
            new SelectionFilterParams(
                List.of("App.java", "img.bin", "OnlyLocal.txt"), Collections.emptyList(), false));
    assertTrue(rpc.acceptResources(accept).get().ok);
    assertEquals(1, prompts.size());

    Map<String, PreSyncEntryInfo> byPath = new HashMap<>();
    for (PreSyncEntryInfo e : prompts.get(0).projects.get(0).entries) {
      byPath.put(e.relativePath, e);
    }
    assertTrue(byPath.get("App.java").canMerge);
    assertFalse(byPath.get("img.bin").canMerge);
    assertFalse(byPath.get("OnlyLocal.txt").canMerge);

    LspReferencePoint rp = ws.registerReferencePoint(null, targetDir);
    em.openLocalDocument(rp.getFile("App.java"), "header\nlocal-line\nfooter", "LF");
    neg.pendingMergeItems =
        List.of(
            new PreSyncMergeItem(
                "rp-merge",
                rp,
                targetDir,
                Paths.get("App.java"),
                "header\nlocal-line\nfooter".getBytes(StandardCharsets.UTF_8),
                "header\nremote-line\nfooter".getBytes(StandardCharsets.UTF_8)));

    PreSyncResolveParams resolve = new PreSyncResolveParams();
    resolve.negotiationId = "neg-merge";
    resolve.action = "APPLY";
    resolve.resolutions = Map.of("rp-merge", Map.of("App.java", "MERGE"));
    assertTrue(rpc.preSyncResolve(resolve).get().ok);
    assertTrue(neg.runLatch.await(5, TimeUnit.SECONDS));
    assertTrue(mergePromptLatch.await(5, TimeUnit.SECONDS));

    PreSyncPlan plan = neg.seenPlans.get().get("rp-merge");
    assertEquals(FileSyncResolution.MERGE, plan.getResolution(Paths.get("App.java")));
    assertTrue(plan.getMergePaths().contains(Paths.get("App.java")));

    assertEquals(1, mergePrompts.size());
    PreSyncMergePromptNotification mp = mergePrompts.get(0);
    assertNotNull(mp.mergeSessionId);
    assertEquals("host@example.org", mp.peerJid);
    assertEquals(1, mp.items.size());
    PreSyncMergeItemInfo itemInfo = mp.items.get(0);
    assertEquals("App.java", itemInfo.relativePath);
    assertEquals("header\nlocal-line\nfooter", itemInfo.localText);
    assertEquals("header\nremote-line\nfooter", itemInfo.remoteText);
    assertEquals("header\nremote-line\nfooter", itemInfo.mergedText);
    assertTrue(
        itemInfo.hunks.stream()
            .anyMatch(h -> "DIFF".equals(h.type) && "REMOTE".equals(h.defaultChoice)));

    String finalMerged = "header\nlocal-line\nremote-line\nfooter";
    PreSyncMergeApplyParams apply = new PreSyncMergeApplyParams();
    apply.mergeSessionId = mp.mergeSessionId;
    apply.referencePointId = "rp-merge";
    apply.relativePath = "App.java";
    apply.action = "APPLY";
    apply.mergedContent = finalMerged;
    assertTrue(rpc.preSyncMergeApply(apply).get().ok);

    assertEquals(finalMerged, Files.readString(targetDir.resolve("App.java"), StandardCharsets.UTF_8));
    assertEquals(finalMerged, em.getContent(rp.getFile("App.java")));
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.CREATED
                        && "App.java".equals(((FileActivity) a).getResource().getName())
                        && finalMerged.equals(
                            new String(((FileActivity) a).getContent(), StandardCharsets.UTF_8))));
    LocalSyncStateStore.SyncStateSnapshot snap =
        store.load(new LocalSyncStateStore.Binding("host@example.org", "rp-merge", targetDir));
    assertEquals(
        SyncChecksumUtil.compute(finalMerged.getBytes(StandardCharsets.UTF_8)).getLfChecksum(),
        snap.getChecksums().get("App.java").getLf());

    // Session cleared once last item resolved
    assertFalse(rpc.preSyncMergeApply(apply).get().ok);
    rpc.shutdown();
  }

  @Test
  public void testMergeCancelSavesUnsyncedBackupAndReadOnlyDowngradesMerge() throws Exception {
    // 1. CANCEL keeps remote file on disk and writes unsynced .backup + .sarosignore
    ResourceNegotiationData cancelData =
        createRemoteOffer("rp-mc", "mc", Map.of("Note.txt", "remote-v1"));
    Path targetDir = tempFolder.newFolder("merge-cancel-target").toPath();
    Files.writeString(targetDir.resolve("Note.txt"), "local-original", StandardCharsets.UTF_8);

    User local = new User(new JID("alice@example.org/res"), false, true, new PreferenceStore());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-mc").anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    LspWorkspace ws = new LspWorkspace();
    List<PreSyncMergePromptNotification> mergePrompts = new ArrayList<>();
    CountDownLatch mergeLatch = new CountDownLatch(1);
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncMergePrompt(PreSyncMergePromptNotification notification) {
            mergePrompts.add(notification);
            mergeLatch.countDown();
          }
        };
    LocalSyncStateStore store = new LocalSyncStateStore(tempFolder.newFolder("state-mc").toPath());
    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);
    rpc.setSyncStateStore(store);

    LspReferencePoint rp = ws.registerReferencePoint(null, targetDir);
    CapturingIncomingNegotiation neg =
        new CapturingIncomingNegotiation("neg-mc", List.of(cancelData), sm, session, ws) {
          @Override
          public ResourceNegotiation.Status run(
              Map<String, IReferencePoint> referencePointMapping, IProgressMonitor monitor) {
            try {
              Files.writeString(
                  targetDir.resolve("Note.txt"), "remote-v1", StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
              throw new java.io.UncheckedIOException(e);
            }
            return super.run(referencePointMapping, monitor);
          }
        };
    neg.pendingMergeItems =
        List.of(
            new PreSyncMergeItem(
                "rp-mc",
                rp,
                targetDir,
                Paths.get("Note.txt"),
                "local-original".getBytes(StandardCharsets.UTF_8),
                "remote-v1".getBytes(StandardCharsets.UTF_8)));
    rpc.putIncomingResourceNegotiation("neg-mc", neg);

    AcceptResourcesParams accept = new AcceptResourcesParams();
    accept.negotiationId = "neg-mc";
    accept.folderMappings.put("rp-mc", targetDir.toString());
    assertTrue(rpc.acceptResources(accept).get().ok);

    PreSyncResolveParams resolve = new PreSyncResolveParams();
    resolve.negotiationId = "neg-mc";
    resolve.action = "APPLY";
    resolve.resolutions = Map.of("rp-mc", Map.of("Note.txt", "MERGE"));
    assertTrue(rpc.preSyncResolve(resolve).get().ok);
    assertTrue(mergeLatch.await(5, TimeUnit.SECONDS));

    PreSyncMergeApplyParams cancel = new PreSyncMergeApplyParams();
    cancel.mergeSessionId = mergePrompts.get(0).mergeSessionId;
    cancel.referencePointId = "rp-mc";
    cancel.relativePath = "Note.txt";
    cancel.action = "CANCEL";
    assertTrue(rpc.preSyncMergeApply(cancel).get().ok);

    assertEquals("remote-v1", Files.readString(targetDir.resolve("Note.txt"), StandardCharsets.UTF_8));
    Path backup = targetDir.resolve("Note.txt.backup");
    assertTrue(Files.exists(backup));
    assertEquals("local-original", Files.readString(backup, StandardCharsets.UTF_8));
    assertTrue(rp.getFile("Note.txt.backup").isIgnored());
    ShareSelectionFilter persisted = ShareSelectionFilter.load(targetDir);
    assertNotNull(persisted);
    assertTrue(persisted.apply(Paths.get("Note.txt.backup"), false));
    LocalSyncStateStore.SyncStateSnapshot snap =
        store.load(new LocalSyncStateStore.Binding("host@example.org", "rp-mc", targetDir));
    assertEquals(
        SyncChecksumUtil.compute("remote-v1".getBytes(StandardCharsets.UTF_8)).getLfChecksum(),
        snap.getChecksums().get("Note.txt").getLf());
    rpc.shutdown();

    // 2. Read-only user: canMerge=false and MERGE is downgraded to PULL
    ResourceNegotiationData roData =
        createRemoteOffer("rp-ro-m", "rom", Map.of("Main.java", "remote\n"));
    Path roDir = tempFolder.newFolder("ro-merge").toPath();
    Files.writeString(roDir.resolve("Main.java"), "local\n", StandardCharsets.UTF_8);

    ISarosSession roSession = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(roSession.getID()).andReturn("sess-ro-m").anyTimes();
    EasyMock.expect(roSession.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(roSession.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(roSession.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(roSession.hasWriteAccess()).andReturn(false).anyTimes();
    EasyMock.expect(roSession.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(roSession.getRemoteUsers()).andReturn(Collections.emptyList()).anyTimes();
    EasyMock.expect(roSession.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(roSession.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(roSession.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    ISarosSessionManager roSm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(roSm.getSession()).andReturn(roSession).anyTimes();
    EasyMock.replay(roSession, roSm);

    List<PreSyncPromptNotification> roPrompts = new ArrayList<>();
    LspClientBridge roBridge =
        new LspClientBridge() {
          @Override
          public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
            roPrompts.add(notification);
          }
        };
    LspWorkspace roWs = new LspWorkspace();
    SarosRpcService roRpc = new SarosRpcService(roBridge, null, roWs, null);
    roRpc.setSessionManager(roSm);
    roRpc.setSyncStateStore(new LocalSyncStateStore(tempFolder.newFolder("state-ro-m").toPath()));

    CapturingIncomingNegotiation roNeg =
        new CapturingIncomingNegotiation("neg-ro-m", List.of(roData), roSm, roSession, roWs);
    roRpc.putIncomingResourceNegotiation("neg-ro-m", roNeg);

    AcceptResourcesParams roAccept = new AcceptResourcesParams();
    roAccept.negotiationId = "neg-ro-m";
    roAccept.folderMappings.put("rp-ro-m", roDir.toString());
    assertTrue(roRpc.acceptResources(roAccept).get().ok);
    assertFalse(roPrompts.get(0).projects.get(0).entries.get(0).canMerge);

    PreSyncResolveParams roResolve = new PreSyncResolveParams();
    roResolve.negotiationId = "neg-ro-m";
    roResolve.action = "APPLY";
    roResolve.resolutions = Map.of("rp-ro-m", Map.of("Main.java", "MERGE"));
    assertTrue(roRpc.preSyncResolve(roResolve).get().ok);
    assertTrue(roNeg.runLatch.await(5, TimeUnit.SECONDS));

    PreSyncPlan roPlan = roNeg.seenPlans.get().get("rp-ro-m");
    assertEquals(FileSyncResolution.PULL, roPlan.getResolution(Paths.get("Main.java")));
    assertTrue(roPlan.getMergePaths().isEmpty());
    roRpc.shutdown();
  }
}
