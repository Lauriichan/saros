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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.activities.FileActivity;
import saros.activities.ShareSelectionActivity;
import saros.concurrent.watchdog.ConsistencyWatchdogClient;
import saros.filesystem.IFile;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.protocol.SarosProtocol.OverwritePromptParams;
import saros.lsp.protocol.SarosProtocol.OverwritePromptResponse;
import saros.lsp.protocol.SarosProtocol.RemoteEditNotification;
import saros.lsp.protocol.SarosProtocol.RemoteEditorActivityNotification;
import saros.lsp.session.LspActivityExecutor;
import saros.lsp.session.LspClientBridge;
import saros.net.xmpp.JID;
import saros.preferences.PreferenceStore;
import saros.session.IActivityConsumer;
import saros.session.ISarosSession;
import saros.session.ShareSelectionManager;
import saros.session.User;

public class LspActivityExecutorTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testRemoteIncludeOverwritePromptBackupAndOk() throws Exception {
    Path root = tempFolder.newFolder("overwrite-rp").toPath();
    Path target = root.resolve("Note.txt");
    Files.writeString(target, "local original", StandardCharsets.UTF_8);

    LspReferencePoint rp = new LspReferencePoint("demo", root);
    ShareSelectionFilter initial =
        new ShareSelectionFilter(
            Collections.emptySet(), Collections.singleton(Paths.get("Note.txt")), false);
    ShareSelectionRegistry.setFilter(rp, initial);
    ShareSelectionFilter.save(root, initial);
    IFile lspFile = rp.getFile("Note.txt");

    User local = new User(new JID("alice@example.org/res"), false, true, new PreferenceStore());
    User remote = new User(new JID("bob@example.org/Saros"), true, false, new PreferenceStore());
    remote.setPermission(User.Permission.WRITE_ACCESS);

    AtomicReference<String> nextAction = new AtomicReference<>("backup");
    List<OverwritePromptParams> prompts = new ArrayList<>();
    List<RemoteEditNotification> remoteEdits = new ArrayList<>();
    List<RemoteEditorActivityNotification> editorEvents = new ArrayList<>();
    List<String> infoMessages = new ArrayList<>();
    AtomicInteger treeRefreshes = new AtomicInteger(0);

    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public CompletableFuture<OverwritePromptResponse> promptOverwrite(
              OverwritePromptParams params) {
            prompts.add(params);
            return CompletableFuture.completedFuture(new OverwritePromptResponse(nextAction.get()));
          }

          @Override
          public void notifyRemoteEdit(RemoteEditNotification notification) {
            remoteEdits.add(notification);
          }

          @Override
          public void notifyRemoteEditorActivity(RemoteEditorActivityNotification notification) {
            editorEvents.add(notification);
          }

