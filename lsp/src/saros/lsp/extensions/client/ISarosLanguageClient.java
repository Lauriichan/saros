package saros.lsp.extensions.client;

import java.util.concurrent.CompletableFuture;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.LanguageClient;
import saros.lsp.protocol.SarosProtocol.ChatMessageInfo;
import saros.lsp.protocol.SarosProtocol.ColorChangedNotification;
import saros.lsp.protocol.SarosProtocol.ConnectionStateNotification;
import saros.lsp.protocol.SarosProtocol.ContactsChangedNotification;
import saros.lsp.protocol.SarosProtocol.FileTransferStatusNotification;
import saros.lsp.protocol.SarosProtocol.IncomingFileTransferNotification;
import saros.lsp.protocol.SarosProtocol.IncomingInviteNotification;
import saros.lsp.protocol.SarosProtocol.IncomingResourcesNotification;
import saros.lsp.protocol.SarosProtocol.OverwritePromptParams;
import saros.lsp.protocol.SarosProtocol.OverwritePromptResponse;
import saros.lsp.protocol.SarosProtocol.PreSyncMergePromptNotification;
import saros.lsp.protocol.SarosProtocol.PreSyncPromptNotification;
import saros.lsp.protocol.SarosProtocol.RemoteEditNotification;
import saros.lsp.protocol.SarosProtocol.RemoteEditorActivityNotification;
import saros.lsp.protocol.SarosProtocol.RemoteSelectionNotification;
import saros.lsp.protocol.SarosProtocol.RemoteViewportNotification;
import saros.lsp.protocol.SarosProtocol.ResourceStatesResponse;
import saros.lsp.protocol.SarosProtocol.SessionChangedNotification;
import saros.lsp.protocol.SarosProtocol.SubscriptionRequestNotification;

/** Saros language client interface extending LSP {@link LanguageClient} with Saros notifications. */
public interface ISarosLanguageClient extends LanguageClient {

  @JsonNotification("saros/connectionStateChanged")
  void connectionStateChanged(ConnectionStateNotification params);

  @JsonNotification("saros/contactsChanged")
  void contactsChanged(ContactsChangedNotification params);

  @JsonNotification("saros/subscriptionRequest")
  void subscriptionRequest(SubscriptionRequestNotification params);

  @JsonNotification("saros/colorChanged")
  void colorChanged(ColorChangedNotification params);

  @JsonNotification("saros/sessionChanged")
  void sessionChanged(SessionChangedNotification params);

  @JsonNotification("saros/incomingInvite")
  void incomingInvite(IncomingInviteNotification params);

  @JsonNotification("saros/incomingResources")
  void incomingResources(IncomingResourcesNotification params);

  @JsonNotification("saros/remoteEdit")
  void remoteEdit(RemoteEditNotification params);

  @JsonNotification("saros/remoteSelection")
  void remoteSelection(RemoteSelectionNotification params);

  @JsonNotification("saros/remoteViewport")
  void remoteViewport(RemoteViewportNotification params);

  @JsonNotification("saros/remoteEditorActivity")
  void remoteEditorActivity(RemoteEditorActivityNotification params);

  @JsonNotification("saros/chatMessage")
  void chatMessage(ChatMessageInfo params);

  @JsonNotification("saros/incomingFileTransfer")
  void incomingFileTransfer(IncomingFileTransferNotification params);

  @JsonNotification("saros/fileTransferStatus")
  void fileTransferStatus(FileTransferStatusNotification params);

  @JsonNotification("saros/resourceStatesChanged")
  void resourceStatesChanged(ResourceStatesResponse params);

  @JsonNotification("saros/preSyncPrompt")
  void preSyncPrompt(PreSyncPromptNotification params);

  @JsonNotification("saros/preSyncMergePrompt")
  void preSyncMergePrompt(PreSyncMergePromptNotification params);

  @JsonRequest("saros/promptOverwrite")
  CompletableFuture<OverwritePromptResponse> promptOverwrite(OverwritePromptParams params);
}
