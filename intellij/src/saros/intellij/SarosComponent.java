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
import javax.swing.KeyStroke;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.lookup.MainMapLookup;
import org.apache.logging.log4j.status.StatusLogger;
import org.jetbrains.annotations.NotNull;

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
  public static final String PLUGIN_ID = "saros";

  private static final String LOG4J2_CONFIG_FILENAME = "saros_log4j2.xml";

  private static final Object INIT_LOCK = new Object();
  private static volatile boolean initialized = false;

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
      initialized = true;
    }
  }

  private static void publishConfiguredColorHex() {
    try {
      saros.context.ContainerContext context =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      saros.intellij.preferences.IntelliJPreferences prefs =
          context.getComponent(saros.intellij.preferences.IntelliJPreferences.class);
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
    synchronized (INIT_LOCK) {
      if (!initialized) {
        return;
      }

      try {
        IntellijApplicationLifecycle.getInstance().stop();
      } catch (RuntimeException e) {
        StatusLogger.getLogger().error("stopping Saros application lifecycle failed", e);
      } finally {
        initialized = false;
      }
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

      keymap.addShortcut(
          "ActivateSarosToolWindow",
          new KeyboardShortcut(
              KeyStroke.getKeyStroke(KeyEvent.VK_F11, java.awt.event.InputEvent.ALT_DOWN_MASK),
              null));
    } catch (RuntimeException e) {
      StatusLogger.getLogger().error("initializing Saros keyboard shortcut failed", e);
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
      Configurator.initialize(
          null,
          ConfigurationSource.fromResource(
              LOG4J2_CONFIG_FILENAME, SarosComponent.class.getClassLoader()));
    } catch (RuntimeException e) {
      StatusLogger.getLogger().error("initializing loggers failed", e);
      e.printStackTrace();
    }
  }
}
