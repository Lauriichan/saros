package saros.intellij.ui.eventhandler;

import static org.junit.Assert.assertEquals;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.intellij.preferences.IntelliJPreferences;
import saros.preferences.PreferenceStore;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;

public class SessionStatusChangeHandlerTest {

  private static IntelliJPreferences createInMemoryPreferences() {
    Map<String, String> values = new HashMap<>();
    return IntelliJPreferences.createForTesting(
        new PreferenceStore() {
          @Override
          protected void setPreference(String name, String value) {
            values.put(name, value);
          }

          @Override
          protected String getPreference(String name) {
            return values.get(name);
          }
        });
  }

  private int triggerLastUserLeft(String mode) {
    IntelliJPreferences prefs = createInMemoryPreferences();
    prefs.setAutoStopEmptySession(mode);

    ISarosSessionManager sessionManager = EasyMock.createNiceMock(ISarosSessionManager.class);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);

    Capture<ISessionLifecycleListener> lifecycleCapture = EasyMock.newCapture();
    Capture<ISessionListener> sessionListenerCapture = EasyMock.newCapture();

    sessionManager.addSessionLifecycleListener(EasyMock.capture(lifecycleCapture));
    EasyMock.expectLastCall().once();
    EasyMock.expect(sessionManager.getSession()).andStubReturn(session);
    session.addListener(EasyMock.capture(sessionListenerCapture));
    EasyMock.expectLastCall().once();
    EasyMock.expect(session.isHost()).andStubReturn(true);
    EasyMock.expect(session.getRemoteUsers()).andStubReturn(Collections.emptyList());

    EasyMock.replay(sessionManager, session);

    SessionStatusChangeHandler handler = new SessionStatusChangeHandler(sessionManager, prefs, null);
    AtomicInteger leaveCalls = new AtomicInteger();
    handler.setLeaveSessionAction(leaveCalls::incrementAndGet);

    lifecycleCapture.getValue().sessionStarted(session);
    sessionListenerCapture.getValue().userLeft(null);
    return leaveCalls.get();
  }

  @Test
  public void testAutoStopAlwaysAndNever() {
    assertEquals(1, triggerLastUserLeft(IntelliJPreferences.AUTO_STOP_ALWAYS));
    assertEquals(0, triggerLastUserLeft(IntelliJPreferences.AUTO_STOP_NEVER));
  }
}
