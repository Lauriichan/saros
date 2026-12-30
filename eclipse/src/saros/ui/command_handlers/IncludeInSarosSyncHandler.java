package saros.ui.command_handlers;

import java.nio.file.Path;
import java.util.List;
import org.apache.log4j.Logger;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IPath;
import org.eclipse.ui.PlatformUI;
import saros.SarosPluginContext;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource.Type;
import saros.filesystem.ResourceConverter;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.resource_change_handlers.SharedResourcesManager;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ShareSelectionManager;
import saros.ui.util.SWTUtils;
import saros.ui.util.selection.retriever.SelectionRetrieverFactory;
import saros.util.ThreadUtils;

/**
 * Dynamically includes selected excluded file(s)/folder(s) inside a shared reference point in Saros
 * synchronization, persists {@code .sarosignore}, syncs them to remote peers, and refreshes
 * Eclipse decorators.
 */
public class IncludeInSarosSyncHandler extends AbstractHandler {

  private static final Logger log = Logger.getLogger(IncludeInSarosSyncHandler.class);
  static final String SHARED_DECORATOR_ID = "saros.ui.decorators.SharedResourceDecorator";

  @Inject private ISarosSessionManager sessionManager;

  public IncludeInSarosSyncHandler() {
    SarosPluginContext.initComponent(this);
  }

  static final class SyncTarget {
    final IResource eclipseResource;
    final IReferencePoint referencePoint;
    final Path rootPath;
    final Path relativePath;

    SyncTarget(
        IResource eclipseResource,
        IReferencePoint referencePoint,
        Path rootPath,
        Path relativePath) {
      this.eclipseResource = eclipseResource;
      this.referencePoint = referencePoint;
      this.rootPath = rootPath;
      this.relativePath = relativePath;
    }
  }

  static SyncTarget resolveTarget(ISarosSession session, IResource resource) {
    if (session == null || resource == null) {
      return null;
    }
    saros.filesystem.IResource wrapped =
        ResourceConverter.convertToResource(session.getReferencePoints(), resource);
    if (wrapped == null || wrapped.getType() == Type.REFERENCE_POINT) {
      return null;
    }
    IReferencePoint refPoint = wrapped.getReferencePoint();
    IContainer rootDelegate = ResourceConverter.getDelegate(refPoint);
    IPath rootLoc = rootDelegate != null ? rootDelegate.getLocation() : null;
    Path rootPath = rootLoc != null ? rootLoc.toFile().toPath() : null;
    Path relativePath = wrapped.getReferencePointRelativePath();
    if (ShareSelectionFilter.isConfigFile(relativePath)) {
      return null;
    }
    return new SyncTarget(resource, refPoint, rootPath, relativePath);
  }

  static void refreshDecorator() {
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          if (PlatformUI.isWorkbenchRunning()) {
            PlatformUI.getWorkbench().getDecoratorManager().update(SHARED_DECORATOR_ID);
          }
        });
  }

  public static boolean canModifyShareSelection(ISarosSession session) {
    return session != null && session.hasWriteAccess();
  }

  @Override
  public Object execute(ExecutionEvent event) throws ExecutionException {
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (!canModifyShareSelection(session)) {
      return null;
    }
    List<IResource> selected =
        SelectionRetrieverFactory.getSelectionRetriever(IResource.class).getSelection();
    if (selected.isEmpty()) {
      return null;
    }

    ThreadUtils.runSafeAsync(
        "saros-include-sync",
        log,
        () -> {
          if (!session.hasWriteAccess()) {
            return;
          }
          SharedResourcesManager srm = session.getComponent(SharedResourcesManager.class);
          ShareSelectionManager ssm = session.getComponent(ShareSelectionManager.class);
          for (IResource resource : selected) {
            SyncTarget target = resolveTarget(session, resource);
            if (target == null) {
              continue;
            }
            if (ssm != null) {
              saros.filesystem.IResource wrapped =
                  ResourceConverter.convertToResource(target.referencePoint, target.eclipseResource);
              if (wrapped == null
                  || !ssm.includeResource(target.referencePoint, target.rootPath, wrapped)) {
                continue;
              }
            } else {
              ShareSelectionRegistry.includeResource(
                  target.referencePoint, target.rootPath, target.relativePath);
            }
            if (srm != null) {
              srm.syncIncludedResource(target.referencePoint, target.eclipseResource);
            }
          }
          refreshDecorator();
        });
    return null;
  }
}
