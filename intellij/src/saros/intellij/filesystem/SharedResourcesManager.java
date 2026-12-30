package saros.intellij.filesystem;

import com.intellij.ide.projectView.ProjectView;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.activities.FileActivity;
import saros.activities.FolderCreatedActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.IActivity;
import saros.activities.IFileSystemModificationActivity;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.context.ContainerContext;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.LocalBackupUtil;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.editor.DocumentAPI;
import saros.intellij.editor.EditorManager;
import saros.intellij.editor.LocalEditorHandler;
import saros.intellij.editor.LocalEditorManipulator;
import saros.intellij.editor.ProjectAPI;
import saros.intellij.editor.SelectedEditorStateSnapshot;
import saros.intellij.editor.SelectedEditorStateSnapshotFactory;
import saros.intellij.editor.annotations.AnnotationManager;
import saros.intellij.eventhandler.IApplicationEventHandler.ApplicationEventHandlerType;
import saros.intellij.runtime.EDTExecutor;
import saros.intellij.runtime.FilesystemRunner;
import saros.intellij.ui.util.NotificationPanel;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.Startable;
import saros.session.AbstractActivityConsumer;
import saros.session.IActivityConsumer;
import saros.session.IActivityConsumer.Priority;
import saros.session.ISarosSession;
import saros.session.ShareSelectionManager;
import saros.session.User;
import saros.util.CoreUtils;
import saros.util.PathUtils;

/** The SharedResourcesManager handles file and folder activities. */
public class SharedResourcesManager implements Startable {

  private static final Logger log = Logger.getLogger(SharedResourcesManager.class);

  private final ISarosSession sarosSession;
  private final EditorManager editorManager;
  private final SharedIDEContext sharedIDEContext;
  private final LocalEditorHandler localEditorHandler;
  private final LocalEditorManipulator localEditorManipulator;
  private final AnnotationManager annotationManager;
  private final SelectedEditorStateSnapshotFactory selectedEditorStateSnapshotFactory;
  private final ShareSelectionManager injectedShareSelectionManager;
  private volatile ShareSelectionManager shareSelectionManager;

  private final ShareSelectionManager.IShareSelectionListener shareSelectionListener =
      new ShareSelectionManager.IShareSelectionListener() {
        @Override
        public void resourceExcluded(IResource resource, User source, boolean isLocal) {
          handleResourceExcluded(resource);
        }

        @Override
        public void resourceIncluded(IResource resource, User source, boolean isLocal) {
          handleResourceIncluded(resource);
        }
      };

  @Override
  public void start() {
    shareSelectionManager =
        injectedShareSelectionManager != null
            ? injectedShareSelectionManager
            : (sarosSession != null
                ? sarosSession.getComponent(ShareSelectionManager.class)
                : null);
    if (shareSelectionManager != null) {
      shareSelectionManager.setReferencePointRootResolver(SharedResourcesManager::resolveRootPath);
      shareSelectionManager.addListener(shareSelectionListener);
    }
    EDTExecutor.invokeAndWait(
        () -> sarosSession.addActivityConsumer(consumer, Priority.ACTIVE),
        ModalityState.defaultModalityState());
  }

  @Override
  public void stop() {
    ShareSelectionManager ssm = shareSelectionManager;
    if (ssm != null) {
      ssm.removeListener(shareSelectionListener);
      ssm.setReferencePointRootResolver(null);
      shareSelectionManager = null;
    }
    EDTExecutor.invokeAndWait(
        () -> sarosSession.removeActivityConsumer(consumer), ModalityState.defaultModalityState());
  }

  public SharedResourcesManager(
      ISarosSession sarosSession,
      EditorManager editorManager,
      LocalEditorHandler localEditorHandler,
      LocalEditorManipulator localEditorManipulator,
      AnnotationManager annotationManager,
      SharedIDEContext sharedIDEContext,
      SelectedEditorStateSnapshotFactory selectedEditorStateSnapshotFactory) {
    this(
        sarosSession,
        editorManager,
        localEditorHandler,
        localEditorManipulator,
        annotationManager,
        sharedIDEContext,
        selectedEditorStateSnapshotFactory,
        null);
  }

