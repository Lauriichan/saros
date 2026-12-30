package saros.ui.model.session;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.eclipse.jface.viewers.StyledString;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.PlatformUI;
import saros.filesystem.IReferencePoint;
import saros.session.ISarosSession;
import saros.ui.model.TreeElement;
import saros.ui.util.SWTBoldStyler;

/** Grouping node under {@link SessionHeaderElement} listing all shared session projects. */
public final class SharedProjectsHeaderElement extends TreeElement {

  private final ISarosSession session;

  public SharedProjectsHeaderElement(ISarosSession session) {
    this.session = session;
  }

  public ISarosSession getSession() {
    return session;
  }

  @Override
  public StyledString getStyledText() {
    int count = session != null ? session.getReferencePoints().size() : 0;
    StyledString text = new StyledString();
    text.append("Shared Projects", SWTBoldStyler.STYLER);
    text.append(" (" + count + ")", StyledString.COUNTER_STYLER);
    return text;
  }

  @Override
  public Image getImage() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return null;
    }
    return PlatformUI.getWorkbench().getSharedImages().getImage(ISharedImages.IMG_OBJ_FOLDER);
  }

  @Override
  public boolean hasChildren() {
    return session != null && !session.getReferencePoints().isEmpty();
  }

  @Override
  public Object[] getChildren() {
    if (session == null) {
      return new Object[0];
    }
    List<IReferencePoint> referencePoints = new ArrayList<>(session.getReferencePoints());
    referencePoints.sort(
        Comparator.comparing(
            IReferencePoint::getName, Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)));
    List<SharedProjectElement> elements = new ArrayList<>(referencePoints.size());
    for (IReferencePoint refPoint : referencePoints) {
      elements.add(new SharedProjectElement(refPoint));
    }
    return elements.toArray();
  }

  @Override
  public int hashCode() {
    return Objects.hash(SharedProjectsHeaderElement.class, session);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof SharedProjectsHeaderElement)) return false;
    SharedProjectsHeaderElement other = (SharedProjectsHeaderElement) obj;
    return Objects.equals(session, other.session);
  }
}
