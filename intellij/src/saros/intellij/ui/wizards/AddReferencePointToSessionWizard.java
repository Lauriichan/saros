package saros.intellij.ui.wizards;

import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.PerformInBackgroundOption;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.JBUI;
import java.awt.Dimension;
import java.awt.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.filesystem.checksum.IChecksumCache;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.editor.DocumentAPI;
import saros.intellij.editor.ProjectAPI;
import saros.intellij.eventhandler.filesystem.LocalFilesystemModificationHandler;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.runtime.FilesystemRunner;
import saros.intellij.ui.Messages;
import saros.intellij.ui.dialogs.PreSyncMergeRunner;
import saros.intellij.ui.dialogs.PreSyncResolutionDialog;
import saros.intellij.ui.dialogs.PreSyncResolutionModel;
import saros.intellij.ui.util.NotificationPanel;
import saros.intellij.ui.widgets.progress.ProgressMonitorAdapter;
import saros.intellij.ui.wizards.pages.HeaderPanel;
import saros.intellij.ui.wizards.pages.PageActionListener;
import saros.intellij.ui.wizards.pages.referencepointselection.LocalRepresentationOption;
import saros.intellij.ui.wizards.pages.referencepointselection.SelectIncomingResourcesPage;
import saros.intellij.ui.wizards.pages.referencepointselection.SelectLocalReferencePointRepresentationPage;
import saros.monitoring.IProgressMonitor;
import saros.monitoring.NullProgressMonitor;
import saros.monitoring.SubProgressMonitor;
import saros.negotiation.AbstractIncomingResourceNegotiation;
import saros.negotiation.CancelListener;
import saros.negotiation.FileList;
import saros.negotiation.FileListDiff;
import saros.negotiation.FileListFactory;
import saros.negotiation.NegotiationTools;
import saros.negotiation.NegotiationTools.CancelLocation;
import saros.negotiation.ResourceNegotiation;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.additional_resource_data.ProjectType;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.negotiation.presync.PreSyncAnalysis;
import saros.negotiation.presync.PreSyncMergeItem;
import saros.negotiation.presync.PreSyncPlan;
import saros.negotiation.presync.PreSyncPlanner;
import saros.negotiation.presync.SyncBaseline;
import saros.net.xmpp.JID;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.util.ThreadUtils;

/**
 * Wizard for adding reference points to a session.
 *
 * <p>The wizard consists of a selection page where the user can select how to represent the shared
 * reference points in the local environment.
 *
 * <ul>
 *   <li>A new directory can be created to represent the reference point.
 *   <li>An existing directory can be used to represent the reference point.
 * </ul>
 *
 * <p>If the option to reuse an existing reference point is chosen, a second page is displayed to
 * show the necessary modification that will be made by Saros to match the state of the remote
 * reference point.
 */
//  FIXME: Add facility for more than one reference point.
public class AddReferencePointToSessionWizard extends Wizard {
  private static final Logger log = Logger.getLogger(AddReferencePointToSessionWizard.class);

  public static final String SELECT_REFERENCE_POINT_REPRESENTATION_PAGE_ID =
      "selectReferencePointRepresentation";
  public static final String INCOMING_RESOURCES_PAGE_ID = "incomingResourcesPage";
  public static final String FILE_LIST_PAGE_ID = "fileListPage";

  private final List<ResourceNegotiationData> negotiationDataList;
  private final String remoteReferencePointID;
  private final String remoteReferencePointName;

  private final AbstractIncomingResourceNegotiation negotiation;
  private final JID peer;

  private boolean triggered = false;
  private final AtomicBoolean cancelSent = new AtomicBoolean(false);

  private static final class PendingTarget {
    final String refPointId;
    final String refPointName;
    final Project project;
    final LocalRepresentationOption option;
    final Path targetPath;

    PendingTarget(
        @NotNull String refPointId,
        @NotNull String refPointName,
        @NotNull Project project,
        @NotNull LocalRepresentationOption option,
        @NotNull Path targetPath) {
      this.refPointId = refPointId;
      this.refPointName = refPointName;
      this.project = project;
      this.option = option;
      this.targetPath = targetPath;
    }
  }

  /** reference point ID => validated target selected on page 1 (directories created on Finish) */
  private final Map<String, PendingTarget> pendingTargets = new HashMap<>();

  /** reference point ID => reference point */
  private final Map<String, IReferencePoint> localReferencePoints;

