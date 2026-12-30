package saros.intellij.eventhandler.project;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ProjectManagerListener;
import com.intellij.util.messages.MessageBusConnection;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;
import saros.filesystem.IReferencePoint;
import saros.intellij.context.SharedIDEContext;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.repackaged.picocontainer.Disposable;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;

/**
 * Ends the current session when a project containing shared reference points is closed, unless the
 * reference point is currently transitioning to another project window or is already open in
 * another project (in which case it is rebound cleanly without stopping the session).
 */
public class ProjectClosedHandler implements Disposable {

  private static final Set<Path> TRANSITIONING_PATHS = ConcurrentHashMap.newKeySet();

  private final ISarosSessionManager sarosSessionManager;
  private final ISarosSession sarosSession;

  private final MessageBusConnection messageBusConnection;

  public static void beginProjectTransition(@NotNull Path path) {
    TRANSITIONING_PATHS.add(path.toAbsolutePath().normalize());
  }

  public static void endProjectTransition(@NotNull Path path) {
    TRANSITIONING_PATHS.remove(path.toAbsolutePath().normalize());
  }

  static boolean isTransitioning(@NotNull Path path) {
    Path normalized = path.toAbsolutePath().normalize();
    for (Path transitioning : TRANSITIONING_PATHS) {
      if (normalized.startsWith(transitioning) || transitioning.startsWith(normalized)) {
        return true;
      }
    }
    return false;
  }

  @SuppressWarnings("FieldCanBeLocal")
  private final ProjectManagerListener projectManagerListener =
      new ProjectManagerListener() {
        @Override
        public void projectClosing(@NotNull Project project) {
          boolean closedProjectContainedSharedResources = false;
          boolean hadTransitioningOrRebound = false;
          SharedIDEContext ideContext = sarosSession.getComponent(SharedIDEContext.class);

          for (IReferencePoint referencePoint : sarosSession.getReferencePoints()) {
            IntellijReferencePoint intellijReferencePoint = (IntellijReferencePoint) referencePoint;

            if (!intellijReferencePoint.getProject().equals(project)) {
              continue;
            }

            VirtualFile refVf = intellijReferencePoint.getVirtualFile();
            if (refVf == null) {
              continue;
            }
            Path refPath;
            try {
              refPath = Paths.get(refVf.getPath()).toAbsolutePath().normalize();
            } catch (InvalidPathException ignored) {
              continue;
            }
            if (isTransitioning(refPath)) {
              hadTransitioningOrRebound = true;
              continue;
            }

            Project replacement = findOtherProjectContaining(project, refPath);
            if (replacement != null) {
              intellijReferencePoint.rebindProject(replacement);
              if (ideContext != null) {
                ideContext.rebindProject(replacement);
              }
              hadTransitioningOrRebound = true;
              continue;
            }

            sarosSession.setActivityExecution(intellijReferencePoint, false);
            closedProjectContainedSharedResources = true;
          }

          if (hadTransitioningOrRebound && ideContext != null) {
            ideContext.detachProject(project);
          }

          if (!closedProjectContainedSharedResources) {
            return;
          }

          Thread shutdownThread =
              new Thread(
                  () -> {
                    assert !ApplicationManager.getApplication().isDispatchThread()
                        : "The session must not be shut down from the EDT";

                    sarosSessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
                  });

          shutdownThread.start();
        }
      };

  private static Project findOtherProjectContaining(
      @NotNull Project closingProject, @NotNull Path refPath) {
    for (Project candidate : ProjectManager.getInstance().getOpenProjects()) {
      if (candidate.equals(closingProject) || candidate.isDisposed()) {
        continue;
      }
      String basePath = candidate.getBasePath();
      if (basePath == null) {
        continue;
      }
      Path candidateBase;
      try {
        candidateBase = Paths.get(basePath).toAbsolutePath().normalize();
      } catch (InvalidPathException ignored) {
        continue;
      }
      if (refPath.startsWith(candidateBase) || candidateBase.startsWith(refPath)) {
        return candidate;
      }
    }
    return null;
  }

  public ProjectClosedHandler(
      ISarosSessionManager sarosSessionManager, ISarosSession sarosSession) {

    this.sarosSessionManager = sarosSessionManager;
    this.sarosSession = sarosSession;

    messageBusConnection = ApplicationManager.getApplication().getMessageBus().connect();
    messageBusConnection.subscribe(ProjectManager.TOPIC, projectManagerListener);
  }

  @Override
  public void dispose() {
    messageBusConnection.disconnect();
  }
}
