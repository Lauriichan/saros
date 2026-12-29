package saros.negotiation.additional_resource_data;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.IReferencePoint;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.runtime.FilesystemRunner;
import saros.negotiation.AdditionalResourceDataFactory;

/**
 * Provides {@link ProjectType} metadata in {@link AdditionalResourceDataFactory} based on the
 * IntelliJ module configuration or root build files.
 */
public class IntellijProjectTypeProvider
    implements AdditionalResourceDataFactory.AdditionalResourceDataProvider {

  public IntellijProjectTypeProvider(AdditionalResourceDataFactory additionalResourceDataFactory) {
    additionalResourceDataFactory.registerAdditionalResourceDataProvider(this);
  }

  @Override
  public Map<String, String> getMapping(IReferencePoint referencePoint) {
    if (!(referencePoint instanceof IntellijReferencePoint)) {
      return Collections.emptyMap();
    }

    IntellijReferencePoint intellijRefPoint = (IntellijReferencePoint) referencePoint;
    ProjectType type = detectProjectType(intellijRefPoint);
    return Collections.singletonMap(ProjectType.ADDITIONAL_DATA_KEY, type.name());
  }

  @NotNull
  static ProjectType detectProjectType(@NotNull IntellijReferencePoint referencePoint) {
    Project project = referencePoint.getProject();
    VirtualFile rootDir = referencePoint.getVirtualFile();

    ProjectType fromModule = detectFromModule(project, rootDir);
    if (fromModule != null) {
      return fromModule;
    }

    return detectFromBuildFiles(rootDir);
  }

  @Nullable
  private static ProjectType detectFromModule(@NotNull Project project, @NotNull VirtualFile rootDir) {
    if (project.isDisposed()) {
      return null;
    }

    try {
      return FilesystemRunner.runReadAction(
          () -> {
            ProjectRootManager rootManager = ProjectRootManager.getInstance(project);
            if (rootManager == null || rootManager.getFileIndex() == null) {
              return null;
            }

            Module module = rootManager.getFileIndex().getModuleForFile(rootDir, false);
            if (module == null) {
              return null;
            }

            ProjectType externalType = detectFromExternalSystem(module);
            if (externalType != null) {
              return externalType;
            }

            // Prefer explicit build files over generic JAVA module type
            ProjectType buildFileType = detectFromBuildFiles(rootDir);
            if (buildFileType != ProjectType.GENERIC) {
              return buildFileType;
            }

            ModuleType<?> moduleType = ModuleType.get(module);
            if (moduleType != null
                && moduleType.getId() != null
                && moduleType.getId().toUpperCase().contains("JAVA")) {
              return ProjectType.JAVA;
            }

            ModuleRootManager moduleRootManager = ModuleRootManager.getInstance(module);
            if (moduleRootManager != null && moduleRootManager.getSourceRoots().length > 0) {
              return ProjectType.JAVA;
            }

            return null;
          });
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  @Nullable
  private static ProjectType detectFromExternalSystem(@NotNull Module module) {
    try {
      Class<?> managerClass =
          Class.forName("com.intellij.openapi.externalSystem.ExternalSystemModulePropertyManager");
      Method getInstance = managerClass.getMethod("getInstance", Module.class);
      Method getExternalSystemId = managerClass.getMethod("getExternalSystemId");
      Object manager = getInstance.invoke(null, module);
      if (manager == null) {
        return null;
      }
      Object id = getExternalSystemId.invoke(manager);
      if (id instanceof String) {
        String systemId = ((String) id).trim().toUpperCase();
        if (systemId.contains("GRADLE")) {
          return ProjectType.GRADLE;
        }
        if (systemId.contains("MAVEN")) {
          return ProjectType.MAVEN;
        }
      }
    } catch (ReflectiveOperationException | RuntimeException ignored) {
      // ExternalSystem module not available
    }
    return null;
  }

  @NotNull
  static ProjectType detectFromBuildFiles(@NotNull VirtualFile rootDir) {
    if (rootDir.findChild("build.gradle") != null
        || rootDir.findChild("build.gradle.kts") != null
        || rootDir.findChild("settings.gradle") != null
        || rootDir.findChild("settings.gradle.kts") != null) {
      return ProjectType.GRADLE;
    }
    if (rootDir.findChild("pom.xml") != null) {
      return ProjectType.MAVEN;
    }
    return ProjectType.GENERIC;
  }
}
