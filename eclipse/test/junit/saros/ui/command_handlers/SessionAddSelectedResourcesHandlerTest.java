package saros.ui.command_handlers;

import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.junit.Test;

public class SessionAddSelectedResourcesHandlerTest {

  @Test
  public void testExtractTargetContainersMapsProjectsFilesNullsAndDeduplicates() {
    IProject projA = createNiceMock(IProject.class);
    IProject projB = createNiceMock(IProject.class);
    IFile fileInA = createNiceMock(IFile.class);
    expect(fileInA.getProject()).andStubReturn(projA);
    IFile fileInB = createNiceMock(IFile.class);
    expect(fileInB.getProject()).andStubReturn(projB);
    IFile orphanFile = createNiceMock(IFile.class);
    expect(orphanFile.getProject()).andStubReturn(null);
    replay(projA, projB, fileInA, fileInB, orphanFile);

    Set<IContainer> result =
        SessionAddSelectedResourcesHandler.extractTargetContainers(
            Arrays.asList(null, projA, fileInA, fileInB, orphanFile, projA));

    assertEquals(2, result.size());
    assertTrue(result.contains(projA));
    assertTrue(result.contains(projB));
  }

  @Test
  public void testExtractTargetContainersEmptyAndNull() {
    assertTrue(
        SessionAddSelectedResourcesHandler.extractTargetContainers(Collections.emptyList())
            .isEmpty());
    assertTrue(SessionAddSelectedResourcesHandler.extractTargetContainers(null).isEmpty());
  }
}