  public SharedResourcesManager(
      ISarosSession sarosSession,
      EditorManager editorManager,
      LocalEditorHandler localEditorHandler,
      LocalEditorManipulator localEditorManipulator,
      AnnotationManager annotationManager,
      SharedIDEContext sharedIDEContext,
      SelectedEditorStateSnapshotFactory selectedEditorStateSnapshotFactory,
      @Nullable ShareSelectionManager shareSelectionManager) {

    this.sarosSession = sarosSession;
    this.editorManager = editorManager;
    this.localEditorHandler = localEditorHandler;
    this.localEditorManipulator = localEditorManipulator;
    this.annotationManager = annotationManager;
    this.sharedIDEContext = sharedIDEContext;
    this.selectedEditorStateSnapshotFactory = selectedEditorStateSnapshotFactory;
    this.injectedShareSelectionManager = shareSelectionManager;
  }

  private final IActivityConsumer consumer =
      new AbstractActivityConsumer() {
        @Override
        public void exec(IActivity activity) {
          if (!(activity instanceof IFileSystemModificationActivity)) {
            return;
          }

          log.trace("executing " + activity + " in " + Thread.currentThread().getName());

          super.exec(activity);

          log.trace("done executing " + activity);
        }

        @Override
        public void receive(FileActivity activity) {
          try {
            handleFileActivity(activity);

          } catch (IOException | IllegalCharsetNameException | UnsupportedCharsetException e) {
            log.error("Failed to execute activity: " + activity, e);
          }
        }

        @Override
        public void receive(FolderCreatedActivity activity) {
          try {
            handleFolderCreation(activity);
          } catch (IOException e) {
            log.error("Failed to execute activity: " + activity, e);
          }
        }

        @Override
        public void receive(FolderDeletedActivity activity) {
          try {
            handleFolderDeletion(activity);
          } catch (IOException e) {
            log.error("Failed to execute activity: " + activity, e);
          }
        }
      };

  private void handleFileActivity(@NotNull FileActivity activity)
      throws IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    if (activity.isRecovery()) {
      handleFileRecovery(activity);
      return;
    }

