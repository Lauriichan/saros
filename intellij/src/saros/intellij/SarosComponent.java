package saros.intellij;

import com.intellij.ide.AppLifecycleListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.keymap.Keymap;
import com.intellij.openapi.keymap.KeymapManager;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.KeyStroke;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.lookup.MainMapLookup;
import org.apache.logging.log4j.status.StatusLogger;
import org.jetbrains.annotations.NotNull;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.communication.connection.ConnectionHandler;
import saros.context.ContainerContext;
import saros.intellij.context.SharedIDEContext;
import saros.preferences.Preferences;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;

/**
 * Application lifecycle listener and service that initializes Saros logging, shortcuts, properties,
 * and the {@link IntellijApplicationLifecycle} singleton.
 *
 * <p>Initialization is performed on IDE startup via {@link #appFrameCreated(List)} and lazily on
 * first access via {@link #ensureInitialized()} so dynamic plugin installation without an IDE
 * restart works reliably.
 */
public class SarosComponent implements AppLifecycleListener, Disposable {

  /**
   * This is the plugin ID that identifies the saros plugin in the IDEA ecosystem. It is set in
   * plugin.xml with the tag <code>id</code>.
   */
  public static final String PLUGIN_ID = "saros.private";

  private static final String LOG4J2_CONFIG_FILENAME = "saros_log4j2.xml";
  private static final String SHORTCUT_ACTION_ID = "ActivateSarosToolWindow";

  private static final Object INIT_LOCK = new Object();
  private static volatile boolean initialized = false;
  private static final AtomicBoolean autoConnectTriggered = new AtomicBoolean(false);
  private static volatile LoggerContext loggerContext;
  private static volatile KeyboardShortcut registeredShortcut;

  /**
   * Ensures that Saros has been initialized. Safe to call repeatedly from any thread or entry point
   * (e.g. startup listener, tool window factory, actions).
   */
  public static void ensureInitialized() {
    if (initialized) {
      return;
    }

    synchronized (INIT_LOCK) {
      if (initialized) {
        return;
      }

      setupLoggers();
      setupShortcuts();
      loadProperties();

      IntellijApplicationLifecycle.getInstance().start();
      publishConfiguredColorHex();
      saros.intellij.editor.LocalSelectionHighlighterManager.getInstance().start();
      initialized = true;
    }

    triggerAutoConnectIfEnabled();
  }

