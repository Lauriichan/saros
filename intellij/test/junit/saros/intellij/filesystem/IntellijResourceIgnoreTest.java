package saros.intellij.filesystem;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import org.easymock.EasyMock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.powermock.api.easymock.PowerMock;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.core.classloader.annotations.SuppressStaticInitializationFor;
import org.powermock.modules.junit4.PowerMockRunner;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.intellij.editor.ProjectAPI;

@RunWith(PowerMockRunner.class)
@PrepareForTest({ProjectAPI.class})
@SuppressStaticInitializationFor("saros.intellij.editor.ProjectAPI")
public class IntellijResourceIgnoreTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testIdeAndVcsMetadataIgnored() {
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get(".git")));
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get(".git", "config")));
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get(".idea")));
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get(".idea", "workspace.xml")));
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("module.iml")));
    assertTrue(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("sub", "module.iml")));
  }

  @Test
  public void testRegularProjectPathsNotHardcodedAsIgnored() {
    assertFalse(
        AbstractIntellijResource.isIdeOrVcsMetadata(
            Paths.get("gradle", "wrapper", "gradle-wrapper.properties")));
    assertFalse(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("build.gradle")));
    assertFalse(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("build.gradle.kts")));
    assertFalse(
        AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("buildSrc", "build.gradle.kts")));
    assertFalse(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("src", "Main.java")));
    assertFalse(AbstractIntellijResource.isIdeOrVcsMetadata(Paths.get("build", "output.txt")));
  }

  @Test
  public void testIsIgnoredDelegatesToProjectApi() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    VirtualFile ignoredFile = EasyMock.createNiceMock(VirtualFile.class);
    VirtualFile normalFile = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(rootDir.exists()).andStubReturn(true);
    EasyMock.expect(rootDir.isDirectory()).andStubReturn(true);
    EasyMock.expect(rootDir.findFileByRelativePath("generated/out.class")).andReturn(ignoredFile);
    EasyMock.expect(rootDir.findFileByRelativePath("src/Main.java")).andReturn(normalFile);
    EasyMock.replay(rootDir, ignoredFile, normalFile);

    PowerMock.mockStatic(ProjectAPI.class);
    EasyMock.expect(ProjectAPI.isIgnoredByIde(project, ignoredFile)).andReturn(true);
    EasyMock.expect(ProjectAPI.isIgnoredByIde(project, normalFile)).andReturn(false);
    PowerMock.replay(ProjectAPI.class);

    IntellijReferencePoint referencePoint = new IntellijReferencePoint(project, rootDir);
    assertTrue(new IntellijFile(referencePoint, Paths.get("generated", "out.class")).isIgnored());
    assertFalse(new IntellijFile(referencePoint, Paths.get("src", "Main.java")).isIgnored());

    PowerMock.verify(ProjectAPI.class);
  }

  @Test
  public void testSarosIgnoreConfigFileIsAlwaysIgnored() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(rootDir.exists()).andStubReturn(true);
    EasyMock.expect(rootDir.isDirectory()).andStubReturn(true);
    EasyMock.replay(rootDir);

    IntellijReferencePoint referencePoint = new IntellijReferencePoint(project, rootDir);
    ShareSelectionFilter filter =
        new ShareSelectionFilter(
            Collections.singleton(Paths.get(ShareSelectionFilter.CONFIG_FILE_NAME)),
            Collections.emptySet(),
            true);
    ShareSelectionRegistry.setFilter(referencePoint, filter);
    try {
      assertTrue(
          new IntellijFile(referencePoint, Paths.get(ShareSelectionFilter.CONFIG_FILE_NAME))
              .isIgnored());
    } finally {
      ShareSelectionRegistry.clearFilter(referencePoint);
    }
  }

  @Test
  public void testIsDefaultIgnoredRespectsGitIgnore() throws Exception {
    java.io.File rootDirFile = tempFolder.newFolder("proj");
    try (java.io.FileOutputStream out =
        new java.io.FileOutputStream(new java.io.File(rootDirFile, ".gitignore"))) {
      out.write("build/\n*.log\n".getBytes(StandardCharsets.UTF_8));
    }

    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(rootDir.exists()).andStubReturn(true);
    EasyMock.expect(rootDir.isDirectory()).andStubReturn(true);
    EasyMock.expect(rootDir.getPath()).andStubReturn(rootDirFile.getAbsolutePath());
    EasyMock.replay(rootDir);

    IntellijReferencePoint referencePoint = new IntellijReferencePoint(project, rootDir);
    assertTrue(new IntellijFolder(referencePoint, Paths.get("build")).isDefaultIgnored());
    assertTrue(
        new IntellijFile(referencePoint, Paths.get("build", "out.jar")).isDefaultIgnored());
    assertTrue(new IntellijFile(referencePoint, Paths.get("debug.log")).isDefaultIgnored());
  }
}