          @Override
          public void showMessage(org.eclipse.lsp4j.MessageType type, String message) {
            infoMessages.add(type + ":" + message);
          }
        };

    List<IActivityConsumer> consumers = new ArrayList<>();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local, remote)).anyTimes();
    EasyMock.expect(session.getConcurrentDocumentClient()).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(ConsistencyWatchdogClient.class))
        .andReturn(null)
        .anyTimes();
    session.addActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.removeActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.addListener(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.removeListener(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.addActivityConsumer(EasyMock.anyObject(IActivityConsumer.class), EasyMock.anyObject());
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              consumers.add((IActivityConsumer) EasyMock.getCurrentArguments()[0]);
              return null;
            })
        .anyTimes();
    session.removeActivityConsumer(EasyMock.anyObject(IActivityConsumer.class));
    EasyMock.expectLastCall().anyTimes();

    ShareSelectionManager ssm = new ShareSelectionManager(session, null, null);
    EasyMock.expect(session.getComponent(ShareSelectionManager.class)).andReturn(ssm).anyTimes();
    EasyMock.replay(session);

    LspEditorManager em = new LspEditorManager(session, bridge);
    em.setOnResourceTreeChanged(treeRefreshes::incrementAndGet);
    LspActivityExecutor executor = new LspActivityExecutor(session, em);

    ssm.start();
    executor.start();
    IActivityConsumer ssmConsumer = consumers.get(0);

    // 1. "backup": prompts overwrite, writes unsynced Note.txt.backup, overwrites file & open buffer
    em.openLocalDocument(lspFile, "local original", "LF");
    ssmConsumer.exec(
        new ShareSelectionActivity(remote, lspFile, ShareSelectionActivity.Action.INCLUDE));
    assertFalse(lspFile.isIgnored());
    assertTrue(
        editorEvents.stream()
            .anyMatch(e -> "INCLUDED".equals(e.action) && target.toUri().toString().equals(e.uri)));

    executor.receive(
        new FileActivity(
            remote,
            FileActivity.Type.CREATED,
            FileActivity.Purpose.ACTIVITY,
            lspFile,
            null,
            "remote v1".getBytes(StandardCharsets.UTF_8),
            "UTF-8"));

    assertEquals(1, prompts.size());
    assertEquals("bob@example.org", prompts.get(0).senderJid);
    assertEquals("demo", prompts.get(0).projectName);
    assertEquals("Note.txt", prompts.get(0).relativePath);
    assertEquals(target.toUri().toString(), prompts.get(0).uri);

    Path backupFile = root.resolve("Note.txt.backup");
    assertTrue(Files.exists(backupFile));
    assertEquals("local original", Files.readString(backupFile, StandardCharsets.UTF_8));
    assertTrue(rp.getFile("Note.txt.backup").isIgnored());
    assertTrue(em.isRemoteFsEcho(backupFile, LspEditorManager.FsEchoKind.CREATE));
    assertEquals("remote v1", Files.readString(target, StandardCharsets.UTF_8));
    assertEquals("remote v1", em.getContent(lspFile));
    assertEquals(1, remoteEdits.size());
    assertEquals("remote v1", remoteEdits.get(0).text);
    assertFalse(infoMessages.isEmpty());

    // 2. "ok": overwrites file with NO additional backup created
    nextAction.set("ok");
    ssmConsumer.exec(
        new ShareSelectionActivity(remote, lspFile, ShareSelectionActivity.Action.INCLUDE));
    executor.receive(
        new FileActivity(
            remote,
            FileActivity.Type.CREATED,
            FileActivity.Purpose.ACTIVITY,
            lspFile,
            null,
            "remote v2".getBytes(StandardCharsets.UTF_8),
            "UTF-8"));

    assertEquals(2, prompts.size());
    assertEquals("remote v2", Files.readString(target, StandardCharsets.UTF_8));
    assertFalse(Files.exists(root.resolve("Note.txt.backup.1")));

    // 3. Remote EXCLUDE: detaches buffer & active tracking, emits EXCLUDED, keeps file on disk
    editorEvents.clear();
    em.activateLocalDocument(lspFile);
    assertNotNull(em.getActiveFileForUser("alice@example.org"));
    ssmConsumer.exec(
        new ShareSelectionActivity(remote, lspFile, ShareSelectionActivity.Action.EXCLUDE));

    assertTrue(Files.exists(target));
    assertTrue(lspFile.isIgnored());
    assertFalse(em.getOpenEditors().contains(lspFile));
    assertNull(em.getActiveFileForUser("alice@example.org"));
    assertTrue(
        editorEvents.stream()
            .anyMatch(e -> "EXCLUDED".equals(e.action) && target.toUri().toString().equals(e.uri)));

    executor.stop();
    ssm.stop();
  }

  @Test
  public void testConstructorInjectedShareSelectionManagerPersistsIncludeAndTypedFsEcho()
      throws Exception {
    Path root = tempFolder.newFolder("ssm-starting-rp").toPath();
    Files.writeString(root.resolve("Shared.java"), "class Shared {}\n", StandardCharsets.UTF_8);
    Path target = root.resolve("Extra.txt");

    LspReferencePoint rp = new LspReferencePoint("demo", root);
    ShareSelectionFilter initial =
        new ShareSelectionFilter(Collections.emptySet(), Collections.emptySet(), true);
    ShareSelectionRegistry.setFilter(rp, initial);
    ShareSelectionFilter.save(root, initial);
    IFile extraFile = rp.getFile("Extra.txt");
    assertTrue(extraFile.isIgnored());

    User local = new User(new JID("alice@example.org/res"), false, true, new PreferenceStore());
    User remote = new User(new JID("bob@example.org/Saros"), true, false, new PreferenceStore());
    remote.setPermission(User.Permission.WRITE_ACCESS);

    List<IActivityConsumer> consumers = new ArrayList<>();
    List<saros.activities.IActivity> emitted = new ArrayList<>();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local, remote)).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.expect(session.getConcurrentDocumentClient()).andReturn(null).anyTimes();
    // Simulate SarosSession.starting == true where getComponent(ShareSelectionManager) returns null
    EasyMock.expect(session.getComponent(ShareSelectionManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(ConsistencyWatchdogClient.class))
        .andReturn(null)
        .anyTimes();
    session.addActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.removeActivityProducer(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.addListener(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.removeListener(EasyMock.anyObject());
    EasyMock.expectLastCall().anyTimes();
    session.addActivityConsumer(EasyMock.anyObject(IActivityConsumer.class), EasyMock.anyObject());
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              consumers.add((IActivityConsumer) EasyMock.getCurrentArguments()[0]);
              return null;
            })
        .anyTimes();
    session.removeActivityConsumer(EasyMock.anyObject(IActivityConsumer.class));
    EasyMock.expectLastCall().anyTimes();

    LspEditorManager em = new LspEditorManager(session, new LspClientBridge());
    em.addActivityListener(emitted::add);
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();

    saros.session.ISarosSessionManager sm =
        EasyMock.createMock(saros.session.ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    ShareSelectionManager ssm = new ShareSelectionManager(session, null, null);
    LspActivityExecutor executor = new LspActivityExecutor(session, em, ssm);

    ssm.start();
    executor.start();
    IActivityConsumer ssmConsumer = consumers.get(0);

    // Remote INCLUDE + CREATED persists include:Extra.txt even when session.getComponent returned null
    ssmConsumer.exec(
        new ShareSelectionActivity(remote, extraFile, ShareSelectionActivity.Action.INCLUDE));
    executor.receive(
        new FileActivity(
            remote,
            FileActivity.Type.CREATED,
            FileActivity.Purpose.ACTIVITY,
            extraFile,
            null,
            "hello remote\n".getBytes(StandardCharsets.UTF_8),
            "UTF-8"));

    assertTrue(Files.exists(target));
    rp.reloadShareSelectionFilter();
    assertFalse(extraFile.isIgnored());
    String sarosIgnore =
        Files.readString(root.resolve(ShareSelectionFilter.CONFIG_FILE_NAME), StandardCharsets.UTF_8);
    assertTrue(
        "Expected .sarosignore to persist include:Extra.txt, got: " + sarosIgnore,
        sarosIgnore.contains("include:Extra.txt"));

    // Typed FsEchoKind: CREATE echo from remote CREATE must NOT swallow an immediate local delete
    assertTrue(em.isRemoteFsEcho(target, LspEditorManager.FsEchoKind.CREATE));
    assertFalse(em.isRemoteFsEcho(target, LspEditorManager.FsEchoKind.DELETE));

    saros.lsp.service.SarosRpcService rpc =
        new saros.lsp.service.SarosRpcService(new LspClientBridge(), null, null, null);
    rpc.setSessionManager(sm);
    emitted.clear();
    Files.delete(target);
    assertTrue(
        rpc.filesDeleted(
                new saros.lsp.protocol.SarosProtocol.FilesUriListParams(
                    List.of(target.toUri().toString())))
            .get()
            .ok);
    assertTrue(
        "Expected FileActivity.REMOVED after remote CREATE",
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.REMOVED
                        && "Extra.txt".equals(((FileActivity) a).getResource().getName())));

    rpc.shutdown();
    executor.stop();
    ssm.stop();
  }
}
