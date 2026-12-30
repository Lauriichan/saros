package saros.intellij.ui.wizards.pages.referencepointselection;

import com.intellij.ide.impl.ProjectUtil;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.JBColor;
import com.intellij.ui.SideBorder;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.io.File;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.ui.wizards.IntellijProjectImporter.OpenProjectMode;
import saros.intellij.ui.wizards.Wizard;
import saros.intellij.ui.wizards.pages.AbstractWizardPage;
import saros.intellij.ui.wizards.pages.PageActionListener;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.additional_resource_data.ProjectType;

/**
 * Unified wizard page to choose how shared reference points are represented locally.
 *
 * <p>Always renders the consistent per-project table layout (Project + detected type, Mode, Target
 * path + Browse, Open) for both single and multiple projects. The bulk {@code "Apply to All"} bar
 * is displayed only when more than one project is incoming.
 */
public class SelectLocalReferencePointRepresentationPage extends AbstractWizardPage {

  private final Map<String, ProjectRow> rowsByName = new HashMap<>();
  private final List<ProjectRow> rows = new ArrayList<>();
  private boolean updatingOpenModes;

  public SelectLocalReferencePointRepresentationPage(
      String id,
      PageActionListener pageActionListener,
      List<ResourceNegotiationData> resourceNegotiationData) {

    super(id, pageActionListener);

    setLayout(new BorderLayout(0, JBUI.scale(6)));
    if (resourceNegotiationData.size() > 1) {
      add(createBulkApplyBar(), BorderLayout.NORTH);
    }
    add(createProjectTable(resourceNegotiationData), BorderLayout.CENTER);
  }

  private JPanel createBulkApplyBar() {
    JPanel bar = new JPanel(new BorderLayout(JBUI.scale(6), 0));
    bar.setBorder(JBUI.Borders.empty(2, 0));

    TextFieldWithBrowseButton baseFolderField = new TextFieldWithBrowseButton();
    baseFolderField.addBrowseFolderListener(
        null,
        FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle("Select Base Folder")
            .withDescription("Choose a base directory to apply to all shared projects."));
    String defaultDir = ProjectUtil.getBaseDir();
    if (defaultDir != null && !defaultDir.isEmpty()) {
      baseFolderField.setText(defaultDir);
    }

    JButton applyAllButton = new JButton("Apply to All");
    applyAllButton.addActionListener(
        e -> {
          String baseDir = baseFolderField.getText().trim();
          if (baseDir.isEmpty()) {
            return;
          }
          for (ProjectRow row : rows) {
            row.applyBaseDirectory(baseDir);
          }
          checkValidityState();
        });

    bar.add(new JBLabel("Base folder:"), BorderLayout.WEST);
    bar.add(baseFolderField, BorderLayout.CENTER);
    bar.add(applyAllButton, BorderLayout.EAST);
    return bar;
  }

  private JBScrollPane createProjectTable(List<ResourceNegotiationData> dataList) {
    JPanel grid = new JPanel(new GridBagLayout());
    grid.setBorder(JBUI.Borders.empty(4));

    GridBagConstraints gbc = new GridBagConstraints();
    gbc.gridy = 0;
    gbc.insets = JBUI.insets(3, 4);
    gbc.fill = GridBagConstraints.HORIZONTAL;
    gbc.anchor = GridBagConstraints.WEST;

    // Header row
    gbc.gridx = 0;
    gbc.weightx = 0.0;
    grid.add(boldHeader("Project"), gbc);
    gbc.gridx = 1;
    gbc.weightx = 0.0;
    grid.add(boldHeader("Mode"), gbc);
    gbc.gridx = 2;
    gbc.weightx = 1.0;
    grid.add(boldHeader("Target path"), gbc);
    gbc.gridx = 3;
    gbc.weightx = 0.0;
    grid.add(boldHeader("Open"), gbc);

    Project defaultProject = getDefaultProject();
    String defaultBaseDir = ProjectUtil.getBaseDir();

    int rowIndex = 0;
    for (ResourceNegotiationData data : dataList) {
      gbc.gridy++;
      ProjectRow row = new ProjectRow(data, defaultProject, defaultBaseDir, rowIndex == 0);
      rowIndex++;
      rows.add(row);
      rowsByName.put(data.getReferencePointName(), row);

      gbc.gridx = 0;
      gbc.weightx = 0.0;
      grid.add(row.namePanel, gbc);

      gbc.gridx = 1;
      gbc.weightx = 0.0;
      grid.add(row.modeCombo, gbc);

      gbc.gridx = 2;
      gbc.weightx = 1.0;
      grid.add(row.pathField, gbc);

      gbc.gridx = 3;
      gbc.weightx = 0.0;
      grid.add(row.openCombo, gbc);
    }

    // Filler row so entries stay top-aligned
    gbc.gridy++;
    gbc.gridx = 0;
    gbc.gridwidth = 4;
    gbc.weighty = 1.0;
    gbc.fill = GridBagConstraints.BOTH;
    grid.add(new JPanel(), gbc);

    JBScrollPane scroll = new JBScrollPane(grid);
    scroll.setBorder(IdeBorderFactory.createBorder(SideBorder.ALL));
    return scroll;
  }

