package saros.intellij.ui.dialogs;

import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestFactory;
import com.intellij.diff.InvalidDiffRequestException;
import com.intellij.diff.merge.MergeRequest;
import com.intellij.diff.merge.MergeResult;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.concurrent.management.ConcurrentDocumentClient;
import saros.filesystem.IFile;
import saros.filesystem.LocalBackupUtil;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.eventhandler.IApplicationEventHandler.ApplicationEventHandlerType;
import saros.intellij.eventhandler.filesystem.LocalFilesystemModificationHandler;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.runtime.FilesystemRunner;
import saros.intellij.ui.util.NotificationPanel;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.negotiation.presync.PreSyncMergeHelper;
import saros.negotiation.presync.PreSyncMergeItem;
import saros.session.ISarosSession;

/**
 * Sequentially opens IntelliJ's native 3-way merge dialog for each {@link PreSyncMergeItem}
 * captured during incoming resource negotiation, keeping the EDT responsive and never blocking
 * {@code DispatchContext}.
 */
public final class PreSyncMergeRunner {

  private static final Logger log = Logger.getLogger(PreSyncMergeRunner.class);

  private PreSyncMergeRunner() {
    // utility class
  }

  /**
   * Schedules sequential processing of {@code items} on the EDT after negotiation completes with
   * {@code Status.OK}.
   */
  public static void runOnEdt(
      @Nullable Project fallbackProject,
      @NotNull ISarosSession session,
      @NotNull List<PreSyncMergeItem> items,
      @NotNull Map<String, LocalSyncStateStore.Binding> bindings) {
    if (items.isEmpty()) {
      return;
    }
    List<PreSyncMergeItem> snapshot = List.copyOf(items);
    ApplicationManager.getApplication()
        .invokeLater(() -> processItem(fallbackProject, session, snapshot, 0, bindings));
  }

  private static void processItem(
      @Nullable Project fallbackProject,
      @NotNull ISarosSession session,
      @NotNull List<PreSyncMergeItem> items,
      int index,
      @NotNull Map<String, LocalSyncStateStore.Binding> bindings) {
    if (index >= items.size()) {
      return;
    }

    PreSyncMergeItem item = items.get(index);
    Runnable next =
        () ->
            ApplicationManager.getApplication()
                .invokeLater(
                    () -> processItem(fallbackProject, session, items, index + 1, bindings));

    if (!(item.getReferencePoint() instanceof IntellijReferencePoint)) {
      log.warn("Skipping Pre-Sync merge for non-IntelliJ reference point: " + item.getPortablePath());
      next.run();
      return;
    }

    IntellijReferencePoint refPoint = (IntellijReferencePoint) item.getReferencePoint();
    Project project = resolveProject(refPoint, fallbackProject);
    Path rootPath = resolveRootPath(item, refPoint);
    LocalSyncStateStore.Binding binding = bindings.get(item.getReferencePointId());

    if (rootPath == null) {
      log.warn("Skipping Pre-Sync merge without local root path: " + item.getPortablePath());
      next.run();
      return;
    }

    Path relPath = item.getRelativePath();
    Path absPath = rootPath.resolve(relPath).normalize();

    if (project == null || project.isDisposed()) {
      log.warn(
          "Project disposed before Pre-Sync merge for "
              + item.getPortablePath()
              + "; saving local backup.");
      saveBackupAndAdvance(session, refPoint, rootPath, relPath, absPath, item, binding, next);
      return;
    }

    VirtualFile virtualFile = resolveVirtualFile(refPoint, item, absPath);
    if (virtualFile == null) {
      log.warn(
          "Could not resolve VirtualFile for Pre-Sync merge item "
              + item.getPortablePath()
              + "; saving local backup.");
      saveBackupAndAdvance(session, refPoint, rootPath, relPath, absPath, item, binding, next);
      return;
    }

    Charset charset =
        FilesystemRunner.runReadAction(
            () -> {
              Charset vfCharset = virtualFile.getCharset();
              return vfCharset != null ? vfCharset : StandardCharsets.UTF_8;
            });

    byte[] localBytes = item.getLocalBytes();
    byte[] remoteBytes = item.getRemoteBytes();
    byte[] baseBytes = PreSyncMergeHelper.computeCommonBaseBytes(localBytes, remoteBytes, charset);

    AtomicBoolean handled = new AtomicBoolean(false);
    try {
      MergeRequest request =
          DiffRequestFactory.getInstance()
              .createMergeRequest(
                  project,
                  virtualFile,
                  Arrays.asList(localBytes, baseBytes, remoteBytes),
                  "Saros Pre-Sync Merge: " + item.getPortablePath(),
                  Arrays.asList("Local (Your Changes)", "Merged Result", "Remote (Session)"),
                  result -> {
                    if (!handled.compareAndSet(false, true)) {
                      return;
                    }
                    if (result == MergeResult.RESOLVED
                        || result == MergeResult.LEFT
                        || result == MergeResult.RIGHT) {
                      applyMergedResultAndAdvance(
                          session, refPoint, virtualFile, relPath, absPath, binding, next);
                    } else {
                      saveBackupAndAdvance(
                          session, refPoint, rootPath, relPath, absPath, item, binding, next);
                    }
                  });
      DiffManager.getInstance().showMerge(project, request);
    } catch (InvalidDiffRequestException | RuntimeException e) {
      log.warn(
          "Could not open IntelliJ merge dialog for "
              + item.getPortablePath()
              + "; keeping remote file and saving local backup.",
          e);
      if (handled.compareAndSet(false, true)) {
        saveBackupAndAdvance(session, refPoint, rootPath, relPath, absPath, item, binding, next);
      }
    }
  }

