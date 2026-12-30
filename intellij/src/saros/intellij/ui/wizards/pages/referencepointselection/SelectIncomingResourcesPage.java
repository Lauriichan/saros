package saros.intellij.ui.wizards.pages.referencepointselection;

import com.intellij.icons.AllIcons;
import com.intellij.ui.CheckboxTree;
import com.intellij.ui.CheckboxTreeBase;
import com.intellij.ui.CheckedTreeNode;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.SideBorder;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.tree.DefaultTreeModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.ShareSelectionFilter;
import saros.intellij.ui.wizards.pages.AbstractWizardPage;
import saros.intellij.ui.wizards.pages.NavigationPanel;
import saros.intellij.ui.wizards.pages.PageActionListener;
import saros.negotiation.FileList;
import saros.negotiation.ResourceNegotiationData;

/**
 * Embedded wizard page inside {@code AddReferencePointToSessionWizard} allowing the receiver to
 * choose which incoming files/folders to synchronize across one or more projects in a single tree.
 */
public class SelectIncomingResourcesPage extends AbstractWizardPage {

  private final CheckedTreeNode dummyRoot = new CheckedTreeNode("Incoming Projects");
  private final DefaultTreeModel treeModel = new DefaultTreeModel(dummyRoot);
  private final JBLabel summaryLabel = new JBLabel(" ");
  private final Map<String, ProjectFiles> projectsById = new LinkedHashMap<>();
  private final CheckboxTree tree;

  public SelectIncomingResourcesPage(
      @NotNull String id,
      @NotNull List<ResourceNegotiationData> dataList,
      @Nullable PageActionListener listener) {
    super(id, listener);

    setLayout(new BorderLayout(0, JBUI.scale(6)));

    CheckboxTree.CheckboxTreeCellRenderer renderer =
        new CheckboxTree.CheckboxTreeCellRenderer(true) {
          @Override
          public void customizeRenderer(
              JTree t,
              Object value,
              boolean selected,
              boolean expanded,
              boolean leaf,
              int row,
              boolean hasFocus) {
            if (!(value instanceof CheckedTreeNode)) {
              return;
            }
            Object userObj = ((CheckedTreeNode) value).getUserObject();
            if (userObj instanceof Entry) {
              Entry entry = (Entry) userObj;
              if (entry.isProject) {
                getTextRenderer().setIcon(AllIcons.Nodes.Module);
                getTextRenderer().append(entry.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
              } else {
                getTextRenderer()
                    .setIcon(entry.isDir ? AllIcons.Nodes.Folder : AllIcons.FileTypes.Any_type);
                getTextRenderer().append(entry.name, SimpleTextAttributes.REGULAR_ATTRIBUTES);
              }
            } else {
              getTextRenderer().append(String.valueOf(userObj), SimpleTextAttributes.REGULAR_ATTRIBUTES);
            }
          }
        };

    tree =
        new CheckboxTree(
            renderer, dummyRoot, new CheckboxTreeBase.CheckPolicy(true, true, true, false)) {
          @Override
          protected void onNodeStateChanged(CheckedTreeNode node) {
            updateSummary();
          }
        };
    tree.setShowsRootHandles(true);
    tree.setModel(treeModel);

    JButton selectAll = new JButton("Select All");
    selectAll.addActionListener(
        e -> {
          setAllChecked(dummyRoot, true);
          treeModel.nodeChanged(dummyRoot);
          tree.repaint();
          updateSummary();
        });

    JButton selectNone = new JButton("Select None");
    selectNone.addActionListener(
        e -> {
          setAllChecked(dummyRoot, false);
          treeModel.nodeChanged(dummyRoot);
          tree.repaint();
          updateSummary();
        });

    JPanel topRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
    topRow.add(summaryLabel, BorderLayout.WEST);
    JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0));
    actions.add(selectAll);
    actions.add(selectNone);
    topRow.add(actions, BorderLayout.EAST);

    add(topRow, BorderLayout.NORTH);

    JBScrollPane scroll = new JBScrollPane(tree);
    scroll.setBorder(IdeBorderFactory.createBorder(SideBorder.ALL));
    add(scroll, BorderLayout.CENTER);

