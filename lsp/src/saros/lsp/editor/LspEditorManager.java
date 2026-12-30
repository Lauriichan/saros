package saros.lsp.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.log4j.Logger;
import saros.activities.EditorActivity;
import saros.activities.IActivity;
import saros.activities.TextEditActivity;
import saros.activities.TextSelectionActivity;
import saros.activities.ViewportActivity;
import saros.communication.InfoManager;
import saros.editor.IEditorManager;
import saros.editor.ISharedEditorListener;
import saros.editor.remote.EditorState;
import saros.editor.remote.UserEditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.editor.text.LineRange;
import saros.editor.text.TextPosition;
import saros.editor.text.TextPositionUtils;
import saros.editor.text.TextSelection;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.lsp.filesystem.LspFile;
import saros.lsp.filesystem.LspFolder;
import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.Range;
import saros.lsp.protocol.SarosProtocol.RemoteEditNotification;
import saros.lsp.protocol.SarosProtocol.RemoteEditorActivityNotification;
import saros.lsp.protocol.SarosProtocol.RemoteSelectionNotification;
import saros.lsp.protocol.SarosProtocol.RemoteViewportNotification;
import saros.lsp.session.LspClientBridge;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.NicknameDisambiguator;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.AbstractActivityProducer;
import saros.session.ISarosSession;
import saros.session.ISessionListener;
import saros.session.User;
import saros.util.LineSeparatorNormalizationUtil;

/**
 * {@link IEditorManager} implementation for the Saros Language Server. Tracks open document buffers,
 * normalizes LF/CRLF line endings for Jupiter compatibility, emits outgoing activities, and
 * forwards incoming remote edits/selections/viewports/editor events to the connected LSP client.
 */
public class LspEditorManager extends AbstractActivityProducer implements IEditorManager {

  private static final Logger log = Logger.getLogger(LspEditorManager.class);
  private static final String DEFAULT_COLOR_HEX = "#4A90E2";
  private static final String[] PALETTE = {
    "#8DCEE7", "#F2BE79", "#A8D072", "#F5DF74", "#8DB4B2"
  };

  private final ISarosSession session;
  private final LspClientBridge clientBridge;
  private volatile InfoManager infoManager;
  private volatile Preferences preferences;
  private volatile XMPPContactsService contactsService;
  private final Map<IFile, DocumentBuffer> openBuffers = new ConcurrentHashMap<>();
  private final Map<IFile, TextSelection> localSelections = new ConcurrentHashMap<>();
  private final Map<IFile, LineRange> localViewports = new ConcurrentHashMap<>();
  private final Map<String, String> remoteActiveFiles = new ConcurrentHashMap<>();
  private final Map<String, IFile> remoteActiveFileObjects = new ConcurrentHashMap<>();
  private final Map<String, Boolean> remoteNonSharedFiles = new ConcurrentHashMap<>();
  private final Map<String, Position> remoteCursorPositions = new ConcurrentHashMap<>();
  private final Map<Path, Long> remoteFsEchoUntilMs = new ConcurrentHashMap<>();
  private static final long REMOTE_FS_ECHO_TTL_MS = 2000L;
  private final List<ISharedEditorListener> listeners = new CopyOnWriteArrayList<>();

