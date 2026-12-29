package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.CheckboxTree;
import com.intellij.ui.CheckboxTreeBase;
import com.intellij.ui.CheckedTreeNode;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.ExpandVetoException;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.ShareSelectionFilter;
import saros.intellij.filesystem.AbstractIntellijResource;
import saros.intellij.filesystem.IntellijFile;
import saros.intellij.filesystem.IntellijFolder;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.negotiation.FileList;

/**
 * Modal dialog allowing either the host (before sharing) or the receiver (before accepting incoming
 * resources) to review and customize which files and folders of a reference point are shared.
 *
 * <p>Uses a single source of truth ({@link #explicitlyIncluded} / {@link #explicitlyExcluded}
 * compiled into a {@link ShareSelectionFilter}) so expanding or collapsing folders never corrupts
 * checkbox state, and the live summary always matches what will actually be transferred.
 */
public class ShareResourcesDialog extends DialogWrapper {
  private static final Logger log = Logger.getLogger(ShareResourcesDialog.class);

  /**
   * Disable IntelliJ's automatic parent/child propagation so lazy-loaded ignored children never
   * silently uncheck a checked parent folder. Propagation is handled explicitly in {@link
   * #handleNodeStateChanged(CheckedTreeNode)}.
   */
  private static final CheckboxTreeBase.CheckPolicy MANUAL_CHECK_POLICY =
      new CheckboxTreeBase.CheckPolicy(false, false, false, false);

  private final @Nullable IntellijReferencePoint referencePoint;
  private final @Nullable FileList incomingFileList;
  private final CheckedTreeNode rootNode;
  private final CheckboxTree tree;
  private final JBLabel summaryLabel;

  private final Set<Path> explicitlyIncluded = new HashSet<>();
  private final Set<Path> explicitlyExcluded = new HashSet<>();
  private final Map<Path, Boolean> defaultIgnoredCache = new HashMap<>();

  private boolean updatingTree = false;

