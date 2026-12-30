package saros.ui.dialogs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.CheckboxTableViewer;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerFilter;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.model.WorkbenchLabelProvider;

/**
 * Searchable dialog for picking one or more open Eclipse workspace projects to share with selected
 * Saros contacts. Replaces the long cascading {@code Share Resource(s)...} submenu.
 */
public class SelectProjectsToShareDialog extends TitleAreaDialog {

  private final List<IProject> openProjects;
  private final Set<IProject> checkedProjects = new LinkedHashSet<>();

  private Text searchText;
  private CheckboxTableViewer tableViewer;
  private String filterQuery = "";

  public SelectProjectsToShareDialog(Shell parentShell) {
    super(parentShell);
    this.openProjects = loadOpenProjects();
    setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
  }

  public Set<IContainer> getSelectedProjects() {
    return new LinkedHashSet<>(checkedProjects);
  }

  @Override
  protected Point getInitialSize() {
    return new Point(460, 480);
  }

  @Override
  protected void configureShell(Shell newShell) {
    super.configureShell(newShell);
    newShell.setText("Share Resource(s)");
  }

  @Override
  protected Control createDialogArea(Composite parent) {
    Composite area = (Composite) super.createDialogArea(parent);
    setTitle("Share Resource(s)");
    setMessage("Search and select one or more open projects to share.");

    Composite container = new Composite(area, SWT.NONE);
    container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    container.setLayout(new GridLayout(1, false));

    searchText = new Text(container, SWT.SEARCH | SWT.ICON_CANCEL | SWT.BORDER);
    searchText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    searchText.setMessage("Filter projects...");

    tableViewer = CheckboxTableViewer.newCheckList(container, SWT.BORDER | SWT.V_SCROLL | SWT.FULL_SELECTION);
    tableViewer.getTable().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    tableViewer.setContentProvider(ArrayContentProvider.getInstance());
    tableViewer.setLabelProvider(new WorkbenchLabelProvider());
    tableViewer.addFilter(
        new ViewerFilter() {
          @Override
          public boolean select(Viewer viewer, Object parentElement, Object element) {
            if (filterQuery.isEmpty()) {
              return true;
            }
            if (element instanceof IProject) {
              return ((IProject) element)
                  .getName()
                  .toLowerCase(Locale.ROOT)
                  .contains(filterQuery);
            }
            return true;
          }
        });
    tableViewer.setInput(openProjects);

    tableViewer.addCheckStateListener(
        event -> {
          if (event.getElement() instanceof IProject) {
            IProject project = (IProject) event.getElement();
            if (event.getChecked()) {
              checkedProjects.add(project);
            } else {
              checkedProjects.remove(project);
            }
            updateOkButtonState();
          }
        });

    tableViewer.addDoubleClickListener(
        event -> {
          Object first = ((IStructuredSelection) event.getSelection()).getFirstElement();
          if (first instanceof IProject) {
            IProject project = (IProject) first;
            boolean newState = !checkedProjects.contains(project);
            if (newState) {
              checkedProjects.add(project);
            } else {
              checkedProjects.remove(project);
            }
            tableViewer.setChecked(project, newState);
            updateOkButtonState();
          }
        });

    searchText.addModifyListener(
        e -> {
          filterQuery = searchText.getText().trim().toLowerCase(Locale.ROOT);
          tableViewer.refresh();
          tableViewer.setCheckedElements(checkedProjects.toArray());
        });

    searchText.setFocus();

    return area;
  }

  @Override
  protected void createButtonsForButtonBar(Composite parent) {
    createButton(parent, IDialogConstants.OK_ID, IDialogConstants.OK_LABEL, true);
    createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
    updateOkButtonState();
  }

  private void updateOkButtonState() {
    Button okButton = getButton(IDialogConstants.OK_ID);
    if (okButton != null && !okButton.isDisposed()) {
      okButton.setEnabled(!checkedProjects.isEmpty());
    }
  }

  private static List<IProject> loadOpenProjects() {
    IProject[] projects = ResourcesPlugin.getWorkspace().getRoot().getProjects();
    List<IProject> result = new ArrayList<>();
    for (IProject project : projects) {
      if (project.isOpen()) {
        result.add(project);
      }
    }
    result.sort(Comparator.comparing(IProject::getName, String.CASE_INSENSITIVE_ORDER));
    return result;
  }

  /** Helper for unit tests verifying case-insensitive filtering behavior. */
  static Set<String> filterProjectNames(List<String> names, String query) {
    String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
    Set<String> result = new HashSet<>();
    for (String name : names) {
      if (q.isEmpty() || name.toLowerCase(Locale.ROOT).contains(q)) {
        result.add(name);
      }
    }
    return result;
  }
}
