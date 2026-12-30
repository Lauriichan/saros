package saros.resource_change_handlers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.ui.PlatformUI;
import saros.activities.FileActivity;
import saros.activities.IActivity;
import saros.editor.EditorManager;
import saros.filesystem.IReferencePoint;
import saros.filesystem.LocalBackupUtil;
import saros.filesystem.ResourceConverter;
import saros.repackaged.picocontainer.Startable;
import saros.session.AbstractActivityConsumer;
import saros.session.ISarosSession;
import saros.session.ShareSelectionManager;
import saros.session.ShareSelectionManager.IShareSelectionListener;
import saros.session.User;
import saros.ui.util.SWTUtils;
import saros.util.CoreUtils;
import saros.util.FileUtils;
import saros.util.PathUtils;

public class FileActivityConsumer extends AbstractActivityConsumer implements Startable {

  private static final Logger log = Logger.getLogger(FileActivityConsumer.class);
  private static final String SHARED_DECORATOR_ID = "saros.ui.decorators.SharedResourceDecorator";

  private final ISarosSession session;
  private final SharedResourcesManager resourceChangeListener;
  private final EditorManager editorManager;
  private final ShareSelectionManager injectedShareSelectionManager;

  private ShareSelectionManager shareSelectionManager;

  private final IShareSelectionListener shareSelectionListener =
      new IShareSelectionListener() {
        @Override
        public void resourceExcluded(saros.filesystem.IResource resource, User source, boolean isLocal) {
          if (editorManager != null) {
            editorManager.detachResource(resource);
          }
          refreshSharedDecorator();
        }

        @Override
        public void resourceIncluded(saros.filesystem.IResource resource, User source, boolean isLocal) {
          refreshSharedDecorator();
          if (editorManager != null) {
            editorManager.reattachOpenResource(resource);
          }
        }
      };

  public FileActivityConsumer(
      final ISarosSession session,
      final SharedResourcesManager resourceChangeListener,
      final EditorManager editorManager) {
    this(session, resourceChangeListener, editorManager, null);
  }

  public FileActivityConsumer(
      final ISarosSession session,
      final SharedResourcesManager resourceChangeListener,
      final EditorManager editorManager,
      final ShareSelectionManager shareSelectionManager) {

    this.session = session;
    this.resourceChangeListener = resourceChangeListener;
    this.editorManager = editorManager;
    this.injectedShareSelectionManager = shareSelectionManager;
  }

  @Override
  public void start() {
    session.addActivityConsumer(this, Priority.ACTIVE);
    shareSelectionManager =
        injectedShareSelectionManager != null
            ? injectedShareSelectionManager
            : (session != null ? session.getComponent(ShareSelectionManager.class) : null);
    if (shareSelectionManager != null) {
      shareSelectionManager.setReferencePointRootResolver(FileActivityConsumer::resolveRootPath);
      shareSelectionManager.addListener(shareSelectionListener);
    }
  }

  @Override
  public void stop() {
    if (shareSelectionManager != null) {
      shareSelectionManager.removeListener(shareSelectionListener);
      shareSelectionManager.setReferencePointRootResolver(null);
      shareSelectionManager = null;
    }
    session.removeActivityConsumer(this);
  }

  private static Path resolveRootPath(IReferencePoint refPoint) {
    if (refPoint == null) {
      return null;
    }
    IContainer delegate = ResourceConverter.getDelegate(refPoint);
    IPath location = delegate != null ? delegate.getLocation() : null;
    return location != null ? location.toFile().toPath() : null;
  }

