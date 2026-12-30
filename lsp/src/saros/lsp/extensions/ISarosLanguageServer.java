package saros.lsp.extensions;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.LanguageServer;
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

/**
 * Interface of the Saros language server extending LSP {@link LanguageServer} with the {@code
 * saros/*} JSON-RPC extension contract.
 */
public interface ISarosLanguageServer extends LanguageServer {

  // ---- Accounts & Connection ----

  @JsonRequest("saros/account/list")
  CompletableFuture<List<AccountInfo>> listAccounts(EmptyParams params);

  @JsonRequest("saros/account/add")
  CompletableFuture<AccountInfo> addAccount(AddAccountParams params);

  @JsonRequest("saros/account/remove")
  CompletableFuture<OkResponse> removeAccount(AccountIdParams params);

  @JsonRequest("saros/account/setActive")
  CompletableFuture<AccountInfo> setActiveAccount(AccountIdParams params);

  @JsonRequest("saros/account/connect")
  CompletableFuture<ConnectResponse> connectAccount(ConnectParams params);

  @JsonRequest("saros/account/disconnect")
  CompletableFuture<OkResponse> disconnectAccount(EmptyParams params);

  @JsonRequest("saros/listAccounts")
  CompletableFuture<AccountListResponse> listAccountsV2(EmptyParams params);

  @JsonRequest("saros/addAccount")
  CompletableFuture<OkResponse> addAccountV2(AddAccountV2Params params);

  @JsonRequest("saros/editAccount")
  CompletableFuture<OkResponse> editAccount(EditAccountParams params);

  @JsonRequest("saros/deleteAccount")
  CompletableFuture<OkResponse> deleteAccount(AccountKeyParams params);

  @JsonRequest("saros/setDefaultAccount")
  CompletableFuture<OkResponse> setDefaultAccount(AccountKeyParams params);

  @JsonRequest("saros/connect")
  CompletableFuture<ConnectResponse> connect(ConnectParams params);

  // ---- Contacts & Subscriptions ----

  @JsonRequest("saros/contacts/list")
  CompletableFuture<List<ContactInfo>> listContacts(EmptyParams params);

  @JsonRequest("saros/contacts/add")
  CompletableFuture<OkResponse> addContact(ContactNicknameParams params);

  @JsonRequest("saros/contacts/acceptSubscription")
  CompletableFuture<OkResponse> acceptSubscription(ContactNicknameParams params);

  @JsonRequest("saros/contacts/declineSubscription")
  CompletableFuture<OkResponse> declineSubscription(ContactJidParams params);

  @JsonRequest("saros/requestSubscription")
  CompletableFuture<OkResponse> requestSubscription(ContactJidParams params);

  @JsonRequest("saros/respondSubscription")
  CompletableFuture<OkResponse> respondSubscription(RespondSubscriptionParams params);

  @JsonRequest("saros/renameContact")
  CompletableFuture<OkResponse> renameContactV2(ContactNicknameParams params);

  @JsonRequest("saros/deleteContact")
  CompletableFuture<OkResponse> deleteContact(ContactJidParams params);

  @JsonRequest("saros/changePermission")
  CompletableFuture<OkResponse> changePermission(ChangePermissionParams params);

  @JsonRequest("saros/kickUser")
  CompletableFuture<OkResponse> kickUser(ContactJidParams params);

  @JsonRequest("saros/jumpToUser")
  CompletableFuture<JumpToUserResponse> jumpToUser(ContactJidParams params);

  @JsonRequest("saros/contacts/remove")
  CompletableFuture<OkResponse> removeContact(ContactJidParams params);

  @JsonRequest("saros/contacts/rename")
  CompletableFuture<OkResponse> renameContact(ContactNicknameParams params);

  // ---- Preferences ----

  @JsonRequest("saros/preferences/get")
  CompletableFuture<PreferencesInfo> getPreferences(EmptyParams params);

  @JsonRequest("saros/preferences/set")
  CompletableFuture<PreferencesInfo> setPreferences(PreferencesInfo params);

  // ---- Session & Sharing ----

  @JsonRequest("saros/session/get")
  CompletableFuture<SessionInfo> getSession(EmptyParams params);

  @JsonRequest("saros/session/start")
  CompletableFuture<SessionInfo> startSession(StartSessionParams params);

