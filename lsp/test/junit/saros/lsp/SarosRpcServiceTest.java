package saros.lsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.easymock.EasyMock;
import org.eclipse.lsp4j.MessageType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.account.XMPPAccountStore;
import saros.activities.EditorActivity;
import saros.activities.FileActivity;
import saros.activities.FolderCreatedActivity;
import saros.activities.IActivity;
import saros.activities.ShareSelectionActivity;
import saros.activities.TextEditActivity;
import saros.activities.TextSelectionActivity;
import saros.communication.InfoManager;
import saros.editor.text.TextPosition;
import saros.editor.text.TextSelection;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.filesystem.checksum.NullChecksumCache;
import saros.lsp.chat.LspChatManager;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.filesystem.ShareTreeBuilder;
import saros.lsp.preferences.LspPreferenceStore;
import saros.lsp.preferences.LspPreferences;
import saros.lsp.protocol.SarosProtocol.AcceptResourcesParams;
import saros.lsp.protocol.SarosProtocol.AccountKeyParams;
import saros.lsp.protocol.SarosProtocol.AccountListResponse;
import saros.lsp.protocol.SarosProtocol.AddAccountV2Params;
import saros.lsp.protocol.SarosProtocol.AddFolderParams;
import saros.lsp.protocol.SarosProtocol.ChangePermissionParams;
import saros.lsp.protocol.SarosProtocol.ChatHistoryResponse;
import saros.lsp.protocol.SarosProtocol.ChatMessageInfo;
import saros.lsp.protocol.SarosProtocol.ChatSendParams;
import saros.lsp.protocol.SarosProtocol.ChatThreadParams;
import saros.lsp.protocol.SarosProtocol.ColorChangedNotification;
import saros.lsp.protocol.SarosProtocol.ContactJidParams;
import saros.lsp.protocol.SarosProtocol.ContactNicknameParams;
import saros.lsp.protocol.SarosProtocol.EditAccountParams;
import saros.lsp.protocol.SarosProtocol.EditorEditParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenResponse;
import saros.lsp.protocol.SarosProtocol.EditorUriParams;
import saros.lsp.protocol.SarosProtocol.EmptyParams;
import saros.lsp.protocol.SarosProtocol.FileRenameEntry;
import saros.lsp.protocol.SarosProtocol.FilesRenamedParams;
import saros.lsp.protocol.SarosProtocol.FilesUriListParams;
import saros.lsp.protocol.SarosProtocol.FollowParams;
import saros.lsp.protocol.SarosProtocol.FollowResponse;
import saros.lsp.protocol.SarosProtocol.JumpToUserResponse;
import saros.lsp.protocol.SarosProtocol.NegotiationIdParams;
import saros.lsp.protocol.SarosProtocol.OkResponse;
import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.PreferencesInfo;
import saros.lsp.protocol.SarosProtocol.Range;
import saros.lsp.protocol.SarosProtocol.RemoteEditNotification;
import saros.lsp.protocol.SarosProtocol.RemoteEditorActivityNotification;
import saros.lsp.protocol.SarosProtocol.RemoteSelectionNotification;
import saros.lsp.protocol.SarosProtocol.RemoteViewportNotification;
import saros.lsp.protocol.SarosProtocol.ResourceStatesResponse;
import saros.lsp.protocol.SarosProtocol.RespondFileTransferParams;
import saros.lsp.protocol.SarosProtocol.RespondSubscriptionParams;
import saros.lsp.protocol.SarosProtocol.SelectionFilterParams;
import saros.lsp.protocol.SarosProtocol.SendFileParams;
import saros.lsp.protocol.SarosProtocol.SessionChangedNotification;
import saros.lsp.protocol.SarosProtocol.SessionInfo;
import saros.lsp.protocol.SarosProtocol.SoundPreviewParams;
import saros.lsp.service.SarosRpcService;
import saros.lsp.session.LspClientBridge;
import saros.lsp.sound.LspSoundPlayer;
import saros.monitoring.IProgressMonitor;
import saros.monitoring.NullProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.FileList;
import saros.negotiation.FileListFactory;
import saros.negotiation.NegotiationTools;
import saros.negotiation.ResourceNegotiation;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.SessionNegotiation;
import saros.net.IReceiver;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;
import saros.net.xmpp.contact.ContactStatus;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.net.xmpp.subscription.SubscriptionHandler;
import saros.preferences.PreferenceConstants;
import saros.preferences.PreferenceStore;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;
import saros.session.ShareSelectionManager;
import saros.session.User;
import saros.session.ColorNegotiationHook;

public class SarosRpcServiceTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testPreferencesChatAndEditorRpc() throws Exception {
    Path dir = tempFolder.newFolder("rpc").toPath();
    Path prefFile = dir.resolve("prefs.properties");
    Path sampleFile = dir.resolve("hello.txt");
    Files.writeString(sampleFile, "hello world", StandardCharsets.UTF_8);

    List<ColorChangedNotification> colorEvents = new ArrayList<>();
    List<ChatMessageInfo> chatEvents = new ArrayList<>();

    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyColorChanged(ColorChangedNotification notification) {
            colorEvents.add(notification);
          }