  private static void refreshSharedDecorator() {
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          if (PlatformUI.isWorkbenchRunning()) {
            PlatformUI.getWorkbench().getDecoratorManager().update(SHARED_DECORATOR_ID);
          }
        });
  }

  static boolean shouldCreateBackup(int dialogReturnCode) {
    return dialogReturnCode != 0;
  }

  static String formatOverwriteMessage(User sender, saros.filesystem.IFile sarosFile) {
    String senderName = sender != null ? CoreUtils.determineUserDisplayName(sender) : "A peer";
    if (senderName == null || senderName.isEmpty()) {
      senderName = sender != null && sender.getJID() != null ? sender.getJID().getBase() : "A peer";
    }
    String projectName =
        sarosFile.getReferencePoint() != null ? sarosFile.getReferencePoint().getName() : "";
    String relPath = PathUtils.toPortableString(sarosFile.getReferencePointRelativePath());
    return senderName
        + " wants to add '"
        + projectName
        + "/"
        + relPath
        + "' to the Saros session.\n\n"
        + "This file already exists locally with different content and will be overwritten.";
  }

  @Override
  public void exec(IActivity activity) {
    if (!(activity instanceof FileActivity)) return;

    try {
      if (log.isTraceEnabled()) log.trace("executing file activity: " + activity);

      resourceChangeListener.suspend();
      super.exec(activity);
    } finally {
      resourceChangeListener.resume();
    }
  }

  @Override
  public void receive(FileActivity activity) {
    try {
      handleFileActivity(activity);

    } catch (CoreException
        | IOException
        | UnsupportedCharsetException
        | IllegalCharsetNameException e) {

      log.error("failed to execute file activity: " + activity, e);
    }
  }

  private void handleFileActivity(FileActivity activity)
      throws CoreException, IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    if (activity.isRecovery()) {
      handleFileRecovery(activity);
      return;
    }

    // TODO check if we should open / close existing editors here too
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
    }
  }

  private void handleFileRecovery(FileActivity activity)
      throws CoreException, IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    saros.filesystem.IFile file = activity.getResource();

    log.debug("performing recovery for file: " + file);

    /*
     * We have to save the editor or otherwise the internal buffer is not
     * flushed and so replacing the file on disk will have NO impact on the
     * actual content !
     */
    editorManager.saveLazy(file);

    boolean editorWasOpen = editorManager.isOpenEditor(file);

    if (editorWasOpen) editorManager.closeEditor(file);

    FileActivity.Type type = activity.getType();

    try {
      if (type == FileActivity.Type.CREATED) handleFileCreation(activity);
      else if (type == FileActivity.Type.REMOVED) handleFileDeletion(activity);
      else log.warn("performing recovery for type " + type + " is not supported");
    } finally {

      // TODO why does Jupiter not process the activities by itself ?

      /*
       * always reset Jupiter algorithm, because upon receiving that
       * activity, it was already reset on the host side
       */
      session.getConcurrentDocumentClient().reset(file);
    }

    if (editorWasOpen && type != FileActivity.Type.REMOVED) editorManager.openEditor(file, true);
  }

  private void handleFileMove(FileActivity activity)
      throws CoreException, IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    final IFile fileDestination = ResourceConverter.getDelegate(activity.getResource());

    final IFile fileToMove = ResourceConverter.getDelegate(activity.getOldResource());

    FileUtils.mkdirs(fileDestination);

    FileUtils.move(fileDestination.getFullPath(), fileToMove);

    if (activity.getContent() == null) return;

    handleFileCreation(activity);
  }

  private void handleFileDeletion(FileActivity activity) throws CoreException {
    saros.filesystem.IFile fileWrapper = activity.getResource();

    editorManager.closeEditor(fileWrapper, false);

    final IFile file = ResourceConverter.getDelegate(fileWrapper);

    if (file.exists()) FileUtils.delete(file);
    else log.warn("could not delete file " + file + " because it does not exist");
  }

  private void handleFileCreation(FileActivity activity)
      throws CoreException, IOException, IllegalCharsetNameException, UnsupportedCharsetException {

    saros.filesystem.IFile sarosFile = activity.getResource();

    final IFile file = ResourceConverter.getDelegate(sarosFile);

    final String encoding = activity.getEncoding();
    final byte[] newContent = activity.getContent();

    boolean exists = file.exists();
    byte[] actualContent = null;
    boolean editorWasOpen = exists && editorManager != null && editorManager.isOpenEditor(sarosFile);

    if (exists) {
      if (editorWasOpen) {
        String openText = editorManager.getContent(sarosFile);
        if (openText != null) {
          Charset charset =
              encoding != null ? Charset.forName(encoding) : StandardCharsets.UTF_8;
          actualContent = openText.getBytes(charset);
        }
      }
      if (actualContent == null) {
        actualContent = FileUtils.getLocalFileContent(file);
      }
    }

    boolean remoteIncludeOverwrote = false;
    if (!Arrays.equals(newContent, actualContent)) {
      if (exists
          && actualContent != null
          && LocalBackupUtil.contentDiffers(actualContent, newContent)) {
        ShareSelectionManager ssm =
            shareSelectionManager != null
                ? shareSelectionManager
                : (session != null ? session.getComponent(ShareSelectionManager.class) : null);
        Optional<User> pendingSource =
            ssm != null ? ssm.findPendingRemoteIncludeSource(sarosFile) : Optional.empty();
        if (pendingSource.isPresent()) {
          remoteIncludeOverwrote = true;
          final String message = formatOverwriteMessage(pendingSource.get(), sarosFile);
          final AtomicInteger choice = new AtomicInteger(1);
          SWTUtils.runSafeSWTSync(
              log,
              () -> {
                MessageDialog dialog =
                    new MessageDialog(
                        SWTUtils.getShell(),
                        "Saros: Overwrite Local File?",
                        null,
                        message,
                        MessageDialog.WARNING,
                        new String[] {"Ok", "Ok & Backup"},
                        0);
                choice.set(dialog.open());
              });
          if (shouldCreateBackup(choice.get())) {
            Path rootPath = resolveRootPath(sarosFile.getReferencePoint());
            if (rootPath != null) {
              LocalBackupUtil.createLocalBackup(
                  sarosFile.getReferencePoint(),
                  rootPath,
                  sarosFile.getReferencePointRelativePath(),
                  actualContent);
              IContainer parent = file.getParent();
              if (parent != null && parent.exists()) {
                parent.refreshLocal(IResource.DEPTH_ONE, null);
              }
              refreshSharedDecorator();
            } else {
              log.warn("Could not resolve root path to create local backup for " + sarosFile);
            }
          }
        }
      }

      if (editorWasOpen) {
        editorManager.closeEditor(sarosFile, false);
        try {
          FileUtils.writeFile(new ByteArrayInputStream(newContent), file);
          if (encoding != null) sarosFile.setCharset(encoding);
        } finally {
          if (session != null && session.getConcurrentDocumentClient() != null) {
            session.getConcurrentDocumentClient().reset(sarosFile);
          }
        }
        editorManager.openEditor(sarosFile, true);
        return;
      }

      FileUtils.writeFile(new ByteArrayInputStream(newContent), file);
    } else {
      log.debug("FileActivity " + activity + " dropped (same content)");
    }

    if (encoding != null) sarosFile.setCharset(encoding);

    if (!exists) {
      IContainer parent = file.getParent();
      if (parent != null && parent.exists()) {
        parent.refreshLocal(IResource.DEPTH_ONE, null);
      }
    }
  }
}
