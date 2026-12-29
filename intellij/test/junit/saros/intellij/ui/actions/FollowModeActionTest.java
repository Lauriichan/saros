package saros.intellij.ui.actions;

import org.easymock.EasyMock;
import org.junit.Test;
import saros.editor.FollowModeManager;
import saros.session.ISarosSession;

public class FollowModeActionTest {

  @Test
  public void testExecuteWithNullStopsFollowing() {
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    FollowModeManager followModeManager = EasyMock.createMock(FollowModeManager.class);
    followModeManager.follow(null);
    EasyMock.expectLastCall().once();
    EasyMock.replay(session, followModeManager);

    new FollowModeAction().execute(session, followModeManager, null);

    EasyMock.verify(followModeManager);
  }
}