  private ShareResourcesDialog(
      @NotNull Project project,
      @NotNull String referencePointName,
      @Nullable IntellijReferencePoint referencePoint,
      @Nullable FileList incomingFileList,
      @Nullable ShareSelectionFilter initialFilter) {
    super(project, true);
    this.referencePoint = referencePoint;
    this.incomingFileList = incomingFileList;

    if (initialFilter != null) {
      explicitlyIncluded.addAll(initialFilter.getExplicitlyIncluded());
      explicitlyExcluded.addAll(initialFilter.getExplicitlyExcluded());
    } else if (referencePoint != null) {
      seedInitialHostIncludes(referencePoint);
    } else if (incomingFileList != null) {
      seedInitialIncomingIncludes(incomingFileList);
    }

    setTitle(
        incomingFileList != null
            ? "Select Resources to Receive: " + referencePointName
            : "Share Resources: " + referencePointName);
    setOKButtonText(incomingFileList != null ? "Accept & Receive" : "Share");

    if (referencePoint != null) {
      VirtualFile rootFile = referencePoint.getVirtualFile();
      ResourceEntry rootEntry =
          new ResourceEntry(referencePointName, rootFile, Paths.get(""), true, false);
      rootNode = new CheckedTreeNode(rootEntry);
      rootNode.setChecked(true);
      loadChildrenIfNeeded(rootNode);
    } else {
      ResourceEntry rootEntry =
          new ResourceEntry(referencePointName, null, Paths.get(""), true, false);
      rootNode = new CheckedTreeNode(rootEntry);
      rootNode.setChecked(true);
      populateIncomingTree(rootNode, incomingFileList);
    }

    CheckboxTree.CheckboxTreeCellRenderer renderer =
        new CheckboxTree.CheckboxTreeCellRenderer() {
          @Override
          public void customizeRenderer(
              JTree tree,
              Object value,
              boolean selected,
              boolean expanded,
              boolean leaf,
              int row,
              boolean hasFocus) {
            if (!(value instanceof CheckedTreeNode)) {
              return;
            }
            Object userObject = ((CheckedTreeNode) value).getUserObject();
            if (!(userObject instanceof ResourceEntry)) {
              return;
            }
            ResourceEntry entry = (ResourceEntry) userObject;
            SimpleTextAttributes attrs =
                entry.defaultIgnored
                    ? SimpleTextAttributes.GRAYED_ATTRIBUTES
                    : SimpleTextAttributes.REGULAR_ATTRIBUTES;
            getTextRenderer().append(entry.displayName, attrs);
            if (!entry.isDirectory && entry.file != null) {
              getTextRenderer()
                  .append(
                      "  (" + formatSize(entry.file.getLength()) + ")",
                      SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES);
            } else if (entry.defaultIgnored) {
              getTextRenderer()
                  .append("  (ignored by IDE)", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES);
            }
          }
        };

    tree =
        new CheckboxTree(renderer, rootNode, MANUAL_CHECK_POLICY) {
          @Override
          protected void onNodeStateChanged(CheckedTreeNode node) {
            handleNodeStateChanged(node);
          }
        };
    tree.setRootVisible(true);
    if (referencePoint != null) {
      tree.addTreeWillExpandListener(
          new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent event) throws ExpandVetoException {
              Object component = event.getPath().getLastPathComponent();
              if (component instanceof CheckedTreeNode) {
                CheckedTreeNode node = (CheckedTreeNode) component;
                updatingTree = true;
                try {
                  if (loadChildrenIfNeeded(node)) {
                    ((DefaultTreeModel) tree.getModel()).nodeStructureChanged(node);
                  }
                } finally {
                  updatingTree = false;
                }
              }
            }

            @Override
            public void treeWillCollapse(TreeExpansionEvent event) {
              // no-op
            }
          });
    }

    summaryLabel = new JBLabel();
    updateSummary();

    init();
  }

  /**
   * Opens the host share dialog, loading any existing {@code .sarosignore} from the reference point
   * root. On OK, saves the resulting filter to {@code .sarosignore} and returns it; on Cancel,
   * returns {@code null}.
   */
  @Nullable
  public static ShareSelectionFilter showAndBuildFilter(
      @NotNull Project project, @NotNull IntellijReferencePoint referencePoint) {
    Path rootPath = Paths.get(referencePoint.getVirtualFile().getPath());
    ShareSelectionFilter existing = ShareSelectionFilter.load(rootPath);

    ShareResourcesDialog dialog =
        new ShareResourcesDialog(
            project, referencePoint.getName(), referencePoint, null, existing);
    if (!dialog.showAndGet()) {
      return null;
    }

    ShareSelectionFilter filter = dialog.buildFilter();
    saveQuietly(rootPath, filter);
    return filter;
  }

  /**
   * Opens the receiver selection dialog for an incoming {@link FileList}. On OK, saves the
   * resulting filter to {@code .sarosignore} (when {@code localRootDir} is non-null) and returns
   * it; on Cancel, returns {@code null}.
   */
  @Nullable
  public static ShareSelectionFilter showForIncomingFileList(
      @NotNull Project project,
      @NotNull String referencePointName,
      @NotNull FileList fileList,
      @Nullable Path localRootDir) {
    ShareSelectionFilter existing =
        localRootDir != null ? ShareSelectionFilter.load(localRootDir) : null;

    ShareResourcesDialog dialog =
        new ShareResourcesDialog(project, referencePointName, null, fileList, existing);
    if (!dialog.showAndGet()) {
      return null;
    }

    ShareSelectionFilter filter = dialog.buildFilter();
    if (localRootDir != null) {
      saveQuietly(localRootDir, filter);
    }
    return filter;
  }

  private void seedInitialHostIncludes(@NotNull IntellijReferencePoint refPoint) {
    VirtualFile[] children = refPoint.getVirtualFile().getChildren();
    if (children == null) {
      return;
    }
    for (VirtualFile child : children) {
      Path relPath = Paths.get(child.getName());
      if (ShareSelectionFilter.isConfigFile(relPath)) {
        continue;
      }
      boolean ignored = computeDefaultIgnored(refPoint, child, relPath);
      defaultIgnoredCache.put(relPath, ignored);
      if (!ignored) {
        explicitlyIncluded.add(relPath);
      }
    }
  }

  private void seedInitialIncomingIncludes(@NotNull FileList fileList) {
    for (String filePath : fileList.getPaths()) {
      Path relPath = Paths.get(filePath);
      if (ShareSelectionFilter.isConfigFile(relPath)) {
        continue;
      }
      // Include top-level entries (files or folders) so excludeUnlistedRootFiles keeps them shared
      if (relPath.getNameCount() >= 1) {
        explicitlyIncluded.add(relPath.getName(0));
      }
    }
  }

  /**
   * Computes whether {@code relPath} is ignored under the given filter state and IDE default.
   * Exposed package-private for unit tests.
   */
  static boolean isEffectivelyIgnored(
      @NotNull ShareSelectionFilter filter, @NotNull Path relPath, boolean defaultIgnored) {
    return filter.apply(relPath, defaultIgnored);
  }

  private static void saveQuietly(@NotNull Path rootDir, @NotNull ShareSelectionFilter filter) {
    try {
      ShareSelectionFilter.save(rootDir, filter);
    } catch (RuntimeException e) {
      log.warn("Could not save " + ShareSelectionFilter.CONFIG_FILE_NAME + " in " + rootDir, e);
    }
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    panel.setPreferredSize(new Dimension(560, 420));

    String hint =
        incomingFileList != null
            ? "Select the files and folders to receive and keep shared. Unchecked items are ignored."
            : "Select the files and folders to share. New unlisted root files/folders stay unshared.";
    panel.add(new JBLabel(hint), BorderLayout.NORTH);
    panel.add(new JBScrollPane(tree), BorderLayout.CENTER);
    panel.add(summaryLabel, BorderLayout.SOUTH);

    return panel;
  }

  /** Builds the immutable {@link ShareSelectionFilter} from the current explicit sets. */
  @NotNull
  ShareSelectionFilter buildFilter() {
    return new ShareSelectionFilter(explicitlyIncluded, explicitlyExcluded, true);
  }

  private void handleNodeStateChanged(CheckedTreeNode node) {
    if (updatingTree) {
      return;
    }

    Object userObject = node.getUserObject();
    if (!(userObject instanceof ResourceEntry)) {
      return;
    }

    ResourceEntry entry = (ResourceEntry) userObject;
    boolean checked = node.isChecked();
    Path relPath = entry.relativePath;

    updatingTree = true;
    try {
      if (relPath.toString().isEmpty()) {
        // Root toggle: apply to every direct child
        for (int i = 0; i < node.getChildCount(); i++) {
          Object childObj = node.getChildAt(i);
          if (childObj instanceof CheckedTreeNode) {
            CheckedTreeNode child = (CheckedTreeNode) childObj;
            if (child.getUserObject() instanceof ResourceEntry) {
              ResourceEntry childEntry = (ResourceEntry) child.getUserObject();
              togglePath(childEntry.relativePath, checked);
            }
          }
        }
      } else {
        togglePath(relPath, checked);
      }

      ShareSelectionFilter filter = buildFilter();
      syncLoadedSubtree(node, filter);
      tree.repaint();
      updateSummary();
    } finally {
      updatingTree = false;
    }
  }

  private void togglePath(@NotNull Path relPath, boolean checked) {
    // Deepest toggle overrides any previous descendant overrides under this path
    explicitlyIncluded.removeIf(p -> !p.equals(relPath) && p.startsWith(relPath));
    explicitlyExcluded.removeIf(p -> !p.equals(relPath) && p.startsWith(relPath));

    if (checked) {
      explicitlyExcluded.remove(relPath);
      explicitlyIncluded.add(relPath);
    } else {
      explicitlyIncluded.remove(relPath);
      explicitlyExcluded.add(relPath);
    }
  }

  private void syncLoadedSubtree(CheckedTreeNode node, ShareSelectionFilter filter) {
    Object userObject = node.getUserObject();
    if (!(userObject instanceof ResourceEntry)) {
      return;
    }

    ResourceEntry entry = (ResourceEntry) userObject;
    if (!entry.relativePath.toString().isEmpty()) {
      boolean shouldBeChecked = !filter.apply(entry.relativePath, entry.defaultIgnored);
      node.setChecked(shouldBeChecked);
    }

    if (entry.childrenLoaded) {
      for (int i = 0; i < node.getChildCount(); i++) {
        Object childObj = node.getChildAt(i);
        if (childObj instanceof CheckedTreeNode) {
          syncLoadedSubtree((CheckedTreeNode) childObj, filter);
        }
      }
    }
  }

  private boolean loadChildrenIfNeeded(CheckedTreeNode node) {
    Object userObject = node.getUserObject();
    if (!(userObject instanceof ResourceEntry)) {
      return false;
    }

    ResourceEntry entry = (ResourceEntry) userObject;
    if (entry.childrenLoaded || entry.file == null || !entry.file.isDirectory()) {
      return false;
    }

    entry.childrenLoaded = true;
    node.removeAllChildren();

    VirtualFile[] children = entry.file.getChildren();
    if (children == null || children.length == 0) {
      return true;
    }

    Arrays.sort(
        children,
        Comparator.comparing((VirtualFile vf) -> !vf.isDirectory())
            .thenComparing(VirtualFile::getName, String.CASE_INSENSITIVE_ORDER));

    ShareSelectionFilter currentFilter = buildFilter();
    for (VirtualFile child : children) {
      Path childRelPath =
          entry.relativePath.toString().isEmpty()
              ? Paths.get(child.getName())
              : entry.relativePath.resolve(child.getName());

      if (ShareSelectionFilter.isConfigFile(childRelPath)) {
        continue;
      }

      boolean childDefaultIgnored = computeDefaultIgnored(referencePoint, child, childRelPath);
      defaultIgnoredCache.put(childRelPath, childDefaultIgnored);

      boolean childChecked = !currentFilter.apply(childRelPath, childDefaultIgnored);

      ResourceEntry childEntry =
          new ResourceEntry(
              child.getName(), child, childRelPath, child.isDirectory(), childDefaultIgnored);
      CheckedTreeNode childNode = new CheckedTreeNode(childEntry);
      childNode.setChecked(childChecked);

      if (child.isDirectory() && child.getChildren() != null && child.getChildren().length > 0) {
        // Placeholder must match parent's checked state so it never misleads the renderer
        CheckedTreeNode placeholder = new CheckedTreeNode("Loading...");
        placeholder.setChecked(childChecked);
        childNode.add(placeholder);
      }

      node.add(childNode);
    }

    return true;
  }

  private void populateIncomingTree(CheckedTreeNode root, FileList fileList) {
    ResourceEntry rootEntry = (ResourceEntry) root.getUserObject();
    rootEntry.childrenLoaded = true;

    Map<Path, CheckedTreeNode> folderNodes = new HashMap<>();
    folderNodes.put(Paths.get(""), root);

    ShareSelectionFilter currentFilter = buildFilter();
    TreeMap<String, Boolean> entries = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (String filePath : fileList.getPaths()) {
      Path rel = Paths.get(filePath);
      if (ShareSelectionFilter.isConfigFile(rel)) {
        continue;
      }
      entries.put(filePath, false);
    }

    for (Map.Entry<String, Boolean> e : entries.entrySet()) {
      Path relPath = Paths.get(e.getKey());
      Path current = null;
      for (int i = 0; i < relPath.getNameCount() - 1; i++) {
        Path seg = relPath.getName(i);
        Path parent = current == null ? Paths.get("") : current;
        current = current == null ? seg : current.resolve(seg);

        if (!folderNodes.containsKey(current)) {
          ResourceEntry folderEntry =
              new ResourceEntry(seg.toString(), null, current, true, false);
          folderEntry.childrenLoaded = true;
          CheckedTreeNode folderNode = new CheckedTreeNode(folderEntry);
          folderNode.setChecked(!currentFilter.apply(current, false));
          folderNodes.get(parent).add(folderNode);
          folderNodes.put(current, folderNode);
        }
      }

      Path parent = relPath.getParent() == null ? Paths.get("") : relPath.getParent();
      ResourceEntry fileEntry =
          new ResourceEntry(relPath.getFileName().toString(), null, relPath, false, false);
      fileEntry.childrenLoaded = true;
      CheckedTreeNode fileNode = new CheckedTreeNode(fileEntry);
      fileNode.setChecked(!currentFilter.apply(relPath, false));
      folderNodes.get(parent).add(fileNode);
    }
  }

  private static boolean computeDefaultIgnored(
      @Nullable IntellijReferencePoint refPoint, VirtualFile file, Path relPath) {
    if (refPoint == null) {
      return false;
    }
    AbstractIntellijResource resource =
        file.isDirectory()
            ? new IntellijFolder(refPoint, relPath)
            : new IntellijFile(refPoint, relPath);
    return resource.isDefaultIgnored();
  }

  private void updateSummary() {
    ShareSelectionFilter filter = buildFilter();
    if (referencePoint != null) {
      long[] stats = new long[2]; // [0] = file count, [1] = total bytes
      collectLocalStats(referencePoint.getVirtualFile(), Paths.get(""), filter, stats);
      summaryLabel.setText("Selected: " + stats[0] + " files (" + formatSize(stats[1]) + ")");
    } else if (incomingFileList != null) {
      long count = 0;
      for (String filePath : incomingFileList.getPaths()) {
        Path rel = Paths.get(filePath);
        if (ShareSelectionFilter.isConfigFile(rel)) {
          continue;
        }
        if (!filter.apply(rel, false)) {
          count++;
        }
      }
      summaryLabel.setText("Selected: " + count + " files");
    }
  }

  private void collectLocalStats(
      VirtualFile dir, Path relPath, ShareSelectionFilter filter, long[] stats) {
    VirtualFile[] children = dir.getChildren();
    if (children == null) {
      return;
    }

    for (VirtualFile child : children) {
      Path childRelPath =
          relPath.toString().isEmpty()
              ? Paths.get(child.getName())
              : relPath.resolve(child.getName());

      if (ShareSelectionFilter.isConfigFile(childRelPath)) {
        continue;
      }

      boolean defaultIgnored =
          defaultIgnoredCache.computeIfAbsent(
              childRelPath, p -> computeDefaultIgnored(referencePoint, child, p));
      boolean ignored = filter.apply(childRelPath, defaultIgnored);
      if (ignored) {
        continue;
      }

      if (child.isDirectory()) {
        collectLocalStats(child, childRelPath, filter, stats);
      } else {
        stats[0]++;
        stats[1] += child.getLength();
      }
    }
  }

  private static String formatSize(long bytes) {
    if (bytes < 1024) {
      return bytes + " B";
    }
    double kb = bytes / 1024.0;
    if (kb < 1024.0) {
      return String.format("%.1f KB", kb);
    }
    double mb = kb / 1024.0;
    return String.format("%.1f MB", mb);
  }

  private static final class ResourceEntry {
    private final String displayName;
    private final @Nullable VirtualFile file;
    private final Path relativePath;
    private final boolean isDirectory;
    private final boolean defaultIgnored;
    private boolean childrenLoaded;

    private ResourceEntry(
        String displayName,
        @Nullable VirtualFile file,
        Path relativePath,
        boolean isDirectory,
        boolean defaultIgnored) {
      this.displayName = displayName;
      this.file = file;
      this.relativePath = relativePath;
      this.isDirectory = isDirectory;
      this.defaultIgnored = defaultIgnored;
      this.childrenLoaded = false;
    }

    @Override
    public String toString() {
      return displayName;
    }
  }
}
