package saros.lsp.service;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.log4j.Logger;
import org.eclipse.lsp4j.MessageType;
import org.jivesoftware.smack.Connection;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.activities.FileActivity;
import saros.activities.FolderCreatedActivity;
import saros.activities.FolderDeletedActivity;
import saros.communication.InfoManager;
import saros.communication.connection.ConnectionHandler;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.context.ContainerContext;
import saros.editor.remote.EditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.LocalBackupUtil;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.lsp.chat.LspChatManager;
import saros.lsp.editor.DocumentPositionConverter;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspFile;
import saros.lsp.filesystem.LspFolder;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.filesystem.ShareTreeBuilder;
import saros.lsp.preferences.LspPreferences;
import saros.lsp.sound.LspSoundPlayer;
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
import saros.lsp.protocol.SarosProtocol.ChatMessageInfo;
import saros.lsp.protocol.SarosProtocol.ChatSendParams;
import saros.lsp.protocol.SarosProtocol.ChatThreadParams;
import saros.lsp.protocol.SarosProtocol.ColorChangedNotification;
import saros.lsp.protocol.SarosProtocol.ConnectParams;
import saros.lsp.protocol.SarosProtocol.ConnectResponse;
import saros.lsp.protocol.SarosProtocol.ConnectionStateNotification;
import saros.lsp.protocol.SarosProtocol.ContactInfo;
import saros.lsp.protocol.SarosProtocol.ContactJidParams;
import saros.lsp.protocol.SarosProtocol.ContactNicknameParams;
import saros.lsp.protocol.SarosProtocol.ContactsChangedNotification;
import saros.lsp.protocol.SarosProtocol.EditorEditParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenResponse;
import saros.lsp.protocol.SarosProtocol.EditorSelectionParams;
import saros.lsp.protocol.SarosProtocol.EditorUriParams;
import saros.lsp.protocol.SarosProtocol.EditorViewportParams;
import saros.lsp.protocol.SarosProtocol.EditAccountParams;
import saros.lsp.protocol.SarosProtocol.EmptyParams;
import saros.lsp.protocol.SarosProtocol.FileRenameEntry;
import saros.lsp.protocol.SarosProtocol.FileTransferStatusNotification;
import saros.lsp.protocol.SarosProtocol.FilesRenamedParams;
import saros.lsp.protocol.SarosProtocol.FilesUriListParams;
import saros.lsp.protocol.SarosProtocol.FolderPathParams;
import saros.lsp.protocol.SarosProtocol.FollowParams;
import saros.lsp.protocol.SarosProtocol.FollowResponse;
import saros.lsp.protocol.SarosProtocol.IncomingFileTransferNotification;
import saros.lsp.protocol.SarosProtocol.IncomingFolderEntry;
import saros.lsp.protocol.SarosProtocol.IncomingInviteNotification;
import saros.lsp.protocol.SarosProtocol.IncomingResourcesNotification;
import saros.lsp.protocol.SarosProtocol.InviteParams;
import saros.lsp.protocol.SarosProtocol.JumpToUserResponse;
import saros.lsp.protocol.SarosProtocol.NegotiationIdParams;
import saros.lsp.protocol.SarosProtocol.OkResponse;
import saros.lsp.protocol.SarosProtocol.ParticipantInfo;
import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.PreSyncEntryInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeApplyParams;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeHunkInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncMergeItemInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncMergePromptNotification;
import saros.lsp.protocol.SarosProtocol.PreSyncProjectInfo;
import saros.lsp.protocol.SarosProtocol.PreSyncPromptNotification;
import saros.lsp.protocol.SarosProtocol.PreSyncResolveParams;
import saros.lsp.protocol.SarosProtocol.PreferencesInfo;
import saros.lsp.protocol.SarosProtocol.ResourceStatesResponse;
import saros.lsp.protocol.SarosProtocol.RespondFileTransferParams;
import saros.lsp.protocol.SarosProtocol.RespondSubscriptionParams;
import saros.lsp.protocol.SarosProtocol.SelectionFilterParams;
import saros.lsp.protocol.SarosProtocol.SendFileParams;
import saros.lsp.protocol.SarosProtocol.SessionChangedNotification;
import saros.lsp.protocol.SarosProtocol.SessionInfo;
import saros.lsp.protocol.SarosProtocol.SetShareFilterParams;
import saros.lsp.protocol.SarosProtocol.SetShareFilterResponse;
import saros.lsp.protocol.SarosProtocol.ShareTreeNode;
import saros.lsp.protocol.SarosProtocol.SharedFolderInfo;
import saros.lsp.protocol.SarosProtocol.SoundPreviewParams;
import saros.lsp.protocol.SarosProtocol.StartSessionParams;
import saros.lsp.protocol.SarosProtocol.SubscriptionRequestNotification;
import saros.monitoring.NullProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.AbstractOutgoingResourceNegotiation;
import saros.negotiation.FileList;
import saros.negotiation.IncomingSessionNegotiation;
import saros.negotiation.NegotiationTools;
import saros.negotiation.OutgoingSessionNegotiation;
import saros.negotiation.ResourceNegotiation;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.SessionNegotiation;
import saros.negotiation.additional_resource_data.ProjectType;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.negotiation.presync.PreSyncMergeHelper;
import saros.negotiation.presync.PreSyncMergeItem;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.PreSyncPlanner;
import saros.negotiation.presync.SyncBaseline;
import saros.net.ConnectionState;
import saros.net.xmpp.IConnectionListener;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;
import saros.net.xmpp.contact.ContactStatus;
import saros.net.xmpp.contact.IContactsUpdate;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.net.xmpp.filetransfer.XMPPFileTransfer;
import saros.net.xmpp.filetransfer.XMPPFileTransferManager;
import saros.net.xmpp.filetransfer.XMPPFileTransferRequest;
import saros.net.xmpp.subscription.SubscriptionHandler;
import saros.net.xmpp.subscription.SubscriptionListener;
import saros.preferences.NicknameDisambiguator;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.INegotiationHandler;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.ShareSelectionManager;
import saros.session.User;
import saros.util.PathUtils;

/**
 * Core RPC handler implementing all {@code saros/*} JSON-RPC methods backed by {@code saros.core}.
 * Also supports a lightweight standalone constructor for unit testing without an XMPP server.
 */
public class SarosRpcService {

  private static final Logger log = Logger.getLogger(SarosRpcService.class);
  private static final String INFO_COLOR_HEX = "color_hex";
  private static final String DEFAULT_COLOR_HEX = "#4A90E2";

  private final LspClientBridgeHolder bridgeHolder;
  private final ExecutorService executor =
      Executors.newCachedThreadPool(
          r -> {
            Thread t = new Thread(r, "saros-lsp-worker");
            t.setDaemon(true);
            return t;
          });

  private volatile ContainerContext context;
  private volatile LspPreferences preferences;
  private volatile LspWorkspace workspace;
  private volatile LspChatManager chatManager;
  private volatile XMPPAccountStore accountStore;
  private volatile ConnectionHandler connectionHandler;
  private volatile XMPPConnectionService connectionService;
  private volatile XMPPContactsService contactsService;
  private volatile SubscriptionHandler subscriptionHandler;
  private volatile XMPPFileTransferManager fileTransferManager;
  private volatile InfoManager infoManager;
  private volatile ISarosSessionManager sessionManager;
  private volatile LspEditorManager standaloneEditorManager;
  private volatile LocalSyncStateStore syncStateStore;

  private final Map<String, XMPPAccount> accountsById = new ConcurrentHashMap<>();
  private final Map<String, IncomingSessionNegotiation> incomingInvites = new ConcurrentHashMap<>();
  private final Map<String, AbstractIncomingResourceNegotiation> incomingResources =
      new ConcurrentHashMap<>();
  private final Map<String, PendingPreSync> pendingPreSync = new ConcurrentHashMap<>();
  private final Map<String, PendingPreSyncMerge> pendingPreSyncMerges = new ConcurrentHashMap<>();
  private final Map<String, XMPPFileTransferRequest> incomingFileTransfers =
      new ConcurrentHashMap<>();
  private final Map<String, String> remoteColorsByBareJid = new ConcurrentHashMap<>();
  private final Map<String, Boolean> contactOnlineState = new ConcurrentHashMap<>();
  private volatile long presenceSoundSuppressUntilMs = 0L;
  private final Set<Path> lastKnownDirs = ConcurrentHashMap.newKeySet();
  private final Set<Path> lastKnownFiles = ConcurrentHashMap.newKeySet();
  private final AtomicInteger pendingOutgoingInvites = new AtomicInteger(0);
  private volatile String localBareJid = "";
  private volatile String followTargetJid;
  private volatile File sharedAccountFile;
  private volatile String sharedAccountKey;
  private volatile long lastAccountFileMtime = -1L;
  private final Object accountReloadLock = new Object();

  private static final class LspClientBridgeHolder {
    final saros.lsp.session.LspClientBridge bridge;

    LspClientBridgeHolder(saros.lsp.session.LspClientBridge bridge) {
      this.bridge = bridge;
    }
  }

  public SarosRpcService(saros.lsp.session.LspClientBridge clientBridge) {
    this.bridgeHolder = new LspClientBridgeHolder(clientBridge);
  }

  /** Test-friendly constructor without starting the full PicoContainer/XMPP runtime. */
  public SarosRpcService(
      saros.lsp.session.LspClientBridge clientBridge,
      LspPreferences preferences,
      LspWorkspace workspace,
      LspChatManager chatManager) {
    this.bridgeHolder = new LspClientBridgeHolder(clientBridge);
    this.preferences = preferences;
    this.workspace = workspace;
    this.chatManager = chatManager;
    this.standaloneEditorManager = new LspEditorManager(null, clientBridge);
    this.standaloneEditorManager.setOnRemoteEditorStateChanged(this::pushSessionChanged);
    this.standaloneEditorManager.setOnResourceTreeChanged(this::pushResourceStatesChanged);
  }

  /** Injects an {@link XMPPAccountStore} for standalone unit testing. */
  public void setAccountStore(XMPPAccountStore accountStore) {
    this.accountStore = accountStore;
  }

  /** Configures the shared {@code config.dat} file and encryption key used for external reload. */
  public void setSharedAccountFile(File accountFile, String secretKey) {
    synchronized (accountReloadLock) {
      this.sharedAccountFile = accountFile;
      this.sharedAccountKey = secretKey;
      this.lastAccountFileMtime =
          accountFile != null && accountFile.isFile() ? accountFile.lastModified() : -1L;
    }
  }

  private static final int MAX_PRE_SYNC_PREVIEW_BYTES = 32 * 1024;

  private static final class PendingPreSync {
    final String negotiationId;
    final AbstractIncomingResourceNegotiation negotiation;
    final Map<String, LspReferencePoint> referencePoints;
    final Map<String, Path> targetDirs;
    final Map<String, ShareSelectionFilter> filters;
    final Map<String, LocalSyncStateStore.Binding> bindings;
    final Map<String, PreSyncAnalysis> analyses;

    PendingPreSync(
        String negotiationId,
        AbstractIncomingResourceNegotiation negotiation,
        Map<String, LspReferencePoint> referencePoints,
        Map<String, Path> targetDirs,
        Map<String, ShareSelectionFilter> filters,
        Map<String, LocalSyncStateStore.Binding> bindings,
        Map<String, PreSyncAnalysis> analyses) {
      this.negotiationId = negotiationId;
      this.negotiation = negotiation;
      this.referencePoints = referencePoints;
      this.targetDirs = targetDirs;
      this.filters = filters;
      this.bindings = bindings;
      this.analyses = analyses;
    }
  }

  private static final class PendingPreSyncMerge {
    final String mergeSessionId;
    final Map<String, PreSyncMergeItem> itemsByKey = new ConcurrentHashMap<>();
    final Map<String, LocalSyncStateStore.Binding> bindings;
    final Map<String, LspReferencePoint> referencePoints;
    final Map<String, Path> targetDirs;

    PendingPreSyncMerge(
        String mergeSessionId,
        List<PreSyncMergeItem> items,
        Map<String, LocalSyncStateStore.Binding> bindings,
        Map<String, LspReferencePoint> referencePoints,
        Map<String, Path> targetDirs) {
      this.mergeSessionId = mergeSessionId;
      this.bindings = bindings != null ? new HashMap<>(bindings) : new HashMap<>();
      this.referencePoints =
          referencePoints != null ? new HashMap<>(referencePoints) : new HashMap<>();
      this.targetDirs = targetDirs != null ? new HashMap<>(targetDirs) : new HashMap<>();
      for (PreSyncMergeItem item : items) {
        itemsByKey.put(mergeItemKey(item.getReferencePointId(), item.getPortablePath()), item);
      }
    }
  }

  private static String mergeItemKey(String rpId, String portableRelPath) {
    return (rpId == null ? "" : rpId) + "\0" + (portableRelPath == null ? "" : portableRelPath);
  }

  /** Injects a custom {@link LocalSyncStateStore} for isolated unit testing. */
  public void setSyncStateStore(LocalSyncStateStore syncStateStore) {
    this.syncStateStore = syncStateStore;
  }

  private LocalSyncStateStore effectiveSyncStateStore() {
    LocalSyncStateStore override = this.syncStateStore;
    return override != null ? override : LocalSyncStateStore.getDefaultInstance();
  }

  /** Injects an {@link InfoManager} for standalone unit testing and registers its listener. */
  public void setInfoManager(InfoManager infoManager) {
    this.infoManager = infoManager;
    registerInfoListener();
  }

  /** Injects an {@link ISarosSessionManager} for standalone unit testing. */
  public void setSessionManager(ISarosSessionManager sessionManager) {
    this.sessionManager = sessionManager;
  }

  /** Registers an incoming resource negotiation entry for standalone unit testing. */
  public void putIncomingResourceNegotiation(
      String id, AbstractIncomingResourceNegotiation negotiation) {
    incomingResources.put(id, negotiation);
  }

  public void bindContext(ContainerContext context) {
    this.context = context;
    if (context == null) {
      return;
    }
    this.preferences = (LspPreferences) context.getComponent(Preferences.class);
    this.workspace = (LspWorkspace) context.getComponent(saros.filesystem.IWorkspace.class);
    this.chatManager = context.getComponent(LspChatManager.class);
    this.accountStore = context.getComponent(XMPPAccountStore.class);
    this.connectionHandler = context.getComponent(ConnectionHandler.class);
    this.connectionService = context.getComponent(XMPPConnectionService.class);
    this.contactsService = context.getComponent(XMPPContactsService.class);
    this.subscriptionHandler = context.getComponent(SubscriptionHandler.class);
    this.fileTransferManager = context.getComponent(XMPPFileTransferManager.class);
    this.infoManager = context.getComponent(InfoManager.class);
    this.sessionManager = context.getComponent(ISarosSessionManager.class);
    setSharedAccountFile(
        saros.lsp.LspApplicationLifecycle.resolveSharedAccountFile(),
        System.getProperty("user.name"));
    if (this.chatManager != null) {
      this.chatManager.setContactsService(this.contactsService);
    }
    if (this.standaloneEditorManager != null) {
      this.standaloneEditorManager.setInfoManager(this.infoManager);
      this.standaloneEditorManager.setPreferences(this.preferences);
      this.standaloneEditorManager.setContactsService(this.contactsService);
      this.standaloneEditorManager.setOnRemoteEditorStateChanged(this::pushSessionChanged);
      this.standaloneEditorManager.setOnResourceTreeChanged(this::pushResourceStatesChanged);
    }

    registerListeners();
  }

