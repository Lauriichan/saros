package saros.lsp;

import java.io.File;
import java.util.Collection;
import java.util.List;
import org.apache.log4j.Logger;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.communication.connection.ConnectionHandler;
import saros.context.AbstractContextLifecycle;
import saros.context.ContainerContext;
import saros.context.IContextFactory;
import saros.lsp.session.LspClientBridge;
import saros.session.ISarosSessionManager;
import saros.session.SessionEndReason;

/**
 * Manages the lifecycle of the Saros core PicoContainer context for the Language Server. Unlike
 * {@code ServerLifecycle}, this does not auto-connect or exit on startup; the LSP client controls
 * connections via {@code saros/connect} or {@code saros/account/connect}.
 *
 * <p>{@link ContainerContext#initialize()} wires {@link XMPPAccountStore} with our persistent
 * {@link saros.lsp.preferences.LspPreferenceStore} ({@code ~/.saros/lsp-preferences.properties})
 * for independent per-IDE default-account tracking and points the account file at the shared
 * {@code ~/.saros/config.dat} encrypted with {@code user.name} so Eclipse, IntelliJ, and VS Code
 * share the same account list.
 */
public class LspApplicationLifecycle extends AbstractContextLifecycle {

  private static final Logger log = Logger.getLogger(LspApplicationLifecycle.class);

  private final LspClientBridge clientBridge;
  private ContainerContext containerContext;

  public LspApplicationLifecycle(LspClientBridge clientBridge) {
    this.clientBridge = clientBridge;
  }

  public ContainerContext getContainerContext() {
    return containerContext;
  }

  /**
   * Resolves the shared {@code .saros/config.dat} path using the exact same OS rules as {@link
   * ContainerContext}.
   */
  public static File resolveSharedAccountFile() {
    String os = System.getProperty("os.name");
    boolean isWindows = os != null && os.toLowerCase(java.util.Locale.ROOT).contains("windows");
    String homeDirectory = null;
    if (isWindows) {
      String userHome = System.getenv("USERPROFILE");
      if (userHome != null) {
        File dir = new File(userHome);
        if (dir.exists() && dir.isDirectory()) {
          homeDirectory = userHome;
        }
      }
    }
    if (homeDirectory == null) {
      homeDirectory = System.getProperty("user.home");
    }
    if (homeDirectory == null) {
      return null;
    }
    return new File(new File(homeDirectory, ".saros"), "config.dat");
  }

  @Override
  protected Collection<IContextFactory> additionalContextFactories() {
    return List.of(new LspContextFactory(clientBridge));
  }

  @Override
  protected void initializeContext(ContainerContext context) {
    this.containerContext = context;
    XMPPAccountStore accountStore = context.getComponent(XMPPAccountStore.class);
    File configFile = resolveSharedAccountFile();
    int accountCount = accountStore != null ? accountStore.getAllAccounts().size() : 0;
    XMPPAccount defaultAcc = accountStore != null ? accountStore.getDefaultAccount() : null;
    String defaultJid =
        defaultAcc != null ? defaultAcc.getUsername() + "@" + defaultAcc.getDomain() : "<none>";
    log.info(
        "Saros LSP core context initialized (version "
            + LspContextFactory.SAROS_LSP_VERSION
            + ", config.dat="
            + (configFile != null ? configFile.getAbsolutePath() : "<unset>")
            + ", exists="
            + (configFile != null && configFile.exists())
            + ", accounts="
            + accountCount
            + ", default="
            + defaultJid
            + ")");
  }

  @Override
  protected void finalizeContext(ContainerContext context) {
    try {
      ISarosSessionManager sessionManager = context.getComponent(ISarosSessionManager.class);
      if (sessionManager != null && sessionManager.getSession() != null) {
        sessionManager.stopSession(SessionEndReason.LOCAL_USER_LEFT);
      }
    } catch (RuntimeException e) {
      log.warn("Error stopping active session on shutdown", e);
    }
    try {
      ConnectionHandler connectionHandler = context.getComponent(ConnectionHandler.class);
      if (connectionHandler != null) {
        connectionHandler.disconnect();
      }
    } catch (RuntimeException e) {
      log.warn("Error disconnecting XMPP connection on shutdown", e);
    }
    this.containerContext = null;
  }
}
