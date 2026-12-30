package saros.lsp.service;

import org.apache.log4j.Logger;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.services.WorkspaceService;

/** Standard LSP {@link WorkspaceService} implementation. */
public class LspWorkspaceService implements WorkspaceService {

  private static final Logger log = Logger.getLogger(LspWorkspaceService.class);

  @Override
  public void didChangeConfiguration(DidChangeConfigurationParams params) {
    log.debug("didChangeConfiguration received");
  }

  @Override
  public void didChangeWatchedFiles(DidChangeWatchedFilesParams params) {
    log.debug("didChangeWatchedFiles received");
  }
}
