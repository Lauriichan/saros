package saros.negotiation.additional_resource_data;

import java.util.Collections;
import java.util.Map;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.Path;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ResourceConverter;
import saros.negotiation.AdditionalResourceDataFactory;
import saros.negotiation.AdditionalResourceDataFactory.AdditionalResourceDataProvider;

/**
 * Provides the {@link ProjectType} for a shared Eclipse reference point by inspecting the Eclipse
 * {@link IProject} natures first and falling back to build descriptor files in the root.
 */
public class EclipseProjectTypeProvider implements AdditionalResourceDataProvider {

  private static final Logger log = Logger.getLogger(EclipseProjectTypeProvider.class);

  public static final String GRADLE_NATURE = "org.eclipse.buildship.core.gradleprojectnature";
  public static final String MAVEN_NATURE = "org.eclipse.m2e.core.maven2Nature";
  public static final String JAVA_NATURE = "org.eclipse.jdt.core.javanature";

  public EclipseProjectTypeProvider(AdditionalResourceDataFactory additionalResourceDataFactory) {
    additionalResourceDataFactory.registerAdditionalResourceDataProvider(this);
  }

  @Override
  public Map<String, String> getMapping(IReferencePoint referencePoint) {
    ProjectType projectType = detectProjectType(referencePoint);
    return Collections.singletonMap(ProjectType.ADDITIONAL_DATA_KEY, projectType.name());
  }

  public static ProjectType detectProjectType(IReferencePoint referencePoint) {
    IContainer container = ResourceConverter.getDelegate(referencePoint);
    if (container == null) {
      return ProjectType.GENERIC;
    }

    IProject project = container.getProject();
    if (project != null && project.isOpen()) {
      ProjectType fromNature = detectFromNatures(project);
      if (fromNature != null) {
        return fromNature;
      }
    }

    return detectFromRootFiles(container);
  }

  static ProjectType detectFromNatures(IProject project) {
    try {
      if (project.hasNature(GRADLE_NATURE)) {
        return ProjectType.GRADLE;
      }
      if (project.hasNature(MAVEN_NATURE)) {
        return ProjectType.MAVEN;
      }
      if (project.hasNature(JAVA_NATURE)) {
        return ProjectType.JAVA;
      }
    } catch (CoreException e) {
      log.debug("Could not inspect natures for project " + project.getName(), e);
    }
    return null;
  }

  static ProjectType detectFromRootFiles(IContainer container) {
    if (existsFile(container, "build.gradle")
        || existsFile(container, "build.gradle.kts")
        || existsFile(container, "settings.gradle")
        || existsFile(container, "settings.gradle.kts")) {
      return ProjectType.GRADLE;
    }
    if (existsFile(container, "pom.xml")) {
      return ProjectType.MAVEN;
    }
    return ProjectType.GENERIC;
  }

  private static boolean existsFile(IContainer container, String name) {
    return container.getFile(new Path(name)).exists();
  }
}
