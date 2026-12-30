package saros.lsp;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.log4j.Logger;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;
import saros.lsp.extensions.ISarosLanguageServer;
import saros.lsp.extensions.client.ISarosLanguageClient;
import saros.lsp.extensions.client.ISarosLanguageClientAware;
import saros.lsp.protocol.SarosProtocol.AcceptResourcesParams;
import saros.lsp.protocol.SarosProtocol.AccountIdParams;
import saros.lsp.protocol.SarosProtocol.AccountInfo;
import saros.lsp.protocol.SarosProtocol.AccountKeyParams;
import saros.lsp.protocol.SarosProtocol.AccountListResponse;
import saros.lsp.protocol.SarosProtocol.AddAccountParams;
import saros.lsp.protocol.SarosProtocol.AddAccountV2Params;
import saros.lsp.protocol.SarosProtocol.AddFolderParams;
import saros.lsp.protocol.SarosProtocol.ChangePermissionParams;
import saros.lsp.protocol.SarosProtocol.ChatHistoryResponse;
import saros.lsp.protocol.SarosProtocol.ChatSendParams;
import saros.lsp.protocol.SarosProtocol.ChatThreadParams;
import saros.lsp.protocol.SarosProtocol.ConnectParams;
import saros.lsp.protocol.SarosProtocol.ConnectResponse;
import saros.lsp.protocol.SarosProtocol.ContactInfo;
import saros.lsp.protocol.SarosProtocol.ContactJidParams;
import saros.lsp.protocol.SarosProtocol.ContactNicknameParams;
import saros.lsp.protocol.SarosProtocol.EditorEditParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenResponse;
import saros.lsp.protocol.SarosProtocol.EditorSelectionParams;
import saros.lsp.protocol.SarosProtocol.EditorUriParams;
import saros.lsp.protocol.SarosProtocol.EditorViewportParams;
import saros.lsp.protocol.SarosProtocol.EditAccountParams;
import saros.lsp.protocol.SarosProtocol.EmptyParams;
import saros.lsp.protocol.SarosProtocol.FilesRenamedParams;
import saros.lsp.protocol.SarosProtocol.FilesUriListParams;
import saros.lsp.protocol.SarosProtocol.FolderPathParams;
import saros.lsp.protocol.SarosProtocol.FollowParams;
import saros.lsp.protocol.SarosProtocol.FollowResponse;
import saros.lsp.protocol.SarosProtocol.InviteParams;
import saros.lsp.protocol.SarosProtocol.JumpToUserResponse;
import saros.lsp.protocol.SarosProtocol.NegotiationIdParams;
import saros.lsp.protocol.SarosProtocol.OkResponse;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeApplyParams;
import saros.lsp.protocol.SarosProtocol.PreSyncResolveParams;
import saros.lsp.protocol.SarosProtocol.PreferencesInfo;
import saros.lsp.protocol.SarosProtocol.ResourceStatesResponse;
import saros.lsp.protocol.SarosProtocol.RespondFileTransferParams;
import saros.lsp.protocol.SarosProtocol.RespondSubscriptionParams;
import saros.lsp.protocol.SarosProtocol.SendFileParams;
import saros.lsp.protocol.SarosProtocol.SessionInfo;
import saros.lsp.protocol.SarosProtocol.SetShareFilterParams;
import saros.lsp.protocol.SarosProtocol.SetShareFilterResponse;
import saros.lsp.protocol.SarosProtocol.ShareTreeNode;
import saros.lsp.protocol.SarosProtocol.SoundPreviewParams;
import saros.lsp.protocol.SarosProtocol.StartSessionParams;
import saros.lsp.service.LspTextDocumentService;
import saros.lsp.service.LspWorkspaceService;
import saros.lsp.service.SarosRpcService;
import saros.lsp.session.LspClientBridge;

/** Implementation of the Saros Language Server wiring {@code saros.core} and {@code saros/*} RPC. */
public class SarosLanguageServer implements ISarosLanguageServer, ISarosLanguageClientAware {

  private static final Logger log = Logger.getLogger(SarosLanguageServer.class);

  private final LspClientBridge clientBridge = new LspClientBridge();
  private final LspApplicationLifecycle lifecycle = new LspApplicationLifecycle(clientBridge);
  private final SarosRpcService rpcService = new SarosRpcService(clientBridge);
  private final LspTextDocumentService textDocumentService = new LspTextDocumentService(rpcService);
  private final LspWorkspaceService workspaceService = new LspWorkspaceService();
  private volatile boolean initialized;

