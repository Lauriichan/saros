package saros.lsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.activities.EditorActivity;
import saros.activities.FileActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.IActivity;
import saros.activities.TextSelectionActivity;
import saros.activities.ViewportActivity;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.ShareSelectionFilter;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.protocol.SarosProtocol.EditorUriParams;
import saros.lsp.protocol.SarosProtocol.EmptyParams;
import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.Range;
import saros.lsp.protocol.SarosProtocol.RemoteEditorActivityNotification;
import saros.lsp.protocol.SarosProtocol.SessionInfo;
import saros.lsp.service.SarosRpcService;
import saros.lsp.session.LspActivityExecutor;
import saros.lsp.session.LspClientBridge;
import saros.net.xmpp.JID;
import saros.preferences.PreferenceStore;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionListener;
import saros.session.User;

public class LspEditorManagerTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testEditorActivateSharedAndNonSharedEmitsActivities() throws Exception {
    Path root = tempFolder.newFolder("activate-rp").toPath();
    Path sharedFile = root.resolve("Shared.java");
    Path ignoredFile = root.resolve("ignored.log");
    Path outsideDir = tempFolder.newFolder("outside").toPath();
    Path outsideFile = outsideDir.resolve("Other.java");
    Files.writeString(sharedFile, "class Shared {}\n", StandardCharsets.UTF_8);
    Files.writeString(ignoredFile, "log\n", StandardCharsets.UTF_8);
    Files.writeString(outsideFile, "class Other {}\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
    ShareSelectionFilter.save(root, ShareSelectionFilter.empty());

    LspReferencePoint rp = new LspReferencePoint("proj", root);
    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();

    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    em.addActivityListener(emitted::add);

    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);

    // 1. Shared file -> EditorActivity(ACTIVATED, sharedFile)
    rpc.editorActivate(new EditorUriParams(sharedFile.toUri().toString())).get();
    assertEquals(1, emitted.size());
    assertTrue(emitted.get(0) instanceof EditorActivity);
    EditorActivity sharedAct = (EditorActivity) emitted.get(0);
    assertEquals(EditorActivity.Type.ACTIVATED, sharedAct.getType());
    assertNotNull(sharedAct.getResource());
    assertEquals("Shared.java", sharedAct.getResource().getName());

