package saros.ui.model.session;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.viewers.StyledString;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.model.IWorkbenchAdapter;
import saros.awareness.AwarenessInformationCollector;
import saros.editor.EditorManager;
import saros.editor.remote.EditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.EclipseFile;
import saros.filesystem.IFile;
import saros.filesystem.ResourceConverter;
import saros.session.User;
import saros.ui.model.TreeElement;

/**
 * This is a tree element that can be displayed as a child element of the user entry in the Saros
 * session view {@link Viewer Viewers} showing information about the state of that user / his past
 * actions or whatever awareness information migh help to be more productive in a session.
 */
public class AwarenessInformationTreeElement extends TreeElement {

  private static final Map<ImageDescriptor, Image> IMAGE_CACHE = new HashMap<>();
  private static Display registeredDisplay;

  protected final EditorManager editorManager;

  protected final AwarenessInformationCollector collector;

  protected final User user;

  public AwarenessInformationTreeElement(
      final User user,
      final EditorManager editorManager,
      final AwarenessInformationCollector collector) {

    this.user = user;
    this.editorManager = editorManager;
    this.collector = collector;
  }

  /**
   * Combines the available awareness information to a styled string
   *
   * <p>TODO: (optional) create a new renderer that presents the information in a more user friendly
   * way, not just text
   */
  @Override
  public StyledString getStyledText() {
    StyledString styledString = new StyledString();

    boolean first = true;
    for (String detail : getAwarenessDetails()) {
      styledString.append((first ? "" : " - ") + detail);
      first = false;
    }
    return styledString;
  }

  /**
   * Display an appropriate image for this element depending on the awareness information that is
   * currently shown.
   *
   * <p>When the user has a shared active file open, resolves the native Eclipse file-type icon
   * (cached per {@link ImageDescriptor} and disposed with the {@link Display}).
   */
  @Override
  public Image getImage() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return null;
    }

    IFile activeFile = getActiveFile();
    if (activeFile != null) {
      Image fileImage = getOrCreateImage(resolveFileImageDescriptor(activeFile));
      if (fileImage != null) {
        return fileImage;
      }
      return PlatformUI.getWorkbench().getSharedImages().getImage(ISharedImages.IMG_OBJ_FILE);
    }

    return editorManager.getRemoteOpenEditors(user).size() > 0
        ? PlatformUI.getWorkbench().getSharedImages().getImage(ISharedImages.IMG_OBJ_FILE)
        : org.eclipse.jdt.ui.JavaUI.getSharedImages()
            .getImage(org.eclipse.jdt.ui.ISharedImages.IMG_FIELD_DEFAULT);
  }

  private IFile getActiveFile() {
    final UserEditorStateManager mgr = editorManager.getUserEditorStateManager();
    if (mgr == null) return null;

    final EditorState activeEditor = mgr.getState(user).getActiveEditorState();
    return activeEditor != null ? activeEditor.getFile() : null;
  }

  private static ImageDescriptor resolveFileImageDescriptor(IFile activeFile) {
    if (activeFile == null) {
      return null;
    }
    if (activeFile instanceof EclipseFile) {
      org.eclipse.core.resources.IFile eclipseFile = ResourceConverter.getDelegate(activeFile);
      if (eclipseFile != null && eclipseFile.exists()) {
        IWorkbenchAdapter adapter = eclipseFile.getAdapter(IWorkbenchAdapter.class);
        if (adapter != null) {
          ImageDescriptor descriptor = adapter.getImageDescriptor(eclipseFile);
          if (descriptor != null) {
            return descriptor;
          }
        }
      }
    }
    String fileName = activeFile.getName();
    if (fileName != null && !fileName.isEmpty()) {
      return PlatformUI.getWorkbench().getEditorRegistry().getImageDescriptor(fileName);
    }
    return null;
  }

  private static Image getOrCreateImage(ImageDescriptor descriptor) {
    if (descriptor == null) {
      return null;
    }
    Display display = Display.getCurrent();
    if (display == null || display.isDisposed()) {
      return null;
    }
    synchronized (IMAGE_CACHE) {
      if (registeredDisplay != display) {
        disposeCachedImages();
        registeredDisplay = display;
        display.disposeExec(AwarenessInformationTreeElement::disposeCachedImages);
      }
      Image cached = IMAGE_CACHE.get(descriptor);
      if (cached != null && !cached.isDisposed()) {
        return cached;
      }
      Image created = descriptor.createImage(false, display);
      if (created != null) {
        IMAGE_CACHE.put(descriptor, created);
      }
      return created;
    }
  }

  private static void disposeCachedImages() {
    synchronized (IMAGE_CACHE) {
      for (Image image : IMAGE_CACHE.values()) {
        if (image != null && !image.isDisposed()) {
          image.dispose();
        }
      }
      IMAGE_CACHE.clear();
      registeredDisplay = null;
    }
  }

  public Object getUser() {
    return this.user;
  }

  /**
   * Retrieve information about the progress of the invitation (if there is any) and awareness
   * information that benefits the users (like showing which file the user is currently viewing, who
   * he is following etc.)
   */
  private List<String> getAwarenessDetails() {
    List<String> details = new ArrayList<String>();

    final UserEditorStateManager mgr = editorManager.getUserEditorStateManager();

    if (mgr == null) return details;

    final EditorState activeEditor = mgr.getState(user).getActiveEditorState();
    /*
     * The other user has a non-shared editor open, i.e. the remote editor
     * shows a file which is not part of the session.
     */
    if (activeEditor == null) {
      details.add("non-shared file open");
      return details;
    }

    IFile activeFile = activeEditor.getFile();
    if (activeFile != null) {
      /*
       * file.getProjectRelativePath() could be too long, sometimes the
       * name would be enough...
       *
       * TODO: make this configurable?
       */
      details.add(
          activeFile.getReferencePoint().getName()
              + ": "
              + activeFile.getReferencePointRelativePath().toString());
    }

    return details;
  }
}
