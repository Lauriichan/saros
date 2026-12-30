package saros.service_providers;

import java.util.HashMap;
import java.util.Map;
import org.apache.log4j.Logger;
import org.eclipse.core.expressions.Expression;
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.ui.AbstractSourceProvider;
import org.eclipse.ui.ISources;
import saros.Saros;
import saros.SarosPluginContext;
import saros.communication.connection.ConnectionHandler;
import saros.communication.connection.IConnectionStateListener;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.User;
import saros.ui.util.SWTUtils;

/** Adds variables to Eclipse's Core {@link Expression}s in order to be used in plugin.xml. */
public class SarosSourceProvider extends AbstractSourceProvider {

  private static final Logger log = Logger.getLogger(SarosSourceProvider.class);

  /** Corresponds to a service_provider variable as defined in Extension org.eclipse.ui.services. */
  public static final String SAROS = "saros.Saros";

  /** Corresponds to a service_provider variable as defined in Extension org.eclipse.ui.services. */
  public static final String SAROS_SESSION = "saros.SarosSession";

  @Inject private Saros saros;

  @Inject private ISarosSessionManager sessionManager;

  @Inject private ConnectionHandler connectionHandler;

  private volatile ISarosSession trackedSession;

  private IConnectionStateListener connectionStateListener = (state, error) -> connectionChanged();

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void permissionChanged(User user) {
          if (user != null && user.isLocal()) {
            sessionChanged(sessionManager.getSession());
          }
        }
      };

  private ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {

        @Override
        public void sessionStarted(ISarosSession session) {
          if (trackedSession != null && trackedSession != session) {
            trackedSession.removeListener(sessionListener);
          }
          trackedSession = session;
          if (session != null) {
            session.addListener(sessionListener);
          }
          sessionChanged(session);
        }

        @Override
        public void sessionEnding(ISarosSession session) {
          if (session != null) {
            session.removeListener(sessionListener);
          }
          if (trackedSession == session) {
            trackedSession = null;
          }
          sessionChanged(null);
        }
      };

  public SarosSourceProvider() {
    SarosPluginContext.initComponent(this);
    connectionHandler.addConnectionStateListener(connectionStateListener);

    ISarosSession current = sessionManager.getSession();
    if (current != null) {
      trackedSession = current;
      current.addListener(sessionListener);
    }
    sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
  }

  @Override
  public void dispose() {
    if (trackedSession != null) {
      trackedSession.removeListener(sessionListener);
      trackedSession = null;
    }
    sessionManager.removeSessionLifecycleListener(sessionLifecycleListener);
    connectionHandler.removeConnectionStateListener(connectionStateListener);
  }

  @Override
  public String[] getProvidedSourceNames() {
    return new String[] {SAROS, SAROS_SESSION};
  }

  @Override
  public Map<Object, Object> getCurrentState() {
    Object session = sessionManager.getSession();

    if (session == null) session = IEvaluationContext.UNDEFINED_VARIABLE;

    Map<Object, Object> map = new HashMap<Object, Object>(2);
    map.put(SAROS, saros);
    map.put(SAROS_SESSION, session);
    return map;
  }

  private final void connectionChanged() {
    SWTUtils.runSafeSWTAsync(
        log,
        new Runnable() {
          @Override
          public void run() {
            fireSourceChanged(ISources.WORKBENCH, SAROS, saros);
          }
        });
  }

  private final void sessionChanged(final ISarosSession session) {
    SWTUtils.runSafeSWTAsync(
        log,
        new Runnable() {
          @Override
          public void run() {
            fireSourceChanged(
                ISources.WORKBENCH,
                SAROS_SESSION,
                session == null ? IEvaluationContext.UNDEFINED_VARIABLE : session);
          }
        });
  }
}