    // 2. Ignored, outside, and empty URIs -> EditorActivity(ACTIVATED, null)
    for (String uri :
        List.of(
            ignoredFile.toUri().toString(),
            outsideFile.toUri().toString(),
            "",
            "untitled:Untitled-1")) {
      emitted.clear();
      rpc.editorActivate(new EditorUriParams(uri)).get();
      assertEquals("Expected ACTIVATED(null) for " + uri, 1, emitted.size());
      EditorActivity act = (EditorActivity) emitted.get(0);
      assertEquals(EditorActivity.Type.ACTIVATED, act.getType());
      assertNull("Expected null resource for " + uri, act.getResource());
    }
    rpc.shutdown();
  }

  @Test
  public void testSelectionBeforeActivateEmitsActivatedFirst() throws Exception {
    Path root = tempFolder.newFolder("sel-rp").toPath();
    Path filePath = root.resolve("App.java");
    Files.writeString(filePath, "line0\nline1\n", StandardCharsets.UTF_8);
    LspReferencePoint rp = new LspReferencePoint("sel", root);
    IFile file = rp.getFile("App.java");

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.replay(session);

    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    em.addActivityListener(emitted::add);

    em.handleLocalSelection(file, new Range(new Position(1, 0), new Position(1, 3)));
    assertEquals(2, emitted.size());
    assertTrue(emitted.get(0) instanceof EditorActivity);
    assertEquals(EditorActivity.Type.ACTIVATED, ((EditorActivity) emitted.get(0)).getType());
    assertEquals(file, ((EditorActivity) emitted.get(0)).getResource());
    assertTrue(emitted.get(1) instanceof TextSelectionActivity);
    assertEquals(file, ((TextSelectionActivity) emitted.get(1)).getResource());
  }

  @Test
  public void testUserFinishedResourceNegotiationRebroadcastsAwareness() throws Exception {
    Path root = tempFolder.newFolder("aware-rp").toPath();
    Path filePath = root.resolve("Main.java");
    Files.writeString(filePath, "a\nb\nc\n", StandardCharsets.UTF_8);
    LspReferencePoint rp = new LspReferencePoint("aware", root);
    IFile file = rp.getFile("Main.java");

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    User peer = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();
    AtomicReference<ISessionListener> listenerRef = new AtomicReference<>();

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    session.addActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().once();
    session.addListener(EasyMock.anyObject(ISessionListener.class));
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              listenerRef.set((ISessionListener) EasyMock.getCurrentArguments()[0]);
              return null;
            });
    session.removeListener(EasyMock.anyObject(ISessionListener.class));
    EasyMock.expectLastCall().once();
    session.removeActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().once();
    EasyMock.replay(session);

    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    em.addActivityListener(emitted::add);

    em.start();
    assertNotNull(listenerRef.get());
    em.openLocalDocument(file, "a\nb\nc\n", "LF");
    em.handleLocalViewport(file, 0, 2);
    em.handleLocalSelection(file, new Range(new Position(1, 0), new Position(1, 1)));

    // Shared active file re-broadcast
    emitted.clear();
    listenerRef.get().userFinishedResourceNegotiation(peer);
    assertEquals(4, emitted.size());
    assertTrue(emitted.get(0) instanceof EditorActivity);
    assertEquals(file, ((EditorActivity) emitted.get(0)).getResource());
    assertTrue(emitted.get(1) instanceof ViewportActivity);
    assertTrue(emitted.get(2) instanceof TextSelectionActivity);
    assertTrue(emitted.get(3) instanceof EditorActivity);
    assertEquals(file, ((EditorActivity) emitted.get(3)).getResource());

    // Non-shared active file (null) re-broadcast
    em.activateLocalDocument(null);
    emitted.clear();
    listenerRef.get().userFinishedResourceNegotiation(peer);
    assertEquals(4, emitted.size());
    assertTrue(emitted.get(3) instanceof EditorActivity);
    assertNull(((EditorActivity) emitted.get(3)).getResource());

    em.stop();
    EasyMock.verify(session);
  }

  @Test
  public void testBuildSessionInfoMarksRemoteWithNoActiveSharedEditorAsNonShared()
      throws Exception {
    Path root = tempFolder.newFolder("nonshared-rp").toPath();
    LspReferencePoint rp = new LspReferencePoint("ns", root);

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    User remote = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-ns").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local, remote)).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.expect(session.getReferencePointId(rp)).andReturn("rp-ns").anyTimes();
    EasyMock.expect(session.getComponent(UserEditorStateManager.class)).andReturn(null).anyTimes();
    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);

    SessionInfo info = rpc.getSession(new EmptyParams()).get();
    assertEquals(2, info.participants.size());
    assertFalse(info.participants.get(0).hasNonSharedFileOpen);
    assertNull(info.participants.get(1).activeFile);
    assertTrue(info.participants.get(1).hasNonSharedFileOpen);
    rpc.shutdown();
  }

  @Test
  public void testOpenLocalDocumentAndViewportDoNotHijackActiveFile() throws Exception {
    Path root = tempFolder.newFolder("bg-open-rp").toPath();
    Path activePath = root.resolve("Active.java");
    Path bgPath = root.resolve("Background.java");
    Files.writeString(activePath, "class Active {}\n", StandardCharsets.UTF_8);
    Files.writeString(bgPath, "class Background {}\n", StandardCharsets.UTF_8);
    LspReferencePoint rp = new LspReferencePoint("bg", root);
    IFile activeFile = rp.getFile("Active.java");
    IFile bgFile = rp.getFile("Background.java");

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();
    java.util.concurrent.atomic.AtomicInteger stateChanges =
        new java.util.concurrent.atomic.AtomicInteger(0);
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.replay(session);

    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    em.addActivityListener(emitted::add);
    em.setOnRemoteEditorStateChanged(stateChanges::incrementAndGet);

    // Explicitly activating Active.java updates active file, emits ACTIVATED, and notifies state
    em.openLocalDocument(activeFile, "class Active {}\n", "LF");
    assertTrue("openLocalDocument must not emit ACTIVATED", emitted.isEmpty());
    assertNull(em.getActiveFileForUser("alice@example.org"));
    assertEquals(0, stateChanges.get());

    em.activateLocalDocument(activeFile);
    assertEquals(1, emitted.size());
    assertEquals(activeFile, ((EditorActivity) emitted.get(0)).getResource());
    assertEquals(activePath.toUri().toString(), em.getActiveFileForUser("alice@example.org"));
    assertEquals(1, stateChanges.get());

    // Background openLocalDocument and viewport scroll must NOT hijack Active.java
    emitted.clear();
    em.openLocalDocument(bgFile, "class Background {}\n", "LF");
    em.handleLocalViewport(bgFile, 0, 1);
    assertEquals(activePath.toUri().toString(), em.getActiveFileForUser("alice@example.org"));
    assertEquals(1, stateChanges.get());
    assertEquals(1, emitted.size());
    assertTrue(emitted.get(0) instanceof ViewportActivity);
    assertEquals(bgFile, ((ViewportActivity) emitted.get(0)).getResource());
  }

  @Test
  public void testActivityExecutorRemoteFileRemovedAndFolderDeletedNotifyAndRefresh()
      throws Exception {
    Path root = tempFolder.newFolder("delete-sync-rp").toPath();
    Path singleFile = root.resolve("Gone.java");
    Path subDir = root.resolve("pkg");
    Path nestedFile = subDir.resolve("Inside.java");
    Files.createDirectories(subDir);
    Files.writeString(singleFile, "class Gone {}\n", StandardCharsets.UTF_8);
    Files.writeString(nestedFile, "class Inside {}\n", StandardCharsets.UTF_8);

    LspReferencePoint rp = new LspReferencePoint("del", root);
    IFile lspSingle = rp.getFile("Gone.java");
    IFolder lspSubDir = rp.getFolder("pkg");
    IFile lspNested = rp.getFile("pkg/Inside.java");

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    User remote = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());
    List<RemoteEditorActivityNotification> events = new ArrayList<>();
    java.util.concurrent.atomic.AtomicInteger treeRefreshes =
        new java.util.concurrent.atomic.AtomicInteger(0);
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyRemoteEditorActivity(RemoteEditorActivityNotification notification) {
            events.add(notification);
          }
        };

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.replay(session);

    LspEditorManager em = new LspEditorManager(session, bridge);
    em.setOnResourceTreeChanged(treeRefreshes::incrementAndGet);
    LspActivityExecutor executor = new LspActivityExecutor(session, em);

    // 1. FileActivity.REMOVED notifies DELETED, clears open buffer & active tracking, deletes file, refreshes tree
    em.openLocalDocument(lspSingle, "class Gone {}\n", "LF");
    em.activateLocalDocument(lspSingle);
    assertTrue(em.getOpenEditors().contains(lspSingle));

    executor.receive(
        new FileActivity(
            remote, FileActivity.Type.REMOVED, FileActivity.Purpose.ACTIVITY, lspSingle, null, null, null));

    assertFalse(Files.exists(singleFile));
    assertFalse(em.getOpenEditors().contains(lspSingle));
    assertNull(em.getActiveFileForUser("alice@example.org"));
    assertEquals(1, treeRefreshes.get());
    assertTrue(
        events.stream()
            .anyMatch(e -> "DELETED".equals(e.action) && singleFile.toUri().toString().equals(e.uri)));

    // 2. FolderDeletedActivity notifies DELETED for open child + FOLDER_DELETED for folder, deletes recursively, refreshes tree
    events.clear();
    String expectedFolderUri = subDir.toUri().toString();
    em.openLocalDocument(lspNested, "class Inside {}\n", "LF");
    executor.receive(new FolderDeletedActivity(remote, lspSubDir));

    assertFalse(Files.exists(subDir));
    assertFalse(Files.exists(nestedFile));
    assertFalse(em.getOpenEditors().contains(lspNested));
    assertEquals(2, treeRefreshes.get());
    assertTrue(
        events.stream()
            .anyMatch(e -> "DELETED".equals(e.action) && nestedFile.toUri().toString().equals(e.uri)));
    assertTrue(
        events.stream()
            .anyMatch(
                e -> "FOLDER_DELETED".equals(e.action) && expectedFolderUri.equals(e.uri)));
  }
}
