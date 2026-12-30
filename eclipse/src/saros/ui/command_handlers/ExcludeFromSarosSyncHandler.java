package saros.ui.command_handlers;

import java.util.List;
import org.apache.log4j.Logger;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IResource;
import saros.SarosPluginContext;
import saros.filesystem.ShareSelectionRegistry;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.ui.command_handlers.IncludeInSarosSyncHandler.SyncTarget;
import saros.ui.util.selection.retriever.SelectionRetrieverFactory;
import saros.util.ThreadUtils;

/**
 * Dynamically excludes selected file(s)/folder(s) inside a shared reference point from Saros
 * synchronization, persists {@code .sarosignore}, and refreshes Eclipse decorators.
 */
public class ExcludeFromSarosSyncHandler extends AbstractHandler {

  private static final Logger log = Logger.getLogger(ExcludeFromSarosSyncHandler.class);

  @Inject private ISarosSessionManager sessionManager;

  public ExcludeFromSarosSyncHandler() {
    SarosPluginContext.initComponent(this);
  }

  @Override
  public Object execute(ExecutionEvent event) throws ExecutionException {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session == null) {
      return null;
    }
    List<IResource> selected =
        SelectionRetrieverFactory.getSelectionRetriever(IResource.class).getSelection();
    if (selected.isEmpty()) {
      return null;
    }

    ThreadUtils.runSafeAsync(
        "saros-exclude-sync",
        log,
        () -> {
          for (IResource resource : selected) {
            SyncTarget target = IncludeInSarosSyncHandler.resolveTarget(session, resource);
            if (target == null) {
              continue;
            }
            ShareSelectionRegistry.excludeResource(
                target.referencePoint, target.rootPath, target.relativePath);
          }
          IncludeInSarosSyncHandler.refreshDecorator();
        });
    return null;
  }
}