  private void registerListeners() {
    if (connectionService != null) {
      connectionService.addListener(
          new IConnectionListener() {
            @Override
            public void connectionStateChanged(Connection connection, ConnectionState state) {
              String jid = null;
              if (connection != null && connection.getUser() != null) {
                jid = new JID(connection.getUser()).getBareJID().toString();
              }
              if (state == ConnectionState.CONNECTED && jid != null) {
                localBareJid = jid;
                if (chatManager != null) {
                  chatManager.setLocalBareJid(jid);
                }
                seedContactOnlineStates();
                presenceSoundSuppressUntilMs = System.currentTimeMillis() + 3000L;
                broadcastLocalColor();
              } else if (state == ConnectionState.NOT_CONNECTED
                  || state == ConnectionState.ERROR) {
                localBareJid = "";
                contactOnlineState.clear();
                presenceSoundSuppressUntilMs = 0L;
              }
              bridgeHolder.bridge.notifyConnectionState(
                  new ConnectionStateNotification(state.name(), jid, null));
            }
          });
    }

    if (contactsService != null) {
      contactsService.addListener(
          new IContactsUpdate() {
            @Override
            public void update(Optional<XMPPContact> contact, UpdateType updateType) {
              handleContactPresenceUpdate(contact, updateType);
              bridgeHolder.bridge.notifyContactsChanged(
                  new ContactsChangedNotification(buildContactsList()));
            }
          });
    }

    if (subscriptionHandler != null) {
      subscriptionHandler.addSubscriptionListener(
          new SubscriptionListener() {
            @Override
            public void subscriptionRequestReceived(JID jid) {
              if (jid != null) {
                bridgeHolder.bridge.notifySubscriptionRequest(
                    new SubscriptionRequestNotification(jid.getBareJID().toString()));
              }
            }

            @Override
            public void subscriptionCanceled(JID jid) {
              bridgeHolder.bridge.notifyContactsChanged(
                  new ContactsChangedNotification(buildContactsList()));
            }
          });
    }

    if (fileTransferManager != null) {
      fileTransferManager.setDefaultHandler(this::handleIncomingFileTransfer);
    }

    registerInfoListener();

    if (sessionManager != null) {
      registerNegotiationHandler();

      sessionManager.addSessionLifecycleListener(
          new ISessionLifecycleListener() {
            @Override
            public void sessionStarted(ISarosSession session) {
              session.addListener(
                  new ISessionListener() {
                    @Override
                    public void userJoined(User user) {
                      boolean notifyChat = chatManager != null && !user.isLocal();
                      String bare = user.getJID().getBareJID().toString();
                      runAsync(
                          "userJoined",
                          () -> {
                            if (notifyChat) {
                              chatManager.recordSystemMessage(
                                  LspChatManager.SESSION_THREAD_ID, bare, "joined.");
                            }
                            pushSessionChanged();
                          });
                    }

                    @Override
                    public void userLeft(User user) {
                      clearFollowIfMatches(user);
                      boolean notifyChat = chatManager != null && !user.isLocal();
                      String bare = user.getJID().getBareJID().toString();
                      runAsync(
                          "userLeft",
                          () -> {
                            if (notifyChat) {
                              chatManager.recordSystemMessage(
                                  LspChatManager.SESSION_THREAD_ID, bare, "left.");
                            }
                            pushSessionChanged();
                          });
                    }

                    @Override
                    public void resourcesAdded(IReferencePoint referencePoint) {
                      runAsync(
                          "resourcesAdded",
                          () -> {
                            pushSessionChanged();
                            pushResourceStatesChanged();
                          });
                    }

                    @Override
                    public void permissionChanged(User user) {
                      runAsync("permissionChanged", SarosRpcService.this::pushSessionChanged);
                    }
                  });
              LspEditorManager sessionEm = session.getComponent(LspEditorManager.class);
              if (sessionEm != null) {
                sessionEm.setOnRemoteEditorStateChanged(
                    () -> runAsync("remoteEditorState", SarosRpcService.this::pushSessionChanged));
                sessionEm.setOnResourceTreeChanged(
                    () ->
                        runAsync(
                            "resourceTreeChanged",
                            SarosRpcService.this::pushResourceStatesChanged));
              }
              boolean isHost = session.isHost();
              runAsync(
                  "sessionStarted",
                  () -> {
                    if (chatManager != null) {
                      chatManager.joinSessionChat(isHost);
                    }
                    pushSessionChanged();
                    pushResourceStatesChanged();
                  });
            }

            @Override
            public void sessionEnded(ISarosSession session, SessionEndReason reason) {
              followTargetJid = null;
              pendingPreSyncMerges.clear();
              runAsync(
                  "sessionEnded",
                  () -> {
                    if (chatManager != null) {
                      chatManager.leaveSessionChat();
                    }
                    pushSessionChanged();
                    pushResourceStatesChanged();
                  });
            }
          });
    }
  }

  private void registerInfoListener() {
    if (infoManager == null) {
      return;
    }
    infoManager.addJidInfoListener(
        (jid, key, value) -> {
          if (INFO_COLOR_HEX.equals(key) && jid != null) {
            JID bareJid = jid.getBareJID();
            String bare = bareJid.toString();
            String normalized = Preferences.normalizeHexColor(value);
            if (!normalized.isEmpty()) {
              remoteColorsByBareJid.put(bare, normalized);
              if (chatManager != null) {
                chatManager.updateColor(bare, normalized);
              }
              String rosterNick = lookupContactNickname(bare);
              String nick =
                  preferences != null
                      ? preferences.getDisplayName(bareJid, contactsService)
                      : rosterNick;
              if (chatManager != null && nick != null) {
                String effectiveNick = nick.equals(bare) ? "" : nick;
                chatManager.updateNickname(bare, effectiveNick);
              }
              String resolvedNick =
                  preferences != null && !preferences.getRemoteNickname(bareJid).isEmpty()
                      ? preferences.getRemoteNickname(bareJid)
                      : rosterNick;
              bridgeHolder.bridge.notifyColorChanged(
                  new ColorChangedNotification(bare, normalized, resolvedNick, false));
              if (sessionManager != null && sessionManager.getSession() != null) {
                pushSessionChanged();
              }
            }
          }
        });
  }

  private void runAsync(String label, Runnable task) {
    if (executor.isShutdown()) {
      return;
    }
    try {
      executor.submit(
          () -> {
            try {
              task.run();
            } catch (RuntimeException e) {
              log.warn("Async session callback failed (" + label + ")", e);
            }
          });
    } catch (java.util.concurrent.RejectedExecutionException e) {
      log.debug("Skipping async callback during shutdown (" + label + ")");
    }
  }

  public void shutdown() {
    executor.shutdownNow();
  }

  /** Registers the {@link INegotiationHandler} on the bound {@link ISarosSessionManager}. */
  public void registerNegotiationHandler() {
    if (sessionManager == null) {
      return;
    }
    sessionManager.setNegotiationHandler(
        new INegotiationHandler() {
          @Override
          public void handleOutgoingSessionNegotiation(OutgoingSessionNegotiation negotiation) {
            pendingOutgoingInvites.incrementAndGet();
            executor.submit(
                () -> {
                  SessionNegotiation.Status status = SessionNegotiation.Status.ERROR;
                  String errorMessage = null;
                  try {
                    status = negotiation.start(new NullProgressMonitor());
                    if (status != SessionNegotiation.Status.OK) {
                      errorMessage = negotiation.getErrorMessage();
                    }
                  } catch (RuntimeException e) {
                    log.error("Outgoing session negotiation failed", e);
                    errorMessage = e.getMessage();
                  } finally {
                    completeOutgoingSessionNegotiation(
                        negotiation.getPeer(), status, errorMessage);
                  }
                });
          }

          @Override
          public void handleIncomingSessionNegotiation(IncomingSessionNegotiation negotiation) {
            String id = UUID.randomUUID().toString();
            incomingInvites.put(id, negotiation);
            bridgeHolder.bridge.notifyIncomingInvite(
                new IncomingInviteNotification(
                    id,
                    negotiation.getPeer().getBareJID().toString(),
                    negotiation.getDescription()));
          }

          @Override
          public void handleOutgoingResourceNegotiation(
              AbstractOutgoingResourceNegotiation negotiation) {
            executor.submit(
                () -> {
                  ResourceNegotiation.Status resStatus = ResourceNegotiation.Status.ERROR;
                  String errorMessage = null;
                  try {
                    resStatus = negotiation.run(new NullProgressMonitor());
                    if (resStatus != ResourceNegotiation.Status.OK) {
                      errorMessage = negotiation.getErrorMessage();
                    }
                  } catch (Exception e) {
                    log.error("Outgoing resource negotiation failed", e);
                    errorMessage = e.getMessage();
                  } finally {
                    handleOutgoingResourceNegotiationResult(
                        negotiation.getPeer(), resStatus, errorMessage);
                  }
                });
          }

          @Override
          public void handleIncomingResourceNegotiation(
              AbstractIncomingResourceNegotiation negotiation) {
            String id = UUID.randomUUID().toString();
            incomingResources.put(id, negotiation);
            List<IncomingFolderEntry> folders = new ArrayList<>();
            for (ResourceNegotiationData data : negotiation.getResourceNegotiationData()) {
              String projectType = ProjectType.resolve(data).name();
              List<String> files = extractIncomingFiles(data);
              folders.add(
                  new IncomingFolderEntry(
                      data.getReferencePointID(),
                      data.getReferencePointName(),
                      null,
                      projectType,
                      files));
            }
            bridgeHolder.bridge.notifyIncomingResources(
                new IncomingResourcesNotification(
                    id, negotiation.getPeer().getBareJID().toString(), folders));
          }
        });
  }

  /**
   * Finishes an outgoing session negotiation: triggers {@link
   * ISarosSessionManager#startSharingReferencePoints(JID)} on {@link
   * SessionNegotiation.Status#OK}, or surfaces user feedback and cleans up empty host sessions
   * otherwise.
   */
  public void completeOutgoingSessionNegotiation(
      JID peer, SessionNegotiation.Status status, String errorMessage) {
    int remaining = pendingOutgoingInvites.updateAndGet(v -> Math.max(0, v - 1));
    if (status == SessionNegotiation.Status.OK) {
      if (peer != null && sessionManager != null) {
        log.info("Session invitation accepted by " + peer + "; starting resource sharing");
        try {
          sessionManager.startSharingReferencePoints(peer);
        } catch (RuntimeException e) {
          log.error("Failed to start sharing reference points with " + peer, e);
          bridgeHolder.bridge.showMessage(
              MessageType.Warning,
              "Failed to start sharing project files with "
                  + formatDisplayPeer(peer)
                  + ": "
                  + e.getMessage());
        }
      }
      return;
    }
    String displayPeer = formatDisplayPeer(peer);
    if (status == SessionNegotiation.Status.REMOTE_CANCEL) {
      bridgeHolder.bridge.showMessage(
          MessageType.Info, displayPeer + " declined the session invitation.");
    } else if (status == SessionNegotiation.Status.CANCEL) {
      bridgeHolder.bridge.showMessage(
          MessageType.Info, "Session invitation to " + displayPeer + " was canceled.");
    } else {
      bridgeHolder.bridge.showMessage(
          MessageType.Warning,
          "Session invitation to "
              + displayPeer
              + " failed"
              + (errorMessage != null && !errorMessage.isBlank() ? ": " + errorMessage : "."));
    }
    if (remaining == 0) {
      leaveEmptyHostSessionAfterFailedInvite();
    }
  }

  /** Logs and reports the outcome of an outgoing resource negotiation to the LSP client. */
  public void handleOutgoingResourceNegotiationResult(
      JID peer, ResourceNegotiation.Status status, String errorMessage) {
    String displayPeer = formatDisplayPeer(peer);
    if (status == ResourceNegotiation.Status.OK) {
      log.info("Finished sharing resources with " + displayPeer);
      return;
    }
    if (status == ResourceNegotiation.Status.REMOTE_CANCEL) {
      bridgeHolder.bridge.showMessage(
          MessageType.Info, displayPeer + " canceled resource sharing.");
    } else if (status == ResourceNegotiation.Status.CANCEL) {
      bridgeHolder.bridge.showMessage(
          MessageType.Info, "Resource sharing with " + displayPeer + " was canceled.");
    } else {
      bridgeHolder.bridge.showMessage(
          MessageType.Warning,
          "Resource sharing with "
              + displayPeer
              + " failed"
              + (errorMessage != null && !errorMessage.isBlank() ? ": " + errorMessage : "."));
    }
  }

  private String formatDisplayPeer(JID peer) {
    if (peer == null) {
      return "Peer";
    }
    if (preferences != null) {
      return preferences.getDisplayName(peer, contactsService);
    }
    return peer.getBareJID().toString();
  }

  // ---- Accounts & Connection ----

  public CompletableFuture<List<AccountInfo>> listAccounts(EmptyParams params) {
    if (accountStore == null) {
      return CompletableFuture.completedFuture(Collections.emptyList());
    }
    reloadAccountFileIfModified();
    List<AccountInfo> result = new ArrayList<>();
    XMPPAccount active = safeGetActiveAccount();
    for (XMPPAccount account : accountStore.getAllAccounts()) {
      String id = accountId(account);
      accountsById.put(id, account);
      result.add(toAccountInfo(account, active != null && active.equals(account)));
    }
    return CompletableFuture.completedFuture(result);
  }

  private void reloadAccountFileIfModified() {
    synchronized (accountReloadLock) {
      File file = sharedAccountFile;
      if (file == null || accountStore == null || !file.isFile() || file.length() <= 0) {
        return;
      }
      long mtime = file.lastModified();
      if (mtime <= 0 || mtime == lastAccountFileMtime) {
        return;
      }
      try {
        accountStore.setAccountFile(file, sharedAccountKey);
        accountsById.clear();
        lastAccountFileMtime = mtime;
        log.info(
            "Reloaded shared account store from "
                + file.getAbsolutePath()
                + " ("
                + accountStore.getAllAccounts().size()
                + " accounts)");
      } catch (RuntimeException e) {
        log.warn("Could not reload shared account store from " + file.getAbsolutePath(), e);
      }
    }
  }

  private void markAccountFileSynced() {
    synchronized (accountReloadLock) {
      if (sharedAccountFile != null && sharedAccountFile.isFile()) {
        lastAccountFileMtime = sharedAccountFile.lastModified();
      }
    }
  }

  public CompletableFuture<AccountInfo> addAccount(AddAccountParams params) {
    if (accountStore == null || params == null) {
      return CompletableFuture.completedFuture(new AccountInfo());
    }
    int port = params.port != null ? params.port : 0;
    boolean useTls = params.useTls == null || params.useTls;
    boolean useSasl = params.useSasl == null || params.useSasl;
    String server = params.server == null ? "" : params.server;
    XMPPAccount account =
        accountStore.createAccount(
            params.username,
            params.password == null ? "" : params.password,
            params.domain,
            server,
            port,
            useTls,
            useSasl);
    if (Boolean.TRUE.equals(params.setActive) || safeGetActiveAccount() == null) {
      accountStore.setAccountActive(account);
    }
    String id = accountId(account);
    accountsById.put(id, account);
    markAccountFileSynced();
    XMPPAccount active = safeGetActiveAccount();
    return CompletableFuture.completedFuture(
        toAccountInfo(account, active != null && active.equals(account)));
  }