    switch (activity.getType()) {
      case CREATED:
        handleFileCreation(activity);
        break;
      case REMOVED:
        handleFileDeletion(activity);
        break;
      case MOVED:
        handleFileMove(activity);
        break;
      default:
        throw new UnsupportedOperationException(
            "FileActivity type "
                + activity.getType()
                + " not supported. Dropped activity: "
                + activity);
    }
  }

  private void handleFileRecovery(@NotNull FileActivity activity)
      throws IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    IFile file = activity.getResource();

    log.debug("performing recovery for file: " + file);

    FileActivity.Type type = activity.getType();

    try {
      if (type == FileActivity.Type.CREATED) {
        if (file.exists()) {
          localEditorManipulator.handleContentRecovery(
              file, activity.getContent(), activity.getEncoding(), activity.getSource());

        } else {
          handleFileCreation(activity);
        }

      } else if (type == FileActivity.Type.REMOVED) {
        handleFileDeletion(activity);

      } else {
        log.warn("performing recovery for type " + type + " is not supported");
      }
    } finally {
      /*
       * always reset Jupiter or we will get into trouble because the
       * vector time has already been reset on the host
       */
      sarosSession.getConcurrentDocumentClient().reset(file);
    }
  }

  /**
   * Applies the given move FileActivity. Subsequently cleans up the EditorPool and
   * AnnotationManager for the moved file if necessary.
   *
   * <p>Overwrites the content of the moved file with the content contained in the activity if
   * present. Keeps the original content otherwise.
   *
   * @param activity the move activity to execute
   * @throws IOException if the creation of the new file or the deletion of the old file fails
   */
  private void handleFileMove(@NotNull FileActivity activity)
      throws IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    IFile oldFile = activity.getOldResource();
    IFile newFile = activity.getResource();

    if (!oldFile.exists()) {
      log.warn(
          "Could not move file "
              + oldFile
              + " as it does not exist."
              + " source: "
              + oldFile
              + " destination: "
              + newFile);

      return;
    }

    boolean fileOpen = localEditorHandler.isOpenEditor(oldFile);

    SelectedEditorStateSnapshot selectedEditorStateSnapshot = null;

    if (fileOpen) {
      selectedEditorStateSnapshot = selectedEditorStateSnapshotFactory.capturedState();
    }

    localEditorManipulator.closeEditor(oldFile);

    cleanUpBackgroundEditorPool(oldFile);

    annotationManager.updateAnnotationFile(oldFile, newFile);

    try {
      setFilesystemModificationHandlerEnabled(false);

      localEditorHandler.saveDocument(oldFile);

      byte[] activityContent = activity.getContent();

      InputStream contents;
      String charset;

      if (activityContent != null) {
        contents = new ByteArrayInputStream(activityContent);
        charset = activity.getEncoding();

      } else {
        contents = oldFile.getContents();
        charset = oldFile.getCharset();
      }

      newFile.create(contents);
      newFile.setCharset(charset);

      if (fileOpen) {
        localEditorManipulator.openEditor(newFile, false);

        try {
          selectedEditorStateSnapshot.replaceSelectedFile(oldFile, newFile);
        } catch (IllegalStateException e) {
          log.warn("Failed to update the captured selected editor state", e);
        }

        selectedEditorStateSnapshot.applyHeldState();
      }

      oldFile.delete();

    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }
  }

  private void handleFileDeletion(@NotNull FileActivity activity) throws IOException {

    IFile file = activity.getResource();

    if (!file.exists()) {
      log.warn("Could not delete file " + file + " as it does not exist.");

      return;
    }

    if (localEditorHandler.isOpenEditor(file)) {
      localEditorManipulator.closeEditor(file);
    }

    cleanUpBackgroundEditorPool(file);

    try {
      setFilesystemModificationHandlerEnabled(false);

      localEditorHandler.saveDocument(file);

      file.delete();

    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }

    annotationManager.removeAnnotations(file);
  }

  private void handleFileCreation(@NotNull FileActivity activity)
      throws IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    IFile file = activity.getResource();

    if (file.exists()) {
      ShareSelectionManager ssm =
          shareSelectionManager != null
              ? shareSelectionManager
              : sarosSession.getComponent(ShareSelectionManager.class);
      Optional<User> pendingSource =
          ssm != null ? ssm.findPendingRemoteIncludeSource(file) : Optional.empty();
      if (pendingSource.isPresent()) {
        handlePendingRemoteIncludeOverwrite(activity, file, pendingSource.get());
        return;
      }

      if (activity.getContent() != null) {
        overwriteExistingFileWithoutPrompt(activity, file);
        return;
      }

      log.warn("Could not create file " + file + " as it already exists.");

      return;
    }

    InputStream contents = new ByteArrayInputStream(activity.getContent());

    try {
      setFilesystemModificationHandlerEnabled(false);

      file.create(contents);

      file.setCharset(activity.getEncoding());

    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }
  }

  private void handlePendingRemoteIncludeOverwrite(
      @NotNull FileActivity activity, @NotNull IFile file, @NotNull User sender)
      throws IOException {
    VirtualFile virtualFile = VirtualFileConverter.convertToVirtualFile(file);
    if (virtualFile == null) {
      log.warn(
          "Could not overwrite included file "
              + file
              + " as no matching VirtualFile could be resolved.");
      return;
    }
    if (!(file.getReferencePoint() instanceof IntellijReferencePoint)) {
      return;
    }

    IntellijReferencePoint refPoint = (IntellijReferencePoint) file.getReferencePoint();
    Project project = refPoint.getProject();
    Path rootPath = resolveRootPath(refPoint);
    Path relPath = file.getReferencePointRelativePath();

    byte[] localBytes = readLocalBytes(virtualFile);
    byte[] incomingContent = activity.getContent() != null ? activity.getContent() : new byte[0];

    if (LocalBackupUtil.contentDiffers(localBytes, incomingContent)) {
      String senderName = resolveSenderDisplayName(sender);
      String message =
          senderName
              + " wants to add '"
              + refPoint.getName()
              + "/"
              + PathUtils.toPortableString(relPath)
              + "' to the Saros session.\n\n"
              + "This file already exists locally with different content and will be overwritten.";

      int[] choiceHolder = new int[] {1};
      EDTExecutor.invokeAndWait(
          () -> {
            if (project.isDisposed()) {
              choiceHolder[0] = 1;
              return;
            }
            choiceHolder[0] =
                com.intellij.openapi.ui.Messages.showDialog(
                    project,
                    message,
                    "Saros: Overwrite Local File?",
                    new String[] {"Ok", "Ok & Backup"},
                    0,
                    com.intellij.openapi.ui.Messages.getWarningIcon());
          },
          ModalityState.defaultModalityState());

      if (choiceHolder[0] != 0) {
        if (rootPath != null) {
          Path backupPath;
          try {
            setFilesystemModificationHandlerEnabled(false);
            backupPath = LocalBackupUtil.createLocalBackup(refPoint, rootPath, relPath, localBytes);
          } finally {
            setFilesystemModificationHandlerEnabled(true);
          }
          LocalFileSystem.getInstance().refreshAndFindFileByNioFile(backupPath);
          NotificationPanel.showInformation(
              "Saved backup to '" + backupPath.getFileName() + "'.", "Saros Session");
        } else {
          log.warn("Could not create local backup for " + file + " because rootPath is null.");
        }
      }

      overwriteExistingFile(activity, file, virtualFile, incomingContent);
    }

    EDTExecutor.invokeLater(
        () -> {
          if (!project.isDisposed()) {
            refreshProjectView(project);
          }
        });
  }

  /**
   * Overwrites an existing local file when a remote {@link FileActivity.Type#CREATED} arrives
   * without a pending remote {@code "Add to Session"} entry (e.g. Pre-Sync {@code PUSH} / {@code
   * MERGE} when IntelliJ is Host), skipping any overwrite prompt dialog.
   */
  private void overwriteExistingFileWithoutPrompt(
      @NotNull FileActivity activity, @NotNull IFile file) throws IOException {
    VirtualFile virtualFile = VirtualFileConverter.convertToVirtualFile(file);
    if (virtualFile == null) {
      log.warn(
          "Could not overwrite existing file "
              + file
              + " as no matching VirtualFile could be resolved.");
      return;
    }

    byte[] incomingContent = activity.getContent();
    byte[] localBytes = readLocalBytes(virtualFile);
    if (!LocalBackupUtil.contentDiffers(localBytes, incomingContent)) {
      return;
    }

    overwriteExistingFile(activity, file, virtualFile, incomingContent);

    if (file.getReferencePoint() instanceof IntellijReferencePoint) {
      Project project = ((IntellijReferencePoint) file.getReferencePoint()).getProject();
      EDTExecutor.invokeLater(
          () -> {
            if (!project.isDisposed()) {
              refreshProjectView(project);
            }
          });
    }
  }

  private void overwriteExistingFile(
      @NotNull FileActivity activity,
      @NotNull IFile file,
      @NotNull VirtualFile virtualFile,
      @NotNull byte[] incomingContent)
      throws IOException {
    Document doc = DocumentAPI.getDocument(virtualFile);
    try {
      setFilesystemModificationHandlerEnabled(false);
      if (doc != null) {
        String encoding =
            activity.getEncoding() != null ? activity.getEncoding() : StandardCharsets.UTF_8.name();
        byte[] normalizedContent = normalizeLineEndingsForDocument(incomingContent, encoding);
        localEditorManipulator.handleContentRecovery(
            file, normalizedContent, encoding, activity.getSource());
        ConcurrentDocumentClient cdc = sarosSession.getConcurrentDocumentClient();
        if (cdc != null) {
          cdc.reset(file);
        }
        localEditorHandler.saveDocument(file);
      } else {
        file.setContents(new ByteArrayInputStream(incomingContent));
        file.setCharset(activity.getEncoding());
      }
    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }
  }

  private void handleResourceExcluded(@Nullable IResource resource) {
    if (resource == null || !(resource.getReferencePoint() instanceof IntellijReferencePoint)) {
      return;
    }
    IntellijReferencePoint refPoint = (IntellijReferencePoint) resource.getReferencePoint();
    Project project = refPoint.getProject();
    EDTExecutor.invokeLater(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          List<IFile> detached = editorManager.detachResource(resource);
          for (IFile file : detached) {
            annotationManager.removeAnnotations(file);
            cleanUpBackgroundEditorPool(file);
          }
          refreshProjectView(project);
        });
  }

  private void handleResourceIncluded(@Nullable IResource resource) {
    if (resource == null || !(resource.getReferencePoint() instanceof IntellijReferencePoint)) {
      return;
    }
    IntellijReferencePoint refPoint = (IntellijReferencePoint) resource.getReferencePoint();
    Project project = refPoint.getProject();
    EDTExecutor.invokeLater(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          for (VirtualFile openVf : ProjectAPI.getOpenFiles(project)) {
            IResource candidate = VirtualFileConverter.convertToResource(openVf, refPoint);
            if (!(candidate instanceof IFile)) {
              continue;
            }
            IFile openFile = (IFile) candidate;
            if (!EditorManager.matchesResource(openFile, resource)) {
              continue;
            }
            if (!sarosSession.isShared(openFile) || localEditorHandler.isOpenEditor(openFile)) {
              continue;
            }
            localEditorHandler.openEditor(openVf, refPoint, false);
          }
          refreshProjectView(project);
        });
  }

  @Nullable
  private static Path resolveRootPath(@Nullable IReferencePoint rp) {
    if (!(rp instanceof IntellijReferencePoint)) {
      return null;
    }
    VirtualFile rootVf = ((IntellijReferencePoint) rp).getVirtualFile();
    if (rootVf == null) {
      return null;
    }
    try {
      return Paths.get(rootVf.getPath()).normalize();
    } catch (InvalidPathException e) {
      log.warn("Invalid path for reference point root: " + rootVf.getPath(), e);
      return null;
    }
  }

  private static byte[] readLocalBytes(@NotNull VirtualFile virtualFile) throws IOException {
    byte[] docBytes =
        FilesystemRunner.runReadAction(
            () -> {
              Document cachedDoc = FileDocumentManager.getInstance().getCachedDocument(virtualFile);
              if (cachedDoc == null) {
                return null;
              }
              Charset charset = virtualFile.getCharset();
              if (charset == null) {
                charset = StandardCharsets.UTF_8;
              }
              return cachedDoc.getText().getBytes(charset);
            });
    if (docBytes != null) {
      return docBytes;
    }
    return virtualFile.contentsToByteArray();
  }

  private static byte[] normalizeLineEndingsForDocument(
      @NotNull byte[] content, @NotNull String encoding) {
    Charset charset;
    try {
      charset = Charset.forName(encoding);
    } catch (IllegalCharsetNameException | UnsupportedCharsetException ignored) {
      return content;
    }
    String text = new String(content, charset);
    String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
    return normalized.equals(text) ? content : normalized.getBytes(charset);
  }

  private static String resolveSenderDisplayName(@NotNull User user) {
    try {
      ContainerContext ctx = IntellijApplicationLifecycle.getInstance().getSarosContext();
      Preferences prefs = ctx.getComponent(Preferences.class);
      XMPPContactsService contacts = ctx.getComponent(XMPPContactsService.class);
      if (prefs != null) {
        return prefs.getDisplayName(user.getJID(), contacts);
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is unavailable
    }
    return CoreUtils.determineUserDisplayName(user);
  }

  private static void refreshProjectView(@NotNull Project project) {
    ProjectView projectView = ProjectView.getInstance(project);
    if (projectView != null) {
      projectView.refresh();
    }
  }

  private void handleFolderCreation(@NotNull FolderCreatedActivity activity) throws IOException {

    IFolder folder = activity.getResource();

    if (folder.exists()) {
      log.warn("Could not create folder " + folder + " as it already exist.");

      return;
    }

    try {
      setFilesystemModificationHandlerEnabled(false);

      folder.create();

    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }
  }

  /**
   * Applies the given FolderDeletedActivity.
   *
   * <p><b>NOTE:</b> This currently does not check whether the deleted folder contains resources
   * outside the session scope. As a result, excluded resources can be deleted accidentally through
   * remote activities.
   *
   * @param activity the FolderDeletedActivity to execute
   * @throws IOException if the folder deletion fails
   */
  // TODO deal with children that are not part of the current session (excluded resources)
  private void handleFolderDeletion(@NotNull FolderDeletedActivity activity) throws IOException {

    IFolder folder = activity.getResource();

    if (!folder.exists()) {
      log.warn("Could not delete folder " + folder + " as it does not exist.");

      return;
    }

    try {
      setFilesystemModificationHandlerEnabled(false);

      folder.delete();

    } finally {
      setFilesystemModificationHandlerEnabled(true);
    }
  }

  /**
   * Enables or disables all filesystem modification handlers.
   *
   * @param enabled <code>true</code> to enable the handlers, <code>false</code> to disable the
   *     handlers
   */
  private void setFilesystemModificationHandlerEnabled(boolean enabled) {
    sharedIDEContext.setApplicationEventHandlersEnabled(
        ApplicationEventHandlerType.LOCAL_FILESYSTEM_MODIFICATION_HANDLER, enabled);
  }

  /**
   * Releases and drops the held background editor for the deleted file if present.
   *
   * @param deletedFile the deleted file
   */
  private void cleanUpBackgroundEditorPool(@NotNull IFile deletedFile) {
    editorManager.removeBackgroundEditorForFile(deletedFile);
  }
}