  private static JBLabel boldHeader(@NotNull String text) {
    JBLabel label = new JBLabel(text);
    label.setFont(label.getFont().deriveFont(Font.BOLD));
    return label;
  }

  @Nullable
  private static Project getDefaultProject() {
    Project[] projects = ProjectManager.getInstance().getOpenProjects();
    return projects.length > 0 ? projects[0] : null;
  }

  private void enforceSingleThisWindow(@NotNull ProjectRow changedRow) {
    if (updatingOpenModes || changedRow.openCombo.getSelectedItem() != OpenProjectMode.THIS_WINDOW) {
      return;
    }
    updatingOpenModes = true;
    try {
      for (ProjectRow other : rows) {
        if (other != changedRow && other.openCombo.getSelectedItem() == OpenProjectMode.THIS_WINDOW) {
          other.openCombo.setSelectedItem(OpenProjectMode.NEW_WINDOW);
        }
      }
    } finally {
      updatingOpenModes = false;
    }
  }

  private void checkValidityState() {
    if (wizard == null) {
      return;
    }
    for (ProjectRow row : rows) {
      if (!row.isValid()) {
        wizard.disableNextButton();
        return;
      }
    }
    wizard.enableNextButton();
  }

  @Nullable
  public ReferencePointSelectionResult getReferencePointSelectionResult(
      @NotNull String referencePointName) {
    ProjectRow row = rowsByName.get(referencePointName);
    return row != null ? row.toSelectionResult() : null;
  }

  @NotNull
  public OpenProjectMode getOpenProjectMode(@NotNull String referencePointName) {
    ProjectRow row = rowsByName.get(referencePointName);
    if (row == null) {
      return OpenProjectMode.NONE;
    }
    Object selected = row.openCombo.getSelectedItem();
    return selected instanceof OpenProjectMode ? (OpenProjectMode) selected : OpenProjectMode.NONE;
  }

  @Override
  public boolean isBackButtonEnabled() {
    return false;
  }

  @Override
  public boolean isNextButtonEnabled() {
    return true;
  }

  @Override
  public void setWizard(@NotNull Wizard wizard) {
    super.setWizard(wizard);
    checkValidityState();
  }

  private enum RowMode {
    CREATE_NEW("Create new"),
    USE_EXISTING("Use existing");

    private final String label;

    RowMode(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private final class ProjectRow {
    final String name;
    final @Nullable Project project;
    final JPanel namePanel = new JPanel(new BorderLayout(JBUI.scale(4), 0));
    final ComboBox<RowMode> modeCombo = new ComboBox<>(RowMode.values());
    final TextFieldWithBrowseButton pathField = new TextFieldWithBrowseButton();
    final ComboBox<OpenProjectMode> openCombo = new ComboBox<>(OpenProjectMode.values());

    ProjectRow(
        @NotNull ResourceNegotiationData data,
        @Nullable Project project,
        @Nullable String defaultBaseDir,
        boolean isFirstRow) {
      this.name = data.getReferencePointName();
      this.project = project;

      JBLabel nameLabel = new JBLabel(name);
      nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD));
      namePanel.setOpaque(false);
      namePanel.add(nameLabel, BorderLayout.NORTH);
      ProjectType type = ProjectType.resolve(data);
      if (type != ProjectType.GENERIC) {
        JBLabel typeLabel = new JBLabel(type.getDisplayName());
        typeLabel.setForeground(JBColor.GRAY);
        typeLabel.setFont(
            typeLabel.getFont().deriveFont(Math.max(10f, typeLabel.getFont().getSize2D() - 1f)));
        namePanel.add(typeLabel, BorderLayout.SOUTH);
      }

      pathField.addBrowseFolderListener(
          null,
          FileChooserDescriptorFactory.createSingleFolderDescriptor()
              .withTitle("Select Folder for " + name));
      pathField
          .getTextField()
          .getDocument()
          .addDocumentListener(
              new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                  checkValidityState();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                  checkValidityState();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                  checkValidityState();
                }
              });

