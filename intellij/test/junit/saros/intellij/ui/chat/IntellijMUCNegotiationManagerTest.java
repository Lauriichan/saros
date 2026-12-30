package saros.intellij.ui.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.util.HashMap;
import java.util.Map;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.communication.chat.muc.MultiUserChatPreferences;
import saros.negotiation.hooks.ISessionNegotiationHook;
import saros.negotiation.hooks.SessionNegotiationHookManager;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

public class IntellijMUCNegotiationManagerTest {

  @Test
  public void testHookExchangesSessionPreferences() {
    ISarosSessionManager sessionManager = EasyMock.createMock(ISarosSessionManager.class);
    ISarosSession session = EasyMock.createMock(ISarosSession.class);
    SessionNegotiationHookManager hookManager =
        EasyMock.createMock(SessionNegotiationHookManager.class);

    Capture<ISessionNegotiationHook> hookCapture = EasyMock.newCapture();
    hookManager.addHook(EasyMock.capture(hookCapture));
    EasyMock.expectLastCall().once();
    EasyMock.expect(sessionManager.getSession()).andStubReturn(session);
    EasyMock.expect(session.getID()).andStubReturn("session-42");

    EasyMock.replay(sessionManager, session, hookManager);

    IntellijMUCNegotiationManager manager =
        new IntellijMUCNegotiationManager(sessionManager, hookManager);

    ISessionNegotiationHook hook = hookCapture.getValue();
    assertNotNull(hook);
    assertEquals("multiUserChat", hook.getIdentifier());

    Map<String, String> incoming = new HashMap<>();
    incoming.put("service", "conference.example.org");
    incoming.put("roomName", "SAROS_session-42");
    incoming.put("password", "secret");
    hook.applyActualParameters(incoming, null, null);

    MultiUserChatPreferences prefs = manager.getSessionPreferences();
    assertNotNull(prefs);
    assertEquals("conference.example.org", prefs.getService());
    assertEquals("SAROS_session-42", prefs.getRoomName());
    assertEquals("secret", prefs.getPassword());

    EasyMock.verify(sessionManager, session, hookManager);
  }
}
