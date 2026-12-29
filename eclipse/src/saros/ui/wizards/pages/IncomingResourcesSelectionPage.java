package saros.ui.wizards.pages;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.eclipse.jface.viewers.CheckboxTreeViewer;
import org.eclipse.jface.viewers.ICheckStateProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import saros.filesystem.ShareSelectionFilter;
import saros.negotiation.FileList;
import saros.negotiation.ResourceNegotiationData;

/**
 * Wizard page shown to the receiver during incoming resource negotiation, allowing them to select
 * which offered files and folders to receive and keep shared.
 */
public class IncomingResourcesSelectionPage extends WizardPage {

  private final List<ResourceNegotiationData> negotiationData;
  private final List<TreeNode> roots = new ArrayList<>();
  private final Map<String, Set<Path>> includedByRefPointId = new HashMap<>();
  private final Map<String, Set<Path>> excludedByRefPointId = new HashMap<>();
  private final Map<String, List<String>> allFilesByRefPointId = new HashMap<>();

  private CheckboxTreeViewer treeViewer;
  private Label summaryLabel;

  public IncomingResourcesSelectionPage(List<ResourceNegotiationData> negotiationData) {
    super("IncomingResourcesSelectionPage");
    this.negotiationData = new ArrayList<>(negotiationData);
    setTitle("Select Files to Receive");
    setDescription(
        "Uncheck files or folders you do not want to receive. Unlisted new files in root or excluded folders stay unshared.");
    buildTreeModel();
    setPageComplete(true);
  }

  public Map<String, ShareSelectionFilter> getFilters() {
    Map<String, ShareSelectionFilter> result = new HashMap<>();
    for (ResourceNegotiationData data : negotiationData) {
      String id = data.getReferencePointID();
      result.put(
          id,
          new ShareSelectionFilter(
              includedByRefPointId.getOrDefault(id, Set.of()),
              excludedByRefPointId.getOrDefault(id, Set.of()),
              true));
    }
    return result;
  }

