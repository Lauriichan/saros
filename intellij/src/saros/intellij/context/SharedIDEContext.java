package saros.intellij.context;

import com.intellij.openapi.project.Project;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.eventhandler.ApplicationEventHandlers;
import saros.intellij.eventhandler.ApplicationEventHandlersFactory;
import saros.intellij.eventhandler.IApplicationEventHandler.ApplicationEventHandlerType;
import saros.intellij.eventhandler.IEventHandler;
import saros.intellij.eventhandler.IProjectEventHandler.ProjectEventHandlerType;
import saros.intellij.eventhandler.ProjectEventHandlers;
import saros.intellij.eventhandler.ProjectEventHandlersFactory;
import saros.repackaged.picocontainer.Disposable;

/**
 * Singleton class representing the shared IDE context for a session. Tracks the primary project,
 * application-level event handlers, and per-project event handlers across multi-window sessions
 * and {@code This window} project rebinds.
 */
public class SharedIDEContext implements Disposable {
  private static final Logger log = Logger.getLogger(SharedIDEContext.class);

  private static Project preregisteredProject;

  interface AppHandlersHandle {
    void start();

    void stop();

    void setHandlersEnabled(@NotNull ApplicationEventHandlerType type, boolean enabled);

    void updateProject(@NotNull Project newProject);
  }

  interface ProjectHandlersHandle {
    void start();

    void stop();

    void setHandlersEnabled(@NotNull ProjectEventHandlerType type, boolean enabled);
  }

  interface AppHandlersCreator {
    @NotNull
    AppHandlersHandle create(@NotNull Project project);
  }

  interface ProjectHandlersCreator {
    @NotNull
    ProjectHandlersHandle create(@NotNull Project project);
  }

  private final AppHandlersCreator appHandlersCreator;
  private final ProjectHandlersCreator projectHandlersCreator;

  private final Map<Project, ProjectHandlersHandle> projectEventHandlersByProject =
      new LinkedHashMap<>();
  private final Map<ProjectEventHandlerType, Boolean> desiredProjectHandlerState =
      new EnumMap<>(ProjectEventHandlerType.class);

  private volatile Project project;
  private AppHandlersHandle applicationEventHandlers;

  public SharedIDEContext(
      ApplicationEventHandlersFactory applicationEventHandlersFactory,
      ProjectEventHandlersFactory projectEventHandlersFactory) {
    this(
        p -> wrapAppHandlers(applicationEventHandlersFactory.createApplicationEventHandler(p)),
        p -> wrapProjectHandlers(projectEventHandlersFactory.createProjectEventHandlers(p)));
  }

  SharedIDEContext(
      @NotNull AppHandlersCreator appHandlersCreator,
      @NotNull ProjectHandlersCreator projectHandlersCreator) {
    this.appHandlersCreator = appHandlersCreator;
    this.projectHandlersCreator = projectHandlersCreator;

    if (preregisteredProject != null) {
      startProjectComponents(preregisteredProject);
    }
  }

  private static AppHandlersHandle wrapAppHandlers(@NotNull ApplicationEventHandlers delegate) {
    return new AppHandlersHandle() {
      @Override
      public void start() {
        delegate.start();
      }

      @Override
      public void stop() {
        delegate.stop();
      }

      @Override
      public void setHandlersEnabled(@NotNull ApplicationEventHandlerType type, boolean enabled) {
        delegate.setHandlersEnabled(type, enabled);
      }

      @Override
      public void updateProject(@NotNull Project newProject) {
        delegate.updateProject(newProject);
      }
    };
  }

  private static ProjectHandlersHandle wrapProjectHandlers(@NotNull ProjectEventHandlers delegate) {
    return new ProjectHandlersHandle() {
      @Override
      public void start() {
        delegate.start();
      }

      @Override
      public void stop() {
        delegate.stop();
      }

      @Override
      public void setHandlersEnabled(@NotNull ProjectEventHandlerType type, boolean enabled) {
        delegate.setHandlersEnabled(type, enabled);
      }
    };
  }

  /**
   * Pre-registers a project object that will be used to initialize the context once it is
   * instantiated.
   */
  public static void preregisterProject(@NotNull Project newPreregisteredProject) {
    if (preregisteredProject != null) {
      log.warn(
          "Overwriting existing pre-registered project! old project: "
              + preregisteredProject
              + ", new project: "
              + newPreregisteredProject);
    }

    preregisteredProject = newPreregisteredProject;
  }

  /** Clears any pre-registered project reference during dynamic plugin unload. */
  public static void clearPreregisteredProject() {
    preregisteredProject = null;
  }

  /**
   * Sets the primary project (or attaches an additional project idempotently if already
   * initialized).
   */
  public synchronized void setProject(@NotNull Project newProject) {
    if (project == null) {
      startProjectComponents(newProject);
    } else {
      attachProject(newProject);
    }
  }

