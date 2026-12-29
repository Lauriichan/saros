package saros.ui.wizards;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.SubMonitor;
import org.eclipse.core.runtime.jobs.Job;
import org.osgi.framework.Bundle;
import saros.Saros;
import saros.negotiation.additional_resource_data.EclipseProjectTypeProvider;
import saros.negotiation.additional_resource_data.ProjectType;

/**
 * Configures a newly created Eclipse {@link IProject} after Saros finishes syncing its files,
 * using the {@link ProjectType} advertised by the host.
 *
 * <p>Uses {@link Platform#getBundle(String)} to load optional IDE integrations (such as Buildship)
 * across OSGi bundle classloaders without adding hard {@code Require-Bundle} dependencies.
 */
final class EclipseProjectImporter {

  private static final Logger log = Logger.getLogger(EclipseProjectImporter.class);

  static final String BUILDSHIP_BUNDLE_ID = "org.eclipse.buildship.core";
  static final String M2E_BUNDLE_ID = "org.eclipse.m2e.core";

  private EclipseProjectImporter() {}

  static void configureProject(
      IProject project, ProjectType projectType, IProgressMonitor monitor) {
    if (project == null || !project.exists() || !project.isOpen()) {
      return;
    }

    ProjectType effectiveType = projectType != null ? projectType : ProjectType.GENERIC;
    log.info("Configuring newly created project '" + project.getName() + "' as " + effectiveType);

    SubMonitor subMonitor =
        SubMonitor.convert(monitor, "Configuring project " + project.getName() + "...", 3);

    try {
      project.refreshLocal(IResource.DEPTH_INFINITE, subMonitor.split(1));
    } catch (CoreException e) {
      log.warn("Could not refresh newly created project " + project.getName(), e);
      return;
    }

    if (effectiveType == ProjectType.GENERIC) {
      return;
    }

    IWorkspace workspace = project.getWorkspace();
    boolean hasBuildship =
        effectiveType == ProjectType.GRADLE
            && (isNatureInstalled(workspace, EclipseProjectTypeProvider.GRADLE_NATURE)
                || Platform.getBundle(BUILDSHIP_BUNDLE_ID) != null);
    boolean hasM2e =
        effectiveType == ProjectType.MAVEN
            && (isNatureInstalled(workspace, EclipseProjectTypeProvider.MAVEN_NATURE)
                || Platform.getBundle(M2E_BUNDLE_ID) != null);
    boolean hasJdt = isNatureInstalled(workspace, EclipseProjectTypeProvider.JAVA_NATURE);

    List<String> naturesToAdd = new ArrayList<>();
    if (hasBuildship && isNatureInstalled(workspace, EclipseProjectTypeProvider.GRADLE_NATURE)) {
      naturesToAdd.add(EclipseProjectTypeProvider.GRADLE_NATURE);
    } else if (hasM2e && isNatureInstalled(workspace, EclipseProjectTypeProvider.MAVEN_NATURE)) {
      naturesToAdd.add(EclipseProjectTypeProvider.MAVEN_NATURE);
    }

    if (hasJdt) {
      naturesToAdd.add(EclipseProjectTypeProvider.JAVA_NATURE);
    }

    if (!naturesToAdd.isEmpty()) {
      addNatures(project, naturesToAdd, subMonitor.split(1));
    } else {
      subMonitor.worked(1);
    }

    if (hasBuildship) {
      scheduleBuildshipSynchronize(project);
    } else if (hasJdt && !hasM2e) {
      tryConfigureJavaClasspath(project);
    }

    subMonitor.worked(1);
  }

  private static boolean isNatureInstalled(IWorkspace workspace, String natureId) {
    return workspace.getNatureDescriptor(natureId) != null;
  }

  private static void addNatures(
      IProject project, List<String> naturesToAdd, IProgressMonitor monitor) {
    try {
      IProjectDescription description = project.getDescription();
      List<String> existing = new ArrayList<>(Arrays.asList(description.getNatureIds()));
      boolean changed = false;
      for (String natureId : naturesToAdd) {
        if (!existing.contains(natureId)) {
          existing.add(natureId);
          changed = true;
        }
      }
      if (changed) {
        description.setNatureIds(existing.toArray(new String[0]));
        project.setDescription(description, monitor);
        log.info("Added natures " + naturesToAdd + " to project '" + project.getName() + "'");
      }
    } catch (CoreException e) {
      log.warn("Could not add natures " + naturesToAdd + " to project " + project.getName(), e);
    }
  }

