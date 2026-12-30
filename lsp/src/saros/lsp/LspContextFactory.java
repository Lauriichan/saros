package saros.lsp;

import saros.context.AbstractContextFactory;
import saros.context.IContextKeyBindings;
import saros.filesystem.IWorkspace;
import saros.lsp.chat.LspChatManager;
import saros.lsp.chat.LspMUCNegotiationManager;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.preferences.LspPreferenceStore;
import saros.lsp.preferences.LspPreferences;
import saros.lsp.session.LspClientBridge;
import saros.lsp.session.LspRemoteProgressIndicatorFactory;
import saros.lsp.session.LspUISynchronizer;
import saros.monitoring.remote.IRemoteProgressIndicatorFactory;
import saros.preferences.IPreferenceStore;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.BindKey;
import saros.repackaged.picocontainer.MutablePicoContainer;
import saros.session.ISarosSessionContextFactory;
import saros.synchronize.UISynchronizer;

/**
 * PicoContainer context factory wiring {@code saros.core} with LSP-specific implementations of
 * workspace, preferences, session context, MUC negotiation, chat, and UI synchronization.
 */
public class LspContextFactory extends AbstractContextFactory {

  public static final String SAROS_LSP_VERSION = "17.0.0";

  private final LspClientBridge clientBridge;

  public LspContextFactory(LspClientBridge clientBridge) {
    this.clientBridge = clientBridge;
  }

  @Override
  public void createComponents(MutablePicoContainer c) {
    c.addComponent(
        BindKey.bindKey(String.class, IContextKeyBindings.SarosVersion.class), SAROS_LSP_VERSION);

    c.addComponent(LspClientBridge.class, clientBridge);
    c.addComponent(IWorkspace.class, LspWorkspace.class);

    c.addComponent(IPreferenceStore.class, LspPreferenceStore.class);
    c.addComponent(Preferences.class, LspPreferences.class);

    c.addComponent(ISarosSessionContextFactory.class, LspSessionContextFactory.class);
    c.addComponent(IRemoteProgressIndicatorFactory.class, LspRemoteProgressIndicatorFactory.class);
    c.addComponent(UISynchronizer.class, LspUISynchronizer.class);

    c.addComponent(LspMUCNegotiationManager.class);
    c.addComponent(LspChatManager.class);
  }
}
