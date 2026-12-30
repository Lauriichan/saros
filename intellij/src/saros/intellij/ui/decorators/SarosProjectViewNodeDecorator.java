package saros.intellij.ui.decorators;

import com.intellij.ide.projectView.PresentationData;
import com.intellij.ide.projectView.ProjectViewNode;
import com.intellij.ide.projectView.ProjectViewNodeDecorator;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.jetbrains.annotations.NotNull;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.SarosComponent;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.filesystem.VirtualFileConverter;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * Lightweight Project View decorator marking shared root directories ({@code [shared]}) and
 * excluded/unsynchronized resources inside shared roots ({@code [not synced]}) while a Saros
 * session is active.
 */
public class SarosProjectViewNodeDecorator implements ProjectViewNodeDecorator {

  private static final String SHARED_TAG = "[shared]";
  private static final String NOT_SYNCED_TAG = "[not synced]";

  @Override
  public void decorate(@NotNull ProjectViewNode<?> node, @NotNull PresentationData data) {
    if (!SarosComponent.isInitialized()) {
      return;
    }

    ISarosSession session;
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      session = sessionManager != null ? sessionManager.getSession() : null;
    } catch (RuntimeException ignored) {
      return;
    }

    if (session == null || session.getReferencePoints().isEmpty()) {
      return;
    }

    VirtualFile vf = node.getVirtualFile();
    if (vf == null) {
      return;
    }

    Path vfPath;
    try {
      vfPath = Paths.get(vf.getPath()).normalize();
    } catch (InvalidPathException ignored) {
      return;
    }
    for (IReferencePoint rp : session.getReferencePoints()) {
      if (!(rp instanceof IntellijReferencePoint)) {
        continue;
      }
      IntellijReferencePoint refPoint = (IntellijReferencePoint) rp;
      VirtualFile rootVf = refPoint.getVirtualFile();
      if (rootVf == null) {
        continue;
      }
      Path rootPath;
      try {
        rootPath = Paths.get(rootVf.getPath()).normalize();
      } catch (InvalidPathException ignored) {
        continue;
      }
      if (vfPath.equals(rootPath)) {
        appendLocationTag(data, SHARED_TAG);
        return;
      }
      if (vfPath.startsWith(rootPath)) {
        IResource resource = VirtualFileConverter.convertToResource(vf, refPoint);
        if (resource != null && resource.isIgnored()) {
          appendLocationTag(data, NOT_SYNCED_TAG);
        }
        return;
      }
    }
  }

  private static void appendLocationTag(@NotNull PresentationData data, @NotNull String tag) {
    String existing = data.getLocationString();
    if (existing == null || existing.isEmpty()) {
      data.setLocationString(tag);
    } else if (!existing.contains(tag)) {
      data.setLocationString(existing + " · " + tag);
    }
  }
}
