package saros.lsp.session;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.log4j.Logger;
import saros.activities.EditorActivity;
import saros.activities.FileActivity;
import saros.activities.FolderCreatedActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.TextEditActivity;
import saros.activities.TextSelectionActivity;
import saros.activities.ViewportActivity;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IResource;
import saros.filesystem.LocalBackupUtil;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.editor.LspEditorManager.FsEchoKind;
import saros.lsp.filesystem.LspFile;
import saros.lsp.filesystem.LspFolder;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.protocol.SarosProtocol.OverwritePromptResponse;
import saros.repackaged.picocontainer.Startable;
import saros.session.AbstractActivityConsumer;
import saros.session.ISarosSession;
import saros.session.ShareSelectionManager;
import saros.session.User;

/**
 * Consumes incoming Saros session activities and dispatches them to {@link LspEditorManager} and
 * the local filesystem.
 */
public class LspActivityExecutor extends AbstractActivityConsumer implements Startable {

  private static final Logger log = Logger.getLogger(LspActivityExecutor.class);
  private static final long OVERWRITE_PROMPT_TIMEOUT_SECONDS = 120L;

  private final ISarosSession session;
  private final LspEditorManager editorManager;
  private final ShareSelectionManager injectedShareSelectionManager;
  private ShareSelectionManager activeShareSelectionManager;

  private final ShareSelectionManager.IShareSelectionListener shareSelectionListener =
      new ShareSelectionManager.IShareSelectionListener() {
        @Override
        public void resourceIncluded(IResource resource, User source, boolean isLocal) {
          editorManager.notifyResourceIncluded(resource);
        }

        @Override
        public void resourceExcluded(IResource resource, User source, boolean isLocal) {
          editorManager.notifyResourceExcluded(resource);
        }
      };

  public LspActivityExecutor(
      ISarosSession session,
      LspEditorManager editorManager,
      ShareSelectionManager shareSelectionManager) {
    this.session = session;
    this.editorManager = editorManager;
    this.injectedShareSelectionManager = shareSelectionManager;
  }

  public LspActivityExecutor(ISarosSession session, LspEditorManager editorManager) {
    this(session, editorManager, null);
  }

  @Override
  public void start() {
    editorManager.start();
    activeShareSelectionManager =
        injectedShareSelectionManager != null
            ? injectedShareSelectionManager
            : (session != null ? session.getComponent(ShareSelectionManager.class) : null);
    if (activeShareSelectionManager != null) {
      activeShareSelectionManager.setReferencePointRootResolver(
          rp -> rp instanceof LspReferencePoint ? ((LspReferencePoint) rp).getLocation() : null);
      activeShareSelectionManager.addListener(shareSelectionListener);
    }
    session.addActivityConsumer(this, Priority.ACTIVE);
  }

  @Override
  public void stop() {
    session.removeActivityConsumer(this);
    if (activeShareSelectionManager != null) {
      activeShareSelectionManager.removeListener(shareSelectionListener);
      activeShareSelectionManager = null;
    }
    editorManager.stop();
  }

  @Override
  public void receive(TextEditActivity activity) {
    editorManager.applyRemoteTextEdit(activity);
  }

  @Override
  public void receive(TextSelectionActivity activity) {
    editorManager.applyRemoteSelection(activity);
  }

  @Override
  public void receive(ViewportActivity activity) {
    editorManager.applyRemoteViewport(activity);
  }

  @Override
  public void receive(EditorActivity activity) {
    editorManager.applyRemoteEditorActivity(activity);
  }