    populate(dataList);
  }

  public void populate(@NotNull List<ResourceNegotiationData> dataList) {
    dummyRoot.removeAllChildren();
    projectsById.clear();

    boolean singleProject = dataList.size() == 1;
    tree.setRootVisible(false);

    for (ResourceNegotiationData data : dataList) {
      String id = data.getReferencePointID();
      String name = data.getReferencePointName();
      CheckedTreeNode projectNode = new CheckedTreeNode(new Entry(name, Paths.get(""), true, true));
      projectNode.setChecked(true);
      dummyRoot.add(projectNode);

      ProjectFiles pf = new ProjectFiles();
      projectsById.put(id, pf);

      FileList fileList = data.getFileList();
      if (fileList != null) {
        Map<String, CheckedTreeNode> folderNodes = new TreeMap<>();
        List<String> paths = new ArrayList<>(fileList.getPaths());
        Collections.sort(paths);

        for (String raw : paths) {
          Path rel = Paths.get(raw);
          if (ShareSelectionFilter.isConfigFile(rel)) {
            continue;
          }
          pf.allFiles.add(rel);
          CheckedTreeNode parent = projectNode;
          StringBuilder acc = new StringBuilder();
          for (int i = 0; i < rel.getNameCount(); i++) {
            String part = rel.getName(i).toString();
            if (acc.length() > 0) {
              acc.append('/');
            }
            acc.append(part);
            String key = acc.toString();
            boolean isDir = i < rel.getNameCount() - 1;
            CheckedTreeNode existing = folderNodes.get(key);
            if (existing == null) {
              Path nodePath = Paths.get(key);
              existing = new CheckedTreeNode(new Entry(part, nodePath, isDir, false));
              existing.setChecked(true);
              parent.add(existing);
              folderNodes.put(key, existing);
              pf.nodesByPath.put(nodePath, existing);
            }
            parent = existing;
          }
        }
      }
    }

    treeModel.reload(dummyRoot);
    int expandLimit = singleProject ? 25 : Math.max(dataList.size(), 10);
    for (int i = 0; i < Math.min(tree.getRowCount(), expandLimit); i++) {
      tree.expandRow(i);
    }
    updateSummary();
  }

  private void setAllChecked(CheckedTreeNode node, boolean checked) {
    node.setChecked(checked);
    for (int i = 0; i < node.getChildCount(); i++) {
      setAllChecked((CheckedTreeNode) node.getChildAt(i), checked);
    }
  }

  private void updateSummary() {
    int selected = 0;
    int total = 0;
    for (ProjectFiles pf : projectsById.values()) {
      for (Path file : pf.allFiles) {
        total++;
        CheckedTreeNode node = pf.nodesByPath.get(file);
        if (node != null && node.isChecked()) {
          selected++;
        }
      }
    }
    summaryLabel.setText("Selected " + selected + " of " + total + " files to synchronize");
  }

  @NotNull
  static ShareSelectionFilter buildFilterForProject(
      @NotNull Collection<Path> allFiles, @NotNull Predicate<Path> isChecked) {
    Set<Path> included = new HashSet<>();
    Set<Path> excluded = new HashSet<>();

    Map<Path, List<Path>> byTopLevel = new LinkedHashMap<>();
    for (Path file : allFiles) {
      if (file.getNameCount() == 0) {
        continue;
      }
      byTopLevel.computeIfAbsent(file.getName(0), k -> new ArrayList<>()).add(file);
    }

    for (Map.Entry<Path, List<Path>> group : byTopLevel.entrySet()) {
      Path top = group.getKey();
      List<Path> files = group.getValue();
      if (files.size() == 1 && files.get(0).getNameCount() == 1) {
        Path rootFile = files.get(0);
        if (isChecked.test(rootFile)) {
          included.add(rootFile);
        } else {
          excluded.add(rootFile);
        }
        continue;
      }

      boolean anyChecked = false;
      List<Path> unchecked = new ArrayList<>();
      for (Path file : files) {
        if (isChecked.test(file)) {
          anyChecked = true;
        } else {
          unchecked.add(file);
        }
      }
      if (anyChecked) {
        included.add(top);
        excluded.addAll(unchecked);
      } else {
        excluded.add(top);
      }
    }

    return new ShareSelectionFilter(included, excluded, true);
  }

  /**
   * Builds a {@link ShareSelectionFilter} for every incoming reference point ID matching the
   * currently checked tree nodes.
   */
  @NotNull
  public Map<String, ShareSelectionFilter> buildFilters() {
    Map<String, ShareSelectionFilter> result = new HashMap<>();
    for (Map.Entry<String, ProjectFiles> entry : projectsById.entrySet()) {
      ProjectFiles pf = entry.getValue();
      result.put(
          entry.getKey(),
          buildFilterForProject(
              pf.allFiles,
              file -> {
                CheckedTreeNode node = pf.nodesByPath.get(file);
                return node != null && node.isChecked();
              }));
    }
    return result;
  }

  @Override
  public boolean isBackButtonEnabled() {
    return true;
  }

  @Override
  public boolean isNextButtonEnabled() {
    return true;
  }

  @Override
  public String getNextButtonTitle() {
    return NavigationPanel.TITLE_FINISH;
  }

  private static final class ProjectFiles {
    final Set<Path> allFiles = new HashSet<>();
    final Map<Path, CheckedTreeNode> nodesByPath = new HashMap<>();
  }

  private static final class Entry {
    final String name;
    final Path path;
    final boolean isDir;
    final boolean isProject;

    Entry(String name, Path path, boolean isDir, boolean isProject) {
      this.name = name;
      this.path = path;
      this.isDir = isDir;
      this.isProject = isProject;
    }

    @Override
    public String toString() {
      return name;
    }
  }
}
