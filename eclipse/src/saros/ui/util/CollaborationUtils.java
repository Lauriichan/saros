package saros.ui.util;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.SubMonitor;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import saros.Saros;
import saros.SarosPluginContext;
import saros.filesystem.EclipseReferencePoint;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ResourceConverter;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.negotiation.presync.LocalSyncStateStore;
import saros.net.xmpp.JID;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.session.internal.SarosSession;
import saros.ui.Messages;
import saros.ui.dialogs.ShareResourcesDialog;
import saros.util.FileUtils;
import saros.util.ThreadUtils;

/** Offers convenient methods for interacting with the session. */
public class CollaborationUtils {

  private static final Logger log = Logger.getLogger(CollaborationUtils.class);

  @Inject private static ISarosSessionManager sessionManager;

  static {
    SarosPluginContext.initComponent(new CollaborationUtils());
  }

  private CollaborationUtils() {
    // NOP
  }

  /**
   * Starts a new session and shares the given reference points with the given contacts.
   *
   * <p>Does nothing if a {@link ISarosSession session} is already running.
   *
   * @param referencePointContainers the containers to use for the reference points to share
   * @param contacts the contacts to share the reference points with
   * @nonBlocking
   */
  public static void startSession(
      final Set<IContainer> referencePointContainers, final List<JID> contacts) {

    Set<IReferencePoint> referencePoints = getReferencePoints(referencePointContainers);

    if (!confirmShareSelection(referencePoints)) {
      return;
    }

    Job sessionStartupJob =
        new Job("Session Startup") {

          @Override
          protected IStatus run(IProgressMonitor monitor) {
            monitor.beginTask("Starting session...", IProgressMonitor.UNKNOWN);

            Set<IProject> projects = getProjects(referencePoints);

            try {
              refreshProjects(projects, null);

              sessionManager.startSession(referencePoints);

              Set<JID> participantsToAdd = new HashSet<>(contacts);

              ISarosSession session = sessionManager.getSession();

              if (session == null) return Status.CANCEL_STATUS;

              registerLocalSyncBindings(session, referencePoints);

              sessionManager.invite(participantsToAdd, getSessionDescription(session));

            } catch (Exception e) {

              log.error("could not start a Saros session", e);
              return new Status(IStatus.ERROR, Saros.PLUGIN_ID, e.getMessage(), e);
            }

            return Status.OK_STATUS;
          }
        };

    sessionStartupJob.setPriority(Job.SHORT);
    sessionStartupJob.setUser(true);
    sessionStartupJob.schedule();
  }

  /**
   * Leaves the currently running {@link SarosSession}<br>
   * Does nothing if no {@link SarosSession} is running.
   */
  public static void leaveSession() {

    ISarosSession sarosSession = sessionManager.getSession();

    Shell shell = SWTUtils.getShell();

    if (sarosSession == null) {
      log.warn("cannot leave a non-running session");
      return;
    }

    boolean reallyLeave;

    if (sarosSession.isHost()) {
      if (sarosSession.getUsers().size() == 1) {
        // Do not ask when host is alone...
        reallyLeave = true;
      } else {
        reallyLeave =
            MessageDialog.openQuestion(
                shell,
                Messages.CollaborationUtils_confirm_closing,
                Messages.CollaborationUtils_confirm_closing_text);
      }
    } else {
      reallyLeave =
          MessageDialog.openQuestion(
              shell,
              Messages.CollaborationUtils_confirm_leaving,
              Messages.CollaborationUtils_confirm_leaving_text);
    }

    if (!reallyLeave) return;

    ThreadUtils.runSafeAsync(
        "StopSession",
        log,
        new Runnable() {
          @Override
          public void run() {
            sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
          }
        });
  }

