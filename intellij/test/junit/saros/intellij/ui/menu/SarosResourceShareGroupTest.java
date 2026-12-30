package saros.intellij.ui.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.util.Collections;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.session.ISarosSession;

public class SarosResourceShareGroupTest {

  @Test
  public void testIsAlreadySharedAcrossOpenProjects() {
    Project project1 = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project1.isInitialized()).andStubReturn(true);
    EasyMock.replay(project1);

    VirtualFile sharedRoot = mockDir("/workspace/project-a");
    VirtualFile nestedDir = mockDir("/workspace/project-a/src");
    VirtualFile otherProjectRoot = mockDir("/workspace/project-b");

    IntellijReferencePoint sharedRefPoint = new IntellijReferencePoint(project1, sharedRoot);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getReferencePoints())
        .andStubReturn(Collections.singleton(sharedRefPoint));
    EasyMock.replay(session);

    assertTrue(SarosResourceShareGroup.isAlreadyShared(session, sharedRoot));
    assertTrue(SarosResourceShareGroup.isAlreadyShared(session, nestedDir));
    assertFalse(SarosResourceShareGroup.isAlreadyShared(session, otherProjectRoot));
  }

  @Test
  public void testAddReferencePointActionLabel() {
    AddReferencePointToSessionAction action = new AddReferencePointToSessionAction();
    assertEquals("Add Project to Session", action.getTemplatePresentation().getText());
    assertEquals(
        "Add this project/directory to the currently running Saros session",
        action.getTemplatePresentation().getDescription());
  }

  private static VirtualFile mockDir(String path) {
    VirtualFile dir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(dir.exists()).andStubReturn(true);
    EasyMock.expect(dir.isDirectory()).andStubReturn(true);
    EasyMock.expect(dir.getPath()).andStubReturn(path);
    EasyMock.replay(dir);
    return dir;
  }
}
