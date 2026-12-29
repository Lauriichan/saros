package saros.ui.wizards;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.eq;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.expectLastCall;
import static org.easymock.EasyMock.replay;
import static org.easymock.EasyMock.verify;

import java.io.IOException;
import java.nio.file.Files;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AddReferencePointsToSessionWizardTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testCreateContainerCreatesAndOpensNewProject() throws CoreException {
    IWorkspace workspace = createMock(IWorkspace.class);
    IWorkspaceRoot root = createMock(IWorkspaceRoot.class);
    IProject project = createMock(IProject.class);
    IProjectDescription description = createMock(IProjectDescription.class);

    expect(project.exists()).andReturn(false);
    expect(project.getName()).andStubReturn("MyNewProject");
    expect(workspace.getRoot()).andReturn(root);
    expect(root.getLocation()).andReturn(new Path(tempFolder.getRoot().getAbsolutePath()));
    expect(workspace.newProjectDescription("MyNewProject")).andReturn(description);
    project.create(eq(description), anyObject(IProgressMonitor.class));
    expectLastCall().once();
    expect(project.isOpen()).andReturn(false);
    project.open(eq(IResource.BACKGROUND_REFRESH), anyObject(IProgressMonitor.class));
    expectLastCall().once();

    replay(workspace, root, project, description);

    AddReferencePointsToSessionWizard.createContainer(project, workspace, new NullProgressMonitor());

    verify(workspace, root, project, description);
  }

  @Test
  public void testCreateContainerLoadsExistingDotProjectDescriptor()
      throws CoreException, IOException {
    java.io.File projectDir = tempFolder.newFolder("ExistingOnDisk");
    java.io.File dotProject =
        new java.io.File(projectDir, IProjectDescription.DESCRIPTION_FILE_NAME);
    Files.writeString(dotProject.toPath(), "<projectDescription/>");

    IWorkspace workspace = createMock(IWorkspace.class);
    IWorkspaceRoot root = createMock(IWorkspaceRoot.class);
    IProject project = createMock(IProject.class);
    IProjectDescription description = createMock(IProjectDescription.class);

    expect(project.exists()).andReturn(false);
    expect(project.getName()).andStubReturn("ExistingOnDisk");
    expect(workspace.getRoot()).andReturn(root);
    expect(root.getLocation()).andReturn(new Path(tempFolder.getRoot().getAbsolutePath()));
    expect(workspace.loadProjectDescription(new Path(dotProject.getAbsolutePath())))
        .andReturn(description);
    project.create(eq(description), anyObject(IProgressMonitor.class));
    expectLastCall().once();
    expect(project.isOpen()).andReturn(false);
    project.open(eq(IResource.BACKGROUND_REFRESH), anyObject(IProgressMonitor.class));
    expectLastCall().once();

    replay(workspace, root, project, description);

    AddReferencePointsToSessionWizard.createContainer(project, workspace, new NullProgressMonitor());

    verify(workspace, root, project, description);
  }

  @Test
  public void testCreateContainerCreatesFolder() throws CoreException {
    IWorkspace workspace = createMock(IWorkspace.class);
    IFolder folder = createMock(IFolder.class);

    expect(folder.exists()).andReturn(false);
    folder.create(eq(true), eq(true), anyObject(IProgressMonitor.class));
    expectLastCall().once();

    replay(workspace, folder);

    AddReferencePointsToSessionWizard.createContainer(folder, workspace, new NullProgressMonitor());

    verify(workspace, folder);
  }
}