  private static void applyMergedResultAndAdvance(
      @NotNull ISarosSession session,
      @NotNull IntellijReferencePoint refPoint,
      @NotNull VirtualFile virtualFile,
      @NotNull Path relPath,
      @NotNull Path absPath,
      @Nullable LocalSyncStateStore.Binding binding,
      @NotNull Runnable next) {
    FileDocumentManager fdm = FileDocumentManager.getInstance();
    Document document = fdm.getDocument(virtualFile);
    if (document != null) {
      ApplicationManager.getApplication().runWriteAction(() -> fdm.saveDocument(document));
    }

    IFile iFile = refPoint.getFile(relPath);
    ConcurrentDocumentClient cdc = session.getConcurrentDocumentClient();
    if (cdc != null) {
      cdc.reset(iFile);
    }

    ApplicationManager.getApplication()
        .executeOnPooledThread(
            () -> {
              try {
                LocalFilesystemModificationHandler.syncIncludedResource(
                    session, refPoint, virtualFile);
                if (binding != null && Files.isRegularFile(absPath)) {
                  LocalSyncStateStore.getDefaultInstance().updateFile(binding, relPath, absPath);
                }
              } catch (RuntimeException e) {
                log.error("Failed to broadcast merged Pre-Sync file " + relPath, e);
              } finally {
                next.run();
              }
            });
  }

  private static void saveBackupAndAdvance(
      @NotNull ISarosSession session,
      @NotNull IntellijReferencePoint refPoint,
      @NotNull Path rootPath,
      @NotNull Path relPath,
      @NotNull Path absPath,
      @NotNull PreSyncMergeItem item,
      @Nullable LocalSyncStateStore.Binding binding,
      @NotNull Runnable next) {
    ApplicationManager.getApplication()
        .executeOnPooledThread(
            () -> {
              SharedIDEContext ideContext = session.getComponent(SharedIDEContext.class);
              Path backupPath = null;
              try {
                if (ideContext != null) {
                  ideContext.setApplicationEventHandlersEnabled(
                      ApplicationEventHandlerType.LOCAL_FILESYSTEM_MODIFICATION_HANDLER, false);
                }
                backupPath =
                    LocalBackupUtil.createLocalBackup(
                        refPoint, rootPath, relPath, item.getLocalBytes());
              } catch (IOException e) {
                log.error("Failed to save local backup for " + item.getPortablePath(), e);
                NotificationPanel.showError(
                    "Could not save local backup for '"
                        + item.getPortablePath()
                        + "': "
                        + e.getMessage(),
                    "Saros Pre-Sync Merge");
              } finally {
                if (ideContext != null) {
                  ideContext.setApplicationEventHandlersEnabled(
                      ApplicationEventHandlerType.LOCAL_FILESYSTEM_MODIFICATION_HANDLER, true);
                }
              }

              try {
                Path parent = absPath.getParent();
                if (parent != null) {
                  LocalFileSystem.getInstance().refreshAndFindFileByNioFile(parent);
                }
                if (backupPath != null) {
                  LocalFileSystem.getInstance().refreshAndFindFileByNioFile(backupPath);
                  NotificationPanel.showInformation(
                      "Kept remote '"
                          + item.getPortablePath()
                          + "' and saved backup to '"
                          + backupPath.getFileName()
                          + "'.",
                      "Saros Pre-Sync Merge");
                }
                if (binding != null && Files.isRegularFile(absPath)) {
                  LocalSyncStateStore.getDefaultInstance().updateFile(binding, relPath, absPath);
                }
              } finally {
                next.run();
              }
            });
  }

  @Nullable
  private static Project resolveProject(
      @NotNull IntellijReferencePoint refPoint, @Nullable Project fallbackProject) {
    Project rpProject = refPoint.getProject();
    if (rpProject != null && !rpProject.isDisposed()) {
      return rpProject;
    }
    return (fallbackProject != null && !fallbackProject.isDisposed()) ? fallbackProject : null;
  }

  @Nullable
  private static Path resolveRootPath(
      @NotNull PreSyncMergeItem item, @NotNull IntellijReferencePoint refPoint) {
    if (item.getLocalRootPath() != null) {
      return item.getLocalRootPath();
    }
    VirtualFile rootVf = refPoint.getVirtualFile();
    return rootVf != null ? Paths.get(rootVf.getPath()).normalize() : null;
  }

  @Nullable
  private static VirtualFile resolveVirtualFile(
      @NotNull IntellijReferencePoint refPoint,
      @NotNull PreSyncMergeItem item,
      @NotNull Path absPath) {
    VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(absPath);
    if (vf != null) {
      return vf;
    }
    VirtualFile rootVf = refPoint.getVirtualFile();
    return rootVf != null ? rootVf.findFileByRelativePath(item.getPortablePath()) : null;
  }
}
