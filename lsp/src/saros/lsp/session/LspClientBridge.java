package saros.lsp.session;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.MessageType;
import saros.lsp.extensions.client.ISarosLanguageClient;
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

/**
 * Thread-safe bridge allowing Saros core/LSP components to send notifications to the connected
 * {@link ISarosLanguageClient} without holding stale references.
 */
public class LspClientBridge {

  private final AtomicReference<ISarosLanguageClient> clientRef = new AtomicReference<>();

  public void setClient(ISarosLanguageClient client) {
    clientRef.set(client);
  }

  public ISarosLanguageClient getClient() {
    return clientRef.get();
  }

  public void notifyConnectionState(ConnectionStateNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.connectionStateChanged(notification);
    }
  }

  public void notifyContactsChanged(ContactsChangedNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.contactsChanged(notification);
    }
  }

  public void notifySubscriptionRequest(SubscriptionRequestNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.subscriptionRequest(notification);
    }
  }

  public void notifyColorChanged(ColorChangedNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.colorChanged(notification);
    }
  }

  public void notifySessionChanged(SessionChangedNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.sessionChanged(notification);
    }
  }

  public void notifyIncomingInvite(IncomingInviteNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.incomingInvite(notification);
    }
  }

  public void notifyIncomingResources(IncomingResourcesNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.incomingResources(notification);
    }
  }

  public void notifyRemoteEdit(RemoteEditNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.remoteEdit(notification);
    }
  }

  public void notifyRemoteSelection(RemoteSelectionNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.remoteSelection(notification);
    }
  }

  public void notifyRemoteViewport(RemoteViewportNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.remoteViewport(notification);
    }
  }

  public void notifyRemoteEditorActivity(RemoteEditorActivityNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.remoteEditorActivity(notification);
    }
  }

  public void notifyChatMessage(ChatMessageInfo message) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.chatMessage(message);
    }
  }

  public void notifyIncomingFileTransfer(IncomingFileTransferNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.incomingFileTransfer(notification);
    }
  }

  public void notifyFileTransferStatus(FileTransferStatusNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null) {
      c.fileTransferStatus(notification);
    }
  }

  public void notifyResourceStatesChanged(ResourceStatesResponse states) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null && states != null) {
      c.resourceStatesChanged(states);
    }
  }

  public void notifyPreSyncPrompt(PreSyncPromptNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null && notification != null) {
      c.preSyncPrompt(notification);
    }
  }

  public void notifyPreSyncMergePrompt(PreSyncMergePromptNotification notification) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null && notification != null) {
      c.preSyncMergePrompt(notification);
    }
  }

  public CompletableFuture<OverwritePromptResponse> promptOverwrite(OverwritePromptParams params) {
    ISarosLanguageClient c = clientRef.get();
    if (c == null) {
      return CompletableFuture.completedFuture(new OverwritePromptResponse("backup"));
    }
    try {
      CompletableFuture<OverwritePromptResponse> future = c.promptOverwrite(params);
      return future != null
          ? future
          : CompletableFuture.completedFuture(new OverwritePromptResponse("backup"));
    } catch (RuntimeException e) {
      return CompletableFuture.completedFuture(new OverwritePromptResponse("backup"));
    }
  }

  public void showMessage(MessageType type, String message) {
    ISarosLanguageClient c = clientRef.get();
    if (c != null && message != null) {
      c.showMessage(new MessageParams(type, message));
    }
  }
}