          @Override
          public void notifyChatMessage(ChatMessageInfo message) {
            chatEvents.add(message);
          }
        };

    LspPreferences prefs = new LspPreferences(new LspPreferenceStore(prefFile));
    LspWorkspace workspace = new LspWorkspace();
    workspace.registerReferencePoint("rpc", dir);
    LspChatManager chatManager = new LspChatManager(null, null, null, prefs, bridge);
    chatManager.setLocalBareJid("alice@example.org");

    SarosRpcService rpc = new SarosRpcService(bridge, prefs, workspace, chatManager);

    // Preferences
    PreferencesInfo update = new PreferencesInfo("Alice", "#00CC88", 75, true);
    PreferencesInfo saved = rpc.setPreferences(update).get();
    assertEquals("Alice", saved.localNickname);
    assertEquals("#00CC88", saved.favoriteColorHex);
    assertEquals(Integer.valueOf(75), saved.highlightTintPercent);
    assertEquals(1, colorEvents.size());
    assertTrue(colorEvents.get(0).isLocal);

    PreferencesInfo loaded = rpc.getPreferences(new EmptyParams()).get();
    assertEquals("Alice", loaded.localNickname);

    // Editor
    EditorOpenParams open = new EditorOpenParams();
    open.uri = sampleFile.toUri().toString();
    open.text = "hello world";
    open.eol = "LF";
    EditorOpenResponse openResp = rpc.editorOpen(open).get();
    assertTrue(openResp.ok);
    assertTrue(openResp.shared);

    EditorEditParams edit = new EditorEditParams();
    edit.uri = sampleFile.toUri().toString();
    edit.range = new Range(new Position(0, 6), new Position(0, 11));
    edit.text = "saros";
    OkResponse editResp = rpc.editorEdit(edit).get();
    assertTrue(editResp.ok);

    FollowResponse followResp = rpc.editorFollow(new FollowParams("bob@example.org")).get();
    assertTrue(followResp.ok);
    assertEquals("bob@example.org", followResp.followTargetJid);

    // Chat
    ChatSendParams send = new ChatSendParams();
    send.threadId = LspChatManager.SESSION_THREAD_ID;
    send.text = "Hello team!";
    OkResponse sendResp = rpc.chatSend(send).get();
    assertTrue(sendResp.ok);
    assertEquals(1, chatEvents.size());
    assertEquals("Hello team!", chatEvents.get(0).text);
    assertEquals("#00CC88", chatEvents.get(0).colorHex);

    ChatHistoryResponse history =
        rpc.chatGetHistory(new ChatThreadParams(LspChatManager.SESSION_THREAD_ID)).get();
    assertNotNull(history.messages);
    assertEquals(1, history.messages.size());
    assertEquals("Alice", history.messages.get(0).senderName);

    rpc.shutdown();
  }

  @Test
  public void testSubscriptionStatusMappingAndUnavailableRequest() throws Exception {
    assertEquals(
        "canceled",
        SarosRpcService.mapSubscriptionStatus(ContactStatus.Type.SUBSCRIPTION_CANCELED));
    assertEquals(
        "pending", SarosRpcService.mapSubscriptionStatus(ContactStatus.Type.SUBSCRIPTION_PENDING));
    assertEquals("subscribed", SarosRpcService.mapSubscriptionStatus(ContactStatus.Type.AVAILABLE));
    assertEquals("subscribed", SarosRpcService.mapSubscriptionStatus(ContactStatus.Type.AWAY));
    assertEquals("subscribed", SarosRpcService.mapSubscriptionStatus(ContactStatus.Type.OFFLINE));
    assertEquals("subscribed", SarosRpcService.mapSubscriptionStatus((ContactStatus) null));
    assertEquals("subscribed", SarosRpcService.mapSubscriptionStatus((ContactStatus.Type) null));

    LspClientBridge bridge = new LspClientBridge();
    SarosRpcService rpc = new SarosRpcService(bridge, null, null, null);
    OkResponse resp = rpc.requestSubscription(new ContactJidParams("bob@example.org")).get();
    assertFalse(resp.ok);
    assertEquals("Contacts unavailable", resp.error);
    rpc.shutdown();
  }

  @Test
  public void testAccountCrudAndPerIdeDefaultAccountPersistence() throws Exception {
    Path dir = tempFolder.newFolder("accounts").toPath();
    Path prefFile = dir.resolve("lsp-preferences.properties");
    Path configDat = dir.resolve("config.dat");

    LspPreferenceStore prefStore = new LspPreferenceStore(prefFile);
    LspPreferences prefs = new LspPreferences(prefStore);
    XMPPAccountStore accountStore = new XMPPAccountStore();
    accountStore.setPreferenceStore(prefStore);
    accountStore.setAccountFile(configDat.toFile(), "test-key");

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), prefs, null, null);
    rpc.setAccountStore(accountStore);

    AddAccountV2Params a1 = new AddAccountV2Params();
    a1.username = "alice";
    a1.domain = "example.org";
    a1.password = "secret1";
    a1.makeDefault = true;
    assertTrue(rpc.addAccountV2(a1).get().ok);

    AddAccountV2Params a2 = new AddAccountV2Params();
    a2.username = "bob";
    a2.domain = "example.org";
    a2.password = "secret2";
    a2.server = "xmpp.example.org";
    a2.port = 5223;
    a2.useTLS = true;
    a2.useSASL = true;
    a2.makeDefault = false;
    assertTrue(rpc.addAccountV2(a2).get().ok);

    AccountListResponse listed = rpc.listAccountsV2(new EmptyParams()).get();
    assertEquals(2, listed.accounts.size());
    assertEquals("alice", accountStore.getDefaultAccount().getUsername());

    // Edit bob omitting password -> preserves existing password
    EditAccountParams edit = new EditAccountParams();
    edit.oldUsername = "bob";
    edit.oldDomain = "example.org";
    edit.username = "bob";
    edit.domain = "example.org";
    edit.password = "";
    edit.server = "alt.example.org";
    edit.port = 5222;
    assertTrue(rpc.editAccount(edit).get().ok);
    assertEquals("secret2", accountStore.getAccount("bob", "example.org").getPassword());
    assertEquals("alt.example.org", accountStore.getAccount("bob", "example.org").getServer());

    // Switch default to bob and verify persistence via fresh store reading same config.dat + prefs
    assertTrue(rpc.setDefaultAccount(new AccountKeyParams("bob", "example.org")).get().ok);
    LspPreferenceStore reloadedPrefs = new LspPreferenceStore(prefFile);
    XMPPAccountStore reloadedStore = new XMPPAccountStore();
    reloadedStore.setPreferenceStore(reloadedPrefs);
    reloadedStore.setAccountFile(configDat.toFile(), "test-key");
    assertEquals("bob", reloadedStore.getDefaultAccount().getUsername());

    assertTrue(rpc.deleteAccount(new AccountKeyParams("alice", "example.org")).get().ok);
    assertEquals(1, rpc.listAccountsV2(new EmptyParams()).get().accounts.size());
    rpc.shutdown();
  }

  @Test
  public void testParityRpcGuardsAndRemoteEditorTracking() throws Exception {
    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, null, null);
    assertFalse(
        rpc.changePermission(new ChangePermissionParams("bob@example.org", "READONLY_ACCESS"))
            .get()
            .ok);
    assertFalse(rpc.kickUser(new ContactJidParams("bob@example.org")).get().ok);
    JumpToUserResponse jump = rpc.jumpToUser(new ContactJidParams("bob@example.org")).get();
    assertFalse(jump.ok);
    assertFalse(rpc.deleteContact(new ContactJidParams("bob@example.org")).get().ok);
    assertFalse(rpc.sendFile(new SendFileParams()).get().ok);
    RespondFileTransferParams rf = new RespondFileTransferParams();
    rf.transferId = "missing";
    rf.accept = false;
    assertFalse(rpc.respondFileTransfer(rf).get().ok);
    assertTrue(
        rpc.respondSubscription(new RespondSubscriptionParams("bob@example.org", false, null))
            .get()
            .ok);
    rpc.shutdown();

    // Verify LspEditorManager tracks relative path, cursor position, and non-shared editor state
    Path dir = tempFolder.newFolder("editor-state").toPath();
    Files.createDirectories(dir.resolve("src"));
    Path srcFile = dir.resolve("src/Main.java");
    Files.writeString(srcFile, "class Main {}", StandardCharsets.UTF_8);
    LspWorkspace ws = new LspWorkspace();
    LspReferencePoint rp = ws.registerReferencePoint("proj", dir);
    IFile file = rp.getFile("src/Main.java");

    LspEditorManager em = new LspEditorManager(null, new LspClientBridge());
    User remote = new User(new JID("bob@example.org/res"), false, false, null);
    em.applyRemoteEditorActivity(new EditorActivity(remote, EditorActivity.Type.ACTIVATED, file));
    assertEquals("src/Main.java", em.getActiveFileRelativePathForUser("bob@example.org"));
    assertFalse(em.hasNonSharedFileOpen("bob@example.org"));

    em.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(3, 7), new TextPosition(3, 12)), file));
    Position cursor = em.getCursorPositionForUser("bob@example.org");
    assertNotNull(cursor);
    assertEquals(3, cursor.line);
    assertEquals(7, cursor.character);

    // Selection in another file must NOT hijack active remote file (driven solely by EditorActivity)
    Path otherSrcFile = dir.resolve("src/Other.java");
    Files.writeString(otherSrcFile, "class Other {}", StandardCharsets.UTF_8);
    IFile otherFile = rp.getFile("src/Other.java");
    em.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(1, 2), new TextPosition(1, 5)), otherFile));
    assertEquals("src/Main.java", em.getActiveFileRelativePathForUser("bob@example.org"));
    assertFalse(em.hasNonSharedFileOpen("bob@example.org"));
    assertEquals(1, em.getCursorPositionForUser("bob@example.org").line);
    assertEquals(2, em.getCursorPositionForUser("bob@example.org").character);

    em.applyRemoteEditorActivity(new EditorActivity(remote, EditorActivity.Type.ACTIVATED, null));
    assertTrue(em.hasNonSharedFileOpen("bob@example.org"));
    assertEquals(null, em.getActiveFileRelativePathForUser("bob@example.org"));

    // Selection while non-shared file is active must NOT clear hasNonSharedFileOpen
    em.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(0, 1), new TextPosition(0, 3)), otherFile));
    assertTrue(em.hasNonSharedFileOpen("bob@example.org"));
    assertEquals(null, em.getActiveFileRelativePathForUser("bob@example.org"));
  }

  private static final class StubIncomingResourceNegotiation
      extends AbstractIncomingResourceNegotiation {
    boolean cancelCalled;
    String cancelReason;
    NegotiationTools.CancelOption cancelOption;

    StubIncomingResourceNegotiation(String id, ISarosSessionManager sm, ISarosSession session) {
      super(
          new JID("host@example.org"),
          id,
          Collections.emptyList(),
          sm,
          session,
          null,
          null,
          null,
          null,
          null,
          null);
    }

    @Override
    protected void transfer(
        IProgressMonitor monitor,
        java.util.Map<String, IReferencePoint> referencePointMapping,
        List<FileList> missingFiles) {
      // no-op for unit test
    }

    @Override
    public boolean localCancel(String errorMessage, NegotiationTools.CancelOption cancelOption) {
      this.cancelCalled = true;
      this.cancelReason = errorMessage;
      this.cancelOption = cancelOption;
      return true;
    }
  }

  @Test
  public void testDeclineResourcesCancelsAndLeavesEmptyNonHostSession() throws Exception {
    // Case 1: non-host with 0 reference points -> cancels negotiation AND stops session
    ISarosSession emptyNonHostSession = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(emptyNonHostSession.getID()).andReturn("sess-1").anyTimes();
    EasyMock.expect(emptyNonHostSession.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(emptyNonHostSession.getReferencePoints())
        .andReturn(Collections.emptySet())
        .anyTimes();

    CountDownLatch stopLatch = new CountDownLatch(1);
    AtomicBoolean stopped = new AtomicBoolean(false);
    ISarosSessionManager sm1 = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm1.getSession())
        .andAnswer(() -> stopped.get() ? null : emptyNonHostSession)
        .anyTimes();
    sm1.stopSession(SessionEndReason.LOCAL_USER_LEFT);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              stopped.set(true);
              stopLatch.countDown();
              return null;
            });

    EasyMock.replay(emptyNonHostSession, sm1);

    StubIncomingResourceNegotiation neg1 =
        new StubIncomingResourceNegotiation("neg-1", sm1, emptyNonHostSession);
    SarosRpcService rpc1 = new SarosRpcService(new LspClientBridge(), null, null, null);
    rpc1.setSessionManager(sm1);
    rpc1.putIncomingResourceNegotiation("neg-1", neg1);
    assertTrue(rpc1.declineResources(new NegotiationIdParams("neg-1")).get().ok);
    assertTrue(neg1.cancelCalled);
    assertEquals(null, neg1.cancelReason);
    assertEquals(NegotiationTools.CancelOption.NOTIFY_PEER, neg1.cancelOption);
    assertTrue("Expected non-host session to stop", stopLatch.await(5, TimeUnit.SECONDS));
    EasyMock.verify(sm1);
    rpc1.shutdown();

    // Case 2: host declining resources -> cancels negotiation, does NOT stop session
    ISarosSession hostSession = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(hostSession.getID()).andReturn("sess-2").anyTimes();
    EasyMock.expect(hostSession.isHost()).andReturn(true).anyTimes();
    ISarosSessionManager sm2 = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm2.getSession()).andReturn(hostSession).anyTimes();

    EasyMock.replay(hostSession, sm2);

    StubIncomingResourceNegotiation neg2 =
        new StubIncomingResourceNegotiation("neg-2", sm2, hostSession);
    SarosRpcService rpc2 = new SarosRpcService(new LspClientBridge(), null, null, null);
    rpc2.setSessionManager(sm2);
    rpc2.putIncomingResourceNegotiation("neg-2", neg2);
    assertTrue(rpc2.declineResources(new NegotiationIdParams("neg-2")).get().ok);
    assertTrue(neg2.cancelCalled);
    assertEquals(NegotiationTools.CancelOption.NOTIFY_PEER, neg2.cancelOption);
    EasyMock.verify(sm2);
    rpc2.shutdown();
  }

  @Test
  public void testRenameNonRosterUserStoresLocalOverride() throws Exception {
    Path dir = tempFolder.newFolder("remote-nick").toPath();
    Path prefFile = dir.resolve("prefs.properties");
    LspPreferences prefs = new LspPreferences(new LspPreferenceStore(prefFile));
    List<ColorChangedNotification> events = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyColorChanged(ColorChangedNotification notification) {
            events.add(notification);
          }
        };
    LspChatManager chatManager = new LspChatManager(null, null, null, prefs, bridge);
    SarosRpcService rpc = new SarosRpcService(bridge, prefs, null, chatManager);

    OkResponse setResp =
        rpc.renameContact(new ContactNicknameParams("stranger@example.org/res", "MyBuddy")).get();
    assertTrue(setResp.ok);
    assertEquals("MyBuddy", prefs.getRemoteNickname(new JID("stranger@example.org")));
    assertEquals("MyBuddy", prefs.getDisplayName(new JID("stranger@example.org"), null));
    assertEquals(1, events.size());
    assertEquals("MyBuddy", events.get(0).nickname);

    OkResponse clearResp =
        rpc.renameContact(new ContactNicknameParams("stranger@example.org", "  ")).get();
    assertTrue(clearResp.ok);
    assertEquals("", prefs.getRemoteNickname(new JID("stranger@example.org")));
    assertEquals(
        "stranger@example.org", prefs.getDisplayName(new JID("stranger@example.org"), null));
    assertEquals(2, events.size());
    assertEquals("", events.get(1).nickname);
    rpc.shutdown();
  }

  @Test
  public void testSharedConfigDatLoadsAndReloadsExternalChanges() throws Exception {
    Path dir = tempFolder.newFolder("shared-config").toPath();
    Path configDat = dir.resolve("config.dat");
    Path prefFile = dir.resolve("lsp-preferences.properties");
    String key = System.getProperty("user.name");

    // Simulate Eclipse/IntelliJ creating encrypted config.dat with two accounts
    XMPPAccountStore externalStore = new XMPPAccountStore();
    externalStore.setAccountFile(configDat.toFile(), key);
    externalStore.createAccount("alice", "pw1", "example.org", "", 0, true, true);
    externalStore.createAccount("bob", "pw2", "example.org", "", 0, true, true);
    assertTrue(Files.isRegularFile(configDat));

    // Boot LSP store against the same encrypted config.dat + per-IDE preference store
    LspPreferenceStore lspPrefs = new LspPreferenceStore(prefFile);
    XMPPAccountStore lspStore = new XMPPAccountStore();
    lspStore.setPreferenceStore(lspPrefs);
    lspStore.setAccountFile(configDat.toFile(), key);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), new LspPreferences(lspPrefs), null, null);
    rpc.setAccountStore(lspStore);
    rpc.setSharedAccountFile(configDat.toFile(), key);

    AccountListResponse initial = rpc.listAccountsV2(new EmptyParams()).get();
    assertEquals(2, initial.accounts.size());

    // Set VS Code default account independently
    assertTrue(rpc.setDefaultAccount(new AccountKeyParams("bob", "example.org")).get().ok);

    // Simulate Eclipse/IntelliJ adding a 3rd account externally after LSP started
    long prevMtime = configDat.toFile().lastModified();
    externalStore.createAccount("charlie", "pw3", "example.org", "", 0, true, true);
    assertTrue(configDat.toFile().setLastModified(prevMtime + 2000L));

    AccountListResponse reloaded = rpc.listAccountsV2(new EmptyParams()).get();
    assertEquals(3, reloaded.accounts.size());
    assertEquals("bob", lspStore.getDefaultAccount().getUsername());
    assertNotNull(LspApplicationLifecycle.resolveSharedAccountFile());
    rpc.shutdown();
  }

  @Test
  public void testIncomingFilesExtractionAndAcceptResourcesFilter() throws Exception {
    // Build a real FileList via FileListFactory from disk (includes empty-dir/ and .sarosignore)
    Path srcProjectDir = tempFolder.newFolder("source-demo").toPath();
    Files.createDirectories(srcProjectDir.resolve("src"));
    Files.createDirectories(srcProjectDir.resolve("empty-dir"));
    Files.writeString(srcProjectDir.resolve("pom.xml"), "<project/>", StandardCharsets.UTF_8);
    Files.writeString(srcProjectDir.resolve("src/b.java"), "class B {}", StandardCharsets.UTF_8);
    Files.writeString(srcProjectDir.resolve("src/a.java"), "class A {}", StandardCharsets.UTF_8);
    Files.writeString(srcProjectDir.resolve(".sarosignore"), "", StandardCharsets.UTF_8);
    LspReferencePoint srcRp = new LspReferencePoint("demo", srcProjectDir);
    FileList fileList =
        FileListFactory.createFileList(srcRp, new NullChecksumCache(), new NullProgressMonitor());
    ResourceNegotiationData data =
        new ResourceNegotiationData("rp-1", "demo", fileList, Collections.emptyMap());
    List<String> extracted = SarosRpcService.extractIncomingFiles(data);
    assertEquals(List.of("pom.xml", "src/a.java", "src/b.java"), extracted);

    // Verify acceptResources registers ShareSelectionFilter + writes .sarosignore before run()
    Path targetDir = tempFolder.getRoot().toPath().resolve("incoming-demo");
    LspWorkspace ws = new LspWorkspace();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-filter").anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(null).anyTimes();
    EasyMock.replay(session, sm);

    CountDownLatch runLatch = new CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<ShareSelectionFilter> filterSeenDuringRun =
        new java.util.concurrent.atomic.AtomicReference<>();
    AbstractIncomingResourceNegotiation stubNeg =
        new AbstractIncomingResourceNegotiation(
            new JID("host@example.org"),
            "neg-filter",
            List.of(data),
            sm,
            session,
            null,
            ws,
            null,
            null,
            null,
            null) {
          @Override
          protected void transfer(
              IProgressMonitor monitor,
              java.util.Map<String, IReferencePoint> referencePointMapping,
              List<FileList> missingFiles) {
            // no-op
          }

          @Override
          public ResourceNegotiation.Status run(
              java.util.Map<String, IReferencePoint> referencePointMapping,
              IProgressMonitor monitor) {
            IReferencePoint rp = referencePointMapping.get("rp-1");
            filterSeenDuringRun.set(ShareSelectionRegistry.getFilter(rp));
            runLatch.countDown();
            return ResourceNegotiation.Status.OK;
          }
        };

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, ws, null);
    rpc.setSessionManager(sm);
    rpc.putIncomingResourceNegotiation("neg-filter", stubNeg);

    AcceptResourcesParams params = new AcceptResourcesParams();
    params.negotiationId = "neg-filter";
    params.folderMappings.put("rp-1", targetDir.toString());
    params.filters =
        Collections.singletonMap(
            "rp-1",
            new SelectionFilterParams(List.of("src/a.java"), List.of("src/b.java"), true));

    assertTrue(rpc.acceptResources(params).get().ok);
    assertTrue("Expected neg.run() to execute", runLatch.await(5, TimeUnit.SECONDS));

    ShareSelectionFilter active = filterSeenDuringRun.get();
    assertNotNull(active);
    assertFalse(active.apply(java.nio.file.Paths.get("src/a.java"), false));
    assertTrue(active.apply(java.nio.file.Paths.get("src/b.java"), false));
    assertTrue(active.apply(java.nio.file.Paths.get("pom.xml"), false));

    // Verify .sarosignore persisted on disk and reloads identically
    assertTrue(Files.isRegularFile(targetDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME)));
    ShareSelectionFilter reloaded = ShareSelectionFilter.load(targetDir);
    assertEquals(active, reloaded);
    rpc.shutdown();
  }

  @Test
  public void testIncludeAndExcludeResourceDispatchesActivitiesAndPersists() throws Exception {
    Path root = tempFolder.newFolder("dyn-sync").toPath();
    Files.writeString(root.resolve("root.txt"), "hello\r\nworld", StandardCharsets.UTF_8);
    Files.createDirectories(root.resolve("extra"));
    Files.writeString(root.resolve("extra/Hello.java"), "class Hello {}\r\n", StandardCharsets.UTF_8);
    Files.createDirectories(root.resolve(".git"));
    Files.writeString(root.resolve(".git/HEAD"), "ref: main", StandardCharsets.UTF_8);

    LspReferencePoint rp = new LspReferencePoint("dyn-sync", root);
    ShareSelectionFilter initial = new ShareSelectionFilter(Collections.emptySet(), Collections.emptySet(), true);
    ShareSelectionRegistry.setFilter(rp, initial);
    ShareSelectionFilter.save(root, initial);
    assertTrue(rp.getFile("root.txt").isIgnored());

    User local = new User(new JID("alice@example.org/res"), true, true, null);
    List<IActivity> emitted = new ArrayList<>();
    LspEditorManager em =
        new LspEditorManager(null, new LspClientBridge()) {
          @Override
          public void emitActivity(IActivity activity) {
            emitted.add(activity);
          }
        };

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-dyn").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.getReferencePoints())
        .andReturn(Collections.singleton(rp))
        .anyTimes();
    EasyMock.expect(session.getReferencePointId(rp)).andReturn("rp-dyn").anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();
    EasyMock.expect(session.getComponent(ShareSelectionManager.class)).andReturn(null).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, null, null);
    rpc.setSessionManager(sm);

    // Include root.txt -> un-ignored, persisted to .sarosignore, LF-normalized FileActivity emitted
    assertTrue(rpc.includeResource(new EditorUriParams(root.resolve("root.txt").toUri().toString())).get().ok);
    assertFalse(rp.getFile("root.txt").isIgnored());
    assertEquals(1, emitted.size());
    assertTrue(emitted.get(0) instanceof FileActivity);
    FileActivity fa = (FileActivity) emitted.get(0);
    assertEquals("hello\nworld", new String(fa.getContent(), StandardCharsets.UTF_8));

    // Include extra/ directory -> FolderCreatedActivity + FileActivity emitted (.git skipped)
    emitted.clear();
    assertTrue(rpc.includeResource(new EditorUriParams(root.resolve("extra").toUri().toString())).get().ok);
    assertFalse(rp.getFolder("extra").isIgnored());
    assertFalse(rp.getFile("extra/Hello.java").isIgnored());
    assertTrue(emitted.stream().anyMatch(a -> a instanceof FolderCreatedActivity));
    assertTrue(emitted.stream().anyMatch(a -> a instanceof FileActivity));

    // Exclude root.txt -> ignored again and persisted
    assertTrue(rpc.excludeResource(new EditorUriParams(root.resolve("root.txt").toUri().toString())).get().ok);
    assertTrue(rp.getFile("root.txt").isIgnored());
    assertTrue(ShareSelectionFilter.load(root).apply(java.nio.file.Paths.get("root.txt"), false));

    // Outside shared root -> clean error
    Path outside = tempFolder.newFile("outside.txt").toPath();
    assertFalse(rpc.includeResource(new EditorUriParams(outside.toUri().toString())).get().ok);
    rpc.shutdown();
  }

  @Test
  public void testApplyRemoteSelectionResolvesCustomColorAndNickname() throws Exception {
    Path dir = tempFolder.newFolder("remote-sel").toPath();
    Path prefFile = dir.resolve("prefs.properties");
    Path sampleFile = dir.resolve("App.java");
    Files.writeString(sampleFile, "class App {}\n", StandardCharsets.UTF_8);

    LspPreferences prefs = new LspPreferences(new LspPreferenceStore(prefFile));
    prefs.setRemoteNickname(new JID("eclipse@example.org"), "Laura Eclipse");

    IReceiver niceReceiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(niceReceiver);
    XMPPConnectionService connSvc = new XMPPConnectionService(null, null);
    SubscriptionHandler subHandler = new SubscriptionHandler(connSvc);
    XMPPContactsService contactsSvc = new XMPPContactsService(connSvc, subHandler);
    InfoManager fakeInfoManager =
        new InfoManager(niceReceiver, null, contactsSvc) {
          @Override
          public Optional<String> getRemoteInfo(JID jid, String key) {
            if (PreferenceConstants.USER_COLOR_HEX_KEY.equals(key)
                && jid != null
                && "eclipse@example.org".equals(jid.getBase())) {
              return Optional.of("#cc1479");
            }
            return Optional.empty();
          }
        };

    List<RemoteSelectionNotification> received = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyRemoteSelection(RemoteSelectionNotification notification) {
            received.add(notification);
          }
        };

    LspReferencePoint rp = new LspReferencePoint("remote-sel", dir);
    IFile file = rp.getFile("App.java");
    PreferenceStore remotePrefs = new PreferenceStore();
    remotePrefs.setValue(ColorNegotiationHook.KEY_INITIAL_COLOR, 1);
    User remote = new User(new JID("eclipse@example.org/res"), true, false, remotePrefs);

    LspEditorManager em = new LspEditorManager(null, bridge, fakeInfoManager, prefs, contactsSvc);
    em.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(0, 0), new TextPosition(0, 5)), file));

    assertEquals(1, received.size());
    assertEquals("eclipse@example.org", received.get(0).userJid);
    assertEquals("Laura Eclipse", received.get(0).displayName);
    assertEquals("#CC1479", received.get(0).colorHex);

    // Clearing nickname override falls back to full bare JID; no custom hex falls back to palette
    prefs.setRemoteNickname(new JID("eclipse@example.org"), "");
    PreferenceStore otherPrefs = new PreferenceStore();
    otherPrefs.setValue(ColorNegotiationHook.KEY_INITIAL_COLOR, 2);
    User other = new User(new JID("peer@example.org/res"), false, false, otherPrefs);
    em.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(0, 0), new TextPosition(0, 5)), file));
    em.applyRemoteSelection(
        new TextSelectionActivity(
            other, new TextSelection(new TextPosition(0, 0), new TextPosition(0, 3)), file));

    assertEquals(3, received.size());
    assertEquals("eclipse@example.org", received.get(1).displayName);
    assertEquals("#CC1479", received.get(1).colorHex);
    assertEquals("peer@example.org", received.get(2).displayName);
    assertEquals(LspEditorManager.paletteColorHex(2), received.get(2).colorHex);

    // Duplicate nicknames across session participants append deterministic #1 / #2 suffixes
    prefs.setRemoteNickname(new JID("eclipse@example.org"), "Main Acc");
    prefs.setRemoteNickname(new JID("peer@example.org"), "main acc");
    ISarosSession dupSession = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(dupSession.getUsers()).andReturn(List.of(remote, other)).anyTimes();
    EasyMock.expect(dupSession.getLocalUser()).andReturn(null).anyTimes();
    EasyMock.replay(dupSession);
    LspEditorManager dupEm =
        new LspEditorManager(dupSession, bridge, fakeInfoManager, prefs, contactsSvc);
    dupEm.applyRemoteSelection(
        new TextSelectionActivity(
            remote, new TextSelection(new TextPosition(0, 0), new TextPosition(0, 2)), file));
    dupEm.applyRemoteSelection(
        new TextSelectionActivity(
            other, new TextSelection(new TextPosition(0, 0), new TextPosition(0, 2)), file));
    assertEquals(5, received.size());
    assertEquals("Main Acc #1", received.get(3).displayName);
    assertEquals("main acc #2", received.get(4).displayName);
  }

  @Test
  public void testResourceStatesFsSyncAndPreExistingSarosIgnore() throws Exception {
    Path root = tempFolder.newFolder("fs-sync").toPath();
    Files.writeString(root.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
    Files.createDirectories(root.resolve("src"));
    Path keepFile = root.resolve("src/Keep.java");
    Path logFile = root.resolve("debug.log");
    Path unlistedFile = root.resolve("yay.txt");
    Files.writeString(keepFile, "class Keep {}", StandardCharsets.UTF_8);
    Files.writeString(logFile, "log", StandardCharsets.UTF_8);
    Files.writeString(unlistedFile, "yay", StandardCharsets.UTF_8);

    // Pre-existing .sarosignore on disk with excludeUnlistedRootFiles=true and explicit include on src/
    ShareSelectionFilter preExisting =
        new ShareSelectionFilter(
            Collections.singleton(java.nio.file.Paths.get("src")),
            Collections.emptySet(),
            true);
    ShareSelectionFilter.save(root, preExisting);

    LspWorkspace ws = new LspWorkspace();
    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    List<IActivity> emitted = new ArrayList<>();
    LspEditorManager em =
        new LspEditorManager(null, new LspClientBridge()) {
          @Override
          public void emitActivity(IActivity activity) {
            emitted.add(activity);
          }
        };

    // Mock session manager where startSession captures the registered reference point
    java.util.concurrent.atomic.AtomicReference<java.util.Set<IReferencePoint>> activeRps =
        new java.util.concurrent.atomic.AtomicReference<>(Collections.emptySet());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-fs").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.getReferencePoints())
        .andAnswer(activeRps::get)
        .anyTimes();
    EasyMock.expect(session.getReferencePointId(EasyMock.anyObject(IReferencePoint.class)))
        .andReturn("rp-fs")
        .anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession())
        .andAnswer(() -> activeRps.get().isEmpty() ? null : session)
        .anyTimes();
    sm.startSession(EasyMock.anyObject());
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              @SuppressWarnings("unchecked")
              java.util.Set<IReferencePoint> passed =
                  (java.util.Set<IReferencePoint>) EasyMock.getCurrentArguments()[0];
              activeRps.set(passed);
              return null;
            });
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, ws, null);
    rpc.setSessionManager(sm);

    // 1. addFolder loads pre-existing .sarosignore from disk when excludedPaths is null
    AddFolderParams addParams = new AddFolderParams();
    addParams.folderPath = root.toString();
    rpc.addFolder(addParams).get();
    IReferencePoint registered = activeRps.get().iterator().next();
    assertNotNull(ShareSelectionRegistry.getFilter(registered));
    assertTrue(ShareSelectionRegistry.getFilter(registered).isExcludeUnlistedRootFiles());

    // 2. resourceStates classifies shared, excluded (.gitignore + .sarosignore), and configPaths
    ResourceStatesResponse states = rpc.getResourceStates(new EmptyParams()).get();
    assertTrue(states.sharedPaths.contains(keepFile.toString()));
    assertTrue(states.excludedPaths.contains(logFile.toString()));
    assertTrue(states.excludedPaths.contains(unlistedFile.toString()));
    assertTrue(states.configPaths.contains(root.resolve(".sarosignore").toString()));
    assertFalse(states.sharedPaths.contains(unlistedFile.toString()));

    // 3. editorOpen returns shared=false for ignored file and shared=true for synced file
    EditorOpenParams openIgnored = new EditorOpenParams();
    openIgnored.uri = unlistedFile.toUri().toString();
    assertFalse(rpc.editorOpen(openIgnored).get().shared);
    EditorOpenParams openShared = new EditorOpenParams();
    openShared.uri = keepFile.toUri().toString();
    assertTrue(rpc.editorOpen(openShared).get().shared);

    // 4. filesCreated syncs non-ignored file, skips ignored/unlisted/echoed files
    Path newShared = root.resolve("src/Added.java");
    Path newIgnoredLog = root.resolve("src/temp.log");
    Path newEchoed = root.resolve("src/Echo.java");
    Files.writeString(newShared, "class Added {}\r\n", StandardCharsets.UTF_8);
    Files.writeString(newIgnoredLog, "ignored", StandardCharsets.UTF_8);
    Files.writeString(newEchoed, "echo", StandardCharsets.UTF_8);
    em.markRemoteFsEcho(newEchoed, LspEditorManager.FsEchoKind.CREATE);

    assertTrue(
        rpc.filesCreated(
                new FilesUriListParams(
                    List.of(
                        newShared.toUri().toString(),
                        newIgnoredLog.toUri().toString(),
                        newEchoed.toUri().toString(),
                        unlistedFile.toUri().toString())))
            .get()
            .ok);
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.CREATED
                        && "Added.java".equals(((FileActivity) a).getResource().getName())));
    assertFalse(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && List.of("temp.log", "Echo.java", "yay.txt")
                            .contains(((FileActivity) a).getResource().getName())));

    // 5. filesRenamed syncs MOVED within the same shared reference point
    emitted.clear();
    Path movedShared = root.resolve("src/Moved.java");
    Files.move(newShared, movedShared);
    assertTrue(
        rpc.filesRenamed(
                new FilesRenamedParams(
                    List.of(
                        new FileRenameEntry(
                            newShared.toUri().toString(), movedShared.toUri().toString()))))
            .get()
            .ok);
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.MOVED
                        && "Moved.java".equals(((FileActivity) a).getResource().getName())));

    // 6. filesDeleted emits REMOVED for shared file
    emitted.clear();
    Files.delete(movedShared);
    assertTrue(rpc.filesDeleted(new FilesUriListParams(List.of(movedShared.toUri().toString()))).get().ok);
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof FileActivity
                        && ((FileActivity) a).getType() == FileActivity.Type.REMOVED
                        && "Moved.java".equals(((FileActivity) a).getResource().getName())));
    rpc.shutdown();
  }

  @Test
  public void testOutgoingSessionNegotiationStartsSharingReferencePoints() {
    JID peer = new JID("eclipse@example.org/res");
    List<String> shownMessages = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void showMessage(MessageType type, String message) {
            shownMessages.add(type + ":" + message);
          }
        };

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    sm.setNegotiationHandler(EasyMock.anyObject());
    EasyMock.expectLastCall().once();
    sm.startSharingReferencePoints(peer);
    EasyMock.expectLastCall().once();
    EasyMock.replay(sm);

    SarosRpcService rpc = new SarosRpcService(bridge, null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);
    rpc.registerNegotiationHandler();
    rpc.completeOutgoingSessionNegotiation(peer, SessionNegotiation.Status.OK, null);
    rpc.handleOutgoingResourceNegotiationResult(
        peer, ResourceNegotiation.Status.REMOTE_ERROR, "network drop");

    EasyMock.verify(sm);
    assertEquals(1, shownMessages.size());
    assertTrue(shownMessages.get(0).contains("Warning:"));
    assertTrue(shownMessages.get(0).contains("network drop"));
    rpc.shutdown();
  }

  @Test
  public void testFileListFactoryOnLspReferencePoint() throws Exception {
    Path root = tempFolder.newFolder("filelist-rp").toPath();
    Files.createDirectories(root.resolve("src"));
    Files.createDirectories(root.resolve("emptyDir"));
    Files.createDirectories(root.resolve(".git"));
    Files.writeString(root.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("README.md"), "# demo\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("src/Main.java"), "class Main {}\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("debug.log"), "noise\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("secret.txt"), "private\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".git/HEAD"), "ref: refs/heads/main\n", StandardCharsets.UTF_8);

    ShareSelectionFilter.save(
        root,
        new ShareSelectionFilter(
            Collections.emptySet(),
            Collections.singleton(java.nio.file.Paths.get("secret.txt")),
            false));

    LspReferencePoint rp = new LspReferencePoint("demo", root);
    FileList fileList =
        FileListFactory.createFileList(rp, new NullChecksumCache(), new NullProgressMonitor());
    List<String> paths = fileList.getPaths();

    assertTrue(paths.contains("README.md"));
    assertTrue(paths.contains("src/Main.java"));
    assertTrue(paths.contains("emptyDir/"));
    assertTrue(paths.contains(".gitignore"));
    assertFalse(paths.contains("debug.log"));
    assertFalse(paths.contains("secret.txt"));
    assertFalse(paths.contains(".sarosignore"));
    assertFalse(paths.contains(".git/"));
    assertFalse(paths.contains(".git/HEAD"));
  }

  @Test
  public void testLspWorkspaceDeduplicatesByLocation() throws Exception {
    Path dir = tempFolder.newFolder("dedup-rp").toPath();
    LspWorkspace ws = new LspWorkspace();
    LspReferencePoint first = ws.registerReferencePoint("CustomName", dir);
    LspReferencePoint second = ws.registerReferencePoint(null, dir.resolve("."));

    assertEquals(1, ws.getReferencePoints().size());
    assertTrue(first == second);
    assertEquals("CustomName", second.getName());
  }

  @Test
  public void testExtendedPreferencesRoundTripAndHeadlessSoundPlayer() throws Exception {
    Path dir = tempFolder.newFolder("ext-prefs").toPath();
    Path prefFile = dir.resolve("prefs.properties");
    LspPreferences prefs = new LspPreferences(new LspPreferenceStore(prefFile));
    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), prefs, new LspWorkspace(), null);

    // Defaults
    PreferencesInfo defaults = rpc.getPreferences(new EmptyParams()).get();
    assertEquals(Boolean.TRUE, defaults.instantSessionStartPreferred);
    assertEquals("prompt", defaults.autoStopEmptySession);
    assertEquals(Boolean.TRUE, defaults.showContributionHighlights);
    assertEquals(Boolean.TRUE, defaults.enableNotifications);
    assertEquals(Boolean.TRUE, defaults.soundEnabled);
    assertEquals(Boolean.TRUE, defaults.soundOnMessageSent);
    assertEquals(Boolean.TRUE, defaults.soundOnMessageReceived);
    assertEquals(Boolean.TRUE, defaults.soundOnContactOnline);
    assertEquals(Boolean.TRUE, defaults.soundOnContactOffline);
    assertEquals("", defaults.soundFileMessageSent);
    assertEquals("", defaults.soundFileMessageReceived);
    assertEquals("", defaults.soundFileContactOnline);
    assertEquals("", defaults.soundFileContactOffline);

    // Update and verify round-trip + persistence
    PreferencesInfo update = new PreferencesInfo();
    update.instantSessionStartPreferred = false;
    update.autoStopEmptySession = "ALWAYS";
    update.showContributionHighlights = false;
    update.enableNotifications = false;
    update.soundEnabled = false;
    update.soundOnMessageSent = false;
    update.soundOnMessageReceived = true;
    update.soundOnContactOnline = false;
    update.soundOnContactOffline = false;
    update.soundFileMessageSent = "/tmp/sent.wav";
    update.soundFileMessageReceived = "/tmp/recv.wav";
    update.soundFileContactOnline = "/tmp/on.wav";
    update.soundFileContactOffline = "/tmp/off.wav";

    PreferencesInfo saved = rpc.setPreferences(update).get();
    assertEquals(Boolean.FALSE, saved.instantSessionStartPreferred);
    assertEquals("always", saved.autoStopEmptySession);
    assertEquals(Boolean.FALSE, saved.showContributionHighlights);
    assertEquals(Boolean.FALSE, saved.enableNotifications);
    assertEquals(Boolean.FALSE, saved.soundEnabled);
    assertEquals(Boolean.FALSE, saved.soundOnMessageSent);
    assertEquals(Boolean.TRUE, saved.soundOnMessageReceived);
    assertEquals(Boolean.FALSE, saved.soundOnContactOnline);
    assertEquals(Boolean.FALSE, saved.soundOnContactOffline);
    assertEquals("/tmp/sent.wav", saved.soundFileMessageSent);
    assertEquals("/tmp/recv.wav", saved.soundFileMessageReceived);
    assertEquals("/tmp/on.wav", saved.soundFileContactOnline);
    assertEquals("/tmp/off.wav", saved.soundFileContactOffline);

    // Reload from disk to verify persistence
    LspPreferences reloadedPrefs = new LspPreferences(new LspPreferenceStore(prefFile));
    SarosRpcService reloadedRpc =
        new SarosRpcService(new LspClientBridge(), reloadedPrefs, new LspWorkspace(), null);
    PreferencesInfo reloaded = reloadedRpc.getPreferences(new EmptyParams()).get();
    assertEquals("always", reloaded.autoStopEmptySession);
    assertEquals(Boolean.FALSE, reloaded.soundEnabled);
    assertEquals("/tmp/sent.wav", reloaded.soundFileMessageSent);
    assertEquals("/tmp/recv.wav", reloaded.soundFileMessageReceived);
    assertEquals("/tmp/on.wav", reloaded.soundFileContactOnline);
    assertEquals("/tmp/off.wav", reloaded.soundFileContactOffline);

    // Verify all 4 WAV resources are bundled and headless playback never throws
    assertTrue(LspSoundPlayer.resourceExists(LspSoundPlayer.MESSAGE_SENT));
    assertTrue(LspSoundPlayer.resourceExists(LspSoundPlayer.MESSAGE_RECEIVED));
    assertTrue(LspSoundPlayer.resourceExists(LspSoundPlayer.USER_COMES_ONLINE));
    assertTrue(LspSoundPlayer.resourceExists(LspSoundPlayer.USER_GOES_OFFLINE));
    LspSoundPlayer.playBlocking(LspSoundPlayer.MESSAGE_SENT);
    LspSoundPlayer.playBlocking(LspSoundPlayer.MESSAGE_SENT, "/does/not/exist.wav");
    assertFalse(LspSoundPlayer.playBlocking("does-not-exist.wav"));

    // Verify saros/sound/preview validation and headless safety
    assertFalse(rpc.previewSound(new SoundPreviewParams("unknownEvent", "")).get().ok);
    assertTrue(rpc.previewSound(new SoundPreviewParams("messageSent", "")).get().ok);
    OkResponse missingResp =
        rpc.previewSound(new SoundPreviewParams("messageSent", "/does/not/exist.wav")).get();
    assertFalse(missingResp.ok);
    assertNotNull(missingResp.error);

    Path invalidAudio = dir.resolve("not-audio.txt");
    Files.writeString(invalidAudio, "hello", StandardCharsets.UTF_8);
    OkResponse invalidResp =
        rpc.previewSound(new SoundPreviewParams("messageReceived", invalidAudio.toString())).get();
    assertFalse(invalidResp.ok);
    assertNotNull(invalidResp.error);

    Path validWav = dir.resolve("valid.wav");
    try (java.io.InputStream in =
        LspSoundPlayer.class.getResourceAsStream("/assets/sounds/" + LspSoundPlayer.MESSAGE_SENT)) {
      assertNotNull(in);
      Files.copy(in, validWav);
    }
    assertTrue(
        rpc.previewSound(new SoundPreviewParams("contactOnline", validWav.toString())).get().ok);

    rpc.shutdown();
    reloadedRpc.shutdown();
  }

  @Test
  public void testBuildSessionDescriptionMatchesEclipseFormatAndExcludesIgnored() throws Exception {
    Path root = tempFolder.newFolder("desc-rp").toPath();
    Files.createDirectories(root.resolve("src"));
    Files.createDirectories(root.resolve(".git"));
    Files.writeString(root.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
    byte[] bigContent = new byte[1200];
    Files.write(root.resolve("src/App.java"), bigContent);
    Files.writeString(root.resolve("debug.log"), "noise\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("secret.txt"), "private\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".git/HEAD"), "ref: refs/heads/main\n", StandardCharsets.UTF_8);

    ShareSelectionFilter.save(
        root,
        new ShareSelectionFilter(
            Collections.emptySet(),
            Collections.singleton(java.nio.file.Paths.get("secret.txt")),
            false));

    LspReferencePoint rp = new LspReferencePoint("MyProject", root);
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.replay(session);

    String desc = SarosRpcService.buildSessionDescription(session);
    // Counted: src/App.java (1200 B) + .gitignore (6 B + 13 B ".sarosignore\n" appended by save) = 1219 B -> 1.22 KB
    assertEquals("\nReference Point: MyProject, Files: 2, Size: 1.22 KB", desc);
  }

  @Test
  public void testFollowModeBareJidNormalizationJumpAndUserLeft() throws Exception {
    Path root = tempFolder.newFolder("follow-rp").toPath();
    Path appFile = root.resolve("Main.java");
    Files.writeString(appFile, "line0\nline1\nline2\n", StandardCharsets.UTF_8);
    LspReferencePoint rp = new LspReferencePoint("follow", root);
    IFile file = rp.getFile("Main.java");

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    User bob = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());

    List<RemoteEditorActivityNotification> editorEvents = new ArrayList<>();
    List<RemoteViewportNotification> viewportEvents = new ArrayList<>();
    List<SessionInfo> sessionEvents = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyRemoteEditorActivity(RemoteEditorActivityNotification notification) {
            editorEvents.add(notification);
          }

          @Override
          public void notifyRemoteViewport(RemoteViewportNotification notification) {
            viewportEvents.add(notification);
          }

          @Override
          public void notifySessionChanged(SessionChangedNotification notification) {
            sessionEvents.add(notification.session);
          }
        };

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-follow").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local, bob)).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.expect(session.getReferencePointId(rp)).andReturn("rp-follow").anyTimes();
    EasyMock.expect(session.getComponent(saros.editor.remote.UserEditorStateManager.class))
        .andReturn(null)
        .anyTimes();

    LspEditorManager em = new LspEditorManager(session, bridge);
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(bridge, null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);
    em.setOnRemoteEditorStateChanged(
        () -> rpc.getSession(new EmptyParams()).thenAccept(sessionEvents::add));

    // Remote editor activity triggers state callback updating activeFile / activeFileRelative
    em.applyRemoteEditorActivity(new EditorActivity(bob, EditorActivity.Type.ACTIVATED, file));
    em.applyRemoteSelection(
        new TextSelectionActivity(
            bob, new TextSelection(new TextPosition(2, 1), new TextPosition(2, 4)), file));
    assertFalse(sessionEvents.isEmpty());
    SessionInfo afterOpen = sessionEvents.get(sessionEvents.size() - 1);
    assertEquals(appFile.toUri().toString(), afterOpen.participants.get(1).activeFile);
    assertEquals("Main.java", afterOpen.participants.get(1).activeFileRelative);

    // Follow with resource-qualified JID normalizes to bare JID and jumps + scrolls
    editorEvents.clear();
    viewportEvents.clear();
    FollowResponse resp = rpc.editorFollow(new FollowParams("bob@example.org/Saros")).get();
    assertTrue(resp.ok);
    assertEquals("bob@example.org", resp.followTargetJid);
    assertEquals(1, editorEvents.size());
    assertTrue(editorEvents.get(0).follow);
    assertEquals(appFile.toUri().toString(), editorEvents.get(0).uri);
    assertEquals(1, viewportEvents.size());
    assertTrue(viewportEvents.get(0).follow);
    assertEquals(2, viewportEvents.get(0).startLine);

    SessionInfo followedSession = rpc.getSession(new EmptyParams()).get();
    assertEquals("bob@example.org", followedSession.followTargetJid);
    assertTrue(followedSession.participants.get(1).isFollowed);

    // Leaving clears followTargetJid
    rpc.clearFollowIfMatches(bob);
    SessionInfo afterLeft = rpc.getSession(new EmptyParams()).get();
    assertEquals(null, afterLeft.followTargetJid);
    assertFalse(afterLeft.participants.get(1).isFollowed);
    rpc.shutdown();
  }

  @Test
  public void testApplyRemoteTextEditOnCrlfBuffer() throws Exception {
    Path root = tempFolder.newFolder("crlf-rp").toPath();
    Path fileOnDisk = root.resolve("Win.java");
    Files.writeString(fileOnDisk, "line0\r\nline1\r\nline2\r\n", StandardCharsets.UTF_8);
    LspReferencePoint rp = new LspReferencePoint("crlf", root);
    IFile file = rp.getFile("Win.java");

    User remote = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());
    List<RemoteEditNotification> edits = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyRemoteEdit(RemoteEditNotification notification) {
            edits.add(notification);
          }
        };

    LspEditorManager em = new LspEditorManager(null, bridge);
    // Client sends LF-normalized text with eol="CRLF"
    em.openLocalDocument(file, "line0\nline1\nline2\n", "CRLF");
    em.applyRemoteTextEdit(
        TextEditActivity.buildTextEditActivity(
            remote, new TextPosition(2, 0), "UPDATED", "line2", file));

    assertEquals(1, edits.size());
    assertEquals(2, edits.get(0).range.start.line);
    assertEquals(0, edits.get(0).range.start.character);
    assertEquals("line0\nline1\nUPDATED\n", em.getContent(file));

    em.saveEditors(rp);
    assertEquals("line0\r\nline1\r\nUPDATED\r\n", Files.readString(fileOnDisk, StandardCharsets.UTF_8));
  }

  @Test
  public void testParseUriPathRejectsNonFileSchemesAndEditorOpenDoesNotThrow() throws Exception {
    assertEquals(null, SarosRpcService.parseUriPath("untitled:Untitled-1"));
    assertEquals(null, SarosRpcService.parseUriPath("git:/repo/Main.java"));
    assertEquals(null, SarosRpcService.parseUriPath("not a uri"));
    assertEquals(null, SarosRpcService.parseUriPath(""));

    Path root = tempFolder.newFolder("uri-safety").toPath();
    Path file = root.resolve("Hello.java");
    Files.writeString(file, "class Hello {}\n", StandardCharsets.UTF_8);
    assertEquals(file.toAbsolutePath().normalize(), SarosRpcService.parseUriPath(file.toUri().toString()));

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, new LspWorkspace(), null);
    EditorOpenParams open = new EditorOpenParams();
    open.uri = "untitled:Untitled-1";
    open.text = "scratch";
    EditorOpenResponse resp = rpc.editorOpen(open).get();
    assertTrue(resp.ok);
    assertFalse(resp.shared);
    rpc.shutdown();
  }

  @Test
  public void testShareTreeBuilderPersistsExcludeUnlistedRootFilesAndTopLevelIncludes()
      throws Exception {
    Path root = tempFolder.newFolder("share-builder-root").toPath();
    Files.createDirectories(root.resolve("src"));
    Files.createDirectories(root.resolve(".git"));
    Files.writeString(root.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("README.md"), "# demo\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("debug.log"), "noise\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("src/Keep.java"), "class Keep {}\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("src/Skip.java"), "class Skip {}\n", StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".git/HEAD"), "ref: main\n", StandardCharsets.UTF_8);

    LspReferencePoint rp = new LspReferencePoint("sb", root);
    ShareSelectionFilter saved =
        ShareTreeBuilder.saveExcludedPaths(rp, root, List.of("src/Skip.java"));
    assertTrue(saved.isExcludeUnlistedRootFiles());
    assertTrue(saved.getExplicitlyIncluded().contains(java.nio.file.Paths.get("src")));
    assertTrue(saved.getExplicitlyIncluded().contains(java.nio.file.Paths.get("README.md")));
    assertFalse(saved.getExplicitlyIncluded().contains(java.nio.file.Paths.get("debug.log")));
    assertFalse(saved.getExplicitlyIncluded().contains(java.nio.file.Paths.get(".git")));
    assertTrue(saved.apply(java.nio.file.Paths.get("src/Skip.java"), false));
    assertFalse(saved.apply(java.nio.file.Paths.get("src/NewFile.java"), false));
    assertTrue(saved.apply(java.nio.file.Paths.get("unlisted-root.txt"), false));

    ShareSelectionFilter reloaded = ShareSelectionFilter.load(root);
    assertNotNull(reloaded);
    assertTrue(reloaded.isExcludeUnlistedRootFiles());
    assertTrue(reloaded.apply(java.nio.file.Paths.get("unlisted-root.txt"), false));
  }

  @Test
  public void testAcceptResourcesDefaultFilterSetsExcludeUnlistedRootFiles() throws Exception {
    Path srcProjectDir = tempFolder.newFolder("accept-default-src").toPath();
    Files.createDirectories(srcProjectDir.resolve("src"));
    Files.writeString(srcProjectDir.resolve("pom.xml"), "<project/>", StandardCharsets.UTF_8);
    Files.writeString(srcProjectDir.resolve("src/Main.java"), "class Main {}", StandardCharsets.UTF_8);
    LspReferencePoint srcRp = new LspReferencePoint("def", srcProjectDir);
    FileList fileList =
        FileListFactory.createFileList(srcRp, new NullChecksumCache(), new NullProgressMonitor());
    ResourceNegotiationData data =
        new ResourceNegotiationData("rp-def", "def", fileList, Collections.emptyMap());

    Path targetDir = tempFolder.getRoot().toPath().resolve("accept-default-target");
    LspWorkspace ws = new LspWorkspace();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-def").anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(null).anyTimes();
    EasyMock.replay(session, sm);

    CountDownLatch runLatch = new CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<ShareSelectionFilter> seen =
        new java.util.concurrent.atomic.AtomicReference<>();
    AbstractIncomingResourceNegotiation stubNeg =
        new AbstractIncomingResourceNegotiation(
            new JID("host@example.org"),
            "neg-def",
            List.of(data),
            sm,
            session,
            null,
            ws,
            null,
            null,
            null,
            null) {
          @Override
          protected void transfer(
              IProgressMonitor monitor,
              java.util.Map<String, IReferencePoint> mapping,
              List<FileList> missingFiles) {}

          @Override
          public ResourceNegotiation.Status run(
              java.util.Map<String, IReferencePoint> mapping, IProgressMonitor monitor) {
            seen.set(ShareSelectionRegistry.getFilter(mapping.get("rp-def")));
            runLatch.countDown();
            return ResourceNegotiation.Status.OK;
          }
        };

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, ws, null);
    rpc.setSessionManager(sm);
    rpc.putIncomingResourceNegotiation("neg-def", stubNeg);

    AcceptResourcesParams params = new AcceptResourcesParams();
    params.negotiationId = "neg-def";
    params.folderMappings.put("rp-def", targetDir.toString());
    assertTrue(rpc.acceptResources(params).get().ok);
    assertTrue(runLatch.await(5, TimeUnit.SECONDS));

    ShareSelectionFilter filter = seen.get();
    assertNotNull(filter);
    assertTrue(filter.isExcludeUnlistedRootFiles());
    assertTrue(filter.getExplicitlyIncluded().contains(java.nio.file.Paths.get("src")));
    assertTrue(filter.getExplicitlyIncluded().contains(java.nio.file.Paths.get("pom.xml")));
    assertFalse(filter.apply(java.nio.file.Paths.get("src/AddedLater.java"), false));
    assertTrue(filter.apply(java.nio.file.Paths.get("unlisted-root.txt"), false));
    assertNotNull(ShareSelectionFilter.load(targetDir));
    rpc.shutdown();
  }

  @Test
  public void testDisconnectAccountLeavesActiveSessionBeforeDisconnect() throws Exception {
    List<String> callOrder = new ArrayList<>();
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    sm.stopSession(SessionEndReason.LOCAL_USER_LEFT);
    EasyMock.expectLastCall()
        .andAnswer(
            () -> {
              callOrder.add("stopSession");
              return null;
            });
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);
    assertTrue(rpc.disconnectAccount(new EmptyParams()).get().ok);
    assertEquals(List.of("stopSession"), callOrder);
    EasyMock.verify(sm);
    rpc.shutdown();
  }

  @Test
  public void testFilesCreatedPushesResourceStatesForIgnoredRootFile() throws Exception {
    Path root = tempFolder.newFolder("ignored-root-push").toPath();
    Path ignoredNewRoot = root.resolve("local-only.txt");
    Files.writeString(ignoredNewRoot, "local", StandardCharsets.UTF_8);
    ShareSelectionFilter.save(
        root, new ShareSelectionFilter(Collections.emptySet(), Collections.emptySet(), true));

    LspWorkspace ws = new LspWorkspace();
    LspReferencePoint rp = ws.registerReferencePoint("irp", root);
    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    List<ResourceStatesResponse> pushes = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyResourceStatesChanged(ResourceStatesResponse params) {
            pushes.add(params);
          }
        };

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(bridge, null, ws, null);
    rpc.setSessionManager(sm);

    assertTrue(
        rpc.filesCreated(new FilesUriListParams(List.of(ignoredNewRoot.toUri().toString())))
            .get()
            .ok);
    assertEquals(1, pushes.size());
    assertTrue(pushes.get(0).excludedPaths.contains(ignoredNewRoot.toString()));
    assertFalse(pushes.get(0).sharedPaths.contains(ignoredNewRoot.toString()));
    rpc.shutdown();
  }

  @Test
  public void testRemoteColorInfoOnlyPushesSessionChangedDuringActiveSession() {
    List<ColorChangedNotification> colorEvents = new ArrayList<>();
    List<SessionChangedNotification> sessionEvents = new ArrayList<>();
    LspClientBridge bridge =
        new LspClientBridge() {
          @Override
          public void notifyColorChanged(ColorChangedNotification notification) {
            colorEvents.add(notification);
          }

          @Override
          public void notifySessionChanged(SessionChangedNotification notification) {
            sessionEvents.add(notification);
          }
        };

    java.util.concurrent.atomic.AtomicReference<InfoManager.JidInfoListener> captured =
        new java.util.concurrent.atomic.AtomicReference<>();
    IReceiver niceReceiver = EasyMock.createNiceMock(IReceiver.class);
    EasyMock.replay(niceReceiver);
    XMPPConnectionService connSvc = new XMPPConnectionService(null, null);
    SubscriptionHandler subHandler = new SubscriptionHandler(connSvc);
    XMPPContactsService contactsSvc = new XMPPContactsService(connSvc, subHandler);
    InfoManager fakeInfoManager =
        new InfoManager(niceReceiver, null, contactsSvc) {
          @Override
          public void addJidInfoListener(JidInfoListener listener) {
            captured.set(listener);
          }
        };

    User local = new User(new JID("alice@example.org/res"), true, true, new PreferenceStore());
    User bob = new User(new JID("bob@example.org/Saros"), false, false, new PreferenceStore());
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-color").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(true).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andReturn(true).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local, bob)).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.emptySet()).anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(null).anyTimes();
    EasyMock.expect(session.getComponent(saros.editor.remote.UserEditorStateManager.class))
        .andReturn(null)
        .anyTimes();

    java.util.concurrent.atomic.AtomicReference<ISarosSession> activeSession =
        new java.util.concurrent.atomic.AtomicReference<>(null);
    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andAnswer(activeSession::get).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(bridge, null, new LspWorkspace(), null);
    rpc.setSessionManager(sm);
    rpc.setInfoManager(fakeInfoManager);

    InfoManager.JidInfoListener listener = captured.get();
    assertNotNull(listener);

    // No active session -> color notification fires, sessionChanged does NOT
    listener.infoChanged(new JID("bob@example.org/Saros"), "color_hex", "#11aa22");
    assertEquals(1, colorEvents.size());
    assertEquals("#11AA22", colorEvents.get(0).colorHex);
    assertFalse(colorEvents.get(0).isLocal);
    assertTrue(sessionEvents.isEmpty());

    // Active session -> color notification AND sessionChanged both fire with updated color
    activeSession.set(session);
    listener.infoChanged(new JID("bob@example.org/Saros"), "color_hex", "#33bb44");
    assertEquals(2, colorEvents.size());
    assertEquals("#33BB44", colorEvents.get(1).colorHex);
    assertEquals(1, sessionEvents.size());
    assertNotNull(sessionEvents.get(0).session);
    assertEquals("sess-color", sessionEvents.get(0).session.id);
    assertEquals("#33BB44", sessionEvents.get(0).session.participants.get(1).colorHex);
    rpc.shutdown();
  }

  @Test
  public void testIncludeAndExcludeResourceEnforcesWriteAccess() throws Exception {
    Path root = tempFolder.newFolder("write-access-sync").toPath();
    Path sharedFile = root.resolve("Shared.java");
    Path excludedFile = root.resolve("Local.java");
    Files.writeString(sharedFile, "class Shared {}\n", StandardCharsets.UTF_8);
    Files.writeString(excludedFile, "class Local {}\n", StandardCharsets.UTF_8);

    LspReferencePoint rp = new LspReferencePoint("wa", root);
    ShareSelectionFilter initial =
        new ShareSelectionFilter(
            Collections.emptySet(),
            Collections.singleton(java.nio.file.Paths.get("Local.java")),
            false);
    ShareSelectionRegistry.setFilter(rp, initial);
    ShareSelectionFilter.save(root, initial);

    User local = new User(new JID("alice@example.org/res"), false, true, new PreferenceStore());
    AtomicBoolean hasWriteAccess = new AtomicBoolean(false);
    List<IActivity> emitted = new ArrayList<>();
    LspEditorManager em = new LspEditorManager(null, new LspClientBridge());
    em.addActivityListener(emitted::add);

    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    EasyMock.expect(session.getID()).andReturn("sess-wa").anyTimes();
    EasyMock.expect(session.isHost()).andReturn(false).anyTimes();
    EasyMock.expect(session.hasWriteAccess()).andAnswer(hasWriteAccess::get).anyTimes();
    EasyMock.expect(session.getHost()).andReturn(local).anyTimes();
    EasyMock.expect(session.getLocalUser()).andReturn(local).anyTimes();
    EasyMock.expect(session.getUsers()).andReturn(List.of(local)).anyTimes();
    EasyMock.expect(session.getReferencePoints()).andReturn(Collections.singleton(rp)).anyTimes();
    EasyMock.expect(session.getReferencePointId(rp)).andReturn("rp-wa").anyTimes();
    EasyMock.expect(session.getComponent(LspEditorManager.class)).andReturn(em).anyTimes();
    EasyMock.expect(session.getComponent(saros.concurrent.watchdog.ConsistencyWatchdogClient.class))
        .andReturn(null)
        .anyTimes();
    EasyMock.expect(session.getConcurrentDocumentClient()).andReturn(null).anyTimes();

    ShareSelectionManager ssm = new ShareSelectionManager(session, null, null);
    ssm.addActivityListener(emitted::add);
    EasyMock.expect(session.getComponent(ShareSelectionManager.class)).andReturn(ssm).anyTimes();

    ISarosSessionManager sm = EasyMock.createMock(ISarosSessionManager.class);
    EasyMock.expect(sm.getSession()).andReturn(session).anyTimes();
    EasyMock.replay(session, sm);

    SarosRpcService rpc = new SarosRpcService(new LspClientBridge(), null, null, null);
    rpc.setSessionManager(sm);

    // Read-only user: both includeResource and excludeResource are rejected
    assertFalse(rpc.getSession(new EmptyParams()).get().hasWriteAccess);
    OkResponse incDenied =
        rpc.includeResource(new EditorUriParams(excludedFile.toUri().toString())).get();
    OkResponse excDenied =
        rpc.excludeResource(new EditorUriParams(sharedFile.toUri().toString())).get();
    assertFalse(incDenied.ok);
    assertTrue(incDenied.error.contains("Write access"));
    assertFalse(excDenied.ok);
    assertTrue(excDenied.error.contains("Write access"));
    assertTrue(rp.getFile("Local.java").isIgnored());
    assertFalse(rp.getFile("Shared.java").isIgnored());
    assertTrue(emitted.isEmpty());

    // Write-access user: both succeed and emit ShareSelectionActivity
    hasWriteAccess.set(true);
    local.setPermission(User.Permission.WRITE_ACCESS);
    assertTrue(rpc.getSession(new EmptyParams()).get().hasWriteAccess);
    assertTrue(rpc.includeResource(new EditorUriParams(excludedFile.toUri().toString())).get().ok);
    assertFalse(rp.getFile("Local.java").isIgnored());
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof ShareSelectionActivity
                        && ((ShareSelectionActivity) a).getAction()
                            == ShareSelectionActivity.Action.INCLUDE));

    emitted.clear();
    assertTrue(rpc.excludeResource(new EditorUriParams(sharedFile.toUri().toString())).get().ok);
    assertTrue(rp.getFile("Shared.java").isIgnored());
    assertTrue(
        emitted.stream()
            .anyMatch(
                a ->
                    a instanceof ShareSelectionActivity
                        && ((ShareSelectionActivity) a).getAction()
                            == ShareSelectionActivity.Action.EXCLUDE));
    rpc.shutdown();
  }
}
