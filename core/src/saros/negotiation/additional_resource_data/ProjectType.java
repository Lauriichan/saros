package saros.negotiation.additional_resource_data;

import java.util.Locale;
import saros.negotiation.FileList;
import saros.negotiation.ResourceNegotiationData;

/**
 * Describes the build/project type of a shared reference point so the receiving IDE can import or
 * configure a newly created project appropriately.
 */
public enum ProjectType {
  GRADLE("Gradle"),
  MAVEN("Maven"),
  JAVA("Java"),
  GENERIC("Generic");

  /** Key used inside {@link ResourceNegotiationData#getAdditionalResourceData()}. */
  public static final String ADDITIONAL_DATA_KEY = "projectType";

  private final String displayName;

  ProjectType(String displayName) {
    this.displayName = displayName;
  }

  /** Returns a human-readable label for UI display. */
  public String getDisplayName() {
    return displayName;
  }

  /** Parses a {@link ProjectType} name (case-insensitive), falling back to {@link #GENERIC}. */
  public static ProjectType fromString(String value) {
    if (value == null || value.trim().isEmpty()) {
      return GENERIC;
    }

    try {
      return valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return GENERIC;
    }
  }

  /**
   * Fallback detection from a {@link FileList} when the host did not supply an explicit {@link
   * #ADDITIONAL_DATA_KEY} value.
   */
  public static ProjectType detectFromFileList(FileList fileList) {
    if (fileList == null) {
      return GENERIC;
    }

    boolean hasJavaFile = false;
    for (String path : fileList.getPaths()) {
      String lower = path.toLowerCase(Locale.ROOT);
      if (lower.equals("build.gradle")
          || lower.equals("build.gradle.kts")
          || lower.equals("settings.gradle")
          || lower.equals("settings.gradle.kts")) {
        return GRADLE;
      }
      if (lower.equals("pom.xml")) {
        return MAVEN;
      }
      if (lower.endsWith(".java")) {
        hasJavaFile = true;
      }
    }

    return hasJavaFile ? JAVA : GENERIC;
  }

  /**
   * Resolves the {@link ProjectType} from {@link ResourceNegotiationData#getAdditionalResourceData()}
   * using {@link #ADDITIONAL_DATA_KEY}, falling back to {@link #detectFromFileList(FileList)} when
   * absent or unrecognized.
   */
  public static ProjectType resolve(ResourceNegotiationData data) {
    if (data == null) {
      return GENERIC;
    }

    String explicit = data.getAdditionalResourceData().get(ADDITIONAL_DATA_KEY);
    if (explicit != null && !explicit.trim().isEmpty()) {
      ProjectType parsed = fromString(explicit);
      if (parsed != GENERIC || "GENERIC".equalsIgnoreCase(explicit.trim())) {
        return parsed;
      }
    }

    return detectFromFileList(data.getFileList());
  }
}
