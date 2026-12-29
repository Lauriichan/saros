package saros.intellij;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static saros.intellij.test.IntellijMocker.mockStaticGetInstance;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.util.messages.MessageBus;
import com.intellij.util.messages.MessageBusConnection;
import java.lang.reflect.Field;
import org.easymock.EasyMock;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.powermock.api.easymock.PowerMock;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.modules.junit4.PowerMockRunner;
import saros.SarosPluginContext;
import saros.context.ContainerContext;
import saros.intellij.context.IntellijVersionProvider;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSessionManager;

@RunWith(PowerMockRunner.class)
@PowerMockIgnore({"javax.xml.*"})
@PrepareForTest({
  PropertiesComponent.class,
  IntellijVersionProvider.class,
  ApplicationManager.class,
  PathManager.class
})
public class SarosComponentTest {

  private static class DummyInjectable {
    @Inject private ISarosSessionManager sessionManager;
  }

  @Before
  public void setUp() throws Exception {
    resetState();

    mockStaticGetInstance(PropertiesComponent.class, null);

    PowerMock.mockStaticPartial(
        IntellijVersionProvider.class, "getPluginVersion", "getBuildNumber");
    EasyMock.expect(IntellijVersionProvider.getPluginVersion()).andStubReturn("0.3.0");
    EasyMock.expect(IntellijVersionProvider.getBuildNumber()).andStubReturn("IU-263");
    PowerMock.replay(IntellijVersionProvider.class);

    MessageBusConnection messageBusConnection = EasyMock.createNiceMock(MessageBusConnection.class);
    EasyMock.replay(messageBusConnection);

    MessageBus messageBus = EasyMock.createNiceMock(MessageBus.class);
    EasyMock.expect(messageBus.connect()).andStubReturn(messageBusConnection);
    EasyMock.replay(messageBus);

    Application application = EasyMock.createNiceMock(Application.class);
    EasyMock.expect(application.getMessageBus()).andStubReturn(messageBus);
    EasyMock.replay(application);

    PowerMock.mockStaticPartial(ApplicationManager.class, "getApplication");
    EasyMock.expect(ApplicationManager.getApplication()).andStubReturn(application);
    PowerMock.replay(ApplicationManager.class);

    PowerMock.mockStaticPartial(PathManager.class, "getLogPath");
    EasyMock.expect(PathManager.getLogPath())
        .andStubReturn(System.getProperty("java.io.tmpdir"));
    PowerMock.replay(PathManager.class);
  }

  @After
  public void tearDown() throws Exception {
    resetState();
  }

  @Test
  public void testEnsureInitializedInitializesSarosPluginContextAndIsIdempotent() {
    assertFalse(SarosComponent.isInitialized());

    SarosComponent.ensureInitialized();
    assertTrue(SarosComponent.isInitialized());

    ContainerContext firstContext = IntellijApplicationLifecycle.getInstance().getSarosContext();
    assertNotNull(firstContext);

    DummyInjectable injectable = new DummyInjectable();
    SarosPluginContext.initComponent(injectable);
    assertNotNull(injectable.sessionManager);

    // Calling again should be a no-op and keep the same context
    SarosComponent.ensureInitialized();
    assertSame(firstContext, IntellijApplicationLifecycle.getInstance().getSarosContext());

    // Dispose stops the lifecycle and allows re-initialization
    SarosComponent component = new SarosComponent();
    component.dispose();
    assertFalse(SarosComponent.isInitialized());

    SarosComponent.ensureInitialized();
    assertTrue(SarosComponent.isInitialized());
    assertNotNull(IntellijApplicationLifecycle.getInstance().getSarosContext());
  }

  private static void resetState() throws Exception {
    Field initializedField = SarosComponent.class.getDeclaredField("initialized");
    initializedField.setAccessible(true);
    boolean wasInitialized = initializedField.getBoolean(null);
    if (wasInitialized) {
      new SarosComponent().dispose();
    }
    initializedField.setBoolean(null, false);
    SarosPluginContext.setSarosContext(null);
  }
}
