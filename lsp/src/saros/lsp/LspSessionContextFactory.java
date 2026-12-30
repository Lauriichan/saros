package saros.lsp;

import saros.filesystem.checksum.IChecksumCache;
import saros.filesystem.checksum.NullChecksumCache;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.session.LspActivityExecutor;
import saros.repackaged.picocontainer.MutablePicoContainer;
import saros.session.ISarosSession;
import saros.session.ISarosSessionContextFactory;
import saros.session.SarosCoreSessionContextFactory;

/** LSP implementation of {@link ISarosSessionContextFactory}. */
public class LspSessionContextFactory extends SarosCoreSessionContextFactory {

  @Override
  public void createNonCoreComponents(ISarosSession session, MutablePicoContainer container) {
    container.addComponent(LspEditorManager.class);
    container.addComponent(LspActivityExecutor.class);
    container.addComponent(IChecksumCache.class, NullChecksumCache.class);
  }
}
