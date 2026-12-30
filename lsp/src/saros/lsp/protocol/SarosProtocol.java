package saros.lsp.protocol;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Data transfer objects for the {@code saros/*} JSON-RPC extension protocol. */
public final class SarosProtocol {

  private SarosProtocol() {}

  public static class OkResponse {
    public boolean ok;
    public String error;

    public OkResponse() {}

    public OkResponse(boolean ok) {
      this.ok = ok;
    }

    public OkResponse(boolean ok, String error) {
      this.ok = ok;
      this.error = error;
    }
  }

  public static class EmptyParams {
    public EmptyParams() {}
  }

  public static class Position {
    public int line;
    public int character;

    public Position() {}

    public Position(int line, int character) {
      this.line = line;
      this.character = character;
    }
  }

  public static class Range {
    public Position start;
    public Position end;

    public Range() {}

    public Range(Position start, Position end) {
      this.start = start;
      this.end = end;
    }
  }

  // ---- Accounts & Connection ----

  public static class AccountInfo {
    public String id;
    public String username;
    public String domain;
    public String server;
    public int port;
    public boolean useTls;
    public boolean useTLS;
    public boolean useSasl;
    public boolean useSASL;
    public boolean active;
    public boolean isDefault;
    public String jid;

    public AccountInfo() {}
  }

  public static class AccountListResponse {
    public List<AccountInfo> accounts = new ArrayList<>();

    public AccountListResponse() {}

    public AccountListResponse(List<AccountInfo> accounts) {
      this.accounts = accounts;
    }
  }

  public static class AddAccountParams {
    public String username;
    public String domain;
    public String password;
    public String server;
    public Integer port;
    public Boolean useTls;
    public Boolean useSasl;
    public Boolean setActive;

    public AddAccountParams() {}
  }

  public static class AddAccountV2Params {
    public String username;
    public String domain;
    public String password;
    public String server;
    public Integer port;
    public Boolean useTLS;
    public Boolean useSASL;
    public Boolean makeDefault;

    public AddAccountV2Params() {}
  }

  public static class EditAccountParams {
    public String oldUsername;
    public String oldDomain;
    public String username;
    public String domain;
    public String password;
    public String server;
    public Integer port;
    public Boolean useTLS;
    public Boolean useSASL;

    public EditAccountParams() {}
  }

  public static class AccountKeyParams {
    public String username;
    public String domain;

    public AccountKeyParams() {}

    public AccountKeyParams(String username, String domain) {
      this.username = username;
      this.domain = domain;
    }
  }

  public static class AccountIdParams {
    public String id;

    public AccountIdParams() {}

    public AccountIdParams(String id) {
      this.id = id;
    }
  }

  public static class ConnectParams {
    public String id;
    public String username;
    public String domain;
    public String password;

    public ConnectParams() {}
  }

  public static class ConnectResponse {
    public boolean ok;
    public String state;
    public String jid;
    public String error;

    public ConnectResponse() {}

    public ConnectResponse(boolean ok, String state, String jid, String error) {
      this.ok = ok;
      this.state = state;
      this.jid = jid;
      this.error = error;
    }
  }

  public static class ConnectionStateNotification {
    public String state;
    public String jid;
    public String error;

    public ConnectionStateNotification() {}

    public ConnectionStateNotification(String state, String jid, String error) {
      this.state = state;
      this.jid = jid;
      this.error = error;
    }
  }

  // ---- Contacts & Subscriptions ----

  public static class ContactInfo {
    public String jid;
    public String bareJid;
    public String nickname;
    public String displayName;
    public String disambiguationSuffix;
    public String status;
    public boolean sarosSupported;
    public String subscription;
    public String subscriptionStatus;
    public String group;

    public ContactInfo() {}
  }

  public static class ContactJidParams {
    public String jid;

    public ContactJidParams() {}

    public ContactJidParams(String jid) {
      this.jid = jid;
    }
  }

  public static class ContactNicknameParams {
    public String jid;
    public String nickname;

    public ContactNicknameParams() {}

    public ContactNicknameParams(String jid, String nickname) {
      this.jid = jid;
      this.nickname = nickname;
    }
  }

  public static class RespondSubscriptionParams {
    public String jid;
    public boolean accept;
    public String nickname;

    public RespondSubscriptionParams() {}

    public RespondSubscriptionParams(String jid, boolean accept, String nickname) {
      this.jid = jid;
      this.accept = accept;
      this.nickname = nickname;
    }
  }

  public static class ContactsChangedNotification {
    public List<ContactInfo> contacts = new ArrayList<>();

    public ContactsChangedNotification() {}

    public ContactsChangedNotification(List<ContactInfo> contacts) {
      this.contacts = contacts;
    }
  }

  public static class SubscriptionRequestNotification {
    public String jid;

    public SubscriptionRequestNotification() {}

    public SubscriptionRequestNotification(String jid) {
      this.jid = jid;
    }
  }

  // ---- Preferences ----

  public static class PreferencesInfo {
    public String localNickname;
    public String favoriteColorHex;
    public Integer highlightTintPercent;
    public Boolean forceIbb;
    public Boolean instantSessionStartPreferred;
    public String autoStopEmptySession;
    public Boolean showContributionHighlights;
    public Boolean enableNotifications;
    public Boolean soundEnabled;
    public Boolean soundOnMessageSent;
    public Boolean soundOnMessageReceived;
    public Boolean soundOnContactOnline;
    public Boolean soundOnContactOffline;
    public String soundFileMessageSent;
    public String soundFileMessageReceived;
    public String soundFileContactOnline;
    public String soundFileContactOffline;

    public PreferencesInfo() {}

    public PreferencesInfo(
        String localNickname, String favoriteColorHex, Integer highlightTintPercent, Boolean forceIbb) {
      this.localNickname = localNickname;
      this.favoriteColorHex = favoriteColorHex;
      this.highlightTintPercent = highlightTintPercent;
      this.forceIbb = forceIbb;
    }
  }

  public static class ColorChangedNotification {
    public String jid;
    public String colorHex;
    public String nickname;
    public boolean isLocal;

    public ColorChangedNotification() {}

    public ColorChangedNotification(String jid, String colorHex, String nickname, boolean isLocal) {
      this.jid = jid;
      this.colorHex = colorHex;
      this.nickname = nickname;
      this.isLocal = isLocal;
    }
  }

  // ---- Session & Sharing ----

  public static class ParticipantInfo {
    public String jid;
    public String bareJid;
    public String displayName;
    public String disambiguationSuffix;
    public String nickname;
    public String colorHex;
    public boolean isLocal;
    public boolean isHost;
    public boolean isFollowed;
    public String permission;
    public String activeFile;
    public String activeFileRelative;
    public boolean hasNonSharedFileOpen;

    public ParticipantInfo() {}
  }

  public static class ChangePermissionParams {
    public String jid;
    public String permission;

    public ChangePermissionParams() {}

    public ChangePermissionParams(String jid, String permission) {
      this.jid = jid;
      this.permission = permission;
    }
  }

  public static class JumpToUserResponse {
    public boolean ok;
    public String uri;
    public Integer line;
    public Integer column;
    public String error;

    public JumpToUserResponse() {}

    public JumpToUserResponse(boolean ok, String uri, Integer line, Integer column, String error) {
      this.ok = ok;
      this.uri = uri;
      this.line = line;
      this.column = column;
      this.error = error;
    }
  }

  public static class SharedFolderInfo {
    public String id;
    public String name;
    public String path;
    public String projectType;

    public SharedFolderInfo() {}

    public SharedFolderInfo(String id, String name, String path) {
      this(id, name, path, "GENERIC");
    }

    public SharedFolderInfo(String id, String name, String path, String projectType) {
      this.id = id;
      this.name = name;
      this.path = path;
      this.projectType = projectType;
    }
  }

  public static class SessionInfo {
    public String id;
    public String hostJid;
    public boolean isHost;
    public boolean hasWriteAccess;
    public String localJid;
    public String localDisplayName;
    public List<ParticipantInfo> participants = new ArrayList<>();
    public List<SharedFolderInfo> sharedFolders = new ArrayList<>();
    public String followTargetJid;

    public SessionInfo() {}
  }

  public static class StartSessionParams {
    public String name;

    public StartSessionParams() {}
  }

  public static class AddFolderParams {
    public String folderPath;
    public String name;
    public List<String> includedPaths;
    public List<String> excludedPaths;
    public Boolean excludeUnlistedRootFiles;

    public AddFolderParams() {}
  }

  public static class InviteParams {
    public List<String> jids = new ArrayList<>();
    public String folderPath;
    public String description;

    public InviteParams() {}
  }

  public static class NegotiationIdParams {
    public String negotiationId;

    public NegotiationIdParams() {}

    public NegotiationIdParams(String negotiationId) {
      this.negotiationId = negotiationId;
    }
  }

  public static class FolderPathParams {
    public String folderPath;

    public FolderPathParams() {}

    public FolderPathParams(String folderPath) {
      this.folderPath = folderPath;
    }
  }

  public static class ShareTreeNode {
    public String path;
    public String relativePath;
    public String name;
    public boolean isDirectory;
    public boolean excluded;
    public boolean gitIgnored;
    public boolean sarosIgnored;
    public List<ShareTreeNode> children;

    public ShareTreeNode() {}
  }

  public static class SetShareFilterParams {
    public String folderPath;
    public List<String> includedPaths;
    public List<String> excludedPaths = new ArrayList<>();
    public Boolean excludeUnlistedRootFiles;

    public SetShareFilterParams() {}
  }

  public static class SetShareFilterResponse {
    public boolean ok;
    public boolean savedToSarosIgnore;

    public SetShareFilterResponse() {}

    public SetShareFilterResponse(boolean ok, boolean savedToSarosIgnore) {
      this.ok = ok;
      this.savedToSarosIgnore = savedToSarosIgnore;
    }
  }

  public static class SelectionFilterParams {
    public List<String> included = new ArrayList<>();
    public List<String> excluded = new ArrayList<>();
    public Boolean excludeUnlistedRootFiles;

    public SelectionFilterParams() {}

    public SelectionFilterParams(
        List<String> included, List<String> excluded, Boolean excludeUnlistedRootFiles) {
      this.included = included != null ? included : new ArrayList<>();
      this.excluded = excluded != null ? excluded : new ArrayList<>();
      this.excludeUnlistedRootFiles = excludeUnlistedRootFiles;
    }
  }

  public static class AcceptResourcesParams {
    public String negotiationId;
    public Map<String, String> folderMappings = new HashMap<>();
    public Map<String, SelectionFilterParams> filters;

    public AcceptResourcesParams() {}
  }

  public static class SessionChangedNotification {
    public SessionInfo session;

    public SessionChangedNotification() {}

    public SessionChangedNotification(SessionInfo session) {
      this.session = session;
    }
  }

  public static class IncomingInviteNotification {
    public String negotiationId;
    public String peerJid;
    public String description;

    public IncomingInviteNotification() {}

    public IncomingInviteNotification(String negotiationId, String peerJid, String description) {
      this.negotiationId = negotiationId;
      this.peerJid = peerJid;
      this.description = description;
    }
  }

  public static class IncomingFolderEntry {
    public String id;
    public String name;
    public String suggestedPath;
    public String projectType;
    public List<String> files = new ArrayList<>();

    public IncomingFolderEntry() {}

    public IncomingFolderEntry(String id, String name, String suggestedPath) {
      this(id, name, suggestedPath, "GENERIC", new ArrayList<>());
    }

    public IncomingFolderEntry(String id, String name, String suggestedPath, String projectType) {
      this(id, name, suggestedPath, projectType, new ArrayList<>());
    }

    public IncomingFolderEntry(
        String id, String name, String suggestedPath, String projectType, List<String> files) {
      this.id = id;
      this.name = name;
      this.suggestedPath = suggestedPath;
      this.projectType = projectType;
      this.files = files != null ? files : new ArrayList<>();
    }
  }

  public static class IncomingResourcesNotification {
    public String negotiationId;
    public String peerJid;
    public List<IncomingFolderEntry> folders = new ArrayList<>();

    public IncomingResourcesNotification() {}

    public IncomingResourcesNotification(
        String negotiationId, String peerJid, List<IncomingFolderEntry> folders) {
      this.negotiationId = negotiationId;
      this.peerJid = peerJid;
      this.folders = folders;
    }
  }

  // ---- Editor / Cursors / Follow ----

  public static class EditorOpenParams {
    public String uri;
    public String text;
    public String eol;

    public EditorOpenParams() {}
  }

  public static class EditorOpenResponse {
    public boolean ok;
    public boolean shared;

    public EditorOpenResponse() {}

    public EditorOpenResponse(boolean ok, boolean shared) {
      this.ok = ok;
      this.shared = shared;
    }
  }

  public static class EditorUriParams {
    public String uri;

    public EditorUriParams() {}

    public EditorUriParams(String uri) {
      this.uri = uri;
    }
  }

  public static class EditorEditParams {
    public String uri;
    public Range range;
    public String text;
    public String replacedText;
    public Integer version;

    public EditorEditParams() {}
  }

  public static class EditorSelectionParams {
    public String uri;
    public Range range;

    public EditorSelectionParams() {}
  }

  public static class EditorViewportParams {
    public String uri;
    public int startLine;
    public int endLine;

    public EditorViewportParams() {}
  }

  public static class FollowParams {
    public String jid;

    public FollowParams() {}

    public FollowParams(String jid) {
      this.jid = jid;
    }
  }

  public static class FollowResponse {
    public boolean ok;
    public String followTargetJid;

    public FollowResponse() {}

    public FollowResponse(boolean ok, String followTargetJid) {
      this.ok = ok;
      this.followTargetJid = followTargetJid;
    }
  }

  public static class RemoteEditNotification {
    public String uri;
    public String userJid;
    public String colorHex;
    public Range range;
    public String text;
    public String replacedText;

    public RemoteEditNotification() {}

    public RemoteEditNotification(
        String uri, String userJid, String colorHex, Range range, String text, String replacedText) {
      this.uri = uri;
      this.userJid = userJid;
      this.colorHex = colorHex;
      this.range = range;
      this.text = text;
      this.replacedText = replacedText;
    }
  }

  public static class RemoteSelectionNotification {
    public String uri;
    public String userJid;
    public String displayName;
    public String colorHex;
    public Range range;

    public RemoteSelectionNotification() {}

    public RemoteSelectionNotification(
        String uri, String userJid, String displayName, String colorHex, Range range) {
      this.uri = uri;
      this.userJid = userJid;
      this.displayName = displayName;
      this.colorHex = colorHex;
      this.range = range;
    }
  }

  public static class RemoteViewportNotification {
    public String uri;
    public String userJid;
    public int startLine;
    public int endLine;
    public boolean follow;

    public RemoteViewportNotification() {}

    public RemoteViewportNotification(
        String uri, String userJid, int startLine, int endLine, boolean follow) {
      this.uri = uri;
      this.userJid = userJid;
      this.startLine = startLine;
      this.endLine = endLine;
      this.follow = follow;
    }
  }

  public static class RemoteEditorActivityNotification {
    public String userJid;
    public String uri;
    public String action;
    public boolean follow;

    public RemoteEditorActivityNotification() {}

    public RemoteEditorActivityNotification(
        String userJid, String uri, String action, boolean follow) {
      this.userJid = userJid;
      this.uri = uri;
      this.action = action;
      this.follow = follow;
    }
  }

  // ---- Chat ----

  public static class ChatMessageInfo {
    public String threadId;
    public String senderJid;
    public String senderName;
    public String disambiguationSuffix;
    public String colorHex;
    public String text;
    public long timestamp;
    public boolean system;

    public ChatMessageInfo() {}

    public ChatMessageInfo(
        String threadId,
        String senderJid,
        String senderName,
        String colorHex,
        String text,
        long timestamp,
        boolean system) {
      this(threadId, senderJid, senderName, "", colorHex, text, timestamp, system);
    }

    public ChatMessageInfo(
        String threadId,
        String senderJid,
        String senderName,
        String disambiguationSuffix,
        String colorHex,
        String text,
        long timestamp,
        boolean system) {
      this.threadId = threadId;
      this.senderJid = senderJid;
      this.senderName = senderName;
      this.disambiguationSuffix = disambiguationSuffix == null ? "" : disambiguationSuffix;
      this.colorHex = colorHex;
      this.text = text;
      this.timestamp = timestamp;
      this.system = system;
    }
  }

  public static class ChatSendParams {
    public String threadId;
    public String text;

    public ChatSendParams() {}
  }

  public static class ChatThreadParams {
    public String threadId;

    public ChatThreadParams() {}

    public ChatThreadParams(String threadId) {
      this.threadId = threadId;
    }
  }

  public static class ChatHistoryResponse {
    public String threadId;
    public List<ChatMessageInfo> messages = new ArrayList<>();

    public ChatHistoryResponse() {}

    public ChatHistoryResponse(String threadId, List<ChatMessageInfo> messages) {
      this.threadId = threadId;
      this.messages = messages;
    }
  }

  // ---- File Transfer ----

  public static class IncomingFileTransferNotification {
    public String transferId;
    public String fromJid;
    public String fileName;
    public long fileSize;

    public IncomingFileTransferNotification() {}

    public IncomingFileTransferNotification(
        String transferId, String fromJid, String fileName, long fileSize) {
      this.transferId = transferId;
      this.fromJid = fromJid;
      this.fileName = fileName;
      this.fileSize = fileSize;
    }
  }

  public static class FileTransferStatusNotification {
    public String transferId;
    public String direction;
    public String peerJid;
    public String fileName;
    public String status;
    public String savePath;
    public String error;

    public FileTransferStatusNotification() {}

    public FileTransferStatusNotification(
        String transferId,
        String direction,
        String peerJid,
        String fileName,
        String status,
        String savePath,
        String error) {
      this.transferId = transferId;
      this.direction = direction;
      this.peerJid = peerJid;
      this.fileName = fileName;
      this.status = status;
      this.savePath = savePath;
      this.error = error;
    }
  }

  public static class RespondFileTransferParams {
    public String transferId;
    public boolean accept;
    public String savePath;

    public RespondFileTransferParams() {}
  }

  public static class SendFileParams {
    public String jid;
    public String filePath;

    public SendFileParams() {}
  }

  // ---- Filesystem Sync & Resource States ----

  public static class FilesUriListParams {
    public List<String> uris = new ArrayList<>();

    public FilesUriListParams() {}

    public FilesUriListParams(List<String> uris) {
      this.uris = uris != null ? uris : new ArrayList<>();
    }
  }

  public static class FileRenameEntry {
    public String oldUri;
    public String newUri;

    public FileRenameEntry() {}

    public FileRenameEntry(String oldUri, String newUri) {
      this.oldUri = oldUri;
      this.newUri = newUri;
    }
  }

  public static class FilesRenamedParams {
    public List<FileRenameEntry> entries = new ArrayList<>();

    public FilesRenamedParams() {}

    public FilesRenamedParams(List<FileRenameEntry> entries) {
      this.entries = entries != null ? entries : new ArrayList<>();
    }
  }

  public static class ResourceStatesResponse {
    public List<String> sharedPaths = new ArrayList<>();
    public List<String> excludedPaths = new ArrayList<>();
    public List<String> configPaths = new ArrayList<>();

    public ResourceStatesResponse() {}

    public ResourceStatesResponse(
        List<String> sharedPaths, List<String> excludedPaths, List<String> configPaths) {
      this.sharedPaths = sharedPaths != null ? sharedPaths : new ArrayList<>();
      this.excludedPaths = excludedPaths != null ? excludedPaths : new ArrayList<>();
      this.configPaths = configPaths != null ? configPaths : new ArrayList<>();
    }
  }

  public static class SoundPreviewParams {
    public String event;
    public String customFile;

    public SoundPreviewParams() {}

    public SoundPreviewParams(String event, String customFile) {
      this.event = event;
      this.customFile = customFile;
    }
  }

  // ---- Pre-Sync Divergence Resolution ----

  public static class PreSyncEntryInfo {
    public String relativePath;
    public String status;
    public long localSize;
    public long remoteSize;
    public List<String> openByRemoteUsers = new ArrayList<>();
    public boolean binary;
    public String defaultResolution;
    public boolean localExists;
    public boolean remoteExists;
    public boolean canMerge;
    public String preview;

    public PreSyncEntryInfo() {}
  }

  public static class PreSyncProjectInfo {
    public String referencePointId;
    public String referencePointName;
    public String localPath;
    public boolean hasBaseline;
    public String timelineState;
    public boolean timelineChanged;
    public Long serverChangesSince;
    public int conflictCount;
    public int localCount;
    public int remoteCount;
    public List<PreSyncEntryInfo> entries = new ArrayList<>();

    public PreSyncProjectInfo() {}
  }

  public static class PreSyncPromptNotification {
    public String negotiationId;
    public String peerJid;
    public boolean hasWriteAccess;
    public List<PreSyncProjectInfo> projects = new ArrayList<>();

    public PreSyncPromptNotification() {}

    public PreSyncPromptNotification(
        String negotiationId,
        String peerJid,
        boolean hasWriteAccess,
        List<PreSyncProjectInfo> projects) {
      this.negotiationId = negotiationId;
      this.peerJid = peerJid;
      this.hasWriteAccess = hasWriteAccess;
      this.projects = projects != null ? projects : new ArrayList<>();
    }
  }

  public static class PreSyncResolveParams {
    public String negotiationId;
    public String action;
    public Map<String, Map<String, String>> resolutions;
    public Map<String, String> newFolderMappings;

    public PreSyncResolveParams() {}
  }

  // ---- Share Selection Overwrite Prompt ----

  public static class OverwritePromptParams {
    public String senderName;
    public String senderJid;
    public String projectName;
    public String relativePath;
    public String uri;

    public OverwritePromptParams() {}

    public OverwritePromptParams(
        String senderName, String senderJid, String projectName, String relativePath, String uri) {
      this.senderName = senderName;
      this.senderJid = senderJid;
      this.projectName = projectName;
      this.relativePath = relativePath;
      this.uri = uri;
    }
  }

  public static class OverwritePromptResponse {
    public String action;

    public OverwritePromptResponse() {}

    public OverwritePromptResponse(String action) {
      this.action = action;
    }
  }

  // ---- Pre-Sync Merge ----

  public static class PreSyncMergeHunkInfo {
    public String type;
    public List<String> localLines = new ArrayList<>();
    public List<String> remoteLines = new ArrayList<>();
    public String defaultChoice;

    public PreSyncMergeHunkInfo() {}
  }

  public static class PreSyncMergeItemInfo {
    public String referencePointId;
    public String referencePointName;
    public String relativePath;
    public String localPath;
    public String localText;
    public String remoteText;
    public String mergedText;
    public List<PreSyncMergeHunkInfo> hunks = new ArrayList<>();

    public PreSyncMergeItemInfo() {}
  }

  public static class PreSyncMergePromptNotification {
    public String mergeSessionId;
    public String peerJid;
    public List<PreSyncMergeItemInfo> items = new ArrayList<>();

    public PreSyncMergePromptNotification() {}

    public PreSyncMergePromptNotification(
        String mergeSessionId, String peerJid, List<PreSyncMergeItemInfo> items) {
      this.mergeSessionId = mergeSessionId;
      this.peerJid = peerJid;
      this.items = items != null ? items : new ArrayList<>();
    }
  }

  public static class PreSyncMergeApplyParams {
    public String mergeSessionId;
    public String referencePointId;
    public String relativePath;
    public String action;
    public String mergedContent;

    public PreSyncMergeApplyParams() {}
  }
}
