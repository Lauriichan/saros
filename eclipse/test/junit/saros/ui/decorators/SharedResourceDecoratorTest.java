package saros.ui.decorators;

import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.Path;
import org.junit.Test;
import saros.filesystem.EclipseReferencePoint;
import saros.filesystem.IReferencePoint;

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
}
