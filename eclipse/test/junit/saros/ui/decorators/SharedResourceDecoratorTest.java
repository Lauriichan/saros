package saros.ui.decorators;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.eq;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.easymock.EasyMock.verify;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.Path;
import org.eclipse.jface.viewers.IDecoration;
import org.junit.Test;
import saros.filesystem.EclipseReferencePoint;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource.Type;
import saros.session.ISarosSession;
import saros.ui.Messages;

public class SharedResourceDecoratorTest {

  @Test
  public void testNestedChildModuleProjectMatchesParentReferencePoint() {
    IContainer parentDelegate = createNiceMock(IContainer.class);
    expect(parentDelegate.exists()).andStubReturn(true);
    expect(parentDelegate.getLocation()).andStubReturn(new Path("/workspace/test-parent"));
    replay(parentDelegate);

    IReferencePoint parentRef = new EclipseReferencePoint(parentDelegate);

    IProject childModule = createNiceMock(IProject.class);
    expect(childModule.getLocation()).andStubReturn(new Path("/workspace/test-parent/test-sub-a"));
    replay(childModule);

    IProject siblingWithSamePrefix = createNiceMock(IProject.class);
    expect(siblingWithSamePrefix.getLocation())
        .andStubReturn(new Path("/workspace/test-parent-2"));
    replay(siblingWithSamePrefix);

    assertTrue(
        SharedResourceDecorator.isNestedUnderSharedReferencePoint(
            childModule, Collections.singleton(parentRef)));
    assertFalse(
        SharedResourceDecorator.isNestedUnderSharedReferencePoint(
            siblingWithSamePrefix, Collections.singleton(parentRef)));
  }

  @Test
  public void testNullLocationReturnsFalse() {
    IProject childModule = createNiceMock(IProject.class);
    expect(childModule.getLocation()).andStubReturn(null);
    replay(childModule);

    assertFalse(
        SharedResourceDecorator.isNestedUnderSharedReferencePoint(
            childModule, Collections.emptySet()));
  }

  @Test
  public void testDecorateSharedProjectRootAddsOverlayAndSharedSuffix() {
    IProject project = createNiceMock(IProject.class);
    saros.filesystem.IResource wrapped = createNiceMock(saros.filesystem.IResource.class);
    expect(wrapped.getType()).andStubReturn(Type.REFERENCE_POINT);
    ISarosSession session = createNiceMock(ISarosSession.class);
    expect(session.isShared(wrapped)).andStubReturn(true);

    IDecoration decoration = createMock(IDecoration.class);
    decoration.addOverlay(anyObject(), eq(IDecoration.TOP_LEFT));
    decoration.addSuffix(Messages.SharedBaseResourceDecorator_shared);
    replay(project, wrapped, session, decoration);

    SharedResourceDecorator.decorateResource(session, project, wrapped, decoration);
    verify(decoration);
  }

  @Test
  public void testDecorateSharedFileAddsOverlayWithoutNotSyncedSuffix() {
    IFile file = createNiceMock(IFile.class);
    saros.filesystem.IResource wrapped = createNiceMock(saros.filesystem.IResource.class);
    expect(wrapped.getType()).andStubReturn(Type.FILE);
    ISarosSession session = createNiceMock(ISarosSession.class);
    expect(session.isShared(wrapped)).andStubReturn(true);

    IDecoration decoration = createMock(IDecoration.class);
    decoration.addOverlay(anyObject(), eq(IDecoration.TOP_LEFT));
    replay(file, wrapped, session, decoration);

    SharedResourceDecorator.decorateResource(session, file, wrapped, decoration);
    verify(decoration);
  }

  @Test
  public void testDecorateExcludedFileInSharedProjectAddsNotSyncedOnly() {
    IFile file = createNiceMock(IFile.class);
    saros.filesystem.IResource wrapped = createNiceMock(saros.filesystem.IResource.class);
    expect(wrapped.getType()).andStubReturn(Type.FILE);
    ISarosSession session = createNiceMock(ISarosSession.class);
    expect(session.isShared(wrapped)).andStubReturn(false);

    IDecoration decoration = createMock(IDecoration.class);
    decoration.addSuffix(Messages.SharedBaseResourceDecorator_not_synced);
    replay(file, wrapped, session, decoration);

    SharedResourceDecorator.decorateResource(session, file, wrapped, decoration);
    verify(decoration);
  }

  @Test
  public void testDecorateFileInUnsharedProjectAddsNothing() {
    IContainer parentDelegate = createNiceMock(IContainer.class);
    expect(parentDelegate.exists()).andStubReturn(true);
    expect(parentDelegate.getLocation()).andStubReturn(new Path("/workspace/shared-proj"));
    replay(parentDelegate);
    IReferencePoint sharedRef = new EclipseReferencePoint(parentDelegate);

    IFile file = createNiceMock(IFile.class);
    expect(file.getLocation()).andStubReturn(new Path("/workspace/other-proj/App.java"));
    ISarosSession session = createNiceMock(ISarosSession.class);
    expect(session.getReferencePoints()).andStubReturn(Collections.singleton(sharedRef));

    IDecoration decoration = createMock(IDecoration.class);
    replay(file, session, decoration);

    SharedResourceDecorator.decorateResource(session, file, null, decoration);
    verify(decoration);
  }
}