  /**
   * Adds the given reference points to the session.
   *
   * <p>Does nothing if no {@link SarosSession session} is running.
   *
   * @param referencePointContainers the containers to use for the reference points to share
   * @nonBlocking
   */
  public static void addReferencePointsToSession(Set<IContainer> referencePointContainers) {
    ISarosSession session = sessionManager.getSession();

    if (session == null) {
      log.warn("cannot add resources to a non-running session");
      return;
    }

    Set<IReferencePoint> referencePoints = getReferencePoints(referencePointContainers);

    if (!confirmShareSelection(referencePoints)) {
      return;
    }

    ThreadUtils.runSafeAsync(
        "AddResourceToSession",
        log,
        () -> {
          if (!session.hasWriteAccess()) {
            DialogUtils.popUpFailureMessage(
                Messages.CollaborationUtils_insufficient_privileges,
                Messages.CollaborationUtils_insufficient_privileges_text,
                false);
            return;
          }

          Set<IProject> projects = getProjects(referencePoints);

          try {
            refreshProjects(projects, null);

          } catch (CoreException e) {
            log.warn("failed to refresh projects", e);
            /*
             * FIXME use a Job instead of a plain thread and so better
             * execption handling !
             */
          }

          sessionManager.addReferencePointsToSession(referencePoints);
          registerLocalSyncBindings(session, referencePoints);
        });
  }

  private static void registerLocalSyncBindings(
      ISarosSession session, Set<IReferencePoint> referencePoints) {
    if (session == null || referencePoints == null || session.getLocalUser() == null) {
      return;
    }
    String localBareJid = session.getLocalUser().getJID().getBase();
    LocalSyncStateStore store = LocalSyncStateStore.getDefaultInstance();
    for (IReferencePoint refPoint : referencePoints) {
      IContainer delegate = ResourceConverter.getDelegate(refPoint);
      IPath location = delegate != null ? delegate.getLocation() : null;
      if (location == null) {
        continue;
      }
      String refPointId = session.getReferencePointId(refPoint);
      if (refPointId == null || refPointId.isEmpty()) {
        refPointId = refPoint.getName();
      }
      store.registerBinding(
          refPoint,
          new LocalSyncStateStore.Binding(localBareJid, refPointId, location.toFile().toPath()));
    }
  }

  /**
   * Adds the given contacts to the session.<br>
   * Does nothing if no {@link ISarosSession session} is running.
   *
   * @param contacts
   * @nonBlocking
   */
  public static void addContactsToSession(final List<JID> contacts) {

    final ISarosSession sarosSession = sessionManager.getSession();

    if (sarosSession == null) {
      log.warn("cannot add contacts to a non-running session");
      return;
    }

    ThreadUtils.runSafeAsync(
        "AddContactToSession",
        log,
        new Runnable() {
          @Override
          public void run() {

            Set<JID> participantsToAdd = new HashSet<JID>(contacts);

            for (User user : sarosSession.getUsers()) participantsToAdd.remove(user.getJID());

            if (participantsToAdd.size() > 0) {
              sessionManager.invite(participantsToAdd, getSessionDescription(sarosSession));
            }
          }
        });
  }

  /**
   * Opens {@link ShareResourcesDialog} on the SWT UI thread so the host can review and adjust the
   * files/folders to share. Stores accepted filters in {@link ShareSelectionRegistry}.
   *
   * @return {@code true} if sharing should proceed, {@code false} if the host canceled
   */
  private static boolean confirmShareSelection(Set<IReferencePoint> referencePoints) {
    if (referencePoints.isEmpty()) {
      return true;
    }

    if (Display.getDefault() == null) {
      return true;
    }

    AtomicBoolean confirmed = new AtomicBoolean(true);

    SWTUtils.runSafeSWTSync(
        log,
        () -> {
          Shell shell = SWTUtils.getShell();
          if (shell == null || shell.isDisposed()) {
            return;
          }

          ShareResourcesDialog dialog = new ShareResourcesDialog(shell, referencePoints);
          if (dialog.open() != Window.OK) {
            confirmed.set(false);
            return;
          }

          for (Map.Entry<IReferencePoint, ShareSelectionFilter> entry :
              dialog.getFilters().entrySet()) {
            ShareSelectionRegistry.setFilter(entry.getKey(), entry.getValue());
          }
        });

    return confirmed.get();
  }

