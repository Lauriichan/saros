package saros.negotiation.additional_resource_data;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import saros.negotiation.FileList;
import saros.negotiation.FileListFactory;
import saros.negotiation.ResourceNegotiationData;

public class ProjectTypeTest {

  @Test
  public void testFromString() {
    assertEquals(ProjectType.GRADLE, ProjectType.fromString("GRADLE"));
    assertEquals(ProjectType.GRADLE, ProjectType.fromString("gradle"));
    assertEquals(ProjectType.MAVEN, ProjectType.fromString(" Maven "));
    assertEquals(ProjectType.JAVA, ProjectType.fromString("java"));
    assertEquals(ProjectType.GENERIC, ProjectType.fromString("generic"));
    assertEquals(ProjectType.GENERIC, ProjectType.fromString("unknown"));
    assertEquals(ProjectType.GENERIC, ProjectType.fromString(""));
    assertEquals(ProjectType.GENERIC, ProjectType.fromString(null));
  }

  @Test
  public void testDetectFromFileList() {
    assertEquals(ProjectType.GENERIC, ProjectType.detectFromFileList(null));

    FileList gradle = FileListFactory.createFileList(Arrays.asList("build.gradle.kts", "src/Main.java"));
    assertEquals(ProjectType.GRADLE, ProjectType.detectFromFileList(gradle));

    FileList gradleGroovy = FileListFactory.createFileList(Arrays.asList("settings.gradle", "README.md"));
    assertEquals(ProjectType.GRADLE, ProjectType.detectFromFileList(gradleGroovy));

    FileList maven = FileListFactory.createFileList(Arrays.asList("pom.xml", "src/main/java/App.java"));
    assertEquals(ProjectType.MAVEN, ProjectType.detectFromFileList(maven));

    FileList java = FileListFactory.createFileList(Arrays.asList("src/Main.java", "README.md"));
    assertEquals(ProjectType.JAVA, ProjectType.detectFromFileList(java));

    FileList generic = FileListFactory.createFileList(Collections.singletonList("notes.txt"));
    assertEquals(ProjectType.GENERIC, ProjectType.detectFromFileList(generic));
  }

  @Test
  public void testResolvePrefersExplicitAdditionalData() {
    FileList javaFiles = FileListFactory.createFileList(Collections.singletonList("src/Main.java"));

    ResourceNegotiationData explicitGradle =
        new ResourceNegotiationData(
            "rp-1",
            "demo",
            javaFiles,
            Collections.singletonMap(ProjectType.ADDITIONAL_DATA_KEY, "GRADLE"));
    assertEquals(ProjectType.GRADLE, ProjectType.resolve(explicitGradle));

    ResourceNegotiationData explicitGeneric =
        new ResourceNegotiationData(
            "rp-2",
            "demo",
            javaFiles,
            Collections.singletonMap(ProjectType.ADDITIONAL_DATA_KEY, "GENERIC"));
    assertEquals(ProjectType.GENERIC, ProjectType.resolve(explicitGeneric));

    ResourceNegotiationData noData =
        new ResourceNegotiationData("rp-3", "demo", javaFiles, Collections.emptyMap());
    assertEquals(ProjectType.JAVA, ProjectType.resolve(noData));

    ResourceNegotiationData invalidData =
        new ResourceNegotiationData(
            "rp-4",
            "demo",
            javaFiles,
            Collections.singletonMap(ProjectType.ADDITIONAL_DATA_KEY, "INVALID"));
    assertEquals(ProjectType.JAVA, ProjectType.resolve(invalidData));

    assertEquals(ProjectType.GENERIC, ProjectType.resolve(null));
  }
}