  private static void tryConfigureJavaClasspath(IProject project) {
    try {
      EclipseJdtProjectConfigurator.configureJavaClasspath(project);
      log.info("Configured JDT classpath for project '" + project.getName() + "'");
    } catch (LinkageError | RuntimeException e) {
      log.warn("JDT classpath configuration failed for " + project.getName(), e);
    }
  }

  /**
   * Loads Buildship's {@code GradleCore} via its OSGi {@link Bundle} and synchronizes the project
   * in a dedicated background {@link Job} to avoid deadlocking with the resource negotiation job.
   */
  private static void scheduleBuildshipSynchronize(IProject project) {
    Bundle buildshipBundle = Platform.getBundle(BUILDSHIP_BUNDLE_ID);
    if (buildshipBundle == null) {
      log.warn(
          "Buildship bundle '"
              + BUILDSHIP_BUNDLE_ID
              + "' is not installed; skipping Gradle sync for '"
              + project.getName()
              + "'");
      return;
    }

    IPath location = project.getLocation();
    if (location == null) {
      log.warn("Project '" + project.getName() + "' has no local filesystem location");
      return;
    }

    File rootDir = location.toFile();
    Job syncJob =
        new Job("Synchronizing Gradle project " + project.getName()) {
          @Override
          protected IStatus run(IProgressMonitor monitor) {
            try {
              invokeBuildshipSynchronize(buildshipBundle, project, rootDir, monitor);
              log.info("Buildship Gradle sync completed for project '" + project.getName() + "'");
              return Status.OK_STATUS;
            } catch (Exception | LinkageError e) {
              log.warn(
                  "Buildship Gradle sync failed for project '" + project.getName() + "'", e);
              return new Status(
                  IStatus.WARNING,
                  Saros.PLUGIN_ID,
                  "Could not synchronize Gradle project " + project.getName(),
                  e);
            }
          }
        };
    syncJob.setUser(true);
    syncJob.schedule();
  }

  static void invokeBuildshipSynchronize(
      Bundle buildshipBundle, IProject project, File rootDir, IProgressMonitor monitor)
      throws Exception {
    Class<?> gradleCoreClass = buildshipBundle.loadClass("org.eclipse.buildship.core.GradleCore");
    Object gradleWorkspace = gradleCoreClass.getMethod("getWorkspace").invoke(null);

    Object gradleBuild = null;

    // Prefer existing GradleBuild if Buildship already tracks the project
    try {
      Method getBuildMethod = gradleWorkspace.getClass().getMethod("getBuild", IProject.class);
      Object optionalResult = getBuildMethod.invoke(gradleWorkspace, project);
      if (optionalResult instanceof Optional<?> && ((Optional<?>) optionalResult).isPresent()) {
        gradleBuild = ((Optional<?>) optionalResult).get();
      }
    } catch (ReflectiveOperationException e) {
      log.debug("GradleWorkspace.getBuild(IProject) unavailable, trying createBuild", e);
    }

    if (gradleBuild == null) {
      Class<?> buildConfigClass =
          buildshipBundle.loadClass("org.eclipse.buildship.core.BuildConfiguration");
      Object builder =
          buildConfigClass.getMethod("forRootProjectDirectory", File.class).invoke(null, rootDir);
      Object buildConfig = builder.getClass().getMethod("build").invoke(builder);

      Method createBuildMethod =
          gradleWorkspace.getClass().getMethod("createBuild", buildConfigClass);
      gradleBuild = createBuildMethod.invoke(gradleWorkspace, buildConfig);
    }

    try {
      Method syncWithMonitor =
          gradleBuild.getClass().getMethod("synchronize", IProgressMonitor.class);
      syncWithMonitor.invoke(gradleBuild, monitor);
    } catch (NoSuchMethodException e) {
      gradleBuild.getClass().getMethod("synchronize").invoke(gradleBuild);
    }
  }
}
