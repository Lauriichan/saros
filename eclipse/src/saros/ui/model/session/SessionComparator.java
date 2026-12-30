package saros.ui.model.session;

import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerComparator;
import saros.ui.model.HeaderElement;
import saros.ui.model.ITreeElement;

/** Comparator for {@link ITreeElement} for {@link SessionInput}. */
public class SessionComparator extends ViewerComparator {
  private final ViewerComparator contentComparator;

  public SessionComparator(final ViewerComparator contentComparator) {
    this.contentComparator = contentComparator;
  }

  @Override
  public int compare(final Viewer viewer, final Object e1, final Object e2) {
    /*
     * Compares top level elements, place session on top
     */
    if (e1 instanceof HeaderElement
        && !(e1 instanceof SessionHeaderElement)
        && e2 instanceof SessionHeaderElement) return 1;

    if (e1 instanceof SessionHeaderElement
        && e2 instanceof HeaderElement
        && !(e2 instanceof SessionHeaderElement)) return -1;

    /*
     * Compares session part: pin Shared Projects above participants and sort projects alphabetically
     */
    if (e1 instanceof SharedProjectsHeaderElement && e2 instanceof UserElement) return -1;
    if (e1 instanceof UserElement && e2 instanceof SharedProjectsHeaderElement) return 1;

    if (e1 instanceof SharedProjectElement && e2 instanceof SharedProjectElement) {
      String n1 = ((SharedProjectElement) e1).getReferencePoint().getName();
      String n2 = ((SharedProjectElement) e2).getReferencePoint().getName();
      if (n1 == null) return n2 == null ? 0 : -1;
      if (n2 == null) return 1;
      return n1.compareToIgnoreCase(n2);
    }

    if (e1 instanceof UserElement && e2 instanceof UserElement) {
      return ((UserElement) e1).compareTo((UserElement) e2);
    }

    /*
     * Compares content part
     */
    if (contentComparator != null) return contentComparator.compare(viewer, e1, e2);
    else return super.compare(viewer, e1, e2);
  }
}