  private void buildTreeModel() {
    for (ResourceNegotiationData data : negotiationData) {
      String id = data.getReferencePointID();
      FileList fileList = data.getFileList();

      Set<Path> included = new HashSet<>();
      Set<Path> excluded = new HashSet<>();
      includedByRefPointId.put(id, included);
      excludedByRefPointId.put(id, excluded);

      TreeNode root = new TreeNode(id, data.getReferencePointName(), null, true, null);
      roots.add(root);

      List<String> allFiles = new ArrayList<>();
      allFilesByRefPointId.put(id, allFiles);

      for (String rawPath : fileList.getPaths()) {
        if (rawPath == null || rawPath.isEmpty()) {
          continue;
        }
        String normalized = rawPath.replace('\\', '/');
        String[] segments = normalized.split("/");
        boolean isFolder = normalized.endsWith("/");

        TreeNode current = root;
        StringBuilder pathBuilder = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
          String segment = segments[i];
          if (segment.isEmpty()) {
            continue;
          }
          if (pathBuilder.length() > 0) {
            pathBuilder.append('/');
          }
          pathBuilder.append(segment);

          boolean last = i == segments.length - 1;
          boolean nodeIsFolder = !last || isFolder;
          Path relPath = Paths.get(pathBuilder.toString());

          TreeNode next = current.children.get(segment);
          if (next == null) {
            next = new TreeNode(id, segment, relPath, nodeIsFolder, current);
            current.children.put(segment, next);
            if (!nodeIsFolder) {
              allFiles.add(pathBuilder.toString());
            }
          }
          current = next;
        }

        if (segments.length > 0 && !segments[0].isEmpty()) {
          included.add(Paths.get(segments[0]));
        }
      }
    }
  }

  @Override
  public void createControl(Composite parent) {
    Composite container = new Composite(parent, SWT.NONE);
    container.setLayout(new GridLayout(1, false));
    setControl(container);

    treeViewer = new CheckboxTreeViewer(container, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    treeViewer.getTree().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    treeViewer.setContentProvider(new TreeNodeContentProvider());
    treeViewer.setLabelProvider(new TreeNodeLabelProvider());
    treeViewer.setCheckStateProvider(new IncomingCheckStateProvider());
    treeViewer.setInput(roots);

    for (TreeNode root : roots) {
      treeViewer.expandToLevel(root, 1);
    }

    treeViewer.addCheckStateListener(
        event -> {
          Object element = event.getElement();
          if (element instanceof TreeNode) {
            TreeNode node = (TreeNode) element;
            applyToggle(node, event.getChecked());
            treeViewer.refresh(node, true);
            updateSummary();
          }
        });

    summaryLabel = new Label(container, SWT.NONE);
    summaryLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    updateSummary();
  }

  private void applyToggle(TreeNode node, boolean checked) {
    String id = node.referencePointId;
    Set<Path> included = includedByRefPointId.get(id);
    Set<Path> excluded = excludedByRefPointId.get(id);

    if (node.relativePath == null) {
      included.clear();
      excluded.clear();
      for (TreeNode child : node.children.values()) {
        if (checked) {
          included.add(child.relativePath);
        } else {
          excluded.add(child.relativePath);
        }
      }
      return;
    }

    Path path = node.relativePath;
    included.removeIf(p -> p.startsWith(path));
    excluded.removeIf(p -> p.startsWith(path));

    if (checked) {
      included.add(path);
    } else {
      excluded.add(path);
    }
  }

  private void updateSummary() {
    long selectedFiles = 0;
    long totalFiles = 0;

    for (ResourceNegotiationData data : negotiationData) {
      String id = data.getReferencePointID();
      ShareSelectionFilter filter =
          new ShareSelectionFilter(includedByRefPointId.get(id), excludedByRefPointId.get(id), true);

      for (String rawPath : allFilesByRefPointId.getOrDefault(id, List.of())) {
        totalFiles++;
        if (!filter.apply(Paths.get(rawPath), false)) {
          selectedFiles++;
        }
      }
    }

    summaryLabel.setText(String.format("Selected: %d / %d files", selectedFiles, totalFiles));
  }

  private static final class TreeNode {
    final String referencePointId;
    final String name;
    final Path relativePath;
    final boolean isFolder;
    final TreeNode parent;
    final Map<String, TreeNode> children = new LinkedHashMap<>();

    TreeNode(
        String referencePointId, String name, Path relativePath, boolean isFolder, TreeNode parent) {
      this.referencePointId = referencePointId;
      this.name = name;
      this.relativePath = relativePath;
      this.isFolder = isFolder;
      this.parent = parent;
    }
  }

  private final class IncomingCheckStateProvider implements ICheckStateProvider {

    @Override
    public boolean isChecked(Object element) {
      if (!(element instanceof TreeNode)) {
        return false;
      }
      TreeNode node = (TreeNode) element;
      if (node.relativePath == null) {
        return !includedByRefPointId.getOrDefault(node.referencePointId, Set.of()).isEmpty();
      }
      ShareSelectionFilter filter =
          new ShareSelectionFilter(
              includedByRefPointId.getOrDefault(node.referencePointId, Set.of()),
              excludedByRefPointId.getOrDefault(node.referencePointId, Set.of()),
              true);
      return !filter.apply(node.relativePath, false);
    }

    @Override
    public boolean isGrayed(Object element) {
      return false;
    }
  }

  private static final class TreeNodeContentProvider implements ITreeContentProvider {

    @Override
    public Object[] getElements(Object inputElement) {
      if (inputElement instanceof List<?>) {
        return ((List<?>) inputElement).toArray();
      }
      return new Object[0];
    }

    @Override
    public Object[] getChildren(Object parentElement) {
      if (!(parentElement instanceof TreeNode)) {
        return new Object[0];
      }
      List<TreeNode> sorted = new ArrayList<>(((TreeNode) parentElement).children.values());
      sorted.sort(
          Comparator.comparing((TreeNode n) -> !n.isFolder)
              .thenComparing(n -> n.name.toLowerCase(Locale.ROOT)));
      return sorted.toArray();
    }

    @Override
    public Object getParent(Object element) {
      return element instanceof TreeNode ? ((TreeNode) element).parent : null;
    }

    @Override
    public boolean hasChildren(Object element) {
      return element instanceof TreeNode && !((TreeNode) element).children.isEmpty();
    }
  }

  private static final class TreeNodeLabelProvider extends LabelProvider {
    @Override
    public String getText(Object element) {
      return element instanceof TreeNode ? ((TreeNode) element).name : super.getText(element);
    }
  }
}
