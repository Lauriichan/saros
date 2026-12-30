package saros.ui.model.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.easymock.EasyMock;
import org.junit.Test;
import saros.filesystem.IReferencePoint;
import saros.session.ISarosSession;

public class SessionComparatorTest {

  @Test
  public void testSharedProjectsHeaderSortsAboveUsersAndProjectsSortAlphabetically() {
    SessionComparator comparator = new SessionComparator(null);

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    IReferencePoint beta = EasyMock.createNiceMock(IReferencePoint.class);
    IReferencePoint alpha = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.expect(beta.getName()).andReturn("beta-app").anyTimes();
    EasyMock.expect(alpha.getName()).andReturn("Alpha-App").anyTimes();
    EasyMock.replay(session, beta, alpha);

    SharedProjectsHeaderElement header = new SharedProjectsHeaderElement(session);
    SharedProjectElement elemBeta = new SharedProjectElement(beta);
    SharedProjectElement elemAlpha = new SharedProjectElement(alpha);

    assertTrue(comparator.compare(null, elemAlpha, elemBeta) < 0);
    assertTrue(comparator.compare(null, elemBeta, elemAlpha) > 0);
    assertEquals(0, comparator.compare(null, elemAlpha, elemAlpha));
    assertEquals(header, new SharedProjectsHeaderElement(session));
  }
}
