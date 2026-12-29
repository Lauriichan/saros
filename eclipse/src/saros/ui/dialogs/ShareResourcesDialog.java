package saros.ui.dialogs;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.viewers.CheckboxTreeViewer;
import org.eclipse.jface.viewers.ICheckStateProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import saros.filesystem.AbstractEclipseResource;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ResourceConverter;
import saros.filesystem.ShareSelectionFilter;

/**
 * Dialog shown to the host before sharing reference points. Displays a lazy-loading checkbox tree
 * backed by a single-source-of-truth {@link ICheckStateProvider} so expanding/collapsing folders
 * never drops or flickers checkmarks.
 */
public class ShareResourcesDialog extends TitleAreaDialog {

  private static final Logger log = Logger.getLogger(ShareResourcesDialog.class);

  private final List<IReferencePoint> referencePoints;
  private final Map<IReferencePoint, Set<Path>> includedOverrides = new HashMap<>();
  private final Map<IReferencePoint, Set<Path>> excludedOverrides = new HashMap<>();
  private final Map<IReferencePoint, ShareSelectionFilter> filters = new HashMap<>();

  private CheckboxTreeViewer treeViewer;
  private Label summaryLabel;

  public ShareResourcesDialog(Shell parentShell, Set<IReferencePoint> referencePoints) {
    super(parentShell);
    this.referencePoints = new ArrayList<>(referencePoints);
    this.referencePoints.sort(Comparator.comparing(IReferencePoint::getName));
    for (IReferencePoint rp : this.referencePoints) {
      Set<Path> included = new HashSet<>();
      Set<Path> excluded = new HashSet<>();

      Path rootPath = getLocalRootPath(rp);
      ShareSelectionFilter existing = rootPath != null ? ShareSelectionFilter.load(rootPath) : null;
      if (existing != null) {
        included.addAll(existing.getExplicitlyIncluded());
        excluded.addAll(existing.getExplicitlyExcluded());
      } else {
        for (IResource child : safeMembers(rp)) {
          if (!isDefaultIgnored(child)) {
            included.add(child.getReferencePointRelativePath());
          }
        }
      }

      includedOverrides.put(rp, included);
      excludedOverrides.put(rp, excluded);
    }
    setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
  }

  public Map<IReferencePoint, ShareSelectionFilter> getFilters() {
    return filters;
  }

  @Override
  protected Point getInitialSize() {
    return new Point(560, 520);
  }

  @Override
  protected void configureShell(Shell newShell) {
    super.configureShell(newShell);
    newShell.setText("Review Files to Share");
  }