  @Inject private ISarosSessionManager sessionManager;

  private final SelectLocalReferencePointRepresentationPage
      selectLocalReferencePointRepresentationPage;
  private final SelectIncomingResourcesPage incomingResourcesPage;

  private final PageActionListener selectReferencePointsPageListener =
      new PageActionListener() {
        @Override
        public void back() {
          // Disabled on page 1
        }

        /**
         * Validates and records all selected local targets without creating any directories on disk
         * yet; actual creation is deferred until {@link #triggerResourceNegotiation()} on Finish so
         * Back -> Next navigation leaves zero orphan folders.
         */
        @Override
        public void next() {
          DocumentAPI.saveAllDocuments();

          pendingTargets.clear();
          localReferencePoints.clear();

          if (!selectLocalReferencePointRepresentationPage.isNextButtonEnabled()) {
            selectLocalReferencePointRepresentationPage.revalidateState();
            setNextPage(selectLocalReferencePointRepresentationPage);
            return;
          }

          for (ResourceNegotiationData data : negotiationDataList) {
            String dataId = data.getReferencePointID();
            String dataName = data.getReferencePointName();

            String error = selectLocalReferencePointRepresentationPage.validateRow(dataName);
            Project targetProject =
                selectLocalReferencePointRepresentationPage.getSelectedProject(dataName);
            LocalRepresentationOption option =
                selectLocalReferencePointRepresentationPage.getRepresentationOption(dataName);
            Path targetPath =
                selectLocalReferencePointRepresentationPage.getResolvedTargetDirectory(dataName);

            if (error != null || targetProject == null || option == null || targetPath == null) {
              pendingTargets.clear();
              selectLocalReferencePointRepresentationPage.revalidateState();
              setNextPage(selectLocalReferencePointRepresentationPage);
              return;
            }

            pendingTargets.put(
                dataId,
                new PendingTarget(
                    dataId,
                    dataName,
                    targetProject,
                    option,
                    targetPath.toAbsolutePath().normalize()));
          }

          setNextPage(incomingResourcesPage);
          setTopPanelText(
              negotiationDataList.size() == 1
                  ? "Choose which files from '" + remoteReferencePointName + "' to synchronize:"
                  : "Choose which files to synchronize:");
        }

        @Override
        public void cancel() {
          cancelNegotiation(null);
        }
      };

  /**
   * Cancels the resource negotiation, notifies the host using the given reason, and closes the
   * wizard.
   *
   * <p><b>Note:</b> This is an asynchronous action. It is not guaranteed that the negotiation is
   * canceled when this method returns.
   *
   * @param reason description why the negotiation was canceled or <code>null</code> if it was
   *     actively canceled by the user
   */
  private void cancelNegotiation(@Nullable final String reason) {
    if (triggered || !cancelSent.compareAndSet(false, true)) {
      close();
      return;
    }
    ThreadUtils.runSafeAsync(
        "CancelResourceNegotiation",
        log,
        () -> negotiation.localCancel(reason, NegotiationTools.CancelOption.NOTIFY_PEER));

    close();
  }

  private final PageActionListener fileListPageListener =
      new PageActionListener() {
        @Override
        public void back() {
          pendingTargets.clear();
          localReferencePoints.clear();
          setTopPanelText(Messages.AddReferencePointToSessionWizard_description);
          selectLocalReferencePointRepresentationPage.revalidateState();
        }

        @Override
        public void next() {
          triggerResourceNegotiation();
        }

        @Override
        public void cancel() {
          cancelNegotiation(null);
        }
      };

  @SuppressWarnings("FieldCanBeLocal")
  private final CancelListener cancelListener =
      new CancelListener() {

        @Override
        public void canceled(final CancelLocation location, final String message) {
          if (location != CancelLocation.LOCAL) cancelWizard(peer, message, location);
        }
      };