  @JsonRequest("saros/session/leave")
  CompletableFuture<OkResponse> leaveSession(EmptyParams params);

  @JsonRequest("saros/session/addFolder")
  CompletableFuture<SessionInfo> addFolder(AddFolderParams params);

  @JsonRequest("saros/session/invite")
  CompletableFuture<OkResponse> invite(InviteParams params);

  @JsonRequest("saros/session/acceptInvite")
  CompletableFuture<OkResponse> acceptInvite(NegotiationIdParams params);

  @JsonRequest("saros/session/declineInvite")
  CompletableFuture<OkResponse> declineInvite(NegotiationIdParams params);

  @JsonRequest("saros/session/getShareTree")
  CompletableFuture<ShareTreeNode> getShareTree(FolderPathParams params);

  @JsonRequest("saros/session/setShareFilter")
  CompletableFuture<SetShareFilterResponse> setShareFilter(SetShareFilterParams params);

  @JsonRequest("saros/session/acceptResources")
  CompletableFuture<OkResponse> acceptResources(AcceptResourcesParams params);

  @JsonRequest("saros/session/declineResources")
  CompletableFuture<OkResponse> declineResources(NegotiationIdParams params);

  @JsonRequest("saros/session/preSyncResolve")
  CompletableFuture<OkResponse> preSyncResolve(PreSyncResolveParams params);

  @JsonRequest("saros/session/preSyncMergeApply")
  CompletableFuture<OkResponse> preSyncMergeApply(PreSyncMergeApplyParams params);

  @JsonRequest("saros/session/includeResource")
  CompletableFuture<OkResponse> includeResource(EditorUriParams params);

  @JsonRequest("saros/session/excludeResource")
  CompletableFuture<OkResponse> excludeResource(EditorUriParams params);

  @JsonRequest("saros/session/resourceStates")
  CompletableFuture<ResourceStatesResponse> getResourceStates(EmptyParams params);

  @JsonRequest("saros/filesystem/filesCreated")
  CompletableFuture<OkResponse> filesCreated(FilesUriListParams params);

  @JsonRequest("saros/filesystem/filesDeleted")
  CompletableFuture<OkResponse> filesDeleted(FilesUriListParams params);

  @JsonRequest("saros/filesystem/filesRenamed")
  CompletableFuture<OkResponse> filesRenamed(FilesRenamedParams params);

  // ---- Editor / Cursors / Follow ----

  @JsonRequest("saros/editor/open")
  CompletableFuture<EditorOpenResponse> editorOpen(EditorOpenParams params);

  @JsonRequest("saros/editor/close")
  CompletableFuture<OkResponse> editorClose(EditorUriParams params);

  @JsonRequest("saros/editor/activate")
  CompletableFuture<OkResponse> editorActivate(EditorUriParams params);

  @JsonRequest("saros/editor/edit")
  CompletableFuture<OkResponse> editorEdit(EditorEditParams params);

  @JsonRequest("saros/editor/selection")
  CompletableFuture<OkResponse> editorSelection(EditorSelectionParams params);

  @JsonRequest("saros/editor/viewport")
  CompletableFuture<OkResponse> editorViewport(EditorViewportParams params);

  @JsonRequest("saros/editor/follow")
  CompletableFuture<FollowResponse> editorFollow(FollowParams params);

  // ---- Chat ----

  @JsonRequest("saros/chat/send")
  CompletableFuture<OkResponse> chatSend(ChatSendParams params);

  @JsonRequest("saros/chat/openDirect")
  CompletableFuture<ChatHistoryResponse> chatOpenDirect(ContactJidParams params);

  @JsonRequest("saros/chat/getHistory")
  CompletableFuture<ChatHistoryResponse> chatGetHistory(ChatThreadParams params);

  // ---- File Transfer ----

  @JsonRequest("saros/respondFileTransfer")
  CompletableFuture<OkResponse> respondFileTransfer(RespondFileTransferParams params);

  @JsonRequest("saros/sendFile")
  CompletableFuture<OkResponse> sendFile(SendFileParams params);

  // ---- Sound ----

  @JsonRequest("saros/sound/preview")
  CompletableFuture<OkResponse> previewSound(SoundPreviewParams params);
}