  @Override
  protected Control createDialogArea(Composite parent) {
    Composite area = (Composite) super.createDialogArea(parent);
    setTitle("Review Files to Share");
    setMessage(
        "Select which files and folders should be shared. Ignored/generated items are unchecked by default.");

    Composite container = new Composite(area, SWT.NONE);
    container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    container.setLayout(new GridLayout(1, false));

    treeViewer = new CheckboxTreeViewer(container, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    treeViewer.getTree().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    treeViewer.setContentProvider(new ReferencePointContentProvider());
    treeViewer.setLabelProvider(new ReferencePointLabelProvider());
    treeViewer.setCheckStateProvider(new ShareCheckStateProvider());
    treeViewer.setInput(referencePoints);

    for (IReferencePoint rp : referencePoints) {
      treeViewer.expandToLevel(rp, 1);
    }

    treeViewer.addCheckStateListener(
        event -> {
          applyUserToggle(event.getElement(), event.getChecked());
          treeViewer.refresh(event.getElement(), true);
          updateSummary();
        });

    summaryLabel = new Label(container, SWT.NONE);
    summaryLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    updateSummary();

    return area;
  }

  @Override
  protected void createButtonsForButtonBar(Composite parent) {
    createButton(parent, IDialogConstants.OK_ID, "Share", true);
    createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
  }

  @Override
  protected void okPressed() {
    filters.clear();
    for (IReferencePoint rp : referencePoints) {
      ShareSelectionFilter filter = buildFilter(rp);
      filters.put(rp, filter);

      Path rootPath = getLocalRootPath(rp);
      if (rootPath != null) {
        ShareSelectionFilter.save(rootPath, filter);
      }
    }
    super.okPressed();
  }

  private ShareSelectionFilter buildFilter(IReferencePoint rp) {
    return new ShareSelectionFilter(includedOverrides.get(rp), excludedOverrides.get(rp), true);
  }

  private void applyUserToggle(Object element, boolean checked) {
    if (element instanceof IReferencePoint) {
      IReferencePoint rp = (IReferencePoint) element;
      Set<Path> included = includedOverrides.get(rp);
      Set<Path> excluded = excludedOverrides.get(rp);
      included.clear();
      excluded.clear();
      for (IResource child : safeMembers(rp)) {
        if (checked) {
          if (!isDefaultIgnored(child)) {
            included.add(child.getReferencePointRelativePath());
          }
        } else {
          excluded.add(child.getReferencePointRelativePath());
        }
      }
      return;
    }

    if (!(element instanceof IResource)) {
      return;
    }

    IResource resource = (IResource) element;
    IReferencePoint rp = resource.getReferencePoint();
    Path path = resource.getReferencePointRelativePath();
    Set<Path> included = includedOverrides.get(rp);
    Set<Path> excluded = excludedOverrides.get(rp);

    // Clear any nested overrides under this path so the user's new choice wins for the subtree
    included.removeIf(p -> p.startsWith(path));
    excluded.removeIf(p -> p.startsWith(path));

    if (checked) {
      included.add(path);
    } else {
      excluded.add(path);
    }
  }

  private boolean isCurrentlyIgnored(IResource resource) {
    ShareSelectionFilter current = buildFilter(resource.getReferencePoint());
    return current.apply(resource.getReferencePointRelativePath(), isDefaultIgnored(resource));
  }

  private static boolean isDefaultIgnored(IResource resource) {
    if (resource instanceof AbstractEclipseResource) {
      return ((AbstractEclipseResource) resource).isDefaultIgnored();
    }
    return resource.isIgnored();
  }

  private static Path getLocalRootPath(IReferencePoint rp) {
    try {
      IContainer delegate = ResourceConverter.getDelegate(rp);
      IPath location = delegate != null ? delegate.getLocation() : null;
      return location != null ? location.toFile().toPath() : null;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private void updateSummary() {
    long fileCount = 0;
    long totalBytes = 0;

    for (IReferencePoint rp : referencePoints) {
      ShareSelectionFilter current = buildFilter(rp);

      Deque<IResource> stack = new ArrayDeque<>(safeMembers(rp));
      while (!stack.isEmpty()) {
        IResource resource = stack.pop();
        if (current.apply(resource.getReferencePointRelativePath(), isDefaultIgnored(resource))) {
          continue;
        }
        if (resource instanceof IFolder) {
          stack.addAll(safeMembers((IFolder) resource));
        } else if (resource instanceof IFile) {
          fileCount++;
          try {
            totalBytes += ((IFile) resource).getSize();
          } catch (IOException e) {
            log.debug("Could not read size of " + resource, e);
          }
        }
      }
    }

    summaryLabel.setText(
        String.format("Selected: %d files (%s)", fileCount, formatSize(totalBytes)));
  }

  private static List<IResource> safeMembers(IReferencePoint rp) {
    try {
      return rp.members();
    } catch (IOException e) {
      log.warn("Could not list members of " + rp, e);
      return List.of();
    }
  }

  private static List<IResource> safeMembers(IFolder folder) {
    try {
      return folder.members();
    } catch (IOException e) {
      log.warn("Could not list members of " + folder, e);
      return List.of();
    }
  }

  private static String formatSize(long bytes) {
    if (bytes < 1000) return "< 1 KB";
    if (bytes < 1000L * 1000L) return String.format(Locale.US, "%.2f KB", bytes / 1000.0);
    if (bytes < 1000L * 1000L * 1000L)
      return String.format(Locale.US, "%.2f MB", bytes / (1000.0 * 1000.0));
    return String.format(Locale.US, "%.2f GB", bytes / (1000.0 * 1000.0 * 1000.0));
  }

  private final class ShareCheckStateProvider implements ICheckStateProvider {

    @Override
    public boolean isChecked(Object element) {
      if (element instanceof IReferencePoint) {
        IReferencePoint rp = (IReferencePoint) element;
        return !includedOverrides.getOrDefault(rp, Set.of()).isEmpty();
      }
      if (element instanceof IResource) {
        return !isCurrentlyIgnored((IResource) element);
      }
      return false;
    }

    @Override
    public boolean isGrayed(Object element) {
      return false;
    }
  }

  private static final class ReferencePointContentProvider implements ITreeContentProvider {

    @Override
    public Object[] getElements(Object inputElement) {
      if (inputElement instanceof List<?>) {
        return ((List<?>) inputElement).toArray();
      }
      return new Object[0];
    }

    @Override
    public Object[] getChildren(Object parentElement) {
      List<IResource> members;
      if (parentElement instanceof IReferencePoint) {
        members = new ArrayList<>(safeMembers((IReferencePoint) parentElement));
      } else if (parentElement instanceof IFolder) {
        members = new ArrayList<>(safeMembers((IFolder) parentElement));
      } else {
        return new Object[0];
      }

      members.sort(
          Comparator.comparing((IResource r) -> !(r instanceof IFolder))
              .thenComparing(r -> r.getName().toLowerCase(Locale.ROOT)));
      return members.toArray();
    }

    @Override
    public Object getParent(Object element) {
      if (element instanceof IResource) {
        return ((IResource) element).getParent();
      }
      return null;
    }

    @Override
    public boolean hasChildren(Object element) {
      return element instanceof IReferencePoint || element instanceof IFolder;
    }
  }

  private static final class ReferencePointLabelProvider extends LabelProvider {

    @Override
    public String getText(Object element) {
      if (element instanceof IReferencePoint) {
        return ((IReferencePoint) element).getName();
      }
      if (element instanceof IResource) {
        IResource resource = (IResource) element;
        if (isDefaultIgnored(resource)) {
          return resource.getName() + " (ignored by default)";
        }
        return resource.getName();
      }
      return Arrays.toString(new Object[] {element});
    }
  }
}
