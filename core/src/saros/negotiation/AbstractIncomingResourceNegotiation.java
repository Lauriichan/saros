package saros.negotiation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.Future;
import org.apache.commons.io.IOUtils;
import org.apache.log4j.Logger;
import org.jivesoftware.smack.packet.Packet;
import saros.communication.extensions.ResourceNegotiationMissingFilesExtension;
import saros.communication.extensions.StartActivityQueuingRequest;
import saros.communication.extensions.StartActivityQueuingResponse;
import saros.exceptions.LocalCancellationException;
import saros.exceptions.SarosCancellationException;
import saros.filesystem.FileSystem;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.IWorkspace;
import saros.filesystem.LocalBackupUtil;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.filesystem.checksum.IChecksumCache;
import saros.util.PathUtils;
import saros.monitoring.IProgressMonitor;
import saros.monitoring.SubProgressMonitor;
import saros.negotiation.NegotiationTools.CancelOption;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.negotiation.presync.PreSyncMergeItem;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.PreSyncPlanner;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.PacketCollector;
import saros.net.xmpp.JID;
import saros.net.xmpp.filetransfer.XMPPFileTransferManager;
import saros.net.xmpp.filetransfer.XMPPFileTransferRequest;
import saros.observables.FileReplacementInProgressObservable;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;

// MAJOR TODO refactor this class !!!

/**
 * Handles incoming ResourceNegotiations except for the actual file transfer.
 *
 * <p>Concrete implementations need to provide an implementation to exchange the calculated
 * differences. This class only provides the initial setup and calculation.
 */
public abstract class AbstractIncomingResourceNegotiation extends ResourceNegotiation {

  private static final Logger log = Logger.getLogger(AbstractIncomingResourceNegotiation.class);

  private static int MONITOR_WORK_SCALE = 1000;

  private final Map<String, ResourceNegotiationData> resourceNegotiationData;

  protected final FileReplacementInProgressObservable fileReplacementInProgressObservable;

  protected boolean running;

  private PacketCollector startActivityQueuingRequestCollector;

  protected Future<XMPPFileTransferRequest> expectedTransfer;

  private Map<String, PreSyncPlan> preSyncPlans;

  private Map<String, LocalSyncStateStore.Binding> syncStateBindings;

  private LocalSyncStateStore syncStateStore;

  private final List<PreSyncMergeItem> pendingMergeItems = new ArrayList<>();

  public AbstractIncomingResourceNegotiation(
      final JID peer, //
      final String negotiationID, //
      final List<ResourceNegotiationData> resourceNegotiationData, //
      final ISarosSessionManager sessionManager, //
      final ISarosSession session, //
      final FileReplacementInProgressObservable fileReplacementInProgressObservable, //
      final IWorkspace workspace, //
      final IChecksumCache checksumCache, //
      final XMPPFileTransferManager fileTransferManager, //
      final ITransmitter transmitter, //
      final IReceiver receiver //
      ) {
    super(
        negotiationID,
        peer,
        sessionManager,
        session,
        workspace,
        checksumCache,
        fileTransferManager,
        transmitter,
        receiver);

    this.resourceNegotiationData = new HashMap<String, ResourceNegotiationData>();

    for (final ResourceNegotiationData data : resourceNegotiationData)
      this.resourceNegotiationData.put(data.getReferencePointID(), data);

    this.fileReplacementInProgressObservable = fileReplacementInProgressObservable;
  }