  @Override
  public void receive(FileActivity activity) {
    try {
      switch (activity.getType()) {
        case CREATED:
          IFile created = activity.getResource();
          if (created instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) created).getLocation(), FsEchoKind.CREATE);
          }
          if (!created.exists()) {
            created.create(new ByteArrayInputStream(activity.getContent()));
            if (activity.getEncoding() != null) {
              created.setCharset(activity.getEncoding());
            }
            ensureIncludedIfIgnored(created);
            editorManager.notifyResourceTreeChanged();
          } else {
            handleExistingFileCreation(activity, created);
          }
          break;
        case MOVED:
          IFile oldFile = activity.getOldResource();
          IFile newFile = activity.getResource();
          if (!oldFile.exists()) {
            return;
          }
          if (oldFile instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) oldFile).getLocation(), FsEchoKind.DELETE);
          }
          if (newFile instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) newFile).getLocation(), FsEchoKind.CREATE);
          }
          InputStream contents =
              activity.getContent() != null
                  ? new ByteArrayInputStream(activity.getContent())
                  : oldFile.getContents();
          String charset =
              activity.getEncoding() != null ? activity.getEncoding() : oldFile.getCharset();
          newFile.create(contents);
          newFile.setCharset(charset);
          oldFile.delete();
          editorManager.updateMapping(oldFile, newFile);
          editorManager.notifyResourceTreeChanged();
          break;
        case REMOVED:
          IFile removed = activity.getResource();
          if (removed instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) removed).getLocation(), FsEchoKind.DELETE);
          }
          editorManager.notifyFileDeleted(removed);
          removed.delete();
          editorManager.notifyResourceTreeChanged();
          break;
        default:
          log.warn("Unknown file activity type: " + activity.getType());
          break;
      }
    } catch (IOException | IllegalCharsetNameException | UnsupportedCharsetException e) {
      log.error("Could not execute " + activity, e);
    }
  }

  private void handleExistingFileCreation(FileActivity activity, IFile created) throws IOException {
    byte[] incomingBytes = activity.getContent() != null ? activity.getContent() : new byte[0];
    ShareSelectionManager ssm =
        activeShareSelectionManager != null
            ? activeShareSelectionManager
            : (session != null ? session.getComponent(ShareSelectionManager.class) : null);
    Optional<User> pendingSource =
        ssm != null ? ssm.findPendingRemoteIncludeSource(created) : Optional.empty();
    if (pendingSource.isEmpty()) {
      Charset charset = resolveCharset(activity.getEncoding(), created);
      if (created instanceof LspFile) {
        editorManager.markRemoteFsEcho(((LspFile) created).getLocation(), FsEchoKind.WRITE);
      }
      created.setContents(new ByteArrayInputStream(incomingBytes));
      if (activity.getEncoding() != null) {
        created.setCharset(activity.getEncoding());
      }
      ensureIncludedIfIgnored(created);
      if (editorManager.isBufferOpen(created)) {
        editorManager.replaceOpenBufferContent(
            created, new String(incomingBytes, charset), activity.getSource());
      }
      ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
      if (cdc != null) {
        cdc.reset(created);
      }
      editorManager.notifyResourceTreeChanged();
      return;
    }

    Charset charset = resolveCharset(activity.getEncoding(), created);
    byte[] localBytes = readLocalBytes(created, charset);
    if (LocalBackupUtil.contentDiffers(localBytes, incomingBytes)) {
      String action = awaitOverwriteAction(pendingSource.get(), created);
      if (!"ok".equalsIgnoreCase(action)
          && created.getReferencePoint() instanceof LspReferencePoint) {
        LspReferencePoint refPoint = (LspReferencePoint) created.getReferencePoint();
        Path rootDir = refPoint.getLocation();
        Path relPath = created.getReferencePointRelativePath();
        Path backupRel = LocalBackupUtil.nextAvailableBackupRelativePath(rootDir, relPath);
        editorManager.markRemoteFsEcho(rootDir.resolve(backupRel), FsEchoKind.CREATE);
        Path backupPath = LocalBackupUtil.createLocalBackup(refPoint, rootDir, relPath, localBytes);
        editorManager.showInfoMessage("Saved backup to '" + backupPath.getFileName() + "'.");
      }
    }

    if (created instanceof LspFile) {
      editorManager.markRemoteFsEcho(((LspFile) created).getLocation(), FsEchoKind.CREATE);
      editorManager.markRemoteFsEcho(((LspFile) created).getLocation(), FsEchoKind.WRITE);
    }
    created.setContents(new ByteArrayInputStream(incomingBytes));
    if (activity.getEncoding() != null) {
      created.setCharset(activity.getEncoding());
    }
    ensureIncludedIfIgnored(created);
    if (editorManager.isBufferOpen(created)) {
      editorManager.replaceOpenBufferContent(
          created, new String(incomingBytes, charset), activity.getSource());
    }
    ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
    if (cdc != null) {
      cdc.reset(created);
    }
    editorManager.notifyResourceTreeChanged();
  }

  private static void ensureIncludedIfIgnored(IFile created) {
    if (created instanceof LspFile
        && created.isIgnored()
        && !ShareSelectionFilter.isConfigFile(created.getReferencePointRelativePath())
        && created.getReferencePoint() instanceof LspReferencePoint) {
      LspReferencePoint refPoint = (LspReferencePoint) created.getReferencePoint();
      ShareSelectionRegistry.includeResource(
          refPoint, refPoint.getLocation(), created.getReferencePointRelativePath());
    }
  }

  private byte[] readLocalBytes(IFile file, Charset charset) throws IOException {
    String openContent = editorManager.getOpenBufferDiskContent(file);
    if (openContent != null) {
      return openContent.getBytes(charset);
    }
    if (file instanceof LspFile) {
      return Files.readAllBytes(((LspFile) file).getLocation());
    }
    try (InputStream in = file.getContents()) {
      return in.readAllBytes();
    }
  }

  private Charset resolveCharset(String encoding, IFile file) {
    String candidate = encoding;
    if (candidate == null || candidate.isBlank()) {
      try {
        candidate = file.getCharset();
      } catch (IOException e) {
        candidate = null;
      }
    }
    if (candidate != null && !candidate.isBlank()) {
      try {
        return Charset.forName(candidate);
      } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
        log.warn("Unsupported charset '" + candidate + "', defaulting to UTF-8", e);
      }
    }
    return StandardCharsets.UTF_8;
  }

  private String awaitOverwriteAction(User source, IFile file) {
    try {
      OverwritePromptResponse response =
          editorManager.promptOverwrite(source, file).get(OVERWRITE_PROMPT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      return response != null && response.action != null ? response.action : "backup";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("Interrupted waiting for overwrite prompt on " + file + "; creating backup");
      return "backup";
    } catch (ExecutionException | TimeoutException | RuntimeException e) {
      log.warn("Overwrite prompt failed or timed out on " + file + "; creating backup", e);
      return "backup";
    }
  }

  @Override
  public void receive(FolderCreatedActivity activity) {
    try {
      IFolder folder = activity.getResource();
      if (folder instanceof LspFolder) {
        editorManager.markRemoteFsEcho(((LspFolder) folder).getLocation(), FsEchoKind.CREATE);
      }
      if (!folder.exists()) {
        folder.create();
      }
      editorManager.notifyResourceTreeChanged();
    } catch (IOException e) {
      log.error("Could not create folder for " + activity, e);
    }
  }

  @Override
  public void receive(FolderDeletedActivity activity) {
    try {
      IFolder folder = activity.getResource();
      if (folder instanceof LspFolder) {
        editorManager.markRemoteFsEcho(((LspFolder) folder).getLocation(), FsEchoKind.DELETE);
      }
      editorManager.closeEditorsInFolder(folder);
      folder.delete();
      editorManager.notifyResourceTreeChanged();
    } catch (IOException e) {
      log.error("Could not delete folder for " + activity, e);
    }
  }
}