  /**
   * Instantiates the wizard and its pages.
   *
   * @param project the project to use for the wizard
   * @param parent the parent window relative to which the dialog is positioned
   * @param negotiation The IPN this wizard handles
   */
  public AddReferencePointToSessionWizard(
      Project project, Window parent, AbstractIncomingResourceNegotiation negotiation) {

    super(
        project,
        parent,
        Messages.AddReferencePointToSessionWizard_title,
        new HeaderPanel(
            Messages.AddReferencePointToSessionWizard_title2,
            Messages.AddReferencePointToSessionWizard_description));

    setModal(true);

    SarosPluginContext.initComponent(this);

    this.negotiation = negotiation;
    this.peer = negotiation.getPeer();

    this.setMinimumSize(JBUI.size(680, 560));
    this.setPreferredSize(JBUI.size(680, 560));

    List<ResourceNegotiationData> data = negotiation.getResourceNegotiationData();
    negotiationDataList = new ArrayList<>(data);

    localReferencePoints = new HashMap<String, IReferencePoint>();

    remoteReferencePointID = data.get(0).getReferencePointID();
    remoteReferencePointName = data.get(0).getReferencePointName();

    selectLocalReferencePointRepresentationPage =
        new SelectLocalReferencePointRepresentationPage(
            SELECT_REFERENCE_POINT_REPRESENTATION_PAGE_ID,
            selectReferencePointsPageListener,
            negotiationDataList,
            project,
            collectAlreadySharedPaths());

    registerPage(selectLocalReferencePointRepresentationPage);

    incomingResourcesPage =
        new SelectIncomingResourcesPage(
            INCOMING_RESOURCES_PAGE_ID, data, fileListPageListener);
    registerPage(incomingResourcesPage);

    create();

    negotiation.addCancelListener(cancelListener);
  }

  /** Cancels the wizard and gives an informative error message. */
  public void cancelWizard(
      final JID peer, final String errorMsg, NegotiationTools.CancelLocation type) {
    final String message =
        "Resource negotiation canceled "
            + (type.equals(NegotiationTools.CancelLocation.LOCAL)
                ? "locally "
                : "remotely by " + peer);

    /*
     *  if we already triggered the negotiation the message will
     *  be displayed in the trigger logic, so do not popup another dialog here
     */
    if (!triggered)
      NotificationPanel.showInformation(
          message + (errorMsg != null ? "\n\n" + errorMsg : ""), message);

    close();
  }

  /**
   * Runs {@link AbstractIncomingResourceNegotiation#run(java.util.Map, IProgressMonitor)} as a
   * background task through {@link #runTask(Runnable, String)}.
   *
   * <p>On success, a success notification is displayed, on error, a dialog is shown.
   */
  @NotNull
  private Set<Path> collectAlreadySharedPaths() {
    Set<Path> result = new HashSet<>();
    ISarosSession currentSession = sessionManager != null ? sessionManager.getSession() : null;
    if (currentSession == null) {
      return result;
    }
    for (IReferencePoint rp : currentSession.getReferencePoints()) {
      if (rp instanceof IntellijReferencePoint) {
        VirtualFile vf = ((IntellijReferencePoint) rp).getVirtualFile();
        if (vf != null) {
          result.add(Paths.get(vf.getPath()).toAbsolutePath().normalize());
        }
      }
    }
    return result;
  }

  private void triggerResourceNegotiation() {

    if (triggered) return;

    Map<String, ShareSelectionFilter> filters = incomingResourcesPage.buildFilters();

    final ISarosSession currentSession = sessionManager != null ? sessionManager.getSession() : null;
    final boolean hasWriteAccess = currentSession == null || currentSession.hasWriteAccess();

    localReferencePoints.clear();
    final Map<String, Path> localRootPaths = new HashMap<>();
    final Map<String, LocalSyncStateStore.Binding> bindings = new HashMap<>();
    final List<PreSyncAnalysis> analyses = new ArrayList<>();
    boolean requiresDecision = false;

    // Step 1: Analyze only USE_EXISTING_DIRECTORY targets (zero disk writes so Back/Check Out
    // to New Folder never leaves orphan directories behind).
    for (PendingTarget target : pendingTargets.values()) {
      localRootPaths.put(target.refPointId, target.targetPath);

      LocalSyncStateStore.Binding binding =
          new LocalSyncStateStore.Binding(peer.getBase(), target.refPointId, target.targetPath);
      bindings.put(target.refPointId, binding);

      if (target.option != LocalRepresentationOption.USE_EXISTING_DIRECTORY) {
        continue;
      }

      VirtualFile existingDir =
          LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target.targetPath);
      if (existingDir == null || !existingDir.isDirectory()) {
        returnToSelectionPageWithWarning(
            "Directory does not exist: " + target.targetPath,
            "Invalid Target Directory");
        return;
      }

      IntellijReferencePoint ijRefPoint;
      try {
        ijRefPoint = new IntellijReferencePoint(target.project, existingDir);
      } catch (IllegalArgumentException e) {
        returnToSelectionPageWithWarning(
            MessageFormat.format(
                Messages
                    .AddReferencePointToSessionWizard_new_reference_point_instantiation_error_message,
                existingDir,
                target.refPointName,
                e.getMessage()),
            Messages
                .AddReferencePointToSessionWizard_new_reference_point_instantiation_error_title);
        return;
      }

      localReferencePoints.put(target.refPointId, ijRefPoint);

      LocalSyncStateStore.SyncStateSnapshot localBase =
          LocalSyncStateStore.getDefaultInstance().load(binding);
      ResourceNegotiationData data = negotiation.getResourceNegotiationData(target.refPointId);
      FileList remoteFileList = data != null ? data.getFileList() : null;
      String displayName = data != null ? data.getReferencePointName() : target.refPointName;
      Map<Path, List<String>> activeRemoteEditors =
          PreSyncPlanner.collectActiveRemoteEditors(
              currentSession, ijRefPoint, Collections.emptyMap());

      PreSyncAnalysis analysis =
          PreSyncPlanner.analyze(
              target.refPointId,
              displayName,
              ijRefPoint,
              target.targetPath,
              remoteFileList,
              filters.get(target.refPointId),
              localBase,
              SyncBaseline.none(),
              hasWriteAccess,
              activeRemoteEditors);
      analyses.add(analysis);
      if (analysis.requiresUserDecision()) {
        requiresDecision = true;
      }
    }