      openCombo.setSelectedItem(isFirstRow ? OpenProjectMode.THIS_WINDOW : OpenProjectMode.NONE);
      openCombo.addActionListener(e -> enforceSingleThisWindow(this));
      modeCombo.addActionListener(e -> checkValidityState());

      initDefaultPath(project, defaultBaseDir);
    }

    /**
     * Checks existing folder matches in order: {@code projectBaseDir -> projectBaseDir.getParent()
     * -> defaultBaseDir}, otherwise defaults to {@code CREATE_NEW} under {@code defaultBaseDir}.
     */
    private void initDefaultPath(@Nullable Project openProject, @Nullable String defaultBaseDir) {
      VirtualFile projectBaseDir =
          openProject != null
              ? com.intellij.openapi.project.ProjectUtil.guessProjectDir(openProject)
              : null;
      String effectiveBaseDir =
          defaultBaseDir != null && !defaultBaseDir.isEmpty()
              ? defaultBaseDir
              : (projectBaseDir != null ? projectBaseDir.getPath() : null);

      String resolvedExisting = null;
      if (projectBaseDir != null) {
        resolvedExisting =
            ReferencePointTab.findExistingDirectoryPath(projectBaseDir.getPath(), name);
        if (resolvedExisting == null && projectBaseDir.getParent() != null) {
          resolvedExisting =
              ReferencePointTab.findExistingDirectoryPath(
                  projectBaseDir.getParent().getPath(), name);
        }
      }
      if (resolvedExisting == null && effectiveBaseDir != null) {
        resolvedExisting = ReferencePointTab.findExistingDirectoryPath(effectiveBaseDir, name);
      }

      if (resolvedExisting != null) {
        modeCombo.setSelectedItem(RowMode.USE_EXISTING);
        pathField.setText(resolvedExisting);
      } else {
        modeCombo.setSelectedItem(RowMode.CREATE_NEW);
        if (effectiveBaseDir != null) {
          pathField.setText(effectiveBaseDir);
        }
      }
    }

    void applyBaseDirectory(@NotNull String baseDir) {
      String existing = ReferencePointTab.findExistingDirectoryPath(baseDir, name);
      if (existing != null) {
        modeCombo.setSelectedItem(RowMode.USE_EXISTING);
        pathField.setText(existing);
      } else {
        modeCombo.setSelectedItem(RowMode.CREATE_NEW);
        pathField.setText(baseDir);
      }
    }

    boolean isValid() {
      if (project == null) {
        return false;
      }
      String text = pathField.getText().trim();
      return !text.isEmpty() && new File(text).isDirectory();
    }

    @Nullable
    ReferencePointSelectionResult toSelectionResult() {
      if (project == null) {
        return null;
      }
      String rawPath = pathField.getText().trim();
      VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Paths.get(rawPath));
      if (vf == null || !vf.isDirectory()) {
        return null;
      }
      if (modeCombo.getSelectedItem() == RowMode.USE_EXISTING) {
        return new ReferencePointSelectionResult(
            LocalRepresentationOption.USE_EXISTING_DIRECTORY, project, null, null, vf);
      }
      return new ReferencePointSelectionResult(
          LocalRepresentationOption.CREATE_NEW_DIRECTORY, project, name, vf, null);
    }
  }

  /** Retained for compatibility with {@link ReferencePointTab} constructors used in tests. */
  static class ReferencePointTabStateListener {
    void validityStateChanged() {
      // Single-project tab branch removed; ReferencePointTab kept for unit tests.
    }
  }
}
