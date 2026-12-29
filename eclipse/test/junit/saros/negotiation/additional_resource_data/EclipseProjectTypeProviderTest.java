package saros.negotiation.additional_resource_data;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertEquals;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.junit.Test;
import saros.filesystem.EclipseReferencePoint;

public class EclipseProjectTypeProviderTest {

  private IProject mockOpenProject(String natureId) throws CoreException {
    IProject project = createMock(IProject.class);
    expect(project.exists()).andStubReturn(true);
    expect(project.isOpen()).andStubReturn(true);
    expect(project.getProject()).andStubReturn(project);
    expect(project.hasNature(EclipseProjectTypeProvider.GRADLE_NATURE))
        .andStubReturn(EclipseProjectTypeProvider.GRADLE_NATURE.equals(natureId));
    expect(project.hasNature(EclipseProjectTypeProvider.MAVEN_NATURE))
        .andStubReturn(EclipseProjectTypeProvider.MAVEN_NATURE.equals(natureId));
    expect(project.hasNature(EclipseProjectTypeProvider.JAVA_NATURE))
        .andStubReturn(EclipseProjectTypeProvider.JAVA_NATURE.equals(natureId));
    return project;
  }

  @Test
  public void testDetectsGradleMavenAndJavaFromNatures() throws CoreException {
    IProject gradleProject = mockOpenProject(EclipseProjectTypeProvider.GRADLE_NATURE);
    IProject mavenProject = mockOpenProject(EclipseProjectTypeProvider.MAVEN_NATURE);
    IProject javaProject = mockOpenProject(EclipseProjectTypeProvider.JAVA_NATURE);

    replay(gradleProject, mavenProject, javaProject);

    assertEquals(
        ProjectType.GRADLE,
        EclipseProjectTypeProvider.detectProjectType(new EclipseReferencePoint(gradleProject)));
    assertEquals(
        ProjectType.MAVEN,
        EclipseProjectTypeProvider.detectProjectType(new EclipseReferencePoint(mavenProject)));
    assertEquals(
        ProjectType.JAVA,
        EclipseProjectTypeProvider.detectProjectType(new EclipseReferencePoint(javaProject)));
  }

  @Test
  public void testFallsBackToBuildFilesWhenNoNatureMatches() throws CoreException {
    IProject project = mockOpenProject(null);
    IFile existing = createMock(IFile.class);
    IFile missing = createMock(IFile.class);

    expect(existing.exists()).andStubReturn(true);
    expect(missing.exists()).andStubReturn(false);
    expect(project.getFile(anyObject(IPath.class)))
        .andAnswer(
            () -> {
              IPath p = (IPath) org.easymock.EasyMock.getCurrentArguments()[0];
              return "build.gradle.kts".equals(p.toString()) ? existing : missing;
            })
        .anyTimes();

    replay(project, existing, missing);

    assertEquals(
        ProjectType.GRADLE,
        EclipseProjectTypeProvider.detectProjectType(new EclipseReferencePoint(project)));
  }

  @Test
  public void testReturnsGenericWhenNoNatureAndNoBuildFiles() throws CoreException {
    IProject project = mockOpenProject(null);
    IFile missing = createMock(IFile.class);

    expect(missing.exists()).andStubReturn(false);
    expect(project.getFile(anyObject(IPath.class))).andStubReturn(missing);

    replay(project, missing);

    assertEquals(
        ProjectType.GENERIC,
        EclipseProjectTypeProvider.detectProjectType(new EclipseReferencePoint(project)));
  }
}