  @Override
  public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
    ensureCoreStarted();
    ServerCapabilities capabilities = new ServerCapabilities();
    capabilities.setTextDocumentSync(TextDocumentSyncKind.Incremental);
    log.info("SarosLanguageServer initialized");
    return CompletableFuture.completedFuture(new InitializeResult(capabilities));
  }

  private synchronized void ensureCoreStarted() {
    if (initialized) {
      return;
    }
    try {
      lifecycle.start();
      rpcService.bindContext(lifecycle.getContainerContext());
      initialized = true;
    } catch (RuntimeException e) {
      log.error("Failed to start Saros core context", e);
      throw e;
    }
  }

  @Override
  public CompletableFuture<Object> shutdown() {
    log.info("SarosLanguageServer shutting down");
    rpcService.shutdown();
    if (initialized) {
      lifecycle.stop();
      initialized = false;
    }
    return CompletableFuture.completedFuture(null);
  }

  @Override
  public void exit() {
    log.info("SarosLanguageServer exiting");
  }

  @Override
  public TextDocumentService getTextDocumentService() {
    return textDocumentService;
  }

  @Override
  public WorkspaceService getWorkspaceService() {
    return workspaceService;
  }

  @Override
  public void connect(ISarosLanguageClient client) {
    clientBridge.setClient(client);
  }

  // ---- Accounts & Connection ----

  @Override
  public CompletableFuture<List<AccountInfo>> listAccounts(EmptyParams params) {
    return rpcService.listAccounts(params);
  }

  @Override
  public CompletableFuture<AccountInfo> addAccount(AddAccountParams params) {
    return rpcService.addAccount(params);
  }

  @Override
  public CompletableFuture<OkResponse> removeAccount(AccountIdParams params) {
    return rpcService.removeAccount(params);
  }

  @Override
  public CompletableFuture<AccountInfo> setActiveAccount(AccountIdParams params) {
    return rpcService.setActiveAccount(params);
  }

  @Override
  public CompletableFuture<ConnectResponse> connectAccount(ConnectParams params) {
    return rpcService.connectAccount(params);
  }

  @Override
  public CompletableFuture<OkResponse> disconnectAccount(EmptyParams params) {
    return rpcService.disconnectAccount(params);
  }

  @Override
  public CompletableFuture<AccountListResponse> listAccountsV2(EmptyParams params) {
    return rpcService.listAccountsV2(params);
  }

  @Override
  public CompletableFuture<OkResponse> addAccountV2(AddAccountV2Params params) {
    return rpcService.addAccountV2(params);
  }

  @Override
  public CompletableFuture<OkResponse> editAccount(EditAccountParams params) {
    return rpcService.editAccount(params);
  }

  @Override
  public CompletableFuture<OkResponse> deleteAccount(AccountKeyParams params) {
    return rpcService.deleteAccount(params);
  }

  @Override
  public CompletableFuture<OkResponse> setDefaultAccount(AccountKeyParams params) {
    return rpcService.setDefaultAccount(params);
  }

  @Override
  public CompletableFuture<ConnectResponse> connect(ConnectParams params) {
    return rpcService.connectAccount(params);
  }

  // ---- Contacts & Subscriptions ----

  @Override
  public CompletableFuture<List<ContactInfo>> listContacts(EmptyParams params) {
    return rpcService.listContacts(params);
  }

  @Override
  public CompletableFuture<OkResponse> addContact(ContactNicknameParams params) {
    return rpcService.addContact(params);
  }

  @Override
  public CompletableFuture<OkResponse> acceptSubscription(ContactNicknameParams params) {
    return rpcService.acceptSubscription(params);
  }

  @Override
  public CompletableFuture<OkResponse> declineSubscription(ContactJidParams params) {
    return rpcService.declineSubscription(params);
  }

  @Override
  public CompletableFuture<OkResponse> requestSubscription(ContactJidParams params) {
    return rpcService.requestSubscription(params);
  }

  @Override
  public CompletableFuture<OkResponse> respondSubscription(RespondSubscriptionParams params) {
    return rpcService.respondSubscription(params);
  }

  @Override
  public CompletableFuture<OkResponse> renameContactV2(ContactNicknameParams params) {
    return rpcService.renameContact(params);
  }

  @Override
  public CompletableFuture<OkResponse> deleteContact(ContactJidParams params) {
    return rpcService.deleteContact(params);
  }

  @Override
  public CompletableFuture<OkResponse> changePermission(ChangePermissionParams params) {
    return rpcService.changePermission(params);
  }

  @Override
  public CompletableFuture<OkResponse> kickUser(ContactJidParams params) {
    return rpcService.kickUser(params);
  }

  @Override
  public CompletableFuture<JumpToUserResponse> jumpToUser(ContactJidParams params) {
    return rpcService.jumpToUser(params);
  }

  @Override
  public CompletableFuture<OkResponse> removeContact(ContactJidParams params) {
    return rpcService.removeContact(params);
  }

  @Override
  public CompletableFuture<OkResponse> renameContact(ContactNicknameParams params) {
    return rpcService.renameContact(params);
  }

  // ---- Preferences ----

  @Override
  public CompletableFuture<PreferencesInfo> getPreferences(EmptyParams params) {
    return rpcService.getPreferences(params);
  }

  @Override
  public CompletableFuture<PreferencesInfo> setPreferences(PreferencesInfo params) {
    return rpcService.setPreferences(params);
  }

  // ---- Session & Sharing ----

  @Override
  public CompletableFuture<SessionInfo> getSession(EmptyParams params) {
    return rpcService.getSession(params);
  }

  @Override
  public CompletableFuture<SessionInfo> startSession(StartSessionParams params) {
    return rpcService.startSession(params);
  }

  @Override
  public CompletableFuture<OkResponse> leaveSession(EmptyParams params) {
    return rpcService.leaveSession(params);
  }

  @Override
  public CompletableFuture<SessionInfo> addFolder(AddFolderParams params) {
    return rpcService.addFolder(params);
  }

  @Override
  public CompletableFuture<OkResponse> invite(InviteParams params) {
    return rpcService.invite(params);
  }

  @Override
  public CompletableFuture<OkResponse> acceptInvite(NegotiationIdParams params) {
    return rpcService.acceptInvite(params);
  }

  @Override
  public CompletableFuture<OkResponse> declineInvite(NegotiationIdParams params) {
    return rpcService.declineInvite(params);
  }

  @Override
  public CompletableFuture<ShareTreeNode> getShareTree(FolderPathParams params) {
    return rpcService.getShareTree(params);
  }

  @Override
  public CompletableFuture<SetShareFilterResponse> setShareFilter(SetShareFilterParams params) {
    return rpcService.setShareFilter(params);
  }

  @Override
  public CompletableFuture<OkResponse> acceptResources(AcceptResourcesParams params) {
    return rpcService.acceptResources(params);
  }

  @Override
  public CompletableFuture<OkResponse> declineResources(NegotiationIdParams params) {
    return rpcService.declineResources(params);
  }

  @Override
  public CompletableFuture<OkResponse> preSyncResolve(PreSyncResolveParams params) {
    return rpcService.preSyncResolve(params);
  }

  @Override
  public CompletableFuture<OkResponse> preSyncMergeApply(PreSyncMergeApplyParams params) {
    return rpcService.preSyncMergeApply(params);
  }

  @Override
  public CompletableFuture<OkResponse> includeResource(EditorUriParams params) {
    return rpcService.includeResource(params);
  }

  @Override
  public CompletableFuture<OkResponse> excludeResource(EditorUriParams params) {
    return rpcService.excludeResource(params);
  }

  @Override
  public CompletableFuture<ResourceStatesResponse> getResourceStates(EmptyParams params) {
    return rpcService.getResourceStates(params);
  }

  @Override
  public CompletableFuture<OkResponse> filesCreated(FilesUriListParams params) {
    return rpcService.filesCreated(params);
  }

  @Override
  public CompletableFuture<OkResponse> filesDeleted(FilesUriListParams params) {
    return rpcService.filesDeleted(params);
  }

  @Override
  public CompletableFuture<OkResponse> filesRenamed(FilesRenamedParams params) {
    return rpcService.filesRenamed(params);
  }

  // ---- Editor / Cursors / Follow ----

  @Override
  public CompletableFuture<EditorOpenResponse> editorOpen(EditorOpenParams params) {
    return rpcService.editorOpen(params);
  }

  @Override
  public CompletableFuture<OkResponse> editorClose(EditorUriParams params) {
    return rpcService.editorClose(params);
  }

  @Override
  public CompletableFuture<OkResponse> editorActivate(EditorUriParams params) {
    return rpcService.editorActivate(params);
  }

  @Override
  public CompletableFuture<OkResponse> editorEdit(EditorEditParams params) {
    return rpcService.editorEdit(params);
  }

  @Override
  public CompletableFuture<OkResponse> editorSelection(EditorSelectionParams params) {
    return rpcService.editorSelection(params);
  }

  @Override
  public CompletableFuture<OkResponse> editorViewport(EditorViewportParams params) {
    return rpcService.editorViewport(params);
  }

  @Override
  public CompletableFuture<FollowResponse> editorFollow(FollowParams params) {
    return rpcService.editorFollow(params);
  }

  // ---- Chat ----

  @Override
  public CompletableFuture<OkResponse> chatSend(ChatSendParams params) {
    return rpcService.chatSend(params);
  }

  @Override
  public CompletableFuture<ChatHistoryResponse> chatOpenDirect(ContactJidParams params) {
    return rpcService.chatOpenDirect(params);
  }

  @Override
  public CompletableFuture<ChatHistoryResponse> chatGetHistory(ChatThreadParams params) {
    return rpcService.chatGetHistory(params);
  }

  // ---- File Transfer ----

  @Override
  public CompletableFuture<OkResponse> respondFileTransfer(RespondFileTransferParams params) {
    return rpcService.respondFileTransfer(params);
  }

  @Override
  public CompletableFuture<OkResponse> sendFile(SendFileParams params) {
    return rpcService.sendFile(params);
  }

  // ---- Sound ----

  @Override
  public CompletableFuture<OkResponse> previewSound(SoundPreviewParams params) {
    return rpcService.previewSound(params);
  }
}