  private volatile String followTargetJid;
  private volatile IFile locallyActiveFile;
  private volatile Runnable onRemoteEditorStateChanged;

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userFinishedResourceNegotiation(User user) {
          sendAwarenessInformation(user);
        }
      };

  public static final class DocumentBuffer {
    private String content;
    private String lineSeparator;

    DocumentBuffer(String content, String lineSeparator) {
      this.content = content == null ? "" : normalizeToLf(content);
      this.lineSeparator = (lineSeparator == null || lineSeparator.isEmpty()) ? "\n" : lineSeparator;
    }

    public synchronized String getContent() {
      return content;
    }

    public synchronized String getDiskContent() {
      return "\r\n".equals(lineSeparator) ? content.replace("\n", "\r\n") : content;
    }

    public synchronized String getNormalizedContent() {
      return LineSeparatorNormalizationUtil.normalize(content, "\n");
    }

    public synchronized String getLineSeparator() {
      return lineSeparator;
    }

    public synchronized void setContent(String content, String lineSeparator) {
      this.content = content == null ? "" : normalizeToLf(content);
      if (lineSeparator != null && !lineSeparator.isEmpty()) {
        this.lineSeparator = lineSeparator;
      }
    }

    private static String normalizeToLf(String text) {
      return text.replace("\r\n", "\n").replace('\r', '\n');
    }
  }

  public LspEditorManager(
      ISarosSession session,
      LspClientBridge clientBridge,
      InfoManager infoManager,
      Preferences preferences,
      XMPPContactsService contactsService) {
    this.session = session;
    this.clientBridge = clientBridge;
    this.infoManager = infoManager;
    this.preferences = preferences;
    this.contactsService = contactsService;
  }

  public LspEditorManager(ISarosSession session, LspClientBridge clientBridge) {
    this(session, clientBridge, null, null, null);
  }

  public void setInfoManager(InfoManager infoManager) {
    this.infoManager = infoManager;
  }

  public void setPreferences(Preferences preferences) {
    this.preferences = preferences;
  }

  public void setContactsService(XMPPContactsService contactsService) {
    this.contactsService = contactsService;
  }

  public void setOnRemoteEditorStateChanged(Runnable callback) {
    this.onRemoteEditorStateChanged = callback;
  }

  private void notifyRemoteEditorStateChanged() {
    Runnable callback = this.onRemoteEditorStateChanged;
    if (callback != null) {
      callback.run();
    }
  }

  public static String normalizeBareJid(String rawJid) {
    if (rawJid == null || rawJid.isBlank()) {
      return null;
    }
    return new JID(rawJid.trim()).getBareJID().toString();
  }

  public void start() {
    if (session != null) {
      session.addActivityProducer(this);
      session.addListener(sessionListener);
    }
  }

  public void stop() {
    if (session != null) {
      session.removeListener(sessionListener);
      session.removeActivityProducer(this);
    }
    openBuffers.clear();
    localSelections.clear();
    localViewports.clear();
    remoteActiveFiles.clear();
    remoteActiveFileObjects.clear();
    remoteNonSharedFiles.clear();
    remoteCursorPositions.clear();
    remoteFsEchoUntilMs.clear();
  }

  /**
   * Re-broadcasts locally open editors (plus cached viewport/selection) and the currently active
   * editor (or {@code null} when a non-shared file or no editor is active) to a joining peer.
   */
  public void sendAwarenessInformation(User user) {
    if (session == null || user == null) {
      return;
    }
    User local = session.getLocalUser();
    if (local == null || user.equals(local)) {
      return;
    }
    for (IFile openFile : openBuffers.keySet()) {
      fireActivity(new EditorActivity(local, EditorActivity.Type.ACTIVATED, openFile));
      LineRange viewport = localViewports.get(openFile);
      if (viewport != null) {
        fireActivity(
            new ViewportActivity(
                local, viewport.getStartLine(), viewport.getNumberOfLines(), openFile));
      }
      TextSelection selection = localSelections.get(openFile);
      if (selection != null) {
        fireActivity(new TextSelectionActivity(local, selection, openFile));
      }
    }
    fireActivity(new EditorActivity(local, EditorActivity.Type.ACTIVATED, locallyActiveFile));
  }

  /** Marks a path as modified by an incoming remote activity to suppress echo loops. */
  public void markRemoteFsEcho(Path path) {
    if (path == null) {
      return;
    }
    Path normalized = path.toAbsolutePath().normalize();
    long now = System.currentTimeMillis();
    remoteFsEchoUntilMs.entrySet().removeIf(e -> e.getValue() < now);
    remoteFsEchoUntilMs.put(normalized, now + REMOTE_FS_ECHO_TTL_MS);
  }

  /** Returns {@code true} if the path was recently modified by an incoming remote activity. */
  public boolean isRemoteFsEcho(Path path) {
    if (path == null) {
      return false;
    }
    Path normalized = path.toAbsolutePath().normalize();
    Long until = remoteFsEchoUntilMs.get(normalized);
    if (until == null) {
      return false;
    }
    if (until < System.currentTimeMillis()) {
      remoteFsEchoUntilMs.remove(normalized, until);
      return false;
    }
    return true;
  }

  public String getFollowTargetJid() {
    return followTargetJid;
  }

  public void setFollowTargetJid(String jid) {
    this.followTargetJid = normalizeBareJid(jid);
  }

  /** Fires an outgoing session activity (e.g. file/folder creation for newly included resources). */
  public void emitActivity(IActivity activity) {
    if (activity != null) {
      fireActivity(activity);
    }
  }

  public String getActiveFileForUser(String bareJid) {
    return remoteActiveFiles.get(bareJid);
  }

  public IFile getActiveFileObjectForUser(String bareJid) {
    return remoteActiveFileObjects.get(bareJid);
  }

  public String getActiveFileRelativePathForUser(String bareJid) {
    IFile file = remoteActiveFileObjects.get(bareJid);
    if (file == null) {
      return null;
    }
    return saros.util.PathUtils.toPortableString(file.getReferencePointRelativePath());
  }

  public boolean hasNonSharedFileOpen(String bareJid) {
    return Boolean.TRUE.equals(remoteNonSharedFiles.get(bareJid));
  }

  public Position getCursorPositionForUser(String bareJid) {
    return remoteCursorPositions.get(bareJid);
  }

  public void openLocalDocument(IFile file, String text, String eol) {
    if (file == null) {
      return;
    }
    String sep = "CRLF".equalsIgnoreCase(eol) ? "\r\n" : "\n";
    String content = text != null ? text : readFromDisk(file);
    if (eol == null && content != null) {
      sep = TextPositionUtils.guessLineSeparator(content);
    }
    openBuffers.put(file, new DocumentBuffer(content, sep));
  }

  public void closeLocalDocument(IFile file) {
    if (file == null) {
      return;
    }
    openBuffers.remove(file);
    localSelections.remove(file);
    localViewports.remove(file);
    if (file.equals(locallyActiveFile)) {
      locallyActiveFile = null;
    }
    if (session != null) {
      User local = session.getLocalUser();
      fireActivity(new EditorActivity(local, EditorActivity.Type.CLOSED, file));
      String bare = local.getJID().getBareJID().toString();
      if (toUri(file).equals(remoteActiveFiles.get(bare))) {
        remoteActiveFiles.remove(bare);
        remoteActiveFileObjects.remove(bare);
        remoteCursorPositions.remove(bare);
        remoteNonSharedFiles.put(bare, true);
        notifyRemoteEditorStateChanged();
      }
    }
  }

  public void activateLocalDocument(IFile file) {
    locallyActiveFile = file;
    if (session == null) {
      return;
    }
    User local = session.getLocalUser();
    String bare = local.getJID().getBareJID().toString();
    if (file == null) {
      String prevUri = remoteActiveFiles.remove(bare);
      remoteActiveFileObjects.remove(bare);
      remoteCursorPositions.remove(bare);
      boolean prevNonShared = Boolean.TRUE.equals(remoteNonSharedFiles.put(bare, true));
      fireActivity(new EditorActivity(local, EditorActivity.Type.ACTIVATED, null));
      if (prevUri != null || !prevNonShared) {
        notifyRemoteEditorStateChanged();
      }
      return;
    }
    String nextUri = toUri(file);
    String prevUri = remoteActiveFiles.put(bare, nextUri);
    remoteActiveFileObjects.put(bare, file);
    boolean prevNonShared = Boolean.TRUE.equals(remoteNonSharedFiles.put(bare, false));
    fireActivity(new EditorActivity(local, EditorActivity.Type.ACTIVATED, file));
    if (!Objects.equals(prevUri, nextUri) || prevNonShared) {
      notifyRemoteEditorStateChanged();
    }
  }

  /** Handles a local incremental edit from the LSP client and emits a Jupiter {@link TextEditActivity}. */
  public void handleLocalEdit(IFile file, Range range, String newText, String replacedText) {
    if (file == null || range == null || range.start == null || range.end == null) {
      return;
    }
    DocumentBuffer buffer = getOrLoadBuffer(file);
    String before = buffer.getContent();
    int startOffset = DocumentPositionConverter.toOffset(before, range.start);
    int endOffset = DocumentPositionConverter.toOffset(before, range.end);
    int deleteLen = Math.max(0, endOffset - startOffset);

    String actualReplaced =
        replacedText != null ? replacedText : before.substring(startOffset, startOffset + deleteLen);
    String inserted = newText == null ? "" : newText;

    String after = DocumentPositionConverter.applyReplacement(before, startOffset, deleteLen, inserted);
    buffer.setContent(after, buffer.getLineSeparator());

    if (session != null) {
      if (!file.equals(locallyActiveFile)) {
        activateLocalDocument(file);
      }
      String normInserted = DocumentPositionConverter.normalizeToLf(inserted);
      String normReplaced = DocumentPositionConverter.normalizeToLf(actualReplaced);
      TextPosition startPos = new TextPosition(range.start.line, range.start.character);

      TextEditActivity activity =
          TextEditActivity.buildTextEditActivity(
              session.getLocalUser(), startPos, normInserted, normReplaced, file);
      fireActivity(activity);
    }
  }

  public void handleLocalSelection(IFile file, Range range) {
    if (file == null || range == null || range.start == null || range.end == null || session == null) {
      return;
    }
    TextSelection selection =
        new TextSelection(
            new TextPosition(range.start.line, range.start.character),
            new TextPosition(range.end.line, range.end.character));
    localSelections.put(file, selection);
    boolean wasOpen = openBuffers.containsKey(file);
    if (!wasOpen) {
      getOrLoadBuffer(file);
    }
    if (!file.equals(locallyActiveFile) || !wasOpen) {
      activateLocalDocument(file);
    }
    fireActivity(new TextSelectionActivity(session.getLocalUser(), selection, file));
  }

  public void handleLocalViewport(IFile file, int startLine, int endLine) {
    if (file == null || session == null) {
      return;
    }
    int count = Math.max(1, endLine - startLine + 1);
    localViewports.put(file, new LineRange(startLine, count));
    if (!openBuffers.containsKey(file)) {
      getOrLoadBuffer(file);
    }
    fireActivity(new ViewportActivity(session.getLocalUser(), startLine, count, file));
  }

  /** Applies an incoming remote {@link TextEditActivity} to the local buffer and notifies the client. */
  public void applyRemoteTextEdit(TextEditActivity activity) {
    IFile file = activity.getResource();
    DocumentBuffer buffer = getOrLoadBuffer(file);
    String current = buffer.getContent();

    String inserted =
        activity.getNewText() == null
            ? ""
            : DocumentPositionConverter.normalizeToLf(activity.getNewText());
    String replaced =
        activity.getReplacedText() == null
            ? ""
            : DocumentPositionConverter.normalizeToLf(activity.getReplacedText());

    // DocumentBuffer always stores LF-normalized content, so calculateOffset must use "\n"
    int startOffset = TextPositionUtils.calculateOffset(current, activity.getStartPosition(), "\n");
    if (startOffset < 0) {
      startOffset = 0;
    }
    int endOffset = Math.min(current.length(), startOffset + replaced.length());
    Range range =
        new Range(
            DocumentPositionConverter.toPosition(current, startOffset),
            DocumentPositionConverter.toPosition(current, endOffset));

    String updated =
        DocumentPositionConverter.applyReplacement(
            current, startOffset, endOffset - startOffset, inserted);
    buffer.setContent(updated, buffer.getLineSeparator());

    User source = activity.getSource();
    String userJid = source != null ? source.getJID().getBareJID().toString() : "";
    String colorHex = resolveColorHex(source);

    if (clientBridge != null) {
      clientBridge.notifyRemoteEdit(
          new RemoteEditNotification(toUri(file), userJid, colorHex, range, inserted, replaced));
    }
    for (ISharedEditorListener listener : listeners) {
      listener.textEdited(activity);
    }
  }

  public void applyRemoteSelection(TextSelectionActivity activity) {
    User source = activity.getSource();
    if (source == null || (session != null && source.isLocal())) {
      return;
    }
    TextSelection sel = activity.getSelection();
    if (sel == null) {
      return;
    }
    String userJid = source.getJID().getBareJID().toString();
    Range range =
        new Range(
            new Position(sel.getStartPosition().getLineNumber(), sel.getStartPosition().getInLineOffset()),
            new Position(sel.getEndPosition().getLineNumber(), sel.getEndPosition().getInLineOffset()));
    remoteCursorPositions.put(userJid, range.start);
    boolean stateChanged = false;
    if (activity.getResource() != null) {
      String prevUri = remoteActiveFiles.get(userJid);
      boolean prevNonShared = Boolean.TRUE.equals(remoteNonSharedFiles.get(userJid));
      String nextUri = toUri(activity.getResource());
      remoteActiveFileObjects.put(userJid, activity.getResource());
      remoteActiveFiles.put(userJid, nextUri);
      remoteNonSharedFiles.put(userJid, false);
      stateChanged = !Objects.equals(prevUri, nextUri) || prevNonShared;
    }

    if (clientBridge != null) {
      clientBridge.notifyRemoteSelection(
          new RemoteSelectionNotification(
              toUri(activity.getResource()),
              userJid,
              resolveDisplayName(source),
              resolveColorHex(source),
              range));
    }
    if (stateChanged) {
      notifyRemoteEditorStateChanged();
    }
  }

  public void applyRemoteViewport(ViewportActivity activity) {
    User source = activity.getSource();
    if (source == null || (session != null && source.isLocal())) {
      return;
    }
    String userJid = source.getJID().getBareJID().toString();
    boolean follow = followTargetJid != null && userJid.equalsIgnoreCase(followTargetJid);
    int start = activity.getStartLine();
    int end = start + Math.max(0, activity.getNumberOfLines() - 1);

    if (clientBridge != null) {
      clientBridge.notifyRemoteViewport(
          new RemoteViewportNotification(toUri(activity.getResource()), userJid, start, end, follow));
    }
  }

  public void applyRemoteEditorActivity(EditorActivity activity) {
    User source = activity.getSource();
    if (source == null || (session != null && source.isLocal())) {
      return;
    }
    String userJid = source.getJID().getBareJID().toString();
    IFile file = activity.getResource();
    String uri = file != null ? toUri(file) : null;
    String action = activity.getType().name();
    boolean follow = followTargetJid != null && userJid.equalsIgnoreCase(followTargetJid);

    String prevUri = remoteActiveFiles.get(userJid);
    boolean prevNonShared = Boolean.TRUE.equals(remoteNonSharedFiles.get(userJid));

    if (activity.getType() == EditorActivity.Type.CLOSED) {
      if (uri != null && uri.equals(remoteActiveFiles.get(userJid))) {
        remoteActiveFiles.remove(userJid);
        remoteActiveFileObjects.remove(userJid);
        remoteCursorPositions.remove(userJid);
        remoteNonSharedFiles.put(userJid, true);
      }
    } else if (uri != null) {
      remoteActiveFiles.put(userJid, uri);
      remoteActiveFileObjects.put(userJid, file);
      remoteNonSharedFiles.put(userJid, false);
    } else if (activity.getType() == EditorActivity.Type.ACTIVATED) {
      remoteActiveFiles.remove(userJid);
      remoteActiveFileObjects.remove(userJid);
      remoteCursorPositions.remove(userJid);
      remoteNonSharedFiles.put(userJid, true);
    }

    String nextUri = remoteActiveFiles.get(userJid);
    boolean nextNonShared = Boolean.TRUE.equals(remoteNonSharedFiles.get(userJid));

    if (clientBridge != null) {
      clientBridge.notifyRemoteEditorActivity(
          new RemoteEditorActivityNotification(userJid, uri, action, follow));
    }
    if (!Objects.equals(prevUri, nextUri) || prevNonShared != nextNonShared) {
      notifyRemoteEditorStateChanged();
    }
  }

  public void updateMapping(IFile oldFile, IFile newFile) {
    DocumentBuffer buf = openBuffers.remove(oldFile);
    if (buf != null && newFile != null) {
      openBuffers.put(newFile, buf);
    }
    TextSelection sel = localSelections.remove(oldFile);
    if (sel != null && newFile != null) {
      localSelections.put(newFile, sel);
    }
    LineRange vp = localViewports.remove(oldFile);
    if (vp != null && newFile != null) {
      localViewports.put(newFile, vp);
    }
    if (oldFile != null && oldFile.equals(locallyActiveFile)) {
      locallyActiveFile = newFile;
    }
  }

  public void closeEditorsInFolder(IFolder folder) {
    if (!(folder instanceof LspFolder)) {
      return;
    }
    Path folderLoc = ((LspFolder) folder).getLocation();
    Set<IFile> toClose = new HashSet<>();
    for (IFile file : openBuffers.keySet()) {
      if (file instanceof LspFile && ((LspFile) file).getLocation().startsWith(folderLoc)) {
        toClose.add(file);
      }
    }
    for (IFile file : toClose) {
      closeEditor(file);
    }
  }

  // ---- IEditorManager ----

  @Override
  public void openEditor(IFile file, boolean activate) {
    getOrLoadBuffer(file);
    if (activate) {
      locallyActiveFile = file;
    }
    if (clientBridge != null && file != null) {
      clientBridge.notifyRemoteEditorActivity(
          new RemoteEditorActivityNotification(
              session != null ? session.getLocalUser().getJID().getBareJID().toString() : "",
              toUri(file),
              activate ? "ACTIVATED" : "OPENED",
              false));
    }
  }

  @Override
  public void closeEditor(IFile file) {
    openBuffers.remove(file);
    if (file != null) {
      localSelections.remove(file);
      localViewports.remove(file);
    }
  }

  @Override
  public Set<IFile> getOpenEditors() {
    return Collections.unmodifiableSet(openBuffers.keySet());
  }

  @Override
  public String getContent(IFile file) {
    if (file == null) {
      return null;
    }
    DocumentBuffer buf = openBuffers.get(file);
    if (buf != null) {
      return buf.getContent();
    }
    return readFromDisk(file);
  }

  @Override
  public String getNormalizedContent(IFile file) {
    String content = getContent(file);
    if (content == null) {
      return null;
    }
    String sep = TextPositionUtils.guessLineSeparator(content);
    return LineSeparatorNormalizationUtil.normalize(content, sep);
  }

  @Override
  public void saveEditors(IReferencePoint referencePoint) {
    for (Map.Entry<IFile, DocumentBuffer> entry : openBuffers.entrySet()) {
      IFile file = entry.getKey();
      if (referencePoint == null || referencePoint.equals(file.getReferencePoint())) {
        if (file instanceof LspFile) {
          Path loc = ((LspFile) file).getLocation();
          try {
            Files.writeString(loc, entry.getValue().getDiskContent(), StandardCharsets.UTF_8);
          } catch (IOException e) {
            log.warn("Could not save editor buffer for " + loc, e);
          }
        }
      }
    }
  }

  @Override
  public void adjustViewport(IFile file, LineRange range, TextSelection selection) {
    if (clientBridge == null || file == null || range == null) {
      return;
    }
    int start = range.getStartLine();
    int end = start + Math.max(0, range.getNumberOfLines() - 1);
    clientBridge.notifyRemoteViewport(
        new RemoteViewportNotification(toUri(file), "", start, end, true));
  }

  @Override
  public void jumpToUser(User target) {
    if (target == null || clientBridge == null) {
      return;
    }
    String bare = target.getJID().getBareJID().toString();
    String uri = remoteActiveFiles.get(bare);
    int startLine = 0;
    int endLine = 0;
    boolean hasRange = false;

    Position cursor = remoteCursorPositions.get(bare);
    if (cursor != null) {
      startLine = Math.max(0, cursor.line);
      endLine = startLine;
      hasRange = true;
    }

    if ((uri == null || !hasRange) && session != null) {
      UserEditorStateManager stateManager = session.getComponent(UserEditorStateManager.class);
      UserEditorState userState = stateManager != null ? stateManager.getState(target) : null;
      EditorState activeState = userState != null ? userState.getActiveEditorState() : null;
      if (activeState != null && activeState.getFile() != null) {
        if (uri == null) {
          uri = toUri(activeState.getFile());
        }
        if (activeState.getViewport() != null) {
          startLine = Math.max(0, activeState.getViewport().getStartLine());
          endLine = startLine + Math.max(0, activeState.getViewport().getNumberOfLines() - 1);
          hasRange = true;
        } else if (activeState.getSelection() != null) {
          startLine = Math.max(0, activeState.getSelection().getStartPosition().getLineNumber());
          endLine =
              Math.max(startLine, activeState.getSelection().getEndPosition().getLineNumber());
          hasRange = true;
        }
      }
    }

    if (uri != null) {
      clientBridge.notifyRemoteEditorActivity(
          new RemoteEditorActivityNotification(bare, uri, "ACTIVATED", true));
      clientBridge.notifyRemoteViewport(
          new RemoteViewportNotification(uri, bare, startLine, endLine, true));
    }
  }

  @Override
  public void addSharedEditorListener(ISharedEditorListener listener) {
    if (listener != null) {
      listeners.add(listener);
    }
  }

  @Override
  public void removeSharedEditorListener(ISharedEditorListener listener) {
    listeners.remove(listener);
  }

  private DocumentBuffer getOrLoadBuffer(IFile file) {
    return openBuffers.computeIfAbsent(
        file,
        f -> {
          String content = readFromDisk(f);
          String sep = TextPositionUtils.guessLineSeparator(content == null ? "\n" : content);
          return new DocumentBuffer(content == null ? "" : content, sep);
        });
  }

  private static String readFromDisk(IFile file) {
    if (file instanceof LspFile) {
      Path loc = ((LspFile) file).getLocation();
      if (Files.isRegularFile(loc)) {
        try {
          return Files.readString(loc, StandardCharsets.UTF_8);
        } catch (IOException e) {
          log.warn("Could not read file " + loc, e);
        }
      }
    }
    return "";
  }

  public static String toUri(IFile file) {
    if (file instanceof LspFile) {
      return ((LspFile) file).getLocation().toUri().toString();
    }
    return file != null ? file.toString() : "";
  }

  public static String paletteColorHex(int colorId) {
    if (colorId < 0) {
      return DEFAULT_COLOR_HEX;
    }
    return PALETTE[Math.floorMod(colorId, PALETTE.length)];
  }

  public String resolveColorHex(User user) {
    if (user == null) {
      return DEFAULT_COLOR_HEX;
    }
    if (user.isLocal() && preferences != null) {
      String localHex = preferences.getFavoriteColorHex();
      if (!localHex.isEmpty()) {
        return localHex;
      }
    } else if (!user.isLocal() && infoManager != null) {
      Optional<String> raw =
          infoManager.getRemoteInfo(user.getJID(), PreferenceConstants.USER_COLOR_HEX_KEY);
      if (raw.isPresent()) {
        String normalized = Preferences.normalizeHexColor(raw.get());
        if (!normalized.isEmpty()) {
          return normalized;
        }
      }
      if (contactsService != null) {
        Optional<XMPPContact> contact = contactsService.getContact(user.getJID().getBase());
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
    return paletteColorHex(user.getColorID());
  }

  public String resolveDisplayName(User user) {
    if (user == null) {
      return "";
    }
    String baseName = resolveBaseDisplayName(user.getJID(), user.isLocal());
    List<JID> allJids = new ArrayList<>();
    if (contactsService != null) {
      for (XMPPContact contact : contactsService.getAllContacts()) {
        allJids.add(contact.getBareJid());
      }
    }
    if (session != null) {
      for (User member : session.getUsers()) {
        allJids.add(member.getJID());
      }
    }
    String suffix =
        NicknameDisambiguator.getSuffix(
            user.getJID(),
            allJids,
            jid ->
                resolveBaseDisplayName(
                    jid,
                    session != null
                        && session.getLocalUser() != null
                        && session
                            .getLocalUser()
                            .getJID()
                            .getBareJID()
                            .equals(jid.getBareJID())));
    return NicknameDisambiguator.formatFull(baseName, suffix);
  }

  private String resolveBaseDisplayName(JID jid, boolean isLocal) {
    if (jid == null) {
      return "";
    }
    if (isLocal) {
      return preferences != null ? preferences.getLocalDisplayName() : "Me";
    }
    if (preferences != null) {
      return preferences.getDisplayName(jid, contactsService);
    }
    return jid.getBareJID().toString();
  }
}
