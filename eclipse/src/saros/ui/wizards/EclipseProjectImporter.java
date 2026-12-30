package saros.ui.wizards;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Path;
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

  private static final Pattern MAVEN_MODULE_PATTERN =
      Pattern.compile("<module>\\s*([^<]+?)\\s*</module>", Pattern.CASE_INSENSITIVE);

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
    } else if (effectiveType == ProjectType.MAVEN) {
      importMavenSubmodules(project, subMonitor.split(1));
    } else if (hasJdt && !hasM2e) {
      tryConfigureJavaClasspath(project);
    }

    subMonitor.worked(1);
  }

  /**
   * Finds Maven submodule directories under {@code rootDir} by inspecting {@code <module>} entries
   * in {@code rootDir/pom.xml} and scanning immediate child directories containing a {@code
   * pom.xml}.
   */
  static List<File> findMavenSubmoduleDirs(File rootDir) {
    Set<File> result = new LinkedHashSet<>();
    if (rootDir == null || !rootDir.isDirectory()) {
      return new ArrayList<>();
    }

    File canonicalRoot;
    try {
      canonicalRoot = rootDir.getCanonicalFile();
    } catch (IOException e) {
      canonicalRoot = rootDir.getAbsoluteFile();
    }

    File pom = new File(canonicalRoot, "pom.xml");
    if (pom.isFile()) {
      try {
        String content = new String(Files.readAllBytes(pom.toPath()), StandardCharsets.UTF_8);
        Matcher matcher = MAVEN_MODULE_PATTERN.matcher(content);
        while (matcher.find()) {
          String rel = matcher.group(1).trim();
          if (rel.isEmpty()) {
            continue;
          }
          File moduleDir = new File(canonicalRoot, rel).getCanonicalFile();
          if (moduleDir.isDirectory() && !moduleDir.equals(canonicalRoot)) {
            result.add(moduleDir);
          }
        }
      } catch (IOException e) {
        log.debug("Could not read pom.xml for Maven module discovery: " + pom, e);
      }
    }

    File[] children = canonicalRoot.listFiles();
    if (children != null) {
      Arrays.sort(children);
      for (File child : children) {
        if (child.isDirectory() && new File(child, "pom.xml").isFile()) {
          try {
            File canonicalChild = child.getCanonicalFile();
            if (!canonicalChild.equals(canonicalRoot)) {
              result.add(canonicalChild);
            }
          } catch (IOException e) {
            result.add(child.getAbsoluteFile());
          }
        }
      }
    }

    return new ArrayList<>(result);
  }

  private static void importMavenSubmodules(IProject rootProject, IProgressMonitor monitor) {
    IPath rootLocation = rootProject.getLocation();
    if (rootLocation == null) {
      return;
    }

    List<File> moduleDirs = findMavenSubmoduleDirs(rootLocation.toFile());
    if (moduleDirs.isEmpty()) {
      return;
    }

    IWorkspace workspace = rootProject.getWorkspace();
    List<String> naturesToAdd = new ArrayList<>();
    if (isNatureInstalled(workspace, EclipseProjectTypeProvider.MAVEN_NATURE)) {
      naturesToAdd.add(EclipseProjectTypeProvider.MAVEN_NATURE);
    }
    if (isNatureInstalled(workspace, EclipseProjectTypeProvider.JAVA_NATURE)) {
      naturesToAdd.add(EclipseProjectTypeProvider.JAVA_NATURE);
    }

    IProject[] existingProjects = workspace.getRoot().getProjects();
    for (File moduleDir : moduleDirs) {
      IPath modulePath = Path.fromOSString(moduleDir.getAbsolutePath());
      IProject matched = null;
      for (IProject candidate : existingProjects) {
        IPath candLoc = candidate.getLocation();
        if (candLoc != null && candLoc.equals(modulePath)) {
          matched = candidate;
          break;
        }
      }

      if (matched != null) {
        try {
          if (matched.isOpen()) {
            matched.refreshLocal(IResource.DEPTH_INFINITE, monitor);
          }
          log.info(
              "Matched existing workspace Maven module project '" + matched.getName() + "'");
        } catch (CoreException e) {
          log.warn("Could not refresh existing Maven module " + matched.getName(), e);
        }
        continue;
      }

      String name = moduleDir.getName();
      IProject moduleProject = workspace.getRoot().getProject(name);
      if (moduleProject.exists()) {
        log.info(
            "Skipping Maven module '"
                + name
                + "' because a project with that name already exists at a different location");
        continue;
      }

      try {
        IProjectDescription desc = workspace.newProjectDescription(name);
        desc.setLocation(modulePath);
        if (!naturesToAdd.isEmpty()) {
          desc.setNatureIds(naturesToAdd.toArray(new String[0]));
        }
        moduleProject.create(desc, monitor);
        moduleProject.open(IResource.BACKGROUND_REFRESH, monitor);
        log.info("Imported Maven submodule project '" + name + "' from " + moduleDir);
      } catch (CoreException e) {
        log.warn("Could not import Maven submodule '" + name + "' from " + moduleDir, e);
      }
    }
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
