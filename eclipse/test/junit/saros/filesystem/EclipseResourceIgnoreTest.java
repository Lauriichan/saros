package saros.filesystem;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Set;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EclipseResourceIgnoreTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  private EclipseReferencePoint createProjectRefPoint(boolean derived, boolean teamPrivate) {
    IProject project = createMock(IProject.class);
    IFile file = createMock(IFile.class);

    expect(project.exists()).andStubReturn(true);
    expect(project.getType()).andStubReturn(IResource.PROJECT);
    expect(project.getLocation()).andStubReturn(null);
    expect(project.getFile(anyObject(IPath.class))).andStubReturn(file);
    expect(file.isDerived(IResource.CHECK_ANCESTORS)).andStubReturn(derived);
    expect(file.isTeamPrivateMember(IResource.CHECK_ANCESTORS)).andStubReturn(teamPrivate);
    expect(file.getProject()).andStubReturn(null);

    replay(project, file);

    return new EclipseReferencePoint(project);
  }

  @Test
  public void testEclipseMetadataAndGitAreIgnoredAtProjectRoot() {
    EclipseReferencePoint refPoint = createProjectRefPoint(false, false);

    String[] ignoredPaths = {
      ".git/config",
      ".sarosignore",
      ".project",
      ".classpath",
      ".settings/org.eclipse.jdt.core.prefs"
    };

    for (String path : ignoredPaths) {
      assertTrue("Expected ignored: " + path, refPoint.getFile(path).isIgnored());
    }
  }

  @Test
  public void testDerivedAndTeamPrivateResourcesAreIgnored() {
    EclipseReferencePoint derivedRefPoint = createProjectRefPoint(true, false);
    assertTrue(derivedRefPoint.getFile("generated/App.class").isIgnored());

    EclipseReferencePoint teamPrivateRefPoint = createProjectRefPoint(false, true);
    assertTrue(teamPrivateRefPoint.getFile("internal/meta").isIgnored());
  }

  @Test
  public void testSourceAndGradleConfigFilesAreNotIgnored() {
    EclipseReferencePoint refPoint = createProjectRefPoint(false, false);

    String[] includedPaths = {
      "README.md",
      "gradle/wrapper/gradle-wrapper.properties",
      "build.gradle",
      "build.gradle.kts",
      "buildSrc/build.gradle.kts",
      "src/Main.java",
      "src/main/java/com/example/App.java"
    };

    for (String path : includedPaths) {
      assertFalse("Expected NOT ignored: " + path, refPoint.getFile(path).isIgnored());
    }
  }

  @Test
  public void testProjectMetadataInsideSubfolderRefPointIsNotTreatedAsRootMetadata() {
    IFolder folder = createMock(IFolder.class);
    IFile file = createMock(IFile.class);

    expect(folder.exists()).andStubReturn(true);
    expect(folder.getType()).andStubReturn(IResource.FOLDER);
    expect(folder.getLocation()).andStubReturn(null);
    expect(folder.getFile(anyObject(IPath.class))).andStubReturn(file);
    expect(file.isDerived(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.isTeamPrivateMember(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.getProject()).andStubReturn(null);

    replay(folder, file);

    EclipseReferencePoint refPoint = new EclipseReferencePoint(folder);
    assertFalse(refPoint.getFile(".project").isIgnored());
  }

  @Test
  public void testShareSelectionRegistryOverridesDefaultIgnored() {
    EclipseReferencePoint refPoint = createProjectRefPoint(false, false);

    try {
      ShareSelectionFilter filter =
          new ShareSelectionFilter(
              Set.of(Paths.get(".settings/org.eclipse.jdt.core.prefs")),
              Set.of(Paths.get("src/Main.java")));
      ShareSelectionRegistry.setFilter(refPoint, filter);

      EclipseFile settingsFile = (EclipseFile) refPoint.getFile(".settings/org.eclipse.jdt.core.prefs");
      assertTrue(settingsFile.isDefaultIgnored());
      assertFalse(settingsFile.isIgnored());

      EclipseFile mainFile = (EclipseFile) refPoint.getFile("src/Main.java");
      assertFalse(mainFile.isDefaultIgnored());
      assertTrue(mainFile.isIgnored());
    } finally {
      ShareSelectionRegistry.clearFilter(refPoint);
    }
  }

  @Test
  public void testGitIgnoreRulesAreRespected() throws IOException {
    java.io.File root = tempFolder.getRoot();
    Files.writeString(root.toPath().resolve(".gitignore"), "build/\n*.log\n");

    IProject project = createMock(IProject.class);
    IFile file = createMock(IFile.class);

    expect(project.exists()).andStubReturn(true);
    expect(project.getType()).andStubReturn(IResource.PROJECT);
    expect(project.getLocation()).andStubReturn(new Path(root.getAbsolutePath()));
    expect(project.getFile(anyObject(IPath.class))).andStubReturn(file);
    expect(file.isDerived(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.isTeamPrivateMember(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.getProject()).andStubReturn(null);

    replay(project, file);

    EclipseReferencePoint refPoint = new EclipseReferencePoint(project);
    assertTrue(refPoint.getFile("build/app.jar").isIgnored());
    assertTrue(refPoint.getFile("debug.log").isIgnored());
    assertFalse(refPoint.getFile("src/Main.java").isIgnored());
  }

  @Test
  public void testShareSelectionRegistryMatchesSeparateEclipseReferencePointInstances() {
    IProject project = createMock(IProject.class);
    IFile file = createMock(IFile.class);

    expect(project.exists()).andStubReturn(true);
    expect(project.getType()).andStubReturn(IResource.PROJECT);
    expect(project.getLocation()).andStubReturn(null);
    expect(project.getFile(anyObject(IPath.class))).andStubReturn(file);
    expect(file.isDerived(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.isTeamPrivateMember(IResource.CHECK_ANCESTORS)).andStubReturn(false);
    expect(file.getProject()).andStubReturn(null);

    replay(project, file);

    EclipseReferencePoint dialogRefPoint = new EclipseReferencePoint(project);
    EclipseReferencePoint fileListRefPoint = new EclipseReferencePoint(project);

    try {
      ShareSelectionRegistry.setFilter(
          dialogRefPoint,
          new ShareSelectionFilter(Set.of(Paths.get("src")), Set.of(Paths.get("logs")), true));

      assertFalse(fileListRefPoint.getFile("src/Main.java").isIgnored());
      assertTrue(fileListRefPoint.getFile("logs/out.txt").isIgnored());
      assertTrue(fileListRefPoint.getFile("unlisted.txt").isIgnored());
    } finally {
      ShareSelectionRegistry.clearFilter(dialogRefPoint);
    }
  }
}