    final Map<String, PreSyncPlan> plans = new HashMap<>();
    if (requiresDecision) {
      PreSyncResolutionModel model =
          new PreSyncResolutionModel(analyses, localRootPaths, hasWriteAccess);
      PreSyncResolutionDialog dialog = new PreSyncResolutionDialog(project, this, model);
      dialog.show();
      int exitCode = dialog.getExitCode();
      if (exitCode == PreSyncResolutionDialog.CHECKOUT_NEW_FOLDER_EXIT_CODE) {
        pendingTargets.clear();
        localReferencePoints.clear();
        setNextPage(selectLocalReferencePointRepresentationPage);
        setTopPanelText(Messages.AddReferencePointToSessionWizard_description);
        selectLocalReferencePointRepresentationPage.revalidateState();
        return;
      }
      if (exitCode != DialogWrapper.OK_EXIT_CODE) {
        setNextPage(null);
        cancelNegotiation(null);
        return;
      }
      plans.putAll(model.buildPlans());
    } else {
      for (PreSyncAnalysis analysis : analyses) {
        plans.put(analysis.getReferencePointId(), analysis.buildDefaultPlan(hasWriteAccess));
      }
    }

    // Step 2: Create CREATE_NEW_DIRECTORY targets ONLY after confirmation.
    for (PendingTarget target : pendingTargets.values()) {
      if (target.option != LocalRepresentationOption.CREATE_NEW_DIRECTORY) {
        continue;
      }
      if (Files.exists(target.targetPath)) {
        returnToSelectionPageWithWarning(
            MessageFormat.format(
                    Messages
                        .AddReferencePointToSessionWizard_directory_already_exists_message_condition,
                    target.targetPath.getFileName())
                + " Switch Mode to 'Use existing' or choose another path.",
            Messages.AddReferencePointToSessionWizard_directory_already_exists_title);
        return;
      }

      VirtualFile createdVf;
      try {
        Files.createDirectories(target.targetPath);
        createdVf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target.targetPath);
        if (createdVf == null || !createdVf.isDirectory()) {
          throw new IOException(
              "Could not refresh created directory in VFS: " + target.targetPath);
        }
        localReferencePoints.put(
            target.refPointId, new IntellijReferencePoint(target.project, createdVf));
      } catch (IOException | IllegalArgumentException e) {
        log.error(
            "Failed to create local representation for '"
                + target.refPointName
                + "' at "
                + target.targetPath,
            e);
        NotificationPanel.showError(
            MessageFormat.format(
                Messages.Contact_saros_message_conditional,
                MessageFormat.format(
                    Messages
                        .AddReferencePointToSessionWizard_directory_creation_failed_message_condition,
                    target.refPointName,
                    e.getMessage())),
            Messages.AddReferencePointToSessionWizard_directory_creation_failed_title);
        setNextPage(null);
        cancelNegotiation(
            "Failed to create local representation of shared root directory "
                + target.refPointName);
        return;
      }
    }

    if (currentSession != null) {
      SharedIDEContext ideContext = currentSession.getComponent(SharedIDEContext.class);
      if (ideContext != null) {
        for (IReferencePoint rp : localReferencePoints.values()) {
          if (rp instanceof IntellijReferencePoint) {
            ideContext.setProject(((IntellijReferencePoint) rp).getProject());
          }
        }
      }
    }

    setNextPage(null);

    for (Map.Entry<String, IReferencePoint> entry : localReferencePoints.entrySet()) {
      IReferencePoint refPoint = entry.getValue();
      ShareSelectionFilter filter = filters.get(entry.getKey());
      if (filter != null && refPoint instanceof IntellijReferencePoint) {
        ShareSelectionRegistry.setFilter(refPoint, filter);
        ShareSelectionFilter.save(
            Paths.get(((IntellijReferencePoint) refPoint).getVirtualFile().getPath()), filter);
      }
    }

    negotiation.setPreSyncPlans(plans);
    negotiation.setSyncStateBindings(bindings);
    negotiation.setSyncStateStore(LocalSyncStateStore.getDefaultInstance());

    triggered = true;

    ProgressManager.getInstance()
        .run(
            new Task.Backgroundable(
                project,
                Messages.AddReferencePointToSessionWizard_negotiation_progress_title,
                true,
                PerformInBackgroundOption.DEAF) {

              @Override
              public void run(@NotNull ProgressIndicator indicator) {
                final ResourceNegotiation.Status status =
                    negotiation.run(localReferencePoints, new ProgressMonitorAdapter(indicator));

                indicator.stop();

                if (status == ResourceNegotiation.Status.ERROR) {
                  NotificationPanel.showError(
                      MessageFormat.format(
                          Messages.AddReferencePointToSessionWizard_negotiation_error_message,
                          negotiation.getErrorMessage()),
                      Messages.AddReferencePointToSessionWizard_negotiation_error_title);

                } else if (status == ResourceNegotiation.Status.OK) {
                  if (currentSession != null && hasWriteAccess) {
                    applyPostSyncPushes(currentSession, plans, localRootPaths, bindings);
                  }
                  for (ResourceNegotiationData data : negotiationDataList) {
                    IReferencePoint targetRefPoint =
                        localReferencePoints.get(data.getReferencePointID());
                    if (targetRefPoint instanceof IntellijReferencePoint) {
                      ProjectType projectType = ProjectType.resolve(data);
                      IntellijProjectImporter.configureAfterSync(
                          project,
                          ((IntellijReferencePoint) targetRefPoint).getVirtualFile(),
                          projectType,
                          selectLocalReferencePointRepresentationPage.getOpenProjectMode(
                              data.getReferencePointName()));
                    }
                  }
                  if (currentSession != null && hasWriteAccess) {
                    List<PreSyncMergeItem> mergeItems = negotiation.getPendingMergeItems();
                    if (!mergeItems.isEmpty()) {
                      PreSyncMergeRunner.runOnEdt(project, currentSession, mergeItems, bindings);
                    }
                  }
                  log.info(
                      Messages.AddReferencePointToSessionWizard_negotiation_successful_message);

                } else
                  NotificationPanel.showError(
                      Messages.AddReferencePointToSessionWizard_negotiation_aborted_message,
                      Messages.AddReferencePointToSessionWizard_negotiation_aborted_title);
              }
            });

    close();
  }

  private void returnToSelectionPageWithWarning(@NotNull String message, @NotNull String title) {
    pendingTargets.clear();
    localReferencePoints.clear();
    NotificationPanel.showWarning(message, title);
    setNextPage(selectLocalReferencePointRepresentationPage);
    setTopPanelText(Messages.AddReferencePointToSessionWizard_description);
    selectLocalReferencePointRepresentationPage.revalidateState();
  }

  private void applyPostSyncPushes(
      @NotNull ISarosSession currentSession,
      @NotNull Map<String, PreSyncPlan> plans,
      @NotNull Map<String, Path> localRootPaths,
      @NotNull Map<String, LocalSyncStateStore.Binding> bindings) {
    LocalSyncStateStore store = LocalSyncStateStore.getDefaultInstance();
    for (Map.Entry<String, IReferencePoint> entry : localReferencePoints.entrySet()) {
      String refPointId = entry.getKey();
      IReferencePoint refPoint = entry.getValue();
      PreSyncPlan plan = plans.get(refPointId);
      Path rootPath = localRootPaths.get(refPointId);
      if (plan == null || rootPath == null || !(refPoint instanceof IntellijReferencePoint)) {
        continue;
      }
      IntellijReferencePoint ijRefPoint = (IntellijReferencePoint) refPoint;
      LocalSyncStateStore.Binding binding = bindings.get(refPointId);
      for (Path relPath : plan.getPushPaths()) {
        Path absPath = rootPath.resolve(relPath).normalize();
        if (Files.isRegularFile(absPath)) {
          VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(absPath);
          if (vf != null) {
            LocalFilesystemModificationHandler.syncIncludedResource(
                currentSession, ijRefPoint, vf);
          }
          if (binding != null) {
            store.updateFile(binding, relPath, absPath);
          }
        } else if (!Files.exists(absPath)) {
          LocalFilesystemModificationHandler.syncDeletedResource(
              currentSession, ijRefPoint, relPath);
          if (binding != null) {
            store.removeFile(binding, relPath);
          }
        }
      }
    }
  }

  /** Creates a FileListDiff for all reference points that will be modified. */
  private Map<String, FileListDiff> getModifiedResourcesForReferencePoints(
      Map<String, IReferencePoint> referencePointMapping, IProgressMonitor monitor) {

    monitor.setTaskName("Calculating changed resources...");

    final Map<String, FileListDiff> modifiedResources = new HashMap<String, FileListDiff>();
    final Map<String, IReferencePoint> modifiedReferencePoints =
        new HashMap<String, IReferencePoint>();

    modifiedReferencePoints.putAll(getModifiedReferencePoints(referencePointMapping));
    modifiedResources.putAll(getModifiedResources(modifiedReferencePoints, monitor));
    return modifiedResources;
  }

  /**
   * Returns a reference point mapping that contains all reference points that will be modified on
   * synchronization.
   *
   * <p>Currently these are simply all reference points from the given reference point mapping.
   */
  private Map<String, IReferencePoint> getModifiedReferencePoints(
      Map<String, IReferencePoint> referencePointMapping) {

    Map<String, IReferencePoint> modifiedReferencePoints = new HashMap<String, IReferencePoint>();

    for (Map.Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {
      modifiedReferencePoints.put(entry.getKey(), entry.getValue());
    }

    return modifiedReferencePoints;
  }

  /**
   * Returns all modified resources (either changed or deleted) for the current reference point
   * mapping.
   *
   * <p><b>Important:</b> Do not call this inside the UI Thread. This is a long running operation!
   */
  private Map<String, FileListDiff> getModifiedResources(
      Map<String, IReferencePoint> referencePointMapping, IProgressMonitor monitor) {

    Map<String, FileListDiff> modifiedResources = new HashMap<String, FileListDiff>();

    final ISarosSession session = sessionManager.getSession();

    // FIXME the wizard should handle the case that the session may stop in
    // the meantime !

    if (session == null) {
      throw new IllegalStateException("no session running");
    }

    IChecksumCache checksumCache = session.getComponent(IChecksumCache.class);

    if (checksumCache == null) {
      throw new IllegalStateException("failed to obtain checksum cache from session context");
    }

    SubProgressMonitor subMonitor = new SubProgressMonitor(monitor, referencePointMapping.size());

    subMonitor.setTaskName("\"Searching for files that will be modified...\",");

    for (Map.Entry<String, IReferencePoint> entry : referencePointMapping.entrySet()) {

      String referencePointID = entry.getKey();
      IReferencePoint referencePoint = entry.getValue();

      try {
        final ResourceNegotiationData data =
            negotiation.getResourceNegotiationData(referencePointID);

        FileList localFileList =
            FileListFactory.createFileList(
                referencePoint,
                checksumCache,
                new SubProgressMonitor(monitor, 1, SubProgressMonitor.SUPPRESS_SETTASKNAME));

        final FileListDiff diff = FileListDiff.diff(localFileList, data.getFileList());

        if (!diff.getRemovedFolders().isEmpty()
            || !diff.getRemovedFiles().isEmpty()
            || !diff.getAlteredFiles().isEmpty()
            || !diff.getAddedFiles().isEmpty()
            || !diff.getAddedFolders().isEmpty()) {

          modifiedResources.put(referencePoint.getName(), diff);
        }

      } catch (IOException e) {
        log.warn("could not calculate local file list for reference point " + referencePoint, e);
      }
    }
    return modifiedResources;
  }
}
