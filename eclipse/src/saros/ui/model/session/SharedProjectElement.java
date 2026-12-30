package saros.ui.model.session;

import java.util.Objects;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.jface.viewers.StyledString;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ResourceConverter;
import saros.ui.model.TreeElement;

/** Represents a single shared {@link IReferencePoint} inside {@link SharedProjectsHeaderElement}. */
public final class SharedProjectElement extends TreeElement implements IAdaptable {

  private final IReferencePoint referencePoint;

  public SharedProjectElement(IReferencePoint referencePoint) {
    if (referencePoint == null) {
      throw new IllegalArgumentException("referencePoint is null");
    }
    this.referencePoint = referencePoint;
  }

  public IReferencePoint getReferencePoint() {
    return referencePoint;
  }

  @Override
  public StyledString getStyledText() {
    String name = referencePoint.getName();
    return new StyledString(name != null ? name : "");
  }

  @Override
  public Image getImage() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return null;
    }
    return PlatformUI.getWorkbench().getSharedImages().getImage(IDE.SharedImages.IMG_OBJ_PROJECT);
  }

  @Override
  public <T> T getAdapter(Class<T> adapter) {
    if (adapter == null) {
      return null;
    }
    IContainer delegate = ResourceConverter.getDelegate(referencePoint);
    if (delegate != null && adapter.isInstance(delegate)) {
      return adapter.cast(delegate);
    }
    return null;
  }

  @Override
  public int hashCode() {
    return Objects.hash(SharedProjectElement.class, referencePoint);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof SharedProjectElement)) return false;
    SharedProjectElement other = (SharedProjectElement) obj;
    return Objects.equals(referencePoint, other.referencePoint);
  }
}