  public CompletableFuture<OkResponse> removeAccount(AccountIdParams params) {
    if (accountStore == null || params == null || params.id == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account store unavailable"));
    }
    reloadAccountFileIfModified();
    XMPPAccount account = findAccountById(params.id);
    if (account == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account not found"));
    }
    accountStore.deleteAccount(account);
    accountsById.remove(params.id);
    markAccountFileSynced();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<AccountInfo> setActiveAccount(AccountIdParams params) {
    if (accountStore == null || params == null || params.id == null) {
      return CompletableFuture.completedFuture(new AccountInfo());
    }
    reloadAccountFileIfModified();
    XMPPAccount account = findAccountById(params.id);
    if (account == null) {
      return CompletableFuture.completedFuture(new AccountInfo());
    }
    accountStore.setDefaultAccount(account);
    return CompletableFuture.completedFuture(toAccountInfo(account, true));
  }

  public CompletableFuture<AccountListResponse> listAccountsV2(EmptyParams params) {
    return CompletableFuture.completedFuture(
        new AccountListResponse(listAccounts(params).join()));
  }

  public CompletableFuture<OkResponse> addAccountV2(AddAccountV2Params params) {
    if (accountStore == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account store unavailable"));
    }
    if (params == null
        || params.username == null
        || params.username.isBlank()
        || params.domain == null
        || params.domain.isBlank()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Username and domain are required"));
    }
    try {
      String server = params.server == null ? "" : params.server.trim();
      int port = server.isEmpty() ? 0 : (params.port != null && params.port > 0 ? params.port : 5222);
      boolean useTls = params.useTLS == null || params.useTLS;
      boolean useSasl = params.useSASL == null || params.useSASL;
      XMPPAccount account =
          accountStore.createAccount(
              params.username.trim(),
              params.password == null ? "" : params.password,
              params.domain.trim(),
              server,
              port,
              useTls,
              useSasl);
      if (Boolean.TRUE.equals(params.makeDefault) || safeGetActiveAccount() == null) {
        accountStore.setDefaultAccount(account);
      }
      accountsById.put(accountId(account), account);
      markAccountFileSynced();
      return CompletableFuture.completedFuture(new OkResponse(true));
    } catch (RuntimeException e) {
      return CompletableFuture.completedFuture(new OkResponse(false, e.getMessage()));
    }
  }

  public CompletableFuture<OkResponse> editAccount(EditAccountParams params) {
    if (accountStore == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account store unavailable"));
    }
    if (params == null
        || params.oldUsername == null
        || params.oldUsername.isBlank()
        || params.oldDomain == null
        || params.oldDomain.isBlank()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "oldUsername and oldDomain are required"));
    }
    reloadAccountFileIfModified();
    XMPPAccount existing =
        accountStore.getAccount(params.oldUsername.trim(), params.oldDomain.trim());
    if (existing == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account not found"));
    }
    try {
      String oldId = accountId(existing);
      String newUsername =
          params.username != null && !params.username.isBlank()
              ? params.username.trim()
              : existing.getUsername();
      String newDomain =
          params.domain != null && !params.domain.isBlank()
              ? params.domain.trim()
              : existing.getDomain();
      String newPassword =
          params.password != null && !params.password.isEmpty()
              ? params.password
              : existing.getPassword();
      String newServer =
          params.server != null
              ? params.server.trim()
              : (existing.getServer() == null ? "" : existing.getServer());
      int newPort =
          newServer.isEmpty()
              ? 0
              : (params.port != null && params.port > 0
                  ? params.port
                  : (existing.getPort() > 0 ? existing.getPort() : 5222));
      boolean newUseTls = params.useTLS != null ? params.useTLS : existing.useTLS();
      boolean newUseSasl = params.useSASL != null ? params.useSASL : existing.useSASL();

      accountStore.changeAccountData(
          existing, newUsername, newPassword, newDomain, newServer, newPort, newUseTls, newUseSasl);
      accountsById.remove(oldId);
      accountsById.put(accountId(existing), existing);
      markAccountFileSynced();
      return CompletableFuture.completedFuture(new OkResponse(true));
    } catch (RuntimeException e) {
      return CompletableFuture.completedFuture(new OkResponse(false, e.getMessage()));
    }
  }

  public CompletableFuture<OkResponse> deleteAccount(AccountKeyParams params) {
    if (accountStore == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account store unavailable"));
    }
    if (params == null
        || params.username == null
        || params.username.isBlank()
        || params.domain == null
        || params.domain.isBlank()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Username and domain are required"));
    }
    reloadAccountFileIfModified();
    XMPPAccount account = accountStore.getAccount(params.username.trim(), params.domain.trim());
    if (account == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account not found"));
    }
    accountsById.remove(accountId(account));
    accountStore.deleteAccount(account);
    markAccountFileSynced();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> setDefaultAccount(AccountKeyParams params) {
    if (accountStore == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account store unavailable"));
    }
    if (params == null
        || params.username == null
        || params.username.isBlank()
        || params.domain == null
        || params.domain.isBlank()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Username and domain are required"));
    }
    reloadAccountFileIfModified();
    XMPPAccount account = accountStore.getAccount(params.username.trim(), params.domain.trim());
    if (account == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Account not found"));
    }
    accountStore.setDefaultAccount(account);
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<ConnectResponse> connectAccount(ConnectParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (connectionHandler == null || accountStore == null) {
            return new ConnectResponse(false, "ERROR", null, "Connection handler unavailable");
          }
          reloadAccountFileIfModified();
          XMPPAccount account = resolveConnectAccount(params);
          if (account == null) {
            return new ConnectResponse(false, "ERROR", null, "No account selected");
          }
          try {
            connectionHandler.connect(account, false);
            String jid = account.getUsername() + "@" + account.getDomain();
            return new ConnectResponse(true, ConnectionState.CONNECTED.name(), jid, null);
          } catch (RuntimeException e) {
            log.warn("Failed to connect account " + account, e);
            return new ConnectResponse(false, "ERROR", null, e.getMessage());
          }
        },
        executor);
  }

  private XMPPAccount resolveConnectAccount(ConnectParams params) {
    if (params != null
        && params.username != null
        && !params.username.isBlank()
        && params.domain != null
        && !params.domain.isBlank()) {
      String user = params.username.trim();
      String domain = params.domain.trim();
      XMPPAccount stored = accountStore.getAccount(user, domain);
      boolean hasPassword = params.password != null && !params.password.isEmpty();
      if (stored != null) {
        if (!hasPassword) {
          return stored;
        }
        return createTransientAccount(
            stored.getUsername(),
            params.password,
            stored.getDomain(),
            stored.getServer() == null ? "" : stored.getServer(),
            stored.getPort(),
            stored.useTLS(),
            stored.useSASL());
      }
      if (hasPassword) {
        return createTransientAccount(user, params.password, domain, "", 0, true, true);
      }
      return null;
    }
    if (params != null && params.id != null && !params.id.isBlank()) {
      return findAccountById(params.id);
    }
    return safeGetActiveAccount();
  }

  private static XMPPAccount createTransientAccount(
      String username,
      String password,
      String domain,
      String server,
      int port,
      boolean useTLS,
      boolean useSASL) {
    XMPPAccountStore transientStore = new XMPPAccountStore();
    return transientStore.createAccount(username, password, domain, server, port, useTLS, useSASL);
  }

  public CompletableFuture<OkResponse> disconnectAccount(EmptyParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (sessionManager != null && sessionManager.getSession() != null) {
            try {
              sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
            } catch (RuntimeException e) {
              log.warn("Failed to leave active session before disconnecting", e);
            }
          }
          if (connectionHandler != null) {
            connectionHandler.disconnect();
          }
          return new OkResponse(true);
        },
        executor);
  }

  // ---- Contacts & Subscriptions ----

  public CompletableFuture<List<ContactInfo>> listContacts(EmptyParams params) {
    return CompletableFuture.completedFuture(buildContactsList());
  }

  public CompletableFuture<OkResponse> addContact(ContactNicknameParams params) {
    if (contactsService == null || params == null || params.jid == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Contacts unavailable"));
    }
    try {
      contactsService.addContact(new JID(params.jid), params.nickname, (title, msg) -> true);
      return CompletableFuture.completedFuture(new OkResponse(true));
    } catch (saros.exceptions.OperationCanceledException | RuntimeException e) {
      return CompletableFuture.completedFuture(new OkResponse(false, e.getMessage()));
    }
  }

  public CompletableFuture<OkResponse> acceptSubscription(ContactNicknameParams params) {
    if (params == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing params"));
    }
    return respondSubscription(new RespondSubscriptionParams(params.jid, true, params.nickname));
  }

  public CompletableFuture<OkResponse> declineSubscription(ContactJidParams params) {
    if (params == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing params"));
    }
    return respondSubscription(new RespondSubscriptionParams(params.jid, false, null));
  }

  public CompletableFuture<OkResponse> respondSubscription(RespondSubscriptionParams params) {
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid"));
    }
    JID jid = new JID(params.jid.trim());
    String bare = jid.getBareJID().toString();
    if (!params.accept) {
      if (subscriptionHandler != null) {
        subscriptionHandler.removeSubscription(jid.getBareJID());
      }
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    if (subscriptionHandler != null) {
      subscriptionHandler.addSubscription(jid.getBareJID(), true);
    }
    if (params.nickname != null && !params.nickname.isBlank() && contactsService != null) {
      applyNicknameWhenContactExists(bare, params.nickname.trim());
    }
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  private void applyNicknameWhenContactExists(String bareJid, String nickname) {
    Optional<XMPPContact> existing = contactsService.getContact(bareJid);
    if (existing.isPresent()) {
      contactsService.renameContact(existing.get(), nickname);
      if (chatManager != null) {
        chatManager.updateNickname(bareJid, nickname);
      }
      return;
    }
    AtomicBoolean applied = new AtomicBoolean(false);
    IContactsUpdate[] holder = new IContactsUpdate[1];
    holder[0] =
        (contact, updateType) -> {
          if (applied.get()) {
            return;
          }
          Optional<XMPPContact> resolved = contactsService.getContact(bareJid);
          if (resolved.isPresent() && applied.compareAndSet(false, true)) {
            contactsService.removeListener(holder[0]);
            contactsService.renameContact(resolved.get(), nickname);
            if (chatManager != null) {
              chatManager.updateNickname(bareJid, nickname);
            }
          }
        };
    contactsService.addListener(holder[0]);
    // Post-register recheck closes the race if the roster push arrived between lines above.
    Optional<XMPPContact> recheck = contactsService.getContact(bareJid);
    if (recheck.isPresent() && applied.compareAndSet(false, true)) {
      contactsService.removeListener(holder[0]);
      contactsService.renameContact(recheck.get(), nickname);
      if (chatManager != null) {
        chatManager.updateNickname(bareJid, nickname);
      }
    }
  }

  public CompletableFuture<OkResponse> requestSubscription(ContactJidParams params) {
    if (contactsService == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Contacts unavailable"));
    }
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid"));
    }
    try {
      Optional<XMPPContact> contact = contactsService.getContact(params.jid);
      if (contact.isPresent()) {
        contactsService.requestSubscription(contact.get());
        return CompletableFuture.completedFuture(new OkResponse(true));
      }
      return CompletableFuture.completedFuture(new OkResponse(false, "Contact not found"));
    } catch (RuntimeException e) {
      return CompletableFuture.completedFuture(new OkResponse(false, e.getMessage()));
    }
  }

  public CompletableFuture<OkResponse> deleteContact(ContactJidParams params) {
    if (contactsService == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Contacts unavailable"));
    }
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid"));
    }
    String bare = new JID(params.jid.trim()).getBareJID().toString();
    if (isParticipantInActiveSession(bare)) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Cannot remove a participant in the active session"));
    }
    Optional<XMPPContact> contact = contactsService.getContact(bare);
    if (contact.isPresent()) {
      contactsService.removeContact(contact.get());
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    return CompletableFuture.completedFuture(new OkResponse(false, "Contact not found"));
  }

  public CompletableFuture<OkResponse> removeContact(ContactJidParams params) {
    return deleteContact(params);
  }

  public CompletableFuture<OkResponse> changePermission(ChangePermissionParams params) {
    if (sessionManager == null || sessionManager.getSession() == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "No active session"));
    }
    if (params == null
        || params.jid == null
        || params.jid.isBlank()
        || params.permission == null
        || params.permission.isBlank()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Missing jid or permission"));
    }
    ISarosSession session = sessionManager.getSession();
    if (!session.isHost()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Only the host can change permissions"));
    }
    User.Permission perm;
    try {
      perm = User.Permission.valueOf(params.permission.trim());
    } catch (IllegalArgumentException e) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Invalid permission: " + params.permission));
    }
    User target = findSessionUser(session, params.jid);
    if (target == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Participant not found"));
    }
    if (target.isLocal()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Cannot change local user permission"));
    }
    return CompletableFuture.supplyAsync(
        () -> {
          try {
            session.changePermission(target, perm);
            pushSessionChanged();
            return new OkResponse(true);
          } catch (CancellationException | InterruptedException e) {
            if (e instanceof InterruptedException) {
              Thread.currentThread().interrupt();
            }
            return new OkResponse(false, e.getMessage());
          } catch (RuntimeException e) {
            return new OkResponse(false, e.getMessage());
          }
        },
        executor);
  }

  public CompletableFuture<OkResponse> kickUser(ContactJidParams params) {
    if (sessionManager == null || sessionManager.getSession() == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "No active session"));
    }
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid"));
    }
    ISarosSession session = sessionManager.getSession();
    if (!session.isHost()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Only the host can remove participants"));
    }
    User target = findSessionUser(session, params.jid);
    if (target == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Participant not found"));
    }
    if (target.isLocal()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Cannot kick local user"));
    }
    return CompletableFuture.supplyAsync(
        () -> {
          try {
            session.kickUser(target);
            pushSessionChanged();
            return new OkResponse(true);
          } catch (RuntimeException e) {
            return new OkResponse(false, e.getMessage());
          }
        },
        executor);
  }

  public CompletableFuture<JumpToUserResponse> jumpToUser(ContactJidParams params) {
    if (sessionManager == null || sessionManager.getSession() == null) {
      return CompletableFuture.completedFuture(
          new JumpToUserResponse(false, null, null, null, "No active session"));
    }
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(
          new JumpToUserResponse(false, null, null, null, "Missing jid"));
    }
    ISarosSession session = sessionManager.getSession();
    User target = findSessionUser(session, params.jid);
    if (target == null) {
      return CompletableFuture.completedFuture(
          new JumpToUserResponse(false, null, null, null, "Participant not found"));
    }
    String bare = target.getJID().getBareJID().toString();
    LspEditorManager em = getActiveEditorManager();
    if (em != null) {
      String uri = em.getActiveFileForUser(bare);
      if (uri != null && !uri.isBlank()) {
        Position pos = em.getCursorPositionForUser(bare);
        return CompletableFuture.completedFuture(
            new JumpToUserResponse(
                true, uri, pos != null ? pos.line : 0, pos != null ? pos.character : 0, null));
      }
    }
    UserEditorStateManager stateManager = session.getComponent(UserEditorStateManager.class);
    if (stateManager != null) {
      EditorState activeState = stateManager.getState(target).getActiveEditorState();
      if (activeState != null && activeState.getFile() != null) {
        IFile file = activeState.getFile();
        int line = 0;
        int col = 0;
        if (activeState.getSelection() != null) {
          line = activeState.getSelection().getStartPosition().getLineNumber();
          col = activeState.getSelection().getStartPosition().getInLineOffset();
        } else if (activeState.getViewport() != null) {
          line = activeState.getViewport().getStartLine();
        }
        return CompletableFuture.completedFuture(
            new JumpToUserResponse(true, LspEditorManager.toUri(file), line, col, null));
      }
    }
    return CompletableFuture.completedFuture(
        new JumpToUserResponse(false, null, null, null, "User has no shared file open"));
  }

  public CompletableFuture<OkResponse> renameContact(ContactNicknameParams params) {
    if (params == null || params.jid == null || params.jid.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid"));
    }
    JID jid = new JID(params.jid.trim()).getBareJID();
    String bare = jid.toString();
    String nick = params.nickname == null ? "" : params.nickname.trim();

    if (preferences != null) {
      preferences.setRemoteNickname(jid, nick);
    }
    if (contactsService != null) {
      Optional<XMPPContact> contact = contactsService.getContact(bare);
      if (contact.isPresent()) {
        contactsService.renameContact(contact.get(), nick);
      }
      bridgeHolder.bridge.notifyContactsChanged(
          new ContactsChangedNotification(buildContactsList()));
    }
    if (chatManager != null) {
      String resolvedNick =
          preferences != null ? preferences.getDisplayName(jid, contactsService) : nick;
      chatManager.updateNickname(bare, resolvedNick.equals(bare) ? "" : resolvedNick);
    }
    String effectiveDisplay =
        preferences != null
            ? preferences.getDisplayName(jid, contactsService)
            : (nick.isEmpty() ? bare : nick);
    bridgeHolder.bridge.notifyColorChanged(
        new ColorChangedNotification(
            bare,
            remoteColorsByBareJid.getOrDefault(bare, DEFAULT_COLOR_HEX),
            effectiveDisplay.equals(bare) ? "" : effectiveDisplay,
            false));
    pushSessionChanged();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  // ---- Preferences ----

  public CompletableFuture<PreferencesInfo> getPreferences(EmptyParams params) {
    return CompletableFuture.completedFuture(currentPreferencesInfo());
  }

  public CompletableFuture<PreferencesInfo> setPreferences(PreferencesInfo params) {
    if (preferences != null && params != null) {
      boolean colorOrNickChanged = false;
      if (params.localNickname != null) {
        preferences.setLocalNickname(params.localNickname);
        colorOrNickChanged = true;
      }
      if (params.favoriteColorHex != null) {
        preferences.setFavoriteColorHex(params.favoriteColorHex);
        colorOrNickChanged = true;
        broadcastLocalColor();
      }
      if (params.highlightTintPercent != null) {
        preferences.setHighlightTintPercent(params.highlightTintPercent);
      }
      if (params.forceIbb != null) {
        preferences.setForceIBBTransport(params.forceIbb);
      }
      if (params.instantSessionStartPreferred != null) {
        preferences.setInstantSessionStartPreferred(params.instantSessionStartPreferred);
      }
      if (params.autoStopEmptySession != null) {
        preferences.setAutoStopEmptySession(params.autoStopEmptySession);
      }
      if (params.showContributionHighlights != null) {
        preferences.setShowContributionHighlights(params.showContributionHighlights);
      }
      if (params.enableNotifications != null) {
        preferences.setEnableNotifications(params.enableNotifications);
      }
      if (params.soundEnabled != null) {
        preferences.setSoundEnabled(params.soundEnabled);
      }
      if (params.soundOnMessageSent != null) {
        preferences.setSoundOnMessageSent(params.soundOnMessageSent);
      }
      if (params.soundOnMessageReceived != null) {
        preferences.setSoundOnMessageReceived(params.soundOnMessageReceived);
      }
      if (params.soundOnContactOnline != null) {
        preferences.setSoundOnContactOnline(params.soundOnContactOnline);
      }
      if (params.soundOnContactOffline != null) {
        preferences.setSoundOnContactOffline(params.soundOnContactOffline);
      }
      if (params.soundFileMessageSent != null) {
        preferences.setSoundFileMessageSent(params.soundFileMessageSent);
      }
      if (params.soundFileMessageReceived != null) {
        preferences.setSoundFileMessageReceived(params.soundFileMessageReceived);
      }
      if (params.soundFileContactOnline != null) {
        preferences.setSoundFileContactOnline(params.soundFileContactOnline);
      }
      if (params.soundFileContactOffline != null) {
        preferences.setSoundFileContactOffline(params.soundFileContactOffline);
      }
      if (colorOrNickChanged) {
        String colorHex = preferences.getFavoriteColorHex();
        bridgeHolder.bridge.notifyColorChanged(
            new ColorChangedNotification(
                localBareJid,
                colorHex.isEmpty() ? DEFAULT_COLOR_HEX : colorHex,
                preferences.getLocalNickname(),
                true));
        pushSessionChanged();
      }
    }
    return CompletableFuture.completedFuture(currentPreferencesInfo());
  }

  // ---- Session & Sharing ----

  public CompletableFuture<SessionInfo> getSession(EmptyParams params) {
    return CompletableFuture.completedFuture(buildSessionInfo());
  }

  public CompletableFuture<SessionInfo> startSession(StartSessionParams params) {
    if (sessionManager != null && sessionManager.getSession() == null) {
      sessionManager.startSession(new HashSet<>());
    }
    return CompletableFuture.completedFuture(buildSessionInfo());
  }

  public CompletableFuture<OkResponse> leaveSession(EmptyParams params) {
    if (sessionManager != null && sessionManager.getSession() != null) {
      sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
    }
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<SessionInfo> addFolder(AddFolderParams params) {
    if (workspace != null && params != null && params.folderPath != null) {
      Path dir = Paths.get(params.folderPath).toAbsolutePath().normalize();
      LspReferencePoint refPoint = workspace.registerReferencePoint(params.name, dir);
      if (params.includedPaths != null
          || params.excludedPaths != null
          || params.excludeUnlistedRootFiles != null) {
        boolean excludeUnlisted =
            params.excludeUnlistedRootFiles == null || params.excludeUnlistedRootFiles;
        if (params.includedPaths != null) {
          ShareTreeBuilder.saveSelection(
              refPoint, dir, params.includedPaths, params.excludedPaths, excludeUnlisted);
        } else if (excludeUnlisted) {
          ShareTreeBuilder.saveExcludedPaths(refPoint, dir, params.excludedPaths);
        } else {
          ShareTreeBuilder.saveSelection(refPoint, dir, null, params.excludedPaths, false);
        }
      } else {
        loadAndRegisterExistingFilter(refPoint, dir);
      }
      if (sessionManager != null) {
        ISarosSession session = sessionManager.getSession();
        Set<IReferencePoint> set = Collections.singleton(refPoint);
        if (session == null) {
          sessionManager.startSession(set);
        } else if (!session.getReferencePoints().contains(refPoint)) {
          sessionManager.addReferencePointsToSession(set);
        }
      }
      pushResourceStatesChanged();
    }
    return CompletableFuture.completedFuture(buildSessionInfo());
  }

  private static void loadAndRegisterExistingFilter(LspReferencePoint refPoint, Path dir) {
    ShareSelectionFilter existing = ShareSelectionFilter.load(dir);
    if (existing != null) {
      ShareSelectionRegistry.setFilter(refPoint, existing);
    } else {
      ShareSelectionRegistry.clearFilter(refPoint);
    }
  }

  public CompletableFuture<OkResponse> invite(InviteParams params) {
    if (sessionManager == null || params == null || params.jids == null || params.jids.isEmpty()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "No invitees specified"));
    }
    if (params.folderPath != null && !params.folderPath.isBlank() && workspace != null) {
      Path dir = Paths.get(params.folderPath).toAbsolutePath().normalize();
      LspReferencePoint refPoint = workspace.registerReferencePoint(null, dir);
      ISarosSession session = sessionManager.getSession();
      if (session == null) {
        sessionManager.startSession(Collections.singleton(refPoint));
      } else if (!session.getReferencePoints().contains(refPoint)) {
        sessionManager.addReferencePointsToSession(Collections.singleton(refPoint));
      }
      pushResourceStatesChanged();
    } else if (sessionManager.getSession() == null) {
      sessionManager.startSession(new HashSet<>());
    }
    Collection<JID> invitees = new ArrayList<>();
    for (String jid : params.jids) {
      invitees.add(new JID(jid));
    }
    String description =
        (params.description != null && !params.description.isBlank())
            ? params.description
            : buildSessionDescription(sessionManager.getSession());
    sessionManager.invite(invitees, description);
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  /**
   * Builds a human-readable session invitation description matching Eclipse/IntelliJ format:
   * {@code \nReference Point: <name>, Files: <count>, Size: <formattedSize>} for each shared
   * reference point, excluding ignored ({@code .gitignore}, {@code .sarosignore}, {@code .git})
   * and non-existent resources.
   */
  public static String buildSessionDescription(ISarosSession session) {
    if (session == null) {
      return "";
    }
    Set<IReferencePoint> referencePoints = session.getReferencePoints();
    if (referencePoints == null || referencePoints.isEmpty()) {
      return "";
    }
    StringBuilder result = new StringBuilder();
    for (IReferencePoint referencePoint : referencePoints) {
      long fileCount = 0L;
      long totalBytes = 0L;
      Deque<IResource> stack = new ArrayDeque<>();
      try {
        stack.addAll(referencePoint.members());
      } catch (IOException e) {
        log.warn("Failed to list members of " + referencePoint, e);
      }
      while (!stack.isEmpty()) {
        IResource resource = stack.pop();
        if (resource == null || resource.isIgnored() || !resource.exists()) {
          continue;
        }
        if (resource instanceof IFolder) {
          try {
            stack.addAll(((IFolder) resource).members());
          } catch (IOException e) {
            log.warn("Failed to list members of " + resource, e);
          }
        } else if (resource instanceof IFile) {
          fileCount++;
          try {
            totalBytes += ((IFile) resource).getSize();
          } catch (IOException e) {
            log.debug("Failed to determine size of " + resource, e);
          }
        }
      }
      result.append(
          String.format(
              Locale.US,
              "\nReference Point: %s, Files: %d, Size: %s",
              referencePoint.getName(),
              fileCount,
              formatSize(totalBytes)));
    }
    return result.toString();
  }

  static String formatSize(long size) {
    if (size < 1000) {
      return "< 1 KB";
    }
    if (size < 1000 * 1000) {
      return String.format(Locale.US, "%.2f KB", size / 1000F);
    }
    if (size < 1000 * 1000 * 1000) {
      return String.format(Locale.US, "%.2f MB", size / (1000F * 1000F));
    }
    return String.format(Locale.US, "%.2f GB", size / (1000F * 1000F * 1000F));
  }

  public CompletableFuture<OkResponse> acceptInvite(NegotiationIdParams params) {
    if (params == null || params.negotiationId == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing negotiationId"));
    }
    IncomingSessionNegotiation neg = incomingInvites.remove(params.negotiationId);
    if (neg == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Invitation not found"));
    }
    executor.submit(
        () -> {
          try {
            neg.accept(new NullProgressMonitor());
          } catch (RuntimeException e) {
            log.error("Incoming session negotiation failed", e);
          }
        });
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> declineInvite(NegotiationIdParams params) {
    if (params != null && params.negotiationId != null) {
      IncomingSessionNegotiation neg = incomingInvites.remove(params.negotiationId);
      if (neg != null) {
        try {
          neg.localCancel(null, NegotiationTools.CancelOption.NOTIFY_PEER);
        } catch (RuntimeException e) {
          log.warn("Failed to cancel incoming session invitation " + params.negotiationId, e);
        }
      }
    }
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<ShareTreeNode> getShareTree(FolderPathParams params) {
    if (params == null || params.folderPath == null) {
      return CompletableFuture.completedFuture(new ShareTreeNode());
    }
    Path root = Paths.get(params.folderPath).toAbsolutePath().normalize();
    try {
      return CompletableFuture.completedFuture(ShareTreeBuilder.buildTree(root));
    } catch (IOException e) {
      log.warn("Could not build share tree for " + root, e);
      ShareTreeNode empty = new ShareTreeNode();
      empty.path = root.toString();
      empty.relativePath = "";
      empty.name = root.getFileName() != null ? root.getFileName().toString() : root.toString();
      empty.isDirectory = Files.isDirectory(root);
      return CompletableFuture.completedFuture(empty);
    }
  }

  public CompletableFuture<SetShareFilterResponse> setShareFilter(SetShareFilterParams params) {
    if (params == null || params.folderPath == null) {
      return CompletableFuture.completedFuture(new SetShareFilterResponse(false, false));
    }
    Path root = Paths.get(params.folderPath).toAbsolutePath().normalize();
    LspReferencePoint refPoint = null;
    if (workspace != null) {
      for (LspReferencePoint rp : workspace.getReferencePoints()) {
        if (rp.getLocation().equals(root)) {
          refPoint = rp;
          break;
        }
      }
    }
    boolean excludeUnlisted =
        params.excludeUnlistedRootFiles == null || params.excludeUnlistedRootFiles;
    if (params.includedPaths != null) {
      ShareTreeBuilder.saveSelection(
          refPoint, root, params.includedPaths, params.excludedPaths, excludeUnlisted);
    } else if (excludeUnlisted) {
      ShareTreeBuilder.saveExcludedPaths(refPoint, root, params.excludedPaths);
    } else {
      ShareTreeBuilder.saveSelection(refPoint, root, null, params.excludedPaths, false);
    }
    return CompletableFuture.completedFuture(new SetShareFilterResponse(true, true));
  }

  public CompletableFuture<OkResponse> acceptResources(AcceptResourcesParams params) {
    if (params == null || params.negotiationId == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing negotiationId"));
    }
    if (workspace == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Workspace unavailable"));
    }
    if (params.folderMappings == null || params.folderMappings.isEmpty()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing folderMappings"));
    }
    AbstractIncomingResourceNegotiation neg = incomingResources.remove(params.negotiationId);
    if (neg == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Resource offer not found"));
    }
    Map<String, LspReferencePoint> referencePoints = new HashMap<>();
    Map<String, Path> targetDirs = new HashMap<>();
    Map<String, ShareSelectionFilter> filters = new HashMap<>();
    Map<String, LocalSyncStateStore.Binding> bindings = new HashMap<>();
    String peerBare =
        neg.getPeer() != null ? neg.getPeer().getBareJID().toString() : "";

    for (Map.Entry<String, String> entry : params.folderMappings.entrySet()) {
      if (entry.getValue() == null || entry.getValue().isBlank()) {
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Empty target path for " + entry.getKey()));
      }
      Path target = Paths.get(entry.getValue()).toAbsolutePath().normalize();
      try {
        Files.createDirectories(target);
      } catch (IOException e) {
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Could not create directory " + target + ": " + e.getMessage()));
      }
      LspReferencePoint refPoint = workspace.registerReferencePoint(null, target);
      ShareSelectionFilter appliedFilter = null;
      if (params.filters != null && params.filters.containsKey(entry.getKey())) {
        SelectionFilterParams fp = params.filters.get(entry.getKey());
        if (fp != null) {
          ShareSelectionFilter filter = buildShareSelectionFilter(fp);
          if (!filter.isEmpty()) {
            ShareSelectionRegistry.setFilter(refPoint, filter);
            ShareSelectionFilter.save(target, filter);
            appliedFilter = filter;
          }
        }
      }
      if (appliedFilter == null) {
        ShareSelectionFilter existing = ShareSelectionFilter.load(target);
        if (existing != null) {
          ShareSelectionRegistry.setFilter(refPoint, existing);
          appliedFilter = existing;
        } else {
          ShareSelectionFilter defaultFilter =
              buildDefaultIncomingFilter(neg.getResourceNegotiationData(entry.getKey()));
          ShareSelectionRegistry.setFilter(refPoint, defaultFilter);
          ShareSelectionFilter.save(target, defaultFilter);
          appliedFilter = defaultFilter;
        }
      }
      referencePoints.put(entry.getKey(), refPoint);
      targetDirs.put(entry.getKey(), target);
      filters.put(entry.getKey(), appliedFilter);
      bindings.put(entry.getKey(), new LocalSyncStateStore.Binding(peerBare, entry.getKey(), target));
    }

    return CompletableFuture.completedFuture(
        analyzeAndDispatchPreSync(
            params.negotiationId, neg, referencePoints, targetDirs, filters, bindings));
  }

  public CompletableFuture<OkResponse> preSyncResolve(PreSyncResolveParams params) {
    if (params == null || params.negotiationId == null || params.negotiationId.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing negotiationId"));
    }
    PendingPreSync pending = pendingPreSync.remove(params.negotiationId);
    if (pending == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Pre-sync prompt not found"));
    }
    String action = params.action == null ? "" : params.action.trim().toUpperCase(Locale.ROOT);
    switch (action) {
      case "CANCEL":
        try {
          pending.negotiation.localCancel(null, NegotiationTools.CancelOption.NOTIFY_PEER);
        } catch (RuntimeException e) {
          log.warn("Failed to cancel pre-sync negotiation " + params.negotiationId, e);
        }
        leaveSessionIfEmptyNonHost();
        return CompletableFuture.completedFuture(new OkResponse(true));

      case "CHECKOUT_NEW_FOLDER":
        if (workspace == null) {
          pendingPreSync.put(params.negotiationId, pending);
          return CompletableFuture.completedFuture(new OkResponse(false, "Workspace unavailable"));
        }
        if (params.newFolderMappings == null || params.newFolderMappings.isEmpty()) {
          pendingPreSync.put(params.negotiationId, pending);
          return CompletableFuture.completedFuture(
              new OkResponse(false, "Missing newFolderMappings"));
        }
        Map<String, LspReferencePoint> newRps = new HashMap<>(pending.referencePoints);
        Map<String, Path> newDirs = new HashMap<>(pending.targetDirs);
        Map<String, ShareSelectionFilter> newFilters = new HashMap<>(pending.filters);
        Map<String, LocalSyncStateStore.Binding> newBindings = new HashMap<>(pending.bindings);
        String peerBare =
            pending.negotiation.getPeer() != null
                ? pending.negotiation.getPeer().getBareJID().toString()
                : "";
        for (Map.Entry<String, String> entry : params.newFolderMappings.entrySet()) {
          String rpId = entry.getKey();
          if (!pending.referencePoints.containsKey(rpId)) {
            continue;
          }
          if (entry.getValue() == null || entry.getValue().isBlank()) {
            pendingPreSync.put(params.negotiationId, pending);
            return CompletableFuture.completedFuture(
                new OkResponse(false, "Empty target path for " + rpId));
          }
          Path newTarget = Paths.get(entry.getValue()).toAbsolutePath().normalize();
          try {
            Files.createDirectories(newTarget);
          } catch (IOException e) {
            pendingPreSync.put(params.negotiationId, pending);
            return CompletableFuture.completedFuture(
                new OkResponse(
                    false, "Could not create directory " + newTarget + ": " + e.getMessage()));
          }
          LspReferencePoint newRp = workspace.registerReferencePoint(null, newTarget);
          ShareSelectionFilter filter = pending.filters.get(rpId);
          if (filter != null && !filter.isEmpty()) {
            ShareSelectionRegistry.setFilter(newRp, filter);
            ShareSelectionFilter.save(newTarget, filter);
          }
          newRps.put(rpId, newRp);
          newDirs.put(rpId, newTarget);
          newBindings.put(rpId, new LocalSyncStateStore.Binding(peerBare, rpId, newTarget));
        }
        return CompletableFuture.completedFuture(
            analyzeAndDispatchPreSync(
                pending.negotiationId, pending.negotiation, newRps, newDirs, newFilters, newBindings));

      case "APPLY":
        ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
        boolean hasWriteAccess = session != null && session.hasWriteAccess();
        Map<String, PreSyncPlan> plans = new HashMap<>();
        for (Map.Entry<String, PreSyncAnalysis> entry : pending.analyses.entrySet()) {
          String rpId = entry.getKey();
          Map<Path, FileSyncResolution> merged =
              new HashMap<>(entry.getValue().buildDefaultPlan(hasWriteAccess).getResolutions());
          Map<String, String> overrides =
              params.resolutions != null ? params.resolutions.get(rpId) : null;
          if (overrides != null) {
            for (Map.Entry<String, String> ov : overrides.entrySet()) {
              if (ov.getKey() == null || ov.getKey().isBlank() || ov.getValue() == null) {
                continue;
              }
              FileSyncResolution res;
              try {
                res = FileSyncResolution.valueOf(ov.getValue().trim().toUpperCase(Locale.ROOT));
              } catch (IllegalArgumentException e) {
                pendingPreSync.put(params.negotiationId, pending);
                return CompletableFuture.completedFuture(
                    new OkResponse(false, "Invalid resolution: " + ov.getValue()));
              }
              Path normRel =
                  PathUtils.normalize(PathUtils.fromPortableString(ov.getKey().trim()));
              if (res == FileSyncResolution.MERGE) {
                PreSyncFileEntry match = findAnalysisEntry(entry.getValue(), normRel);
                if (!PreSyncMergeHelper.canMerge(match, hasWriteAccess)) {
                  res = FileSyncResolution.PULL;
                }
              }
              merged.put(normRel, res);
            }
          }
          plans.put(rpId, new PreSyncPlan(merged).withWriteAccess(hasWriteAccess));
        }
        runResourceNegotiationWithPreSync(
            pending.negotiation,
            pending.referencePoints,
            pending.targetDirs,
            pending.bindings,
            plans,
            hasWriteAccess);
        return CompletableFuture.completedFuture(new OkResponse(true));

      default:
        pendingPreSync.put(params.negotiationId, pending);
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Unknown pre-sync action: " + params.action));
    }
  }

  private OkResponse analyzeAndDispatchPreSync(
      String negotiationId,
      AbstractIncomingResourceNegotiation neg,
      Map<String, LspReferencePoint> referencePoints,
      Map<String, Path> targetDirs,
      Map<String, ShareSelectionFilter> filters,
      Map<String, LocalSyncStateStore.Binding> bindings) {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    boolean hasWriteAccess = session != null && session.hasWriteAccess();
    Map<JID, String> displayNames = buildRemoteDisplayNames(session);
    LocalSyncStateStore store = effectiveSyncStateStore();

    Map<String, PreSyncAnalysis> analyses = new HashMap<>();
    boolean anyRequiresDecision = false;
    for (Map.Entry<String, LspReferencePoint> entry : referencePoints.entrySet()) {
      String rpId = entry.getKey();
      LspReferencePoint refPoint = entry.getValue();
      Path targetDir = targetDirs.get(rpId);
      ResourceNegotiationData data = neg.getResourceNegotiationData(rpId);
      FileList remoteFileList = data != null ? data.getFileList() : null;
      String rpName =
          data != null && data.getReferencePointName() != null
              ? data.getReferencePointName()
              : refPoint.getName();
      LocalSyncStateStore.SyncStateSnapshot base = store.load(bindings.get(rpId));
      Map<Path, List<String>> activeEditors =
          PreSyncPlanner.collectActiveRemoteEditors(session, refPoint, displayNames);
      PreSyncAnalysis analysis =
          PreSyncPlanner.analyze(
              rpId,
              rpName,
              refPoint,
              targetDir,
              remoteFileList,
              filters.get(rpId),
              base,
              SyncBaseline.none(),
              hasWriteAccess,
              activeEditors);
      analyses.put(rpId, analysis);
      if (analysis.requiresUserDecision()) {
        anyRequiresDecision = true;
      }
    }

    if (!anyRequiresDecision) {
      Map<String, PreSyncPlan> defaultPlans = new HashMap<>();
      for (Map.Entry<String, PreSyncAnalysis> entry : analyses.entrySet()) {
        defaultPlans.put(entry.getKey(), entry.getValue().buildDefaultPlan(hasWriteAccess));
      }
      runResourceNegotiationWithPreSync(
          neg, referencePoints, targetDirs, bindings, defaultPlans, hasWriteAccess);
      return new OkResponse(true);
    }

    PendingPreSync pending =
        new PendingPreSync(
            negotiationId, neg, referencePoints, targetDirs, filters, bindings, analyses);
    pendingPreSync.put(negotiationId, pending);

    List<PreSyncProjectInfo> projects = new ArrayList<>();
    for (Map.Entry<String, PreSyncAnalysis> entry : analyses.entrySet()) {
      String rpId = entry.getKey();
      PreSyncAnalysis analysis = entry.getValue();
      Path targetDir = targetDirs.get(rpId);
      PreSyncProjectInfo pi = new PreSyncProjectInfo();
      pi.referencePointId = analysis.getReferencePointId();
      pi.referencePointName = analysis.getReferencePointName();
      pi.localPath = targetDir != null ? targetDir.toString() : "";
      pi.hasBaseline = analysis.hasBaseline();
      SyncBaseline bl = analysis.getBaseline();
      pi.timelineState = bl.getState().name();
      pi.timelineChanged = bl.isTimelineChanged();
      pi.serverChangesSince = bl.getServerChangesSince();
      pi.conflictCount =
          analysis.getCount(FileSyncStatus.CONFLICT) + analysis.getCount(FileSyncStatus.MODIFIED);
      pi.localCount =
          analysis.getCount(FileSyncStatus.LOCAL_ONLY_CHANGED)
              + analysis.getCount(FileSyncStatus.LOCAL_ONLY);
      pi.remoteCount =
          analysis.getCount(FileSyncStatus.REMOTE_ONLY_CHANGED)
              + analysis.getCount(FileSyncStatus.REMOTE_ONLY);
      for (PreSyncFileEntry fe : analysis.getEntries()) {
        PreSyncEntryInfo ei = new PreSyncEntryInfo();
        ei.relativePath = fe.getRelativePath();
        ei.status = fe.getStatus().name();
        ei.localSize = fe.getLocalSize();
        ei.remoteSize = fe.getRemoteSize();
        ei.openByRemoteUsers = new ArrayList<>(fe.getOpenByRemoteUsers());
        ei.binary = fe.isBinary();
        ei.defaultResolution = fe.getDefaultResolution().name();
        ei.localExists = fe.isLocalExists();
        ei.remoteExists = fe.isRemoteExists();
        ei.canMerge = PreSyncMergeHelper.canMerge(fe, hasWriteAccess);
        if (!fe.isBinary() && fe.isLocalExists() && targetDir != null) {
          ei.preview = readPreviewText(targetDir.resolve(fe.getRelativePath()));
        }
        pi.entries.add(ei);
      }
      projects.add(pi);
    }
    String peerJid = neg.getPeer() != null ? neg.getPeer().getBareJID().toString() : "";
    bridgeHolder.bridge.notifyPreSyncPrompt(
        new PreSyncPromptNotification(negotiationId, peerJid, hasWriteAccess, projects));
    return new OkResponse(true);
  }

  private void runResourceNegotiationWithPreSync(
      AbstractIncomingResourceNegotiation neg,
      Map<String, LspReferencePoint> referencePoints,
      Map<String, Path> targetDirs,
      Map<String, LocalSyncStateStore.Binding> bindings,
      Map<String, PreSyncPlan> plans,
      boolean hasWriteAccess) {
    Map<String, IReferencePoint> mapping = new HashMap<>(referencePoints);
    LocalSyncStateStore store = effectiveSyncStateStore();
    neg.setSyncStateStore(store);
    neg.setSyncStateBindings(bindings);
    if (plans != null && !plans.isEmpty()) {
      neg.setPreSyncPlans(plans);
    }
    executor.submit(
        () -> {
          try {
            ResourceNegotiation.Status status = neg.run(mapping, new NullProgressMonitor());
            if (status == ResourceNegotiation.Status.OK && hasWriteAccess) {
              if (plans != null) {
                applyPostSyncPushes(store, bindings, plans, referencePoints, targetDirs);
              }
              List<PreSyncMergeItem> mergeItems = neg.getPendingMergeItems();
              if (mergeItems != null && !mergeItems.isEmpty()) {
                dispatchPreSyncMergePrompt(neg, mergeItems, bindings, referencePoints, targetDirs);
              }
            }
            pushSessionChanged();
            pushResourceStatesChanged();
          } catch (RuntimeException e) {
            log.error("Incoming resource negotiation failed", e);
          }
        });
  }

  private static PreSyncFileEntry findAnalysisEntry(PreSyncAnalysis analysis, Path normRel) {
    if (analysis == null || normRel == null) {
      return null;
    }
    String portable = PathUtils.toPortableString(normRel);
    for (PreSyncFileEntry entry : analysis.getEntries()) {
      if (portable.equals(entry.getRelativePath())) {
        return entry;
      }
    }
    return null;
  }

  private void dispatchPreSyncMergePrompt(
      AbstractIncomingResourceNegotiation neg,
      List<PreSyncMergeItem> mergeItems,
      Map<String, LocalSyncStateStore.Binding> bindings,
      Map<String, LspReferencePoint> referencePoints,
      Map<String, Path> targetDirs) {
    String mergeSessionId = UUID.randomUUID().toString();
    PendingPreSyncMerge pendingMerge =
        new PendingPreSyncMerge(mergeSessionId, mergeItems, bindings, referencePoints, targetDirs);
    pendingPreSyncMerges.put(mergeSessionId, pendingMerge);

    List<PreSyncMergeItemInfo> itemInfos = new ArrayList<>();
    for (PreSyncMergeItem item : mergeItems) {
      PreSyncMergeItemInfo info = new PreSyncMergeItemInfo();
      info.referencePointId = item.getReferencePointId();
      IReferencePoint rp =
          item.getReferencePoint() != null
              ? item.getReferencePoint()
              : referencePoints.get(item.getReferencePointId());
      info.referencePointName = rp != null ? rp.getName() : item.getReferencePointId();
      info.relativePath = item.getPortablePath();
      Path rootDir =
          item.getLocalRootPath() != null
              ? item.getLocalRootPath()
              : targetDirs.get(item.getReferencePointId());
      Path absPath = rootDir != null ? rootDir.resolve(item.getRelativePath()).normalize() : null;
      info.localPath = absPath != null ? absPath.toString() : item.getPortablePath();
      String localText = item.getLocalText(StandardCharsets.UTF_8);
      String remoteText = item.getRemoteText(StandardCharsets.UTF_8);
      info.localText = localText;
      info.remoteText = remoteText;
      List<PreSyncMergeHelper.MergeHunk> hunks =
          PreSyncMergeHelper.computeHunks(localText, remoteText);
      List<PreSyncMergeHelper.HunkChoice> defaultChoices = new ArrayList<>();
      for (PreSyncMergeHelper.MergeHunk hunk : hunks) {
        PreSyncMergeHunkInfo hi = new PreSyncMergeHunkInfo();
        hi.type = hunk.getType().name();
        hi.localLines = new ArrayList<>(hunk.getLocalLines());
        hi.remoteLines = new ArrayList<>(hunk.getRemoteLines());
        if (hunk.isDiff()) {
          hi.defaultChoice = PreSyncMergeHelper.HunkChoice.REMOTE.name();
          defaultChoices.add(PreSyncMergeHelper.HunkChoice.REMOTE);
        }
        info.hunks.add(hi);
      }
      info.mergedText = PreSyncMergeHelper.buildMergedText(hunks, defaultChoices);
      itemInfos.add(info);
    }

    String peerJid = neg.getPeer() != null ? neg.getPeer().getBareJID().toString() : "";
    bridgeHolder.bridge.notifyPreSyncMergePrompt(
        new PreSyncMergePromptNotification(mergeSessionId, peerJid, itemInfos));
  }

  public CompletableFuture<OkResponse> preSyncMergeApply(PreSyncMergeApplyParams params) {
    if (params == null
        || params.mergeSessionId == null
        || params.mergeSessionId.isBlank()
        || params.referencePointId == null
        || params.referencePointId.isBlank()
        || params.relativePath == null
        || params.relativePath.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing merge parameters"));
    }
    PendingPreSyncMerge pending = pendingPreSyncMerges.get(params.mergeSessionId);
    if (pending == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Merge session not found"));
    }
    Path rel = PathUtils.normalize(PathUtils.fromPortableString(params.relativePath.trim()));
    String key = mergeItemKey(params.referencePointId, PathUtils.toPortableString(rel));
    PreSyncMergeItem item = pending.itemsByKey.remove(key);
    if (item == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Merge item not found"));
    }
    if (pending.itemsByKey.isEmpty()) {
      pendingPreSyncMerges.remove(params.mergeSessionId, pending);
    }

    IReferencePoint refPoint =
        item.getReferencePoint() != null
            ? item.getReferencePoint()
            : pending.referencePoints.get(item.getReferencePointId());
    LspReferencePoint lspRefPoint =
        refPoint instanceof LspReferencePoint
            ? (LspReferencePoint) refPoint
            : pending.referencePoints.get(item.getReferencePointId());
    Path rootDir =
        item.getLocalRootPath() != null
            ? item.getLocalRootPath()
            : pending.targetDirs.get(item.getReferencePointId());
    Path absPath = rootDir != null ? rootDir.resolve(rel).normalize() : null;
    LocalSyncStateStore.Binding binding = pending.bindings.get(item.getReferencePointId());
    LocalSyncStateStore store = effectiveSyncStateStore();
    LspEditorManager em = getActiveEditorManager();
    String action =
        params.action == null ? "CANCEL" : params.action.trim().toUpperCase(Locale.ROOT);

    if ("APPLY".equals(action)) {
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (session == null || !session.hasWriteAccess()) {
        saveMergeBackupSafely(em, refPoint, rootDir, rel, item.getLocalBytes());
        if (binding != null && absPath != null && Files.isRegularFile(absPath)) {
          store.updateFile(binding, rel, absPath);
        }
        pushResourceStatesChanged();
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Write access is required to apply merge."));
      }
      if (absPath == null) {
        return CompletableFuture.completedFuture(new OkResponse(false, "Missing target path"));
      }
      String mergedText =
          params.mergedContent != null
              ? params.mergedContent
              : item.getRemoteText(StandardCharsets.UTF_8);
      byte[] mergedBytes = mergedText.getBytes(StandardCharsets.UTF_8);
      try {
        Path parent = absPath.getParent();
        if (parent != null) {
          Files.createDirectories(parent);
        }
        if (em != null) {
          em.markRemoteFsEcho(absPath, LspEditorManager.FsEchoKind.CREATE);
          em.markRemoteFsEcho(absPath, LspEditorManager.FsEchoKind.WRITE);
        }
        Files.write(absPath, mergedBytes);
        if (lspRefPoint != null) {
          IFile lspFile = lspRefPoint.getFile(rel);
          if (em != null && em.isBufferOpen(lspFile)) {
            em.replaceOpenBufferContent(lspFile, mergedText, session.getLocalUser());
          }
          ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
          if (cdc != null) {
            cdc.reset(lspFile);
          }
          User local = session.getLocalUser();
          if (em != null && local != null) {
            syncIncludedResource(em, local, lspRefPoint, absPath, rel);
          }
        }
        if (binding != null) {
          store.updateFile(binding, rel, absPath);
        }
        pushResourceStatesChanged();
        return CompletableFuture.completedFuture(new OkResponse(true));
      } catch (IOException e) {
        log.warn("Could not apply pre-sync merge for " + absPath, e);
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Failed to apply merge: " + e.getMessage()));
      }
    }

    saveMergeBackupSafely(em, refPoint, rootDir, rel, item.getLocalBytes());
    if (binding != null && absPath != null && Files.isRegularFile(absPath)) {
      store.updateFile(binding, rel, absPath);
    }
    pushResourceStatesChanged();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  private void saveMergeBackupSafely(
      LspEditorManager em,
      IReferencePoint refPoint,
      Path rootDir,
      Path rel,
      byte[] localBytes) {
    if (refPoint == null || rootDir == null) {
      return;
    }
    try {
      Path backupRel = LocalBackupUtil.nextAvailableBackupRelativePath(rootDir, rel);
      if (em != null) {
        em.markRemoteFsEcho(rootDir.resolve(backupRel), LspEditorManager.FsEchoKind.CREATE);
      }
      Path backupPath = LocalBackupUtil.createLocalBackup(refPoint, rootDir, rel, localBytes);
      bridgeHolder.bridge.showMessage(
          MessageType.Info, "Saved backup to '" + backupPath.getFileName() + "'.");
    } catch (IOException e) {
      log.warn("Could not save merge backup for " + rel, e);
    }
  }

  private void applyPostSyncPushes(
      LocalSyncStateStore store,
      Map<String, LocalSyncStateStore.Binding> bindings,
      Map<String, PreSyncPlan> plans,
      Map<String, LspReferencePoint> referencePoints,
      Map<String, Path> targetDirs) {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session == null || !session.hasWriteAccess()) {
      return;
    }
    LspEditorManager em = getActiveEditorManager();
    User local = session.getLocalUser();
    for (Map.Entry<String, PreSyncPlan> entry : plans.entrySet()) {
      String rpId = entry.getKey();
      PreSyncPlan plan = entry.getValue().withWriteAccess(true);
      LspReferencePoint refPoint = referencePoints.get(rpId);
      Path targetDir = targetDirs.get(rpId);
      LocalSyncStateStore.Binding binding = bindings.get(rpId);
      if (refPoint == null || targetDir == null || plan.getPushPaths().isEmpty()) {
        continue;
      }
      for (Path rel : plan.getPushPaths()) {
        Path abs = targetDir.resolve(rel).normalize();
        if (Files.isRegularFile(abs)) {
          if (em != null && local != null) {
            try {
              syncIncludedResource(em, local, refPoint, abs, rel);
            } catch (IOException e) {
              log.warn("Could not push pre-sync file " + abs, e);
            }
          }
          if (binding != null) {
            store.updateFile(binding, rel, abs);
          }
        } else if (!Files.exists(abs)) {
          if (em != null && local != null) {
            LspFile lspFile = new LspFile(refPoint, rel);
            em.closeLocalDocument(lspFile);
            em.emitActivity(
                new FileActivity(
                    local,
                    FileActivity.Type.REMOVED,
                    FileActivity.Purpose.ACTIVITY,
                    lspFile,
                    null,
                    null,
                    null));
          }
          if (binding != null) {
            store.removeFile(binding, rel);
          }
        }
      }
    }
  }

  private Map<JID, String> buildRemoteDisplayNames(ISarosSession session) {
    if (session == null) {
      return Collections.emptyMap();
    }
    Map<JID, String> map = new HashMap<>();
    for (User user : session.getRemoteUsers()) {
      String name =
          preferences != null
              ? preferences.getDisplayName(user.getJID(), contactsService)
              : user.getJID().getBareJID().toString();
      map.put(user.getJID(), name);
    }
    return map;
  }

  private static String readPreviewText(Path path) {
    if (path == null || !Files.isRegularFile(path)) {
      return null;
    }
    try (java.io.InputStream in = Files.newInputStream(path)) {
      byte[] buf = in.readNBytes(MAX_PRE_SYNC_PREVIEW_BYTES);
      return new String(buf, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return null;
    }
  }

  private static ShareSelectionFilter buildDefaultIncomingFilter(ResourceNegotiationData data) {
    Set<Path> topLevelIncluded = new HashSet<>();
    if (data != null && data.getFileList() != null) {
      for (String raw : data.getFileList().getPaths()) {
        if (raw == null || raw.isBlank()) {
          continue;
        }
        String portable = raw.trim().replace('\\', '/');
        if (portable.endsWith(FileList.DIR_SEPARATOR)) {
          portable = portable.substring(0, portable.length() - 1);
        }
        if (portable.isEmpty()) {
          continue;
        }
        int slash = portable.indexOf('/');
        String top = slash >= 0 ? portable.substring(0, slash) : portable;
        if (top.isEmpty() || ".git".equals(top)) {
          continue;
        }
        Path topPath = PathUtils.normalize(PathUtils.fromPortableString(top));
        if (!topPath.toString().isEmpty() && !ShareSelectionFilter.isConfigFile(topPath)) {
          topLevelIncluded.add(topPath);
        }
      }
    }
    return new ShareSelectionFilter(topLevelIncluded, Collections.emptySet(), true);
  }

  /**
   * Extracts a sorted list of portable relative file paths from incoming negotiation metadata,
   * omitting directory-only entries (trailing {@code /}) and {@code .sarosignore}.
   */
  public static List<String> extractIncomingFiles(ResourceNegotiationData data) {
    if (data == null || data.getFileList() == null) {
      return Collections.emptyList();
    }
    List<String> files = new ArrayList<>();
    for (String raw : data.getFileList().getPaths()) {
      if (raw == null || raw.isEmpty()) {
        continue;
      }
      String portable = raw.replace('\\', '/');
      if (portable.endsWith(FileList.DIR_SEPARATOR)) {
        continue;
      }
      if (ShareSelectionFilter.isConfigFile(PathUtils.fromPortableString(portable))) {
        continue;
      }
      files.add(portable);
    }
    Collections.sort(files);
    return files;
  }

  /** Builds a {@link ShareSelectionFilter} from LSP {@link SelectionFilterParams}. */
  public static ShareSelectionFilter buildShareSelectionFilter(SelectionFilterParams params) {
    if (params == null) {
      return ShareSelectionFilter.empty();
    }
    Set<Path> included = new HashSet<>();
    if (params.included != null) {
      for (String raw : params.included) {
        if (raw != null && !raw.isBlank()) {
          included.add(PathUtils.fromPortableString(raw.trim().replace('\\', '/')));
        }
      }
    }
    Set<Path> excluded = new HashSet<>();
    if (params.excluded != null) {
      for (String raw : params.excluded) {
        if (raw != null && !raw.isBlank()) {
          excluded.add(PathUtils.fromPortableString(raw.trim().replace('\\', '/')));
        }
      }
    }
    boolean excludeUnlisted = Boolean.TRUE.equals(params.excludeUnlistedRootFiles);
    return new ShareSelectionFilter(included, excluded, excludeUnlisted);
  }

  public CompletableFuture<OkResponse> declineResources(NegotiationIdParams params) {
    if (params != null && params.negotiationId != null) {
      AbstractIncomingResourceNegotiation neg = incomingResources.remove(params.negotiationId);
      if (neg != null) {
        try {
          neg.localCancel(null, NegotiationTools.CancelOption.NOTIFY_PEER);
        } catch (RuntimeException e) {
          log.warn("Failed to cancel incoming resource negotiation " + params.negotiationId, e);
        }
      }
    }
    leaveSessionIfEmptyNonHost();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> includeResource(EditorUriParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (sessionManager == null || sessionManager.getSession() == null) {
            return new OkResponse(false, "No active session");
          }
          if (params == null || params.uri == null || params.uri.isBlank()) {
            return new OkResponse(false, "Missing uri");
          }
          Path targetPath = parseUriPath(params.uri);
          if (targetPath == null) {
            return new OkResponse(false, "Invalid uri: " + params.uri);
          }
          ISarosSession session = sessionManager.getSession();
          LspReferencePoint refPoint = findSharedReferencePoint(session, targetPath);
          if (refPoint == null) {
            return new OkResponse(false, "Resource is not inside any shared folder");
          }
          if (!Files.exists(targetPath)) {
            return new OkResponse(false, "Resource does not exist: " + targetPath);
          }
          if (!session.hasWriteAccess()) {
            return new OkResponse(
                false, "Write access is required to add resources to the session.");
          }
          Path rel = PathUtils.normalize(refPoint.getLocation().relativize(targetPath));
          if (rel.toString().isEmpty() || ShareSelectionFilter.isConfigFile(rel)) {
            return new OkResponse(false, "Cannot include root or .sarosignore");
          }
          IResource wrapped =
              Files.isDirectory(targetPath) ? refPoint.getFolder(rel) : refPoint.getFile(rel);
          ShareSelectionManager ssm = session.getComponent(ShareSelectionManager.class);
          if (ssm != null) {
            if (!ssm.includeResource(refPoint, refPoint.getLocation(), wrapped)) {
              return new OkResponse(false, "Could not include resource");
            }
          } else {
            ShareSelectionRegistry.includeResource(refPoint, refPoint.getLocation(), rel);
          }

          LspEditorManager em = getActiveEditorManager();
          User local = session.getLocalUser();
          if (em != null && local != null) {
            try {
              syncIncludedResource(em, local, refPoint, targetPath, rel);
            } catch (IOException e) {
              log.warn("Could not sync newly included resource " + targetPath, e);
              pushSessionChanged();
              return new OkResponse(false, "Updated filter but sync failed: " + e.getMessage());
            }
          }
          pushSessionChanged();
          pushResourceStatesChanged();
          return new OkResponse(true);
        },
        executor);
  }

  public CompletableFuture<OkResponse> excludeResource(EditorUriParams params) {
    if (sessionManager == null || sessionManager.getSession() == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "No active session"));
    }
    if (params == null || params.uri == null || params.uri.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing uri"));
    }
    Path targetPath = parseUriPath(params.uri);
    if (targetPath == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Invalid uri: " + params.uri));
    }
    ISarosSession session = sessionManager.getSession();
    LspReferencePoint refPoint = findSharedReferencePoint(session, targetPath);
    if (refPoint == null) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Resource is not inside any shared folder"));
    }
    if (!session.hasWriteAccess()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Write access is required to remove resources from the session."));
    }
    Path rel = PathUtils.normalize(refPoint.getLocation().relativize(targetPath));
    if (rel.toString().isEmpty() || ShareSelectionFilter.isConfigFile(rel)) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Cannot exclude root or .sarosignore"));
    }
    IResource wrapped =
        (Files.isDirectory(targetPath) || lastKnownDirs.contains(targetPath))
            ? refPoint.getFolder(rel)
            : refPoint.getFile(rel);
    ShareSelectionManager ssm = session.getComponent(ShareSelectionManager.class);
    if (ssm != null) {
      if (!ssm.excludeResource(refPoint, refPoint.getLocation(), wrapped)) {
        return CompletableFuture.completedFuture(
            new OkResponse(false, "Could not exclude resource"));
      }
    } else {
      ShareSelectionRegistry.excludeResource(refPoint, refPoint.getLocation(), rel);
    }
    pushSessionChanged();
    pushResourceStatesChanged();
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  // ---- Authoritative Resource States & Filesystem Sync ----

  public CompletableFuture<ResourceStatesResponse> getResourceStates(EmptyParams params) {
    return CompletableFuture.completedFuture(buildResourceStates());
  }

  private void pushResourceStatesChanged() {
    bridgeHolder.bridge.notifyResourceStatesChanged(buildResourceStates());
  }

  private ResourceStatesResponse buildResourceStates() {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session == null) {
      lastKnownDirs.clear();
      lastKnownFiles.clear();
      return new ResourceStatesResponse();
    }
    List<String> sharedPaths = new ArrayList<>();
    List<String> excludedPaths = new ArrayList<>();
    List<String> configPaths = new ArrayList<>();
    Set<Path> seenDirs = new HashSet<>();
    Set<Path> seenFiles = new HashSet<>();

    for (IReferencePoint rp : session.getReferencePoints()) {
      if (!(rp instanceof LspReferencePoint)) {
        continue;
      }
      LspReferencePoint lspRp = (LspReferencePoint) rp;
      Path root = lspRp.getLocation();
      if (!Files.isDirectory(root)) {
        continue;
      }
      // Refresh .sarosignore if modified externally
      lspRp.reloadShareSelectionFilter();
      try {
        Files.walkFileTree(
            root,
            new SimpleFileVisitor<>() {
              @Override
              public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(root)) {
                  return FileVisitResult.CONTINUE;
                }
                if (Files.isSymbolicLink(dir)) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                Path fileName = dir.getFileName();
                if (fileName != null && ".git".equals(fileName.toString())) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                Path rel = PathUtils.normalize(root.relativize(dir));
                seenDirs.add(dir);
                LspFolder folder = new LspFolder(lspRp, rel);
                if (folder.isIgnored()) {
                  excludedPaths.add(dir.toString());
                  // Skip heavy ignored vendor/build subtrees unless something inside is explicitly included
                  ShareSelectionFilter filter = ShareSelectionRegistry.getFilter(lspRp);
                  boolean hasIncludeUnderDir =
                      filter != null
                          && filter.getExplicitlyIncluded().stream().anyMatch(inc -> inc.startsWith(rel));
                  if (!hasIncludeUnderDir) {
                    if (fileName != null) {
                      String name = fileName.toString();
                      if ("node_modules".equals(name)
                          || "target".equals(name)
                          || "build".equals(name)
                          || ".gradle".equals(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                      }
                    }
                  }
                } else {
                  sharedPaths.add(dir.toString());
                }
                return FileVisitResult.CONTINUE;
              }

              @Override
              public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (Files.isSymbolicLink(file)) {
                  return FileVisitResult.CONTINUE;
                }
                Path rel = PathUtils.normalize(root.relativize(file));
                seenFiles.add(file);
                if (ShareSelectionFilter.isConfigFile(rel)) {
                  configPaths.add(file.toString());
                } else if (new LspFile(lspRp, rel).isIgnored()) {
                  excludedPaths.add(file.toString());
                } else {
                  sharedPaths.add(file.toString());
                }
                return FileVisitResult.CONTINUE;
              }

              @Override
              public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
              }
            });
      } catch (IOException e) {
        log.warn("Could not walk reference point for resourceStates: " + root, e);
      }
    }

    lastKnownDirs.clear();
    lastKnownDirs.addAll(seenDirs);
    lastKnownFiles.clear();
    lastKnownFiles.addAll(seenFiles);

    Collections.sort(sharedPaths);
    Collections.sort(excludedPaths);
    Collections.sort(configPaths);
    return new ResourceStatesResponse(sharedPaths, excludedPaths, configPaths);
  }

  public CompletableFuture<OkResponse> filesCreated(FilesUriListParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (sessionManager == null || sessionManager.getSession() == null) {
            return new OkResponse(false, "No active session");
          }
          if (params == null || params.uris == null || params.uris.isEmpty()) {
            return new OkResponse(true);
          }
          ISarosSession session = sessionManager.getSession();
          LspEditorManager em = getActiveEditorManager();
          User local = session.getLocalUser();
          if (em == null || local == null) {
            return new OkResponse(false, "Editor manager unavailable");
          }
          boolean anyChanged = false;
          boolean anyInSharedRoot = false;
          for (String uriStr : params.uris) {
            Path path = parseUriPath(uriStr);
            if (path == null || !Files.exists(path) || Files.isSymbolicLink(path)) {
              continue;
            }
            if (em.isRemoteFsEcho(path, LspEditorManager.FsEchoKind.CREATE)) {
              continue;
            }
            LspReferencePoint refPoint = findSharedReferencePoint(session, path);
            if (refPoint == null) {
              continue;
            }
            anyInSharedRoot = true;
            Path rel = PathUtils.normalize(refPoint.getLocation().relativize(path));
            if (rel.toString().isEmpty() || ShareSelectionFilter.isConfigFile(rel)) {
              continue;
            }
            boolean isDir = Files.isDirectory(path);
            boolean ignored =
                isDir ? new LspFolder(refPoint, rel).isIgnored() : new LspFile(refPoint, rel).isIgnored();
            if (ignored) {
              continue;
            }
            try {
              syncIncludedResource(em, local, refPoint, path, rel);
              anyChanged = true;
            } catch (IOException e) {
              log.warn("Could not sync created resource " + path, e);
            }
          }
          if (anyChanged || anyInSharedRoot) {
            pushResourceStatesChanged();
          }
          return new OkResponse(true);
        },
        executor);
  }

  public CompletableFuture<OkResponse> filesDeleted(FilesUriListParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (sessionManager == null || sessionManager.getSession() == null) {
            return new OkResponse(false, "No active session");
          }
          if (params == null || params.uris == null || params.uris.isEmpty()) {
            return new OkResponse(true);
          }
          ISarosSession session = sessionManager.getSession();
          LspEditorManager em = getActiveEditorManager();
          User local = session.getLocalUser();
          if (em == null || local == null) {
            return new OkResponse(false, "Editor manager unavailable");
          }
          boolean anyChanged = false;
          boolean anyInSharedRoot = false;
          for (String uriStr : params.uris) {
            Path path = parseUriPath(uriStr);
            if (path == null || em.isRemoteFsEcho(path, LspEditorManager.FsEchoKind.DELETE)) {
              continue;
            }
            LspReferencePoint refPoint = findSharedReferencePoint(session, path);
            if (refPoint == null) {
              continue;
            }
            anyInSharedRoot = true;
            Path rel = PathUtils.normalize(refPoint.getLocation().relativize(path));
            if (rel.toString().isEmpty() || ShareSelectionFilter.isConfigFile(rel)) {
              continue;
            }
            boolean wasDir = lastKnownDirs.contains(path);
            if (wasDir) {
              LspFolder folder = new LspFolder(refPoint, rel);
              if (!folder.isIgnored()) {
                emitFolderDeletedRecursively(em, local, refPoint, path, rel);
                anyChanged = true;
              }
            } else {
              LspFile file = new LspFile(refPoint, rel);
              if (!file.isIgnored()) {
                em.closeLocalDocument(file);
                em.emitActivity(
                    new FileActivity(
                        local, FileActivity.Type.REMOVED, FileActivity.Purpose.ACTIVITY, file, null, null, null));
                anyChanged = true;
              }
            }
          }
          if (anyChanged || anyInSharedRoot) {
            pushResourceStatesChanged();
          }
          return new OkResponse(true);
        },
        executor);
  }

  private void emitFolderDeletedRecursively(
      LspEditorManager em,
      User local,
      LspReferencePoint refPoint,
      Path dirPath,
      Path dirRel) {
    List<Path> childFiles = new ArrayList<>();
    for (Path f : lastKnownFiles) {
      if (f.startsWith(dirPath) && !f.equals(dirPath)) {
        childFiles.add(f);
      }
    }
    childFiles.sort(Collections.reverseOrder());
    for (Path child : childFiles) {
      Path childRel = PathUtils.normalize(refPoint.getLocation().relativize(child));
      LspFile lspChild = new LspFile(refPoint, childRel);
      if (!lspChild.isIgnored()) {
        em.closeLocalDocument(lspChild);
        em.emitActivity(
            new FileActivity(
                local, FileActivity.Type.REMOVED, FileActivity.Purpose.ACTIVITY, lspChild, null, null, null));
      }
    }
    List<Path> childDirs = new ArrayList<>();
    for (Path d : lastKnownDirs) {
      if (d.startsWith(dirPath) && !d.equals(dirPath)) {
        childDirs.add(d);
      }
    }
    childDirs.sort(Collections.reverseOrder());
    for (Path child : childDirs) {
      Path childRel = PathUtils.normalize(refPoint.getLocation().relativize(child));
      LspFolder lspChild = new LspFolder(refPoint, childRel);
      if (!lspChild.isIgnored()) {
        em.emitActivity(new FolderDeletedActivity(local, lspChild));
      }
    }
    em.emitActivity(new FolderDeletedActivity(local, new LspFolder(refPoint, dirRel)));
  }

  public CompletableFuture<OkResponse> filesRenamed(FilesRenamedParams params) {
    return CompletableFuture.supplyAsync(
        () -> {
          if (sessionManager == null || sessionManager.getSession() == null) {
            return new OkResponse(false, "No active session");
          }
          if (params == null || params.entries == null || params.entries.isEmpty()) {
            return new OkResponse(true);
          }
          ISarosSession session = sessionManager.getSession();
          LspEditorManager em = getActiveEditorManager();
          User local = session.getLocalUser();
          if (em == null || local == null) {
            return new OkResponse(false, "Editor manager unavailable");
          }
          boolean anyChanged = false;
          boolean anyInSharedRoot = false;
          for (FileRenameEntry entry : params.entries) {
            if (entry == null) {
              continue;
            }
            Path oldPath = parseUriPath(entry.oldUri);
            Path newPath = parseUriPath(entry.newUri);
            if (oldPath == null || newPath == null) {
              continue;
            }
            if (em.isRemoteFsEcho(oldPath, LspEditorManager.FsEchoKind.DELETE)
                || em.isRemoteFsEcho(newPath, LspEditorManager.FsEchoKind.CREATE)) {
              continue;
            }
            LspReferencePoint oldRp = findSharedReferencePoint(session, oldPath);
            LspReferencePoint newRp = findSharedReferencePoint(session, newPath);
            if (oldRp == null && newRp == null) {
              continue;
            }
            anyInSharedRoot = true;
            boolean isDir = Files.isDirectory(newPath) || lastKnownDirs.contains(oldPath);
            Path oldRel =
                oldRp != null ? PathUtils.normalize(oldRp.getLocation().relativize(oldPath)) : null;
            Path newRel =
                newRp != null ? PathUtils.normalize(newRp.getLocation().relativize(newPath)) : null;
            boolean oldShared =
                oldRp != null
                    && !oldRel.toString().isEmpty()
                    && !ShareSelectionFilter.isConfigFile(oldRel)
                    && !(isDir
                        ? new LspFolder(oldRp, oldRel).isIgnored()
                        : new LspFile(oldRp, oldRel).isIgnored());
            boolean newShared =
                newRp != null
                    && !newRel.toString().isEmpty()
                    && !ShareSelectionFilter.isConfigFile(newRel)
                    && Files.exists(newPath)
                    && !(isDir
                        ? new LspFolder(newRp, newRel).isIgnored()
                        : new LspFile(newRp, newRel).isIgnored());

            try {
              if (isDir) {
                if (oldShared) {
                  emitFolderDeletedRecursively(em, local, oldRp, oldPath, oldRel);
                  anyChanged = true;
                }
                if (newShared) {
                  syncIncludedResource(em, local, newRp, newPath, newRel);
                  anyChanged = true;
                }
              } else {
                if (oldShared && newShared && oldRp.equals(newRp)) {
                  LspFile oldFile = new LspFile(oldRp, oldRel);
                  LspFile newFile = new LspFile(newRp, newRel);
                  emitAncestorFolders(em, local, newRp, newRel);
                  em.updateMapping(oldFile, newFile);
                  em.emitActivity(
                      new FileActivity(
                          local,
                          FileActivity.Type.MOVED,
                          FileActivity.Purpose.ACTIVITY,
                          newFile,
                          oldFile,
                          readNormalizedBytes(newPath),
                          StandardCharsets.UTF_8.name()));
                  anyChanged = true;
                } else {
                  if (oldShared) {
                    LspFile oldFile = new LspFile(oldRp, oldRel);
                    em.closeLocalDocument(oldFile);
                    em.emitActivity(
                        new FileActivity(
                            local,
                            FileActivity.Type.REMOVED,
                            FileActivity.Purpose.ACTIVITY,
                            oldFile,
                            null,
                            null,
                            null));
                    anyChanged = true;
                  }
                  if (newShared) {
                    syncIncludedResource(em, local, newRp, newPath, newRel);
                    anyChanged = true;
                  }
                }
              }
            } catch (IOException e) {
              log.warn("Could not sync rename " + oldPath + " -> " + newPath, e);
            }
          }
          if (anyChanged || anyInSharedRoot) {
            pushResourceStatesChanged();
          }
          return new OkResponse(true);
        },
        executor);
  }

  /** Parses a {@code file:} URI into a normalized absolute {@link Path}, returning {@code null} for non-file or invalid URIs. */
  public static Path parseUriPath(String uriStr) {
    if (uriStr == null || uriStr.isBlank()) {
      return null;
    }
    try {
      URI uri = URI.create(uriStr);
      if (!"file".equalsIgnoreCase(uri.getScheme())) {
        return null;
      }
      return Paths.get(uri).toAbsolutePath().normalize();
    } catch (IllegalArgumentException | FileSystemNotFoundException | SecurityException e) {
      return null;
    }
  }

  private static void emitAncestorFolders(
      LspEditorManager em, User localUser, LspReferencePoint refPoint, Path relativePath) {
    List<Path> ancestors = new ArrayList<>();
    Path parent = relativePath.getParent();
    while (parent != null && !parent.toString().isEmpty()) {
      ancestors.add(parent);
      parent = parent.getParent();
    }
    Collections.reverse(ancestors);
    for (Path ancestor : ancestors) {
      em.emitActivity(new FolderCreatedActivity(localUser, new LspFolder(refPoint, ancestor)));
    }
  }

  private static LspReferencePoint findSharedReferencePoint(ISarosSession session, Path targetPath) {
    for (IReferencePoint rp : session.getReferencePoints()) {
      if (rp instanceof LspReferencePoint) {
        LspReferencePoint lspRp = (LspReferencePoint) rp;
        Path root = lspRp.getLocation();
        if (targetPath.startsWith(root) && !targetPath.equals(root)) {
          return lspRp;
        }
      }
    }
    return null;
  }

  private static void syncIncludedResource(
      LspEditorManager em,
      User localUser,
      LspReferencePoint refPoint,
      Path targetPath,
      Path relativePath)
      throws IOException {
    // Emit ancestor folders shallowest-first so peers can create nested targets
    List<Path> ancestors = new ArrayList<>();
    Path parent = relativePath.getParent();
    while (parent != null && !parent.toString().isEmpty()) {
      ancestors.add(parent);
      parent = parent.getParent();
    }
    Collections.reverse(ancestors);
    for (Path ancestor : ancestors) {
      em.emitActivity(new FolderCreatedActivity(localUser, new LspFolder(refPoint, ancestor)));
    }

    if (Files.isDirectory(targetPath)) {
      Path root = refPoint.getLocation();
      Files.walkFileTree(
          targetPath,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
              Path dirRel = PathUtils.normalize(root.relativize(dir));
              if (dirRel.toString().isEmpty()) {
                return FileVisitResult.CONTINUE;
              }
              Path fileName = dir.getFileName();
              if (fileName != null && ".git".equals(fileName.toString())) {
                return FileVisitResult.SKIP_SUBTREE;
              }
              LspFolder folder = new LspFolder(refPoint, dirRel);
              if (folder.isIgnored()) {
                return FileVisitResult.SKIP_SUBTREE;
              }
              em.emitActivity(new FolderCreatedActivity(localUser, folder));
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                throws IOException {
              Path fileRel = PathUtils.normalize(root.relativize(file));
              if (ShareSelectionFilter.isConfigFile(fileRel)) {
                return FileVisitResult.CONTINUE;
              }
              LspFile lspFile = new LspFile(refPoint, fileRel);
              if (lspFile.isIgnored()) {
                return FileVisitResult.CONTINUE;
              }
              em.emitActivity(
                  new FileActivity(
                      localUser,
                      FileActivity.Type.CREATED,
                      FileActivity.Purpose.ACTIVITY,
                      lspFile,
                      null,
                      readNormalizedBytes(file),
                      StandardCharsets.UTF_8.name()));
              return FileVisitResult.CONTINUE;
            }
          });
    } else if (Files.isRegularFile(targetPath)) {
      LspFile lspFile = new LspFile(refPoint, relativePath);
      em.emitActivity(
          new FileActivity(
              localUser,
              FileActivity.Type.CREATED,
              FileActivity.Purpose.ACTIVITY,
              lspFile,
              null,
              readNormalizedBytes(targetPath),
              StandardCharsets.UTF_8.name()));
    }
  }

  private static byte[] readNormalizedBytes(Path file) throws IOException {
    byte[] raw = Files.readAllBytes(file);
    int scanLen = Math.min(raw.length, 8192);
    for (int i = 0; i < scanLen; i++) {
      if (raw[i] == 0) {
        return raw;
      }
    }
    String text = new String(raw, StandardCharsets.UTF_8);
    return DocumentPositionConverter.normalizeToLf(text).getBytes(StandardCharsets.UTF_8);
  }

  private void leaveSessionIfEmptyNonHost() {
    if (sessionManager == null) {
      return;
    }
    ISarosSession session = sessionManager.getSession();
    if (session == null || session.isHost() || !session.getReferencePoints().isEmpty()) {
      return;
    }
    executor.submit(
        () -> {
          try {
            ISarosSession current = sessionManager.getSession();
            if (current != null
                && !current.isHost()
                && current.getReferencePoints().isEmpty()) {
              sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
              pushSessionChanged();
            }
          } catch (RuntimeException e) {
            log.warn("Failed to leave session after declining incoming resources", e);
          }
        });
  }

  private void leaveEmptyHostSessionAfterFailedInvite() {
    if (sessionManager == null) {
      return;
    }
    try {
      ISarosSession current = sessionManager.getSession();
      if (current != null && current.isHost() && current.getRemoteUsers().isEmpty()) {
        sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
        pushSessionChanged();
      }
    } catch (RuntimeException e) {
      log.warn("Failed to clean up empty host session after canceled/failed invite", e);
    }
  }

  // ---- Editor / Cursors / Follow ----

  public CompletableFuture<EditorOpenResponse> editorOpen(EditorOpenParams params) {
    if (params == null || params.uri == null) {
      return CompletableFuture.completedFuture(new EditorOpenResponse(false, false));
    }
    LspFile file = resolveSharedFileFromUri(params.uri);
    LspEditorManager em = getActiveEditorManager();
    if (file != null && !file.isIgnored() && em != null) {
      em.openLocalDocument(file, params.text, params.eol);
      return CompletableFuture.completedFuture(new EditorOpenResponse(true, true));
    }
    return CompletableFuture.completedFuture(new EditorOpenResponse(true, false));
  }

  public CompletableFuture<OkResponse> editorClose(EditorUriParams params) {
    LspFile file = params != null ? resolveSharedFileFromUri(params.uri) : null;
    LspEditorManager em = getActiveEditorManager();
    if (file != null && em != null) {
      em.closeLocalDocument(file);
    }
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> editorActivate(EditorUriParams params) {
    LspEditorManager em = getActiveEditorManager();
    if (em != null) {
      LspFile file =
          (params != null && params.uri != null && !params.uri.isBlank())
              ? resolveSharedFileFromUri(params.uri)
              : null;
      if (file != null && !file.isIgnored()) {
        em.activateLocalDocument(file);
      } else {
        em.activateLocalDocument(null);
      }
    }
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> editorEdit(EditorEditParams params) {
    if (params == null || params.uri == null || params.range == null) {
      return CompletableFuture.completedFuture(new OkResponse(false));
    }
    LspFile file = resolveSharedFileFromUri(params.uri);
    LspEditorManager em = getActiveEditorManager();
    if (file != null && !file.isIgnored() && em != null) {
      em.handleLocalEdit(file, params.range, params.text, params.replacedText);
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    return CompletableFuture.completedFuture(new OkResponse(false));
  }

  public CompletableFuture<OkResponse> editorSelection(EditorSelectionParams params) {
    if (params == null || params.uri == null || params.range == null) {
      return CompletableFuture.completedFuture(new OkResponse(false));
    }
    LspFile file = resolveSharedFileFromUri(params.uri);
    LspEditorManager em = getActiveEditorManager();
    if (file != null && !file.isIgnored() && em != null) {
      em.handleLocalSelection(file, params.range);
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    return CompletableFuture.completedFuture(new OkResponse(false));
  }

  public CompletableFuture<OkResponse> editorViewport(EditorViewportParams params) {
    if (params == null || params.uri == null) {
      return CompletableFuture.completedFuture(new OkResponse(false));
    }
    LspFile file = resolveSharedFileFromUri(params.uri);
    LspEditorManager em = getActiveEditorManager();
    if (file != null && !file.isIgnored() && em != null) {
      em.handleLocalViewport(file, params.startLine, params.endLine);
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    return CompletableFuture.completedFuture(new OkResponse(false));
  }

  public void clearFollowIfMatches(User user) {
    if (user == null || followTargetJid == null) {
      return;
    }
    String bare = user.getJID().getBareJID().toString();
    if (bare.equalsIgnoreCase(followTargetJid)) {
      this.followTargetJid = null;
      LspEditorManager em = getActiveEditorManager();
      if (em != null) {
        em.setFollowTargetJid(null);
      }
    }
  }

  public CompletableFuture<FollowResponse> editorFollow(FollowParams params) {
    String target = LspEditorManager.normalizeBareJid(params != null ? params.jid : null);
    this.followTargetJid = target;
    LspEditorManager em = getActiveEditorManager();
    if (em != null) {
      em.setFollowTargetJid(target);
      if (target != null && sessionManager != null && sessionManager.getSession() != null) {
        for (User user : sessionManager.getSession().getUsers()) {
          if (user.getJID().getBareJID().toString().equalsIgnoreCase(target)) {
            em.jumpToUser(user);
            break;
          }
        }
      }
    }
    pushSessionChanged();
    return CompletableFuture.completedFuture(new FollowResponse(true, target));
  }

  // ---- Chat ----

  public CompletableFuture<OkResponse> chatSend(ChatSendParams params) {
    if (chatManager == null || params == null) {
      return CompletableFuture.completedFuture(new OkResponse(false));
    }
    boolean ok = chatManager.sendMessage(params.threadId, params.text);
    return CompletableFuture.completedFuture(new OkResponse(ok));
  }

  public CompletableFuture<ChatHistoryResponse> chatOpenDirect(ContactJidParams params) {
    if (chatManager == null || params == null || params.jid == null) {
      return CompletableFuture.completedFuture(new ChatHistoryResponse("", Collections.emptyList()));
    }
    String bare = new JID(params.jid).getBareJID().toString();
    List<ChatMessageInfo> messages = chatManager.openDirectChat(bare);
    return CompletableFuture.completedFuture(new ChatHistoryResponse(bare, messages));
  }

  public CompletableFuture<ChatHistoryResponse> chatGetHistory(ChatThreadParams params) {
    if (chatManager == null || params == null || params.threadId == null) {
      return CompletableFuture.completedFuture(new ChatHistoryResponse("", Collections.emptyList()));
    }
    List<ChatMessageInfo> messages = chatManager.getHistory(params.threadId);
    return CompletableFuture.completedFuture(new ChatHistoryResponse(params.threadId, messages));
  }

  // ---- File Transfer ----

  private void handleIncomingFileTransfer(XMPPFileTransferRequest request) {
    if (request == null) {
      return;
    }
    String transferId = UUID.randomUUID().toString();
    incomingFileTransfers.put(transferId, request);
    String fromJid =
        request.getContact() != null ? request.getContact().getBareJid().toString() : "";
    bridgeHolder.bridge.notifyIncomingFileTransfer(
        new IncomingFileTransferNotification(
            transferId, fromJid, request.getFileName(), request.getFileSize()));
  }

  public CompletableFuture<OkResponse> respondFileTransfer(RespondFileTransferParams params) {
    if (params == null || params.transferId == null || params.transferId.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing transferId"));
    }
    XMPPFileTransferRequest request = incomingFileTransfers.remove(params.transferId);
    if (request == null) {
      return CompletableFuture.completedFuture(new OkResponse(false, "File transfer not found"));
    }
    String fromJid =
        request.getContact() != null ? request.getContact().getBareJid().toString() : "";
    String fileName = request.getFileName();
    if (!params.accept) {
      request.reject();
      bridgeHolder.bridge.notifyFileTransferStatus(
          new FileTransferStatusNotification(
              params.transferId, "INCOMING", fromJid, fileName, "CANCELED", null, null));
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    if (params.savePath == null || params.savePath.isBlank()) {
      request.reject();
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing savePath"));
    }
    Path target = Paths.get(params.savePath).toAbsolutePath().normalize();
    if (Files.isDirectory(target)) {
      String safeName = sanitizeFileName(fileName);
      target = target.resolve(safeName);
    }
    final Path saveTarget = target;
    try {
      Path parent = saveTarget.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
    } catch (IOException e) {
      request.reject();
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Could not create save directory: " + e.getMessage()));
    }
    executor.submit(
        () -> {
          try {
            XMPPFileTransfer transfer = request.acceptFile(saveTarget.toFile());
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    params.transferId,
                    "INCOMING",
                    fromJid,
                    fileName,
                    "IN_PROGRESS",
                    saveTarget.toString(),
                    null));
            waitForTransferCompletion(transfer);
            String err = transfer.getException().map(Throwable::getMessage).orElse(null);
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    params.transferId,
                    "INCOMING",
                    fromJid,
                    fileName,
                    transfer.getStatus().name(),
                    saveTarget.toString(),
                    err));
          } catch (IOException | RuntimeException e) {
            log.warn("Incoming file transfer failed: " + fileName, e);
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    params.transferId,
                    "INCOMING",
                    fromJid,
                    fileName,
                    "ERROR",
                    saveTarget.toString(),
                    e.getMessage()));
          }
        });
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  public CompletableFuture<OkResponse> sendFile(SendFileParams params) {
    if (fileTransferManager == null) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "File transfer manager unavailable"));
    }
    if (params == null
        || params.jid == null
        || params.jid.isBlank()
        || params.filePath == null
        || params.filePath.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing jid or filePath"));
    }
    Path path = Paths.get(params.filePath).toAbsolutePath().normalize();
    if (!Files.isRegularFile(path)) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "File does not exist: " + path));
    }
    JID remoteJid = resolveOnlineFullJid(params.jid.trim());
    if (remoteJid == null || remoteJid.isBareJID()) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Recipient is offline or unreachable"));
    }
    String transferId = UUID.randomUUID().toString();
    String peerBare = remoteJid.getBareJID().toString();
    String fileName = path.getFileName() != null ? path.getFileName().toString() : path.toString();
    File file = path.toFile();
    executor.submit(
        () -> {
          try {
            XMPPFileTransfer transfer = fileTransferManager.fileSendStart(remoteJid, file, null);
            transfer.waitForTransferStart(() -> Thread.currentThread().isInterrupted());
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    transferId,
                    "OUTGOING",
                    peerBare,
                    fileName,
                    transfer.getStatus().name(),
                    path.toString(),
                    null));
            waitForTransferCompletion(transfer);
            String err = transfer.getException().map(Throwable::getMessage).orElse(null);
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    transferId,
                    "OUTGOING",
                    peerBare,
                    fileName,
                    transfer.getStatus().name(),
                    path.toString(),
                    err));
          } catch (IOException | RuntimeException e) {
            log.warn("Outgoing file transfer failed: " + path + " -> " + remoteJid, e);
            bridgeHolder.bridge.notifyFileTransferStatus(
                new FileTransferStatusNotification(
                    transferId,
                    "OUTGOING",
                    peerBare,
                    fileName,
                    "ERROR",
                    path.toString(),
                    e.getMessage()));
          }
        });
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  private static void waitForTransferCompletion(XMPPFileTransfer transfer) {
    while (!transfer.isDone()) {
      try {
        Thread.sleep(200);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        transfer.cancel();
        return;
      }
    }
  }

  private static String sanitizeFileName(String rawName) {
    if (rawName == null || rawName.isBlank()) {
      return "received-file";
    }
    String normalized = rawName.replace('\\', '/');
    int lastSlash = normalized.lastIndexOf('/');
    String base = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
    if (base.isBlank() || ".".equals(base) || "..".equals(base)) {
      return "received-file";
    }
    return base;
  }

  private JID resolveOnlineFullJid(String rawJid) {
    JID candidate = new JID(rawJid);
    if (!candidate.isBareJID()) {
      return candidate;
    }
    if (contactsService != null) {
      Optional<XMPPContact> contact = contactsService.getContact(rawJid);
      if (contact.isPresent()) {
        Optional<JID> saros = contact.get().getSarosJid();
        if (saros.isPresent() && !saros.get().isBareJID()) {
          return saros.get();
        }
        Optional<JID> online = contact.get().getOnlineJid();
        if (online.isPresent() && !online.get().isBareJID()) {
          return online.get();
        }
      }
    }
    if (sessionManager != null && sessionManager.getSession() != null) {
      User user = findSessionUser(sessionManager.getSession(), rawJid);
      if (user != null && !user.getJID().isBareJID()) {
        return user.getJID();
      }
    }
    return null;
  }

  private boolean isParticipantInActiveSession(String bareJid) {
    if (sessionManager == null || sessionManager.getSession() == null) {
      return false;
    }
    return findSessionUser(sessionManager.getSession(), bareJid) != null;
  }

  private static User findSessionUser(ISarosSession session, String rawJid) {
    String bare = new JID(rawJid.trim()).getBareJID().toString();
    for (User user : session.getUsers()) {
      if (user.getJID().getBareJID().toString().equals(bare)) {
        return user;
      }
    }
    return null;
  }

  // ---- Helpers ----

  private LspEditorManager getActiveEditorManager() {
    if (sessionManager != null && sessionManager.getSession() != null) {
      LspEditorManager em =
          sessionManager.getSession().getComponent(LspEditorManager.class);
      if (em != null) {
        return em;
      }
    }
    return standaloneEditorManager;
  }

  private LspFile resolveSharedFileFromUri(String uriStr) {
    Path path = parseUriPath(uriStr);
    if (path == null) {
      return null;
    }
    if (sessionManager != null) {
      ISarosSession session = sessionManager.getSession();
      if (session == null) {
        return null;
      }
      LspReferencePoint refPoint = findSharedReferencePoint(session, path);
      if (refPoint == null) {
        return null;
      }
      Path rel = PathUtils.normalize(refPoint.getLocation().relativize(path));
      if (rel.toString().isEmpty()) {
        return null;
      }
      return new LspFile(refPoint, rel);
    }
    return workspace != null ? workspace.findFile(path) : null;
  }

  public CompletableFuture<OkResponse> previewSound(SoundPreviewParams params) {
    if (params == null || params.event == null || params.event.isBlank()) {
      return CompletableFuture.completedFuture(new OkResponse(false, "Missing sound event"));
    }
    String builtIn = LspSoundPlayer.resolveEventBuiltIn(params.event);
    if (builtIn == null) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Unknown sound event: " + params.event));
    }
    String custom = params.customFile == null ? "" : params.customFile.trim();
    if (!custom.isEmpty()) {
      String validationError = LspSoundPlayer.validateCustomAudioFile(custom);
      if (validationError != null) {
        return CompletableFuture.completedFuture(new OkResponse(false, validationError));
      }
      LspSoundPlayer.play(builtIn, custom);
      return CompletableFuture.completedFuture(new OkResponse(true));
    }
    if (!LspSoundPlayer.resourceExists(builtIn)) {
      return CompletableFuture.completedFuture(
          new OkResponse(false, "Built-in sound not found: " + builtIn));
    }
    LspSoundPlayer.playAsync(builtIn);
    return CompletableFuture.completedFuture(new OkResponse(true));
  }

  private PreferencesInfo currentPreferencesInfo() {
    if (preferences == null) {
      PreferencesInfo defaults = new PreferencesInfo("", "", 60, true);
      defaults.instantSessionStartPreferred = true;
      defaults.autoStopEmptySession = LspPreferences.AUTO_STOP_PROMPT;
      defaults.showContributionHighlights = true;
      defaults.enableNotifications = true;
      defaults.soundEnabled = true;
      defaults.soundOnMessageSent = true;
      defaults.soundOnMessageReceived = true;
      defaults.soundOnContactOnline = true;
      defaults.soundOnContactOffline = true;
      defaults.soundFileMessageSent = "";
      defaults.soundFileMessageReceived = "";
      defaults.soundFileContactOnline = "";
      defaults.soundFileContactOffline = "";
      return defaults;
    }
    PreferencesInfo info =
        new PreferencesInfo(
            preferences.getLocalNickname(),
            preferences.getFavoriteColorHex(),
            preferences.getHighlightTintPercent(),
            preferences.forceIBBTransport());
    info.instantSessionStartPreferred = preferences.isInstantSessionStartPreferred();
    info.autoStopEmptySession = preferences.getAutoStopEmptySession();
    info.showContributionHighlights = preferences.isShowContributionHighlights();
    info.enableNotifications = preferences.isEnableNotifications();
    info.soundEnabled = preferences.isSoundEnabled();
    info.soundOnMessageSent = preferences.isSoundOnMessageSent();
    info.soundOnMessageReceived = preferences.isSoundOnMessageReceived();
    info.soundOnContactOnline = preferences.isSoundOnContactOnline();
    info.soundOnContactOffline = preferences.isSoundOnContactOffline();
    info.soundFileMessageSent = preferences.getSoundFileMessageSent();
    info.soundFileMessageReceived = preferences.getSoundFileMessageReceived();
    info.soundFileContactOnline = preferences.getSoundFileContactOnline();
    info.soundFileContactOffline = preferences.getSoundFileContactOffline();
    return info;
  }

  private void seedContactOnlineStates() {
    contactOnlineState.clear();
    if (contactsService == null) {
      return;
    }
    for (XMPPContact c : contactsService.getAllContacts()) {
      contactOnlineState.put(c.getBareJid().toString(), c.getStatus().isOnline());
    }
  }

  private void handleContactPresenceUpdate(
      Optional<XMPPContact> contactOpt, IContactsUpdate.UpdateType updateType) {
    if (updateType == null) {
      return;
    }
    switch (updateType) {
      case NOT_CONNECTED:
        contactOnlineState.clear();
        presenceSoundSuppressUntilMs = 0L;
        return;
      case CONNECTED:
        seedContactOnlineStates();
        presenceSoundSuppressUntilMs = System.currentTimeMillis() + 3000L;
        return;
      case REMOVED:
        contactOpt.ifPresent(c -> contactOnlineState.remove(c.getBareJid().toString()));
        return;
      case ADDED:
        contactOpt.ifPresent(
            c -> contactOnlineState.put(c.getBareJid().toString(), c.getStatus().isOnline()));
        return;
      case STATUS:
        if (contactOpt.isEmpty() || preferences == null) {
          return;
        }
        XMPPContact contact = contactOpt.get();
        String bare = contact.getBareJid().toString();
        boolean nowOnline = contact.getStatus().isOnline();
        Boolean prevOnline = contactOnlineState.put(bare, nowOnline);
        if (prevOnline != null
            && prevOnline.booleanValue() != nowOnline
            && System.currentTimeMillis() >= presenceSoundSuppressUntilMs
            && preferences.isSoundEnabled()) {
          if (nowOnline && preferences.isSoundOnContactOnline()) {
            LspSoundPlayer.playContactOnline(preferences.getSoundFileContactOnline());
          } else if (!nowOnline && preferences.isSoundOnContactOffline()) {
            LspSoundPlayer.playContactOffline(preferences.getSoundFileContactOffline());
          }
        }
        return;
      default:
        return;
    }
  }

  private void broadcastLocalColor() {
    if (infoManager != null && preferences != null) {
      String hex = preferences.getFavoriteColorHex();
      infoManager.setLocalInfo(INFO_COLOR_HEX, hex.isEmpty() ? null : hex);
    }
  }

  private List<ContactInfo> buildContactsList() {
    if (contactsService == null) {
      return Collections.emptyList();
    }
    Map<String, String> suffixes = computeDisambiguationSuffixes();
    List<ContactInfo> list = new ArrayList<>();
    for (XMPPContact contact : contactsService.getAllContacts()) {
      ContactInfo info = new ContactInfo();
      String bare = contact.getBareJid().toString();
      info.bareJid = bare;
      info.jid = contact.getSarosJid().map(JID::toString).orElse(bare);
      String overrideNick =
          preferences != null ? preferences.getRemoteNickname(contact.getBareJid()) : "";
      String rosterNick = contact.getNickname().orElse(null);
      info.nickname = !overrideNick.isEmpty() ? overrideNick : rosterNick;
      info.displayName =
          preferences != null
              ? preferences.getDisplayName(contact.getBareJid(), contactsService)
              : (info.nickname != null && !info.nickname.isBlank() ? info.nickname : bare);
      info.disambiguationSuffix = suffixes.getOrDefault(bare.toLowerCase(Locale.ROOT), "");
      info.sarosSupported = contact.hasSarosSupport();
      ContactStatus status = contact.getStatus();
      info.status = mapStatus(status);
      info.subscription = "BOTH";
      info.subscriptionStatus = mapSubscriptionStatus(status);
      list.add(info);
    }
    return list;
  }

  private Map<String, String> computeDisambiguationSuffixes() {
    Map<String, String> bareToName = new HashMap<>();
    if (contactsService != null) {
      for (XMPPContact contact : contactsService.getAllContacts()) {
        String bare = contact.getBareJid().toString().toLowerCase(Locale.ROOT);
        String name =
            preferences != null
                ? preferences.getDisplayName(contact.getBareJid(), contactsService)
                : contact.getNickname().orElse(bare);
        bareToName.put(bare, name);
      }
    }
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session != null) {
      for (User user : session.getUsers()) {
        String bare = user.getJID().getBareJID().toString().toLowerCase(Locale.ROOT);
        String name;
        if (user.isLocal()) {
          name = preferences != null ? preferences.getLocalDisplayName() : "Me";
        } else {
          name =
              preferences != null
                  ? preferences.getDisplayName(user.getJID(), contactsService)
                  : bare;
        }
        bareToName.put(bare, name);
      }
    }
    return NicknameDisambiguator.computeSuffixes(bareToName);
  }

  public static String mapSubscriptionStatus(ContactStatus status) {
    if (status == null) {
      return "subscribed";
    }
    return mapSubscriptionStatus(status.getType());
  }

  public static String mapSubscriptionStatus(ContactStatus.Type type) {
    if (type == null) {
      return "subscribed";
    }
    switch (type) {
      case SUBSCRIPTION_CANCELED:
        return "canceled";
      case SUBSCRIPTION_PENDING:
        return "pending";
      default:
        return "subscribed";
    }
  }

  private static String mapStatus(ContactStatus status) {
    if (status == null || !status.isOnline()) {
      return "OFFLINE";
    }
    return "ONLINE";
  }

  private SessionInfo buildSessionInfo() {
    if (sessionManager == null) {
      return null;
    }
    ISarosSession session = sessionManager.getSession();
    if (session == null) {
      return null;
    }
    SessionInfo info = new SessionInfo();
    info.id = session.getID();
    info.isHost = session.isHost();
    info.hasWriteAccess = session.hasWriteAccess();
    info.hostJid =
        session.getHost() != null ? session.getHost().getJID().getBareJID().toString() : "";
    info.localJid =
        session.getLocalUser() != null
            ? session.getLocalUser().getJID().getBareJID().toString()
            : "";
    info.localDisplayName = preferences != null ? preferences.getLocalDisplayName() : "Me";
    info.followTargetJid = followTargetJid;

    LspEditorManager em = getActiveEditorManager();
    Map<String, String> suffixes = computeDisambiguationSuffixes();
    for (User user : session.getUsers()) {
      ParticipantInfo p = new ParticipantInfo();
      String bare = user.getJID().getBareJID().toString();
      p.jid = user.getJID().toString();
      p.bareJid = bare;
      p.disambiguationSuffix = suffixes.getOrDefault(bare.toLowerCase(Locale.ROOT), "");
      p.isLocal = user.isLocal();
      p.isHost = user.isHost();
      p.isFollowed = followTargetJid != null && bare.equalsIgnoreCase(followTargetJid);
      p.permission = user.getPermission() != null ? user.getPermission().name() : "WRITE_ACCESS";
      if (user.isLocal()) {
        p.nickname = preferences != null ? preferences.getLocalNickname() : "";
        p.displayName = preferences != null ? preferences.getLocalDisplayName() : "Me";
        String hex = preferences != null ? preferences.getFavoriteColorHex() : "";
        p.colorHex = hex.isEmpty() ? DEFAULT_COLOR_HEX : hex;
      } else {
        String overrideNick =
            preferences != null ? preferences.getRemoteNickname(user.getJID()) : "";
        String rosterNick = lookupContactNickname(bare);
        p.nickname = !overrideNick.isEmpty() ? overrideNick : rosterNick;
        p.displayName =
            preferences != null
                ? preferences.getDisplayName(user.getJID(), contactsService)
                : ((p.nickname != null && !p.nickname.isBlank()) ? p.nickname : bare);
        p.colorHex = resolveRemoteColorHex(user);
      }
      if (em != null) {
        p.activeFile = em.getActiveFileForUser(bare);
        p.activeFileRelative = em.getActiveFileRelativePathForUser(bare);
        p.hasNonSharedFileOpen = em.hasNonSharedFileOpen(bare);
      }
      if (user.isLocal()) {
        p.hasNonSharedFileOpen = false;
      } else if (p.activeFile == null) {
        UserEditorStateManager stateManager = session.getComponent(UserEditorStateManager.class);
        saros.editor.remote.UserEditorState userState =
            stateManager != null ? stateManager.getState(user) : null;
        EditorState activeState = userState != null ? userState.getActiveEditorState() : null;
        if (activeState != null && activeState.getFile() != null) {
          p.activeFile = LspEditorManager.toUri(activeState.getFile());
          p.activeFileRelative =
              PathUtils.toPortableString(activeState.getFile().getReferencePointRelativePath());
          p.hasNonSharedFileOpen = false;
        } else {
          p.hasNonSharedFileOpen = true;
        }
      }
      info.participants.add(p);
    }

    for (IReferencePoint rp : session.getReferencePoints()) {
      Path loc = rp instanceof LspReferencePoint ? ((LspReferencePoint) rp).getLocation() : null;
      String path = loc != null ? loc.toString() : "";
      String projectType = detectProjectType(loc);
      info.sharedFolders.add(
          new SharedFolderInfo(session.getReferencePointId(rp), rp.getName(), path, projectType));
    }
    return info;
  }

  private static String detectProjectType(Path dir) {
    if (dir == null || !Files.isDirectory(dir)) {
      return ProjectType.GENERIC.name();
    }
    if (Files.isRegularFile(dir.resolve("build.gradle"))
        || Files.isRegularFile(dir.resolve("build.gradle.kts"))
        || Files.isRegularFile(dir.resolve("settings.gradle"))
        || Files.isRegularFile(dir.resolve("settings.gradle.kts"))) {
      return ProjectType.GRADLE.name();
    }
    if (Files.isRegularFile(dir.resolve("pom.xml"))) {
      return ProjectType.MAVEN.name();
    }
    return ProjectType.GENERIC.name();
  }

  private String resolveRemoteColorHex(User user) {
    String bare = user.getJID().getBareJID().toString();
    if (infoManager != null) {
      Optional<String> raw =
          infoManager.getRemoteInfo(user.getJID(), PreferenceConstants.USER_COLOR_HEX_KEY);
      if (raw.isPresent()) {
        String normalized = Preferences.normalizeHexColor(raw.get());
        if (!normalized.isEmpty()) {
          return normalized;
        }
      }
      if (contactsService != null) {
        Optional<XMPPContact> contact = contactsService.getContact(bare);
        if (contact.isPresent()) {
          Optional<String> contactRaw =
              infoManager.getRemoteInfo(contact.get(), PreferenceConstants.USER_COLOR_HEX_KEY);
          if (contactRaw.isPresent()) {
            String normalized = Preferences.normalizeHexColor(contactRaw.get());
            if (!normalized.isEmpty()) {
              return normalized;
            }
          }
        }
      }
    }
    String cached = remoteColorsByBareJid.get(bare);
    if (cached != null && !cached.isBlank()) {
      return cached;
    }
    return LspEditorManager.paletteColorHex(user.getColorID());
  }

  private void pushSessionChanged() {
    bridgeHolder.bridge.notifySessionChanged(new SessionChangedNotification(buildSessionInfo()));
  }

  private String lookupContactNickname(String bareJid) {
    if (contactsService == null) {
      return null;
    }
    return contactsService
        .getContact(bareJid)
        .flatMap(XMPPContact::getNickname)
        .orElse(null);
  }

  private XMPPAccount safeGetActiveAccount() {
    if (accountStore == null) {
      return null;
    }
    XMPPAccount defaultAccount = accountStore.getDefaultAccount();
    if (defaultAccount != null) {
      return defaultAccount;
    }
    if (accountStore.isEmpty()) {
      return null;
    }
    try {
      return accountStore.getActiveAccount();
    } catch (IllegalStateException e) {
      return null;
    }
  }

  private XMPPAccount findAccountById(String id) {
    XMPPAccount cached = accountsById.get(id);
    if (cached != null) {
      return cached;
    }
    if (accountStore == null) {
      return null;
    }
    for (XMPPAccount account : accountStore.getAllAccounts()) {
      if (accountId(account).equals(id)) {
        return account;
      }
    }
    return null;
  }

  private static String accountId(XMPPAccount account) {
    return account.getUsername()
        + "@"
        + account.getDomain()
        + ":"
        + (account.getServer() == null ? "" : account.getServer())
        + ":"
        + account.getPort();
  }

  private static AccountInfo toAccountInfo(XMPPAccount account, boolean isDefault) {
    AccountInfo info = new AccountInfo();
    info.id = accountId(account);
    info.username = account.getUsername();
    info.domain = account.getDomain();
    info.server = account.getServer();
    info.port = account.getPort();
    info.useTls = account.useTLS();
    info.useTLS = account.useTLS();
    info.useSasl = account.useSASL();
    info.useSASL = account.useSASL();
    info.active = isDefault;
    info.isDefault = isDefault;
    info.jid = account.getUsername() + "@" + account.getDomain();
    return info;
  }
}