  /**
   * Starts the negotiation. The negotiation can be aborted by canceling the given monitor. The
   * execution of this method perform changes to the file system! It is the responsibility of the
   * caller to ensure that appropriate actions are performed to avoid unintended data loss, i.e this
   * method will do a best effort to backup altered data but no guarantee can be made in doing so!
   *
   * @param referencePointMapping mapping from remote reference point ids to the target local
   *     reference points
   * @throws IllegalArgumentException if either a reference point id is not valid or the referenced
   *     reference point for that id does not exist
   */
  public Status run(
      Map<String, IReferencePoint> referencePointMapping, final IProgressMonitor monitor) {

    checkReferencePointMapping(referencePointMapping);

    synchronized (this) {
      running = true;
    }

    observeMonitor(monitor);

    fileReplacementInProgressObservable.startReplacement();

    Exception exception = null;

    createCollectors();

    try {
      checkCancellation(CancelOption.NOTIFY_PEER);
      setup(monitor);

      pendingMergeItems.clear();
      applyExcludeLocalPlans(referencePointMapping);

      Map<String, Map<Path, byte[]>> localMergeSnapshots =
          captureLocalMergeSnapshots(referencePointMapping);

      List<FileList> missingFiles =
          synchronizeReferencePointStructures(
              referencePointMapping, computeLocalVsRemoteDiff(referencePointMapping, monitor));

      monitor.subTask("");

      transmitter.send(
          ISarosSession.SESSION_CONNECTION_ID,
          getPeer(),
          ResourceNegotiationMissingFilesExtension.PROVIDER.create(
              new ResourceNegotiationMissingFilesExtension(getSessionID(), getID(), missingFiles)));

      awaitActivityQueueingActivation(monitor);

      /*
       * the user who sends this ResourceNegotiation is now responsible for the
       * resources of the contained reference points
       */
      for (Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {
        final String referencePointID = entry.getKey();
        final IReferencePoint referencePoint = entry.getValue();
        /*
         * TODO Queuing responsibility should be moved to ResourceNegotiation, since its the only
         *  consumer of queuing functionality. This will enable a specific Queuing mechanism per
         *  TransferType (see github issue #137).
         */
        session.addReferencePointMapping(referencePointID, referencePoint);
        /* TODO change queuing to resource based queuing */
        session.enableQueuing(referencePoint);
      }

      /*
       * If we are the session's host and are receiving resources from a
       * non-host user, we need to notify all components that the user
       * already has these resources and can process (and send) activities
       * targeting them. Otherwise, activities generated while we are
       * still receiving the resource archive will get lost.
       *
       * FIXME: userStartedQueuing() needs a better name which is less
       * bound to its use in OutgoingResourceNegotiation.
       */
      if (session.isHost()) {
        session.userStartedQueuing(session.getUser(getPeer()));
      }

      transmitter.send(
          ISarosSession.SESSION_CONNECTION_ID,
          getPeer(),
          StartActivityQueuingResponse.PROVIDER.create(
              new StartActivityQueuingResponse(getSessionID(), getID())));

      checkCancellation(CancelOption.NOTIFY_PEER);

      transfer(monitor, referencePointMapping, missingFiles);

      checkCancellation(CancelOption.NOTIFY_PEER);

      /*
       * We are finished with the negotiation. Add all reference point resources
       * to the session.
       */
      for (Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {

        final String referencePointID = entry.getKey();
        final IReferencePoint referencePoint = entry.getValue();

        session.addSharedReferencePoint(referencePoint, referencePointID);
      }

      collectPendingMergeItems(referencePointMapping, localMergeSnapshots);
      persistInitialSyncState(referencePointMapping);
    } catch (Exception e) {
      exception = e;
    } finally {
      cleanup(monitor, referencePointMapping);
    }

    return terminate(exception);
  }

  /**
   * In preparation of the ResourceNegotiation, this setups a File Transfer Handler, used to receive
   * the incoming negotiation data.
   *
   * @param monitor monitor to show progress to the user
   * @throws SarosCancellationException
   */
  protected void setup(IProgressMonitor monitor) throws SarosCancellationException {
    if (fileTransferManager == null)
      throw new LocalCancellationException(
          "not connected to a XMPP server", CancelOption.DO_NOT_NOTIFY_PEER);

    expectedTransfer = fileTransferManager.addExpectedTransferRequest(TRANSFER_ID_PREFIX + getID());
  }

  /**
   * Handle the actual transfer. The negotiation can be aborted by canceling the given monitor.
   *
   * @param monitor monitor to show progress to the user
   * @param referencePointMapping mapping from remote reference point ids to the target local
   *     reference points
   * @param missingFiles files missing, that should be transferred and synchronized by this method
   *     call
   * @throws IOException, SarosCancellationException
   */
  protected abstract void transfer(
      IProgressMonitor monitor,
      Map<String, IReferencePoint> referencePointMapping,
      List<FileList> missingFiles)
      throws IOException, SarosCancellationException;

  /**
   * Cleanup ends the negotiation process, by disabling the reference point based queue and removes
   * acquired handlers during {@link #setup} and {@link #transfer}.
   *
   * @param monitor the progress monitor
   * @param referencePointMapping mapping of reference points
   */
  protected void cleanup(
      IProgressMonitor monitor, Map<String, IReferencePoint> referencePointMapping) {
    fileReplacementInProgressObservable.replacementDone();

    /*
     * TODO Queuing responsibility should be moved to ResourceNegotiation, since its the only
     *  consumer of queuing functionality. This will enable a specific Queuing mechanism per
     *  TransferType (see github issue #137).
     */
    for (IReferencePoint referencePoint : referencePointMapping.values())
      session.disableQueuing(referencePoint);

    // only needed for error cases
    if (expectedTransfer != null) expectedTransfer.cancel(false);

    deleteCollectors();
    monitor.done();
  }

  /**
   * Returns the {@link ResourceNegotiationData negotiation data} for all reference points which are
   * part of this negotiation.
   *
   * @return negotiation data for all reference points which are part of this negotiation.
   */
  public List<ResourceNegotiationData> getResourceNegotiationData() {
    return new ArrayList<ResourceNegotiationData>(resourceNegotiationData.values());
  }

  /**
   * Returns the {@link ResourceNegotiationData negotiation data} for the given reference poin id.
   *
   * @return negotiation data for the given reference point id or <code>null</code> if no
   *     negotiation data exists for the given id.
   */
  public ResourceNegotiationData getResourceNegotiationData(final String id) {
    return resourceNegotiationData.get(id);
  }

  /** Optional per-reference-point Pre-Sync resolution plans (default {@code null}). */
  public void setPreSyncPlans(Map<String, PreSyncPlan> preSyncPlans) {
    this.preSyncPlans = preSyncPlans == null ? null : new HashMap<>(preSyncPlans);
  }

  /** Optional per-reference-point local sync-state bindings (default {@code null}). */
  public void setSyncStateBindings(Map<String, LocalSyncStateStore.Binding> syncStateBindings) {
    this.syncStateBindings = syncStateBindings == null ? null : new HashMap<>(syncStateBindings);
  }

  /** Optional override store for sync-state persistence (defaults to default instance). */
  public void setSyncStateStore(LocalSyncStateStore syncStateStore) {
    this.syncStateStore = syncStateStore;
  }

  /**
   * Returns snapshots of files marked {@link saros.negotiation.presync.FileSyncResolution#MERGE}
   * whose local and transferred remote bytes differ.
   */
  public List<PreSyncMergeItem> getPendingMergeItems() {
    return Collections.unmodifiableList(new ArrayList<>(pendingMergeItems));
  }

  private Map<String, Map<Path, byte[]>> captureLocalMergeSnapshots(
      Map<String, IReferencePoint> referencePointMapping) {
    if (preSyncPlans == null || preSyncPlans.isEmpty()) {
      return Collections.emptyMap();
    }
    Map<String, Map<Path, byte[]>> snapshots = new HashMap<>();
    for (Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {
      String id = entry.getKey();
      PreSyncPlan plan = getPreSyncPlan(id);
      if (plan == null || plan.getMergePaths().isEmpty()) {
        continue;
      }
      IReferencePoint refPoint = entry.getValue();
      LocalSyncStateStore.Binding binding =
          syncStateBindings == null ? null : syncStateBindings.get(id);
      Path rootPath = binding == null ? null : binding.getLocalRootPath();
      Map<Path, byte[]> fileBytes = new HashMap<>();
      for (Path relPath : plan.getMergePaths()) {
        byte[] bytes = readFileBytes(refPoint, rootPath, relPath);
        if (bytes != null) {
          fileBytes.put(relPath, bytes);
        }
      }
      if (!fileBytes.isEmpty()) {
        snapshots.put(id, fileBytes);
      }
    }
    return snapshots;
  }

  private void collectPendingMergeItems(
      Map<String, IReferencePoint> referencePointMapping,
      Map<String, Map<Path, byte[]>> localMergeSnapshots) {
    if (localMergeSnapshots == null || localMergeSnapshots.isEmpty()) {
      return;
    }
    for (Entry<String, Map<Path, byte[]>> entry : localMergeSnapshots.entrySet()) {
      String id = entry.getKey();
      IReferencePoint refPoint = referencePointMapping.get(id);
      if (refPoint == null) {
        continue;
      }
      LocalSyncStateStore.Binding binding =
          syncStateBindings == null ? null : syncStateBindings.get(id);
      Path rootPath = binding == null ? null : binding.getLocalRootPath();
      for (Entry<Path, byte[]> fileEntry : entry.getValue().entrySet()) {
        Path relPath = fileEntry.getKey();
        byte[] localBytes = fileEntry.getValue();
        byte[] remoteBytes = readFileBytes(refPoint, rootPath, relPath);
        if (remoteBytes == null || !LocalBackupUtil.contentDiffers(localBytes, remoteBytes)) {
          continue;
        }
        pendingMergeItems.add(
            new PreSyncMergeItem(id, refPoint, rootPath, relPath, localBytes, remoteBytes));
      }
    }
  }

  private static byte[] readFileBytes(IReferencePoint refPoint, Path rootPath, Path relPath) {
    if (rootPath != null) {
      Path abs = rootPath.resolve(relPath);
      if (Files.isRegularFile(abs)) {
        try {
          return Files.readAllBytes(abs);
        } catch (IOException e) {
          log.warn("Could not read merge snapshot from " + abs + ": " + e.getMessage());
          return null;
        }
      }
    }
    if (refPoint != null) {
      saros.filesystem.IFile file = refPoint.getFile(relPath);
      if (file != null && file.exists()) {
        InputStream in = null;
        try {
          in = file.getContents();
          return IOUtils.toByteArray(in);
        } catch (IOException e) {
          log.warn("Could not read merge snapshot from " + file + ": " + e.getMessage());
          return null;
        } finally {
          IOUtils.closeQuietly(in);
        }
      }
    }
    return null;
  }

  private LocalSyncStateStore effectiveSyncStateStore() {
    return syncStateStore != null ? syncStateStore : LocalSyncStateStore.getDefaultInstance();
  }

  private PreSyncPlan getPreSyncPlan(String referencePointId) {
    return preSyncPlans == null ? null : preSyncPlans.get(referencePointId);
  }

  private void applyExcludeLocalPlans(Map<String, IReferencePoint> referencePointMapping) {
    if (preSyncPlans == null || preSyncPlans.isEmpty()) {
      return;
    }
    for (Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {
      String id = entry.getKey();
      PreSyncPlan plan = getPreSyncPlan(id);
      if (plan == null || plan.getExcludeLocalPaths().isEmpty()) {
        continue;
      }
      IReferencePoint refPoint = entry.getValue();
      LocalSyncStateStore.Binding binding =
          syncStateBindings == null ? null : syncStateBindings.get(id);
      Path rootPath = binding == null ? null : binding.getLocalRootPath();
      for (Path relPath : plan.getExcludeLocalPaths()) {
        ShareSelectionRegistry.excludeResource(refPoint, rootPath, relPath);
      }
    }
  }

  private void persistInitialSyncState(Map<String, IReferencePoint> referencePointMapping) {
    if (syncStateBindings == null || syncStateBindings.isEmpty()) {
      return;
    }
    LocalSyncStateStore store = effectiveSyncStateStore();
    for (Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {
      String id = entry.getKey();
      IReferencePoint refPoint = entry.getValue();
      LocalSyncStateStore.Binding binding = syncStateBindings.get(id);
      if (binding == null) {
        continue;
      }
      PreSyncPlan plan = getPreSyncPlan(id);
      Set<Path> skipPaths = new HashSet<>();
      if (plan != null) {
        skipPaths.addAll(plan.getPushPaths());
        skipPaths.addAll(plan.getExcludeLocalPaths());
      }
      ShareSelectionFilter filter = ShareSelectionRegistry.getFilter(refPoint);
      Map<String, LocalSyncStateStore.StoredChecksum> checksums =
          PreSyncPlanner.computeSnapshotChecksums(
              refPoint, binding.getLocalRootPath(), filter, skipPaths);
      LocalSyncStateStore.SyncStateSnapshot existing = store.load(binding);
      store.save(
          binding,
          new LocalSyncStateStore.SyncStateSnapshot(
              checksums, existing.getLastSyncedEventId(), existing.getLastSyncedAuditGeneration()));
      store.registerBinding(refPoint, binding);
    }
  }

  @Override
  protected void executeCancellation() {

    /*
     * Remove the entries from the mapping in the SarosSession.
     *
     * Stefan Rossbach 28.12.2012: This will not gain you anything because
     * the reference point is marked as shared on the remote side and so will never
     * be able to be shared again to us. Again the whole architecture does
     * currently NOT support cancellation of the resource negotiation
     * properly !
     */
    // for (Entry<String, IProject> entry : localProjectMapping.entrySet())
    // {
    // session.removeProjectMapping(entry.getKey(), entry.getValue());
    // }

    // // The session might have been stopped already, if not we will stop
    // it.
    // if (session.getProjectResourcesMapping().keySet().isEmpty()
    // || session.getRemoteUsers().isEmpty())
    // sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);

    if (!session.isHost() || session.getRemoteUsers().isEmpty())
      sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
  }

  @Override
  public synchronized boolean remoteCancel(String errorMsg) {
    if (!super.remoteCancel(errorMsg)) return false;

    if (!running) terminate(null);

    return true;
  }

  @Override
  public synchronized boolean localCancel(String errorMsg, CancelOption cancelOption) {
    if (!super.localCancel(errorMsg, cancelOption)) return false;

    if (!running) terminate(null);

    return true;
  }

  /**
   * Computes the differences (files and folders) between the local and the remote side for the
   * given reference point mapping.
   *
   * @param localReferencePointMapping the local reference point mapping to use
   * @param monitor the progress monitor
   * @return list of differences (one for each reference point) between the local and the remote
   *     side.
   * @throws SarosCancellationException
   * @throws IOException
   */
  protected Map<String, FileListDiff> computeLocalVsRemoteDiff(
      final Map<String, IReferencePoint> localReferencePointMapping, final IProgressMonitor monitor)
      throws SarosCancellationException, IOException {

    log.debug(this + " : computing file and folder differences");

    monitor.beginTask(
        "Computing reference point difference(s)...",
        localReferencePointMapping.size() * MONITOR_WORK_SCALE);

    final Map<String, FileListDiff> result = new HashMap<String, FileListDiff>();

    for (final Entry<String, IReferencePoint> entry : localReferencePointMapping.entrySet()) {

      final String id = entry.getKey();
      final IReferencePoint referencePoint = entry.getValue();

      final FileList localReferencePointFileList =
          FileListFactory.createFileList(
              referencePoint,
              checksumCache,
              new SubProgressMonitor(
                  monitor, 1 * MONITOR_WORK_SCALE, SubProgressMonitor.SUPPRESS_BEGINTASK));

      final ResourceNegotiationData data = getResourceNegotiationData(id);

      final FileList remoteFileList =
          filterRemoteFileList(data.getFileList(), ShareSelectionRegistry.getFilter(referencePoint));

      final FileListDiff diff = FileListDiff.diff(localReferencePointFileList, remoteFileList);

      checkCancellation(CancelOption.NOTIFY_PEER);

      result.put(id, diff);
    }

    monitor.done();

    return result;
  }

  /**
   * Returns a filtered copy of {@code remoteFileList} containing only entries allowed by {@code
   * filter}. Parent directories of included files are preserved automatically by {@link FileList}.
   * If {@code filter} is {@code null} or empty, {@code remoteFileList} is returned as-is.
   */
  static FileList filterRemoteFileList(
      final FileList remoteFileList, final ShareSelectionFilter filter) {
    if (remoteFileList == null || filter == null || filter.isEmpty()) {
      return remoteFileList;
    }

    final FileList filtered = FileListFactory.createEmptyFileList();
    filtered.setReferencePointID(remoteFileList.getReferencePointID());
    for (final String encoding : remoteFileList.getEncodings()) {
      filtered.addEncoding(encoding);
    }

    for (final String path : remoteFileList.getPaths()) {
      final boolean isDirectory = path.endsWith(FileList.DIR_SEPARATOR);
      final String normalized =
          isDirectory ? path.substring(0, path.length() - 1) : path;

      if (normalized.isEmpty()) {
        continue;
      }

      if (!filter.apply(PathUtils.fromPortableString(normalized), false)) {
        filtered.addPath(normalized, remoteFileList.getMetaData(normalized), isDirectory);
      }
    }

    return filtered;
  }

  /**
   * Synchronize the reference point structures, deleting files and folders that are not present on
   * the remote side and creating empty folders that do not exists and the local side.
   *
   * @param localReferencePointMapping
   * @param diffs
   * @return list of file lists (each for every reference point) containing the missing files that
   *     are not present on the local side.
   * @throws IOException
   */
  protected List<FileList> synchronizeReferencePointStructures(
      final Map<String, IReferencePoint> localReferencePointMapping,
      final Map<String, FileListDiff> diffs)
      throws IOException {

    log.debug(this + " : deleting files and folders, creating empty folders");

    final List<FileList> result = new ArrayList<FileList>();

    for (final Entry<String, IReferencePoint> entry : localReferencePointMapping.entrySet()) {

      final String id = entry.getKey();
      final IReferencePoint referencePoint = entry.getValue();

      final FileListDiff diff = diffs.get(id);
      final PreSyncPlan plan = getPreSyncPlan(id);
      final Set<String> protectedPaths = new HashSet<>();
      final Set<String> protectedDirs = new HashSet<>();
      if (plan != null) {
        collectProtectedPaths(plan.getPushPaths(), protectedPaths, protectedDirs);
        collectProtectedPaths(plan.getExcludeLocalPaths(), protectedPaths, protectedDirs);
      }

      final List<String> resourcesToDelete =
          new ArrayList<String>(diff.getRemovedFiles().size() + diff.getRemovedFolders().size());

      resourcesToDelete.addAll(diff.getRemovedFiles());
      resourcesToDelete.addAll(diff.getRemovedFolders());

      Collections.sort(resourcesToDelete, Collections.reverseOrder());

      for (final String path : resourcesToDelete) {
        if (isProtectedPath(path, protectedPaths, protectedDirs)) {
          continue;
        }
        final IResource resource = getResource(referencePoint, path);

        if (resource.exists()) {

          if (log.isTraceEnabled()) log.trace("deleting resource: " + resource);

          resource.delete();
        }
      }

      for (final String path : diff.getAddedFolders()) {
        final IFolder folder = referencePoint.getFolder(path);

        if (!folder.exists()) {

          if (log.isTraceEnabled()) log.trace("creating folder(s): " + folder);

          FileSystem.createFolder(folder);
        }
      }

      final List<String> missingFiles = new ArrayList<String>();

      missingFiles.addAll(diff.getAddedFiles());
      missingFiles.addAll(diff.getAlteredFiles());
      if (!protectedPaths.isEmpty()) {
        missingFiles.removeIf(path -> isProtectedPath(path, protectedPaths, protectedDirs));
      }

      log.debug(this + " : " + missingFiles.size() + " file(s) must be synchronized");

      /*
       * We send an empty file list to the host as a notification that we
       * do not need any files for the given reference point.
       */
      final FileList fileList =
          missingFiles.isEmpty()
              ? FileListFactory.createEmptyFileList()
              : FileListFactory.createFileList(missingFiles);

      fileList.setReferencePointID(id);

      result.add(fileList);
    }

    return result;
  }

  /**
   * Waits for the activity queuing request from the remote side.
   *
   * @param monitor
   */
  protected void awaitActivityQueueingActivation(IProgressMonitor monitor)
      throws SarosCancellationException {

    monitor.beginTask(
        "Waiting for " + getPeer().getName() + " to continue the resource negotiation...",
        IProgressMonitor.UNKNOWN);

    Packet packet = collectPacket(startActivityQueuingRequestCollector, PACKET_TIMEOUT);

    if (packet == null)
      throw new LocalCancellationException(
          "received no response from "
              + getPeer()
              + " while waiting to continue the resource negotiation",
          CancelOption.DO_NOT_NOTIFY_PEER);

    monitor.done();
  }

  protected void createCollectors() {
    startActivityQueuingRequestCollector =
        receiver.createCollector(
            StartActivityQueuingRequest.PROVIDER.getPacketFilter(getSessionID(), getID()));
  }

  protected void deleteCollectors() {
    startActivityQueuingRequestCollector.cancel();
  }

  protected void checkReferencePointMapping(final Map<String, IReferencePoint> mapping) {

    for (final Entry<String, IReferencePoint> entry : mapping.entrySet()) {

      final String id = entry.getKey();
      final IReferencePoint referencePoint = entry.getValue();

      final ResourceNegotiationData data = getResourceNegotiationData(id);

      if (data == null) throw new IllegalArgumentException("invalid reference point id: " + id);

      if (!referencePoint.exists())
        throw new IllegalArgumentException("reference point does not exist: " + referencePoint);
    }
  }

  protected IResource getResource(IReferencePoint referencePoint, String path) {
    if (path.endsWith(FileList.DIR_SEPARATOR)) return referencePoint.getFolder(path);
    else return referencePoint.getFile(path);
  }

  private static void collectProtectedPaths(
      Set<Path> paths, Set<String> protectedPaths, Set<String> protectedDirs) {
    for (Path path : paths) {
      String portable = PathUtils.toPortableString(path);
      if (portable.isEmpty()) {
        continue;
      }
      protectedPaths.add(portable);
      Path parent = path.normalize().getParent();
      while (parent != null && !PathUtils.isEmpty(parent)) {
        String parentPortable = PathUtils.toPortableString(parent);
        if (!parentPortable.isEmpty()) {
          protectedDirs.add(
              parentPortable.endsWith(FileList.DIR_SEPARATOR)
                  ? parentPortable
                  : parentPortable + FileList.DIR_SEPARATOR);
        }
        parent = parent.getParent();
      }
    }
  }

  private static boolean isProtectedPath(
      String path, Set<String> protectedPaths, Set<String> protectedDirs) {
    if (protectedPaths.isEmpty()) {
      return false;
    }
    String normalized =
        path.endsWith(FileList.DIR_SEPARATOR) ? path.substring(0, path.length() - 1) : path;
    if (protectedPaths.contains(normalized) || protectedDirs.contains(path)) {
      return true;
    }
    for (String protectedEntry : protectedPaths) {
      if (normalized.startsWith(protectedEntry + FileList.DIR_SEPARATOR)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public String toString() {
    return "IPN [remote side: " + getPeer() + "]";
  }
}