  private static void triggerAutoConnectIfEnabled() {
    if (!autoConnectTriggered.compareAndSet(false, true)) {
      return;
    }

    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      Preferences preferences = context.getComponent(Preferences.class);
      XMPPAccountStore accountStore = context.getComponent(XMPPAccountStore.class);
      ConnectionHandler connectionHandler = context.getComponent(ConnectionHandler.class);
      if (preferences == null
          || !preferences.isAutoConnecting()
          || accountStore == null
          || connectionHandler == null) {
        return;
      }

      XMPPAccount defaultAccount = accountStore.getDefaultAccount();
      if (defaultAccount == null || connectionHandler.isConnected()) {
        return;
      }

      Application app = ApplicationManager.getApplication();
      if (app == null) {
        return;
      }

      app.executeOnPooledThread(
          () -> {
            if (!initialized || connectionHandler.isConnected()) {
              return;
            }
            try {
              connectionHandler.connect(defaultAccount, false);
            } catch (RuntimeException e) {
              StatusLogger.getLogger().debug("Saros auto-connect on startup failed", e);
            }
          });
    } catch (RuntimeException e) {
      StatusLogger.getLogger().debug("could not trigger Saros auto-connect on startup", e);
    }
  }

  private static void publishConfiguredColorHex() {
    try {
      saros.context.ContainerContext context =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      saros.intellij.preferences.IntelliJPreferences prefs =
          saros.intellij.preferences.IntelliJPreferences.getActiveInstance();
      saros.communication.InfoManager infoManager =
          context.getComponent(saros.communication.InfoManager.class);
      if (prefs != null && infoManager != null) {
        String hex = prefs.getFavoriteColorHex();
        if (hex != null && !hex.isEmpty()) {
          infoManager.setLocalInfo(saros.preferences.PreferenceConstants.USER_COLOR_HEX_KEY, hex);
        }
      }
    } catch (RuntimeException e) {
      StatusLogger.getLogger().debug("could not publish configured Saros color hex", e);
    }
  }

  /** Returns whether Saros has completed initialization. */
  public static boolean isInitialized() {
    return initialized;
  }

  @Override
  public void appFrameCreated(@NotNull List<String> commandLineArgs) {
    ensureInitialized();
  }

  @Override
  public void dispose() {
    shutdownForUnload();
  }

  /**
   * Cleanly tears down all Saros runtime state so IntelliJ can dynamically unload or update the
   * plugin without restarting the IDE: stops active sessions, disconnects XMPP/Smack threads,
   * clears static IDE references, stops the PicoContainer lifecycle, removes keymap shortcuts, and
   * shuts down Log4j2.
   */
  public static void shutdownForUnload() {
    synchronized (INIT_LOCK) {
      if (initialized) {
        try {
          ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
          if (context != null) {
            ISarosSessionManager sessionManager = context.getComponent(ISarosSessionManager.class);
            if (sessionManager != null && sessionManager.getSession() != null) {
              try {
                sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
              } catch (RuntimeException e) {
                StatusLogger.getLogger().debug("stopping Saros session on unload failed", e);
              }
            }

            ConnectionHandler connectionHandler = context.getComponent(ConnectionHandler.class);
            if (connectionHandler != null && connectionHandler.isConnected()) {
              try {
                connectionHandler.disconnect();
              } catch (RuntimeException e) {
                StatusLogger.getLogger().debug("disconnecting XMPP on unload failed", e);
              }
            }
          }
        } catch (RuntimeException e) {
          StatusLogger.getLogger().debug("tearing down Saros components on unload failed", e);
        }

        try {
          IntellijApplicationLifecycle.getInstance().stop();
        } catch (RuntimeException e) {
          StatusLogger.getLogger().error("stopping Saros application lifecycle failed", e);
        } finally {
          IntellijApplicationLifecycle.resetForUnload();
          autoConnectTriggered.set(false);
          initialized = false;
        }
      }

      SharedIDEContext.clearPreregisteredProject();
      saros.intellij.editor.LocalSelectionHighlighterManager.getInstance().stop();
      saros.intellij.ui.SarosChatToolWindowFactory.clearPanelsForUnload();
      removeShortcuts();
      shutdownLoggers();
    }
  }

  private static void setupShortcuts() {
    try {
      Application application = ApplicationManager.getApplication();
      if (application == null) {
        return;
      }

      KeymapManager keymapManager = KeymapManager.getInstance();
      if (keymapManager == null) {
        return;
      }

      Keymap keymap = keymapManager.getActiveKeymap();
      if (keymap == null) {
        return;
      }

      KeyboardShortcut shortcut =
          new KeyboardShortcut(
              KeyStroke.getKeyStroke(KeyEvent.VK_F11, java.awt.event.InputEvent.ALT_DOWN_MASK),
              null);
      keymap.addShortcut(SHORTCUT_ACTION_ID, shortcut);
      registeredShortcut = shortcut;
    } catch (RuntimeException e) {
      StatusLogger.getLogger().error("initializing Saros keyboard shortcut failed", e);
    }
  }

  private static void removeShortcuts() {
    KeyboardShortcut shortcut = registeredShortcut;
    registeredShortcut = null;
    if (shortcut == null) {
      return;
    }
    try {
      Application application = ApplicationManager.getApplication();
      if (application == null) {
        return;
      }
      KeymapManager keymapManager = KeymapManager.getInstance();
      if (keymapManager == null) {
        return;
      }
      Keymap keymap = keymapManager.getActiveKeymap();
      if (keymap != null) {
        keymap.removeShortcut(SHORTCUT_ACTION_ID, shortcut);
      }
    } catch (RuntimeException e) {
      StatusLogger.getLogger().debug("removing Saros keyboard shortcut failed", e);
    }
  }

  private static void loadProperties() {
    try {
      InputStream sarosProperties =
          SarosComponent.class.getClassLoader().getResourceAsStream("saros.properties");

      if (sarosProperties == null) {
        StatusLogger.getLogger()
            .warn(
                "could not initialize Saros properties because "
                    + "the 'saros.properties' file could not be found on the "
                    + "current JAVA class path");
      } else {
        System.getProperties().load(sarosProperties);
        sarosProperties.close();
      }
    } catch (Exception e) {
      StatusLogger.getLogger().error("could not load saros property file 'saros.properties'", e);
    }
  }

  private static void setupLoggers() {
    try {
      final String logDir = PathManager.getLogPath() + File.separator + "SarosLogs";
      final boolean isDebugMode = Boolean.getBoolean("saros.debug");
      final Level logLevel = isDebugMode ? Level.ALL : Level.INFO;

      // make arguments accessible in the log configuration file
      MainMapLookup.setMainArguments("logDir", logDir, "logLevel", logLevel.name());

      // trigger reconfiguration with new properties and config file
      loggerContext =
          Configurator.initialize(
              null,
              ConfigurationSource.fromResource(
                  LOG4J2_CONFIG_FILENAME, SarosComponent.class.getClassLoader()));
    } catch (RuntimeException e) {
      StatusLogger.getLogger().error("initializing loggers failed", e);
      e.printStackTrace();
    }
  }

  private static void shutdownLoggers() {
    LoggerContext ctx = loggerContext;
    loggerContext = null;
    if (ctx == null) {
      return;
    }
    try {
      Configurator.shutdown(ctx);
    } catch (RuntimeException e) {
      StatusLogger.getLogger().debug("shutting down Saros loggers failed", e);
    }
  }
}
