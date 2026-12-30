package saros.ui.wizards.pages;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerFilter;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.BusyIndicator;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.PlatformUI;
import saros.preferences.EclipsePreferenceConstants;
import saros.ui.Messages;
import saros.ui.util.SWTUtils;
import saros.ui.views.SarosView;
import saros.ui.widgets.viewer.resources.ResourceSelectionComposite;
import saros.ui.widgets.viewer.resources.events.FilterClosedProjectsChangedEvent;
import saros.ui.widgets.viewer.resources.events.ResourceSelectionChangedEvent;
import saros.ui.widgets.viewer.resources.events.ResourceSelectionListener;

public class ResourceSelectionWizardPage extends WizardPage {
  private static final Logger log = Logger.getLogger(ResourceSelectionWizardPage.class);

  private ResourceSelectionComposite resourceSelectionComposite;

  private Text searchText;
  private String searchFilterQuery = "";

  private Collection<IResource> preselectedResources;

  /**
   * This {@link ResourceSelectionListener} changes the {@link WizardPage} 's state according to the
   * selected {@link IResource resources}.
   */
  private final ResourceSelectionListener resourceSelectionListener =
      new ResourceSelectionListener() {
        @Override
        public void resourceSelectionChanged(ResourceSelectionChangedEvent event) {
          if (resourceSelectionComposite == null || resourceSelectionComposite.isDisposed()) return;

          if (!resourceSelectionComposite.hasSelectedResources()) {
            setErrorMessage(Messages.ResourceSelectionWizardPage_selected_no_selection);
            setPageComplete(false);
          } else {
            setErrorMessage(null);
            setPageComplete(true);
          }
        }

        @Override
        public void filterClosedProjectsChanged(FilterClosedProjectsChangedEvent event) {
          PlatformUI.getPreferenceStore()
              .setValue(
                  EclipsePreferenceConstants.RESOURCESELECTION_FILTERCLOSEDPROJECTS,
                  event.isFilterClosedProjects());
        }
      };

  /** @param preselectedResources resources that should be preselected or <code>null</code> */
  public ResourceSelectionWizardPage(final Collection<IResource> preselectedResources) {
    super(ResourceSelectionWizardPage.class.getName());
    setTitle(Messages.ResourceSelectionWizardPage_title);
    setDescription(Messages.ResourceSelectionWizardPage_description);
    this.preselectedResources = preselectedResources;
  }

  @Override
  public void createControl(Composite parent) {
    Composite composite = new Composite(parent, SWT.NONE);
    setControl(composite);

    composite.setLayout(new GridLayout(1, false));

    searchText = new Text(composite, SWT.SEARCH | SWT.ICON_CANCEL | SWT.BORDER);
    searchText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    searchText.setMessage("Filter projects...");

    createResourceSelectionComposite(composite);

    GridData treeLayoutData = new GridData(SWT.FILL, SWT.FILL, true, true);
    treeLayoutData.heightHint = 320;
    resourceSelectionComposite.setLayoutData(treeLayoutData);

    resourceSelectionComposite
        .getViewer()
        .addFilter(
            new ViewerFilter() {
              @Override
              public boolean select(Viewer viewer, Object parentElement, Object element) {
                if (searchFilterQuery.isEmpty()) {
                  return true;
                }
                if (element instanceof IProject) {
                  return ((IProject) element)
                      .getName()
                      .toLowerCase(Locale.ROOT)
                      .contains(searchFilterQuery);
                }
                return true;
              }
            });

    searchText.addModifyListener(
        e -> {
          searchFilterQuery = searchText.getText().trim().toLowerCase(Locale.ROOT);
          List<IContainer> selected = resourceSelectionComposite.getSelectedBaseContainers();
          resourceSelectionComposite.getViewer().refresh();
          resourceSelectionComposite.getViewer().setCheckedElements(selected.toArray());
        });
  }

  /**
   * Create the composite and initialize it's selection asynchronously with the current selection of
   * the active "navigator"-type views in the current workspace perspective
   *
   * @param parent
   */
  private void createResourceSelectionComposite(Composite parent) {

    resourceSelectionComposite =
        new ResourceSelectionComposite(
            parent,
            SWT.BORDER | SWT.V_SCROLL,
            PlatformUI.getPreferenceStore()
                .getBoolean(EclipsePreferenceConstants.RESOURCESELECTION_FILTERCLOSEDPROJECTS));

    /*
     * Initialize the selection asynchronously, so the wizard opens
     * INSTANTLY instead of waiting up to XX seconds with flickering cursor
     * until the selection was applied.
     */
    final Runnable takeOverPerspectiveSelection =
        new Runnable() {
          @Override
          public void run() {
            resourceSelectionComposite.addResourceSelectionListener(resourceSelectionListener);

            if (preselectedResources != null && !preselectedResources.isEmpty()) {
              resourceSelectionComposite.setSelectedResources(
                  new ArrayList<>(preselectedResources));
            }

            preselectedResources = null; // GC

            if (!resourceSelectionComposite.getSelectedBaseContainers().isEmpty()) {
              /*
               * Add the current automatically applied selection to the
               * undo-stack, so the user can undo it, and undo/redo works
               * properly.
               */
              resourceSelectionComposite.rememberSelection();

              setPageComplete(true);

            } else {
              setPageComplete(false);
            }
          }
        };

    SWTUtils.runSafeSWTAsync(
        log,
        new Runnable() {

          @Override
          public void run() {

            final Shell shell = ResourceSelectionWizardPage.this.getShell();

            if (shell == null || shell.isDisposed()) return;

            BusyIndicator.showWhile(shell.getDisplay(), takeOverPerspectiveSelection);
          }
        });
  }

  @Override
  public void setVisible(boolean visible) {
    super.setVisible(visible);
    if (!visible) return;

    SarosView.clearNotifications();
    resourceSelectionComposite.setFocus();
  }

  /*
   * WizardPage Results
   */
  public List<IContainer> getSelectedResources() {
    if (resourceSelectionComposite == null || resourceSelectionComposite.isDisposed()) return null;

    return resourceSelectionComposite.getSelectedBaseContainers();
  }

  /** Saves the current selection under a fixed name "-Last selection-" */
  public void rememberCurrentSelection() {
    resourceSelectionComposite.saveSelectionWithName("-Last selection-");
  }
}