  /** Attaches project-level handlers for {@code newProject} in multi-window sessions. */
  public synchronized void attachProject(@NotNull Project newProject) {
    if (newProject.isDisposed()) {
      return;
    }

    pruneDisposedProjectsLocked();

    if (applicationEventHandlers == null) {
      ensureApplicationHandlersLocked(newProject);
    }

    if (this.project == null || this.project.isDisposed()) {
      this.project = newProject;
      applicationEventHandlers.updateProject(newProject);
    }

    if (!projectEventHandlersByProject.containsKey(newProject)) {
      ProjectHandlersHandle created = projectHandlersCreator.create(newProject);
      created.start();
      for (Map.Entry<ProjectEventHandlerType, Boolean> entry :
          desiredProjectHandlerState.entrySet()) {
        if (Boolean.FALSE.equals(entry.getValue())) {
          created.setHandlersEnabled(entry.getKey(), false);
        }
      }
      projectEventHandlersByProject.put(newProject, created);
    }
  }

  /** Rebinds the session's primary project and application handlers to {@code newProject}. */
  public synchronized void rebindProject(@NotNull Project newProject) {
    if (newProject.isDisposed()) {
      return;
    }

    pruneDisposedProjectsLocked();
    this.project = newProject;
    ensureApplicationHandlersLocked(newProject);
    attachProject(newProject);
  }

  /** Detaches and stops handlers for {@code closingProject}, promoting any remaining live window. */
  public synchronized void detachProject(@NotNull Project closingProject) {
    ProjectHandlersHandle removed = projectEventHandlersByProject.remove(closingProject);
    safeStop(removed);
    pruneDisposedProjectsLocked();

    if (closingProject.equals(this.project)) {
      Project replacement = null;
      for (Project candidate : projectEventHandlersByProject.keySet()) {
        if (!candidate.isDisposed()) {
          replacement = candidate;
          break;
        }
      }
      this.project = replacement;
      if (replacement != null && applicationEventHandlers != null) {
        applicationEventHandlers.updateProject(replacement);
      }
    }
  }

  private void startProjectComponents(@NotNull Project initialProject) {
    if (initialProject.isDisposed()) {
      return;
    }
    this.project = initialProject;
    ensureApplicationHandlersLocked(initialProject);
    attachProject(initialProject);
  }

  private void ensureApplicationHandlersLocked(@NotNull Project targetProject) {
    if (applicationEventHandlers == null) {
      applicationEventHandlers = appHandlersCreator.create(targetProject);
      applicationEventHandlers.start();
    } else {
      applicationEventHandlers.updateProject(targetProject);
    }
  }

  private void pruneDisposedProjectsLocked() {
    for (Iterator<Map.Entry<Project, ProjectHandlersHandle>> it =
            projectEventHandlersByProject.entrySet().iterator();
        it.hasNext(); ) {
      Map.Entry<Project, ProjectHandlersHandle> entry = it.next();
      if (entry.getKey().isDisposed()) {
        safeStop(entry.getValue());
        it.remove();
      }
    }
  }

  private static void safeStop(@Nullable ProjectHandlersHandle handlers) {
    if (handlers == null) {
      return;
    }
    try {
      handlers.stop();
    } catch (RuntimeException e) {
      log.debug("Stopping project event handlers failed", e);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>Stops and disposes all registered application- and project-level event handlers and resets
   * the preregistered project.
   *
   * @see IEventHandler#dispose()
   */
  @Override
  public synchronized void dispose() {
    if (applicationEventHandlers != null) {
      try {
        applicationEventHandlers.stop();
      } catch (RuntimeException e) {
        log.debug("Stopping application event handlers failed", e);
      }
      applicationEventHandlers = null;
    }

    for (ProjectHandlersHandle handlers : projectEventHandlersByProject.values()) {
      safeStop(handlers);
    }
    projectEventHandlersByProject.clear();
    desiredProjectHandlerState.clear();
    project = null;
    preregisteredProject = null;
  }

  /** Returns the primary project object for the current session. */
  @NotNull
  public Project getProject() {
    Project current = project;
    if (current == null) {
      throw new IllegalStateException("Called the context before it was completely initialized.");
    }
    return current;
  }

  /** Returns whether the context is completely initialized. */
  public boolean isInitialized() {
    return project != null;
  }

  /** Enables or disables the application-level handlers of the given type. */
  public synchronized void setApplicationEventHandlersEnabled(
      @NotNull ApplicationEventHandlerType type, boolean enabled) {
    if (applicationEventHandlers == null) {
      throw new IllegalStateException("Called the context before it was completely initialized.");
    }
    applicationEventHandlers.setHandlersEnabled(type, enabled);
  }

  /** Enables or disables the project-level event handlers of the given type on all live windows. */
  public synchronized void setProjectEventHandlersEnabled(
      @NotNull ProjectEventHandlerType type, boolean enabled) {
    desiredProjectHandlerState.put(type, enabled);
    pruneDisposedProjectsLocked();
    for (ProjectHandlersHandle handlers : projectEventHandlersByProject.values()) {
      handlers.setHandlersEnabled(type, enabled);
    }
  }

  /** Returns whether the project-level event handlers of the given type are desired enabled. */
  public synchronized boolean areProjectEventHandlersEnabled(
      @NotNull ProjectEventHandlerType type) {
    return desiredProjectHandlerState.getOrDefault(type, true);
  }
}