  /**
   * Returns the reference point objects representing the given container objects.
   *
   * @param referencePointContainers the container objects to represent as reference points
   * @return the reference point objects representing the given container objects
   */
  private static Set<IReferencePoint> getReferencePoints(Set<IContainer> referencePointContainers) {
    return referencePointContainers
        .stream()
        .map(EclipseReferencePoint::new)
        .collect(Collectors.toSet());
  }

  /**
   * Returns all projects that contain at least one of the given reference points.
   *
   * @param referencePoints the currently shared reference points
   * @return all projects that contain at least one of the given reference points
   */
  private static Set<IProject> getProjects(Set<IReferencePoint> referencePoints) {
    return referencePoints
        .stream()
        .map(referencePoint -> ResourceConverter.getDelegate(referencePoint).getProject())
        .collect(Collectors.toSet());
  }

  /**
   * Creates the message that invitees see on an incoming resource negotiation request. Currently it
   * contains the full path of each local reference point delegate along with the number of shared
   * files and total file size for each shared reference point.
   *
   * @param sarosSession the current session
   * @return the resource negotiation description
   */
  private static String getSessionDescription(ISarosSession sarosSession) {

    final Set<IReferencePoint> referencePoints = sarosSession.getReferencePoints();

    final StringBuilder result = new StringBuilder();

    for (IReferencePoint referencePoint : referencePoints) {

      final IContainer referencePointDelegate = ResourceConverter.getDelegate(referencePoint);

      final Pair<Long, Long> fileCountAndSize = getSharedFileCountAndSize(referencePoint);

      result.append(
          String.format(
              "\nReference Point: %s, Files: %d, Size: %s",
              referencePointDelegate.getFullPath(),
              fileCountAndSize.getRight(),
              format(fileCountAndSize.getLeft())));
    }

    return result.toString();
  }

  private static Pair<Long, Long> getSharedFileCountAndSize(IReferencePoint referencePoint) {
    long totalSize = 0;
    long fileCount = 0;

    Deque<saros.filesystem.IResource> stack = new ArrayDeque<>();
    try {
      stack.addAll(referencePoint.members());
    } catch (IOException e) {
      log.warn("failed to list members of " + referencePoint, e);
      return Pair.of(0L, 0L);
    }

    while (!stack.isEmpty()) {
      saros.filesystem.IResource resource = stack.pop();
      if (resource.isIgnored() || !resource.exists()) {
        continue;
      }

      if (resource instanceof saros.filesystem.IFolder) {
        try {
          stack.addAll(((saros.filesystem.IFolder) resource).members());
        } catch (IOException e) {
          log.warn("failed to list members of " + resource, e);
        }
      } else if (resource instanceof saros.filesystem.IFile) {
        fileCount++;
        try {
          totalSize += ((saros.filesystem.IFile) resource).getSize();
        } catch (IOException e) {
          log.debug("failed to determine size of " + resource, e);
        }
      }
    }

    return Pair.of(totalSize, fileCount);
  }

  private static String format(long size) {

    if (size < 1000) return "< 1 KB";

    if (size < 1000 * 1000) return String.format(Locale.US, "%.2f KB", size / (1000F));

    if (size < 1000 * 1000 * 1000)
      return String.format(Locale.US, "%.2f MB", size / (1000F * 1000F));

    return String.format(Locale.US, "%.2f GB", size / (1000F * 1000F * 1000F));
  }

  private static void refreshProjects(
      final Collection<IProject> projects, final IProgressMonitor monitor) throws CoreException {

    final SubMonitor progress =
        SubMonitor.convert(monitor, "Refreshing projects...", projects.size());

    for (final IProject project : projects) {
      if (!project.isOpen()) project.open(progress.newChild(0));

      project.refreshLocal(IResource.DEPTH_INFINITE, progress.newChild(1));
    }

    progress.done();
  }
}
