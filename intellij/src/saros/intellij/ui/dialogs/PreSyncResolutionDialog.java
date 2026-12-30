package saros.intellij.ui.dialogs;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.AbstractCellEditor;
import javax.swing.Action;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.ui.dialogs.PreSyncResolutionModel.Row;
import saros.intellij.ui.dialogs.PreSyncResolutionModel.StatusFilter;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.util.PathUtils;

/**
 * Dialog letting users resolve local vs. remote file divergences before incoming Saros file
 * transfers overwrite or delete local files (matching {@code core/SYNC_CONCEPT.md} § 3).
 */
public class PreSyncResolutionDialog extends DialogWrapper {

  public static final int CHECKOUT_NEW_FOLDER_EXIT_CODE = DialogWrapper.NEXT_USER_EXIT_CODE;
  private static final int MAX_PREVIEW_BYTES = 32 * 1024;

  private static final Color CONFLICT_COLOR =
      new JBColor(new Color(0xC6, 0x28, 0x28), new Color(0xEF, 0x53, 0x50));
  private static final Color LOCAL_COLOR =
      new JBColor(new Color(0x15, 0x65, 0xC0), new Color(0x64, 0xB5, 0xF6));
  private static final Color REMOTE_COLOR =
      new JBColor(new Color(0x2E, 0x7D, 0x32), new Color(0x81, 0xC7, 0x84));
  private static final Color WARN_COLOR =
      new JBColor(new Color(0xB2, 0x6A, 0x00), new Color(0xFF, 0xB7, 0x4D));

  private final PreSyncResolutionModel model;
  private final ResolutionTableModel tableModel;
  private final JBTable table;
  private final JTextArea previewArea = new JTextArea();
  private final JBLabel previewHeader = new JBLabel("Select a file to preview local content.");
  private final JBLabel remoteOpenWarn =
      new JBLabel(
          "Warning: one or more files selected for PUSH / MERGE are currently open by remote participants.",
          AllIcons.General.Warning,
          JBLabel.LEFT);

  public PreSyncResolutionDialog(
      @Nullable Project project,
      @Nullable Component parent,
      @NotNull PreSyncResolutionModel model) {
    super(project, parent, false, IdeModalityType.IDE);
    this.model = model;
    this.tableModel = new ResolutionTableModel(model);
    this.table = new JBTable(tableModel);

    setTitle("Pre-Sync Divergence Resolution");
    setOKButtonText("Synchronize");
    setCancelButtonText("Cancel");
    init();
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
    root.setPreferredSize(new Dimension(JBUI.scale(780), JBUI.scale(520)));

    JPanel headerPanel = new JPanel();
    headerPanel.setLayout(new BoxLayout(headerPanel, BoxLayout.Y_AXIS));

    StringBuilder summary = new StringBuilder();
    summary
        .append("Conflicts: ")
        .append(model.getConflictCount())
        .append("  ·  Local: ")
        .append(model.getLocalCount())
        .append("  ·  Remote: ")
        .append(model.getRemoteCount());
    Long serverChanges = model.getMaxServerChangesSince();
    if (serverChanges != null) {
      summary.append("  ·  ").append(serverChanges).append(" server changes since last sync");
    }
    JBLabel summaryLabel = new JBLabel(summary.toString());
    summaryLabel.setFont(summaryLabel.getFont().deriveFont(Font.BOLD));
    summaryLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
    headerPanel.add(summaryLabel);

    if (model.hasTimelineChanged()) {
      JBLabel timelineWarn =
          new JBLabel(
              "Server rollback detected (timeline changed). Please review all files carefully.",
              AllIcons.General.Warning,
              JBLabel.LEFT);
      timelineWarn.setForeground(WARN_COLOR);
      timelineWarn.setBorder(JBUI.Borders.emptyTop(4));
      timelineWarn.setAlignmentX(Component.LEFT_ALIGNMENT);
      headerPanel.add(timelineWarn);
    }

    if (!model.hasWriteAccess()) {
      JBLabel readOnlyNote =
          new JBLabel(
              "Read-only access: local changes cannot be uploaded. Choose Pull, Exclude locally, Check Out to New Folder, or Cancel.",
              AllIcons.General.Information,
              JBLabel.LEFT);
      readOnlyNote.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
      readOnlyNote.setBorder(JBUI.Borders.emptyTop(4));
      readOnlyNote.setAlignmentX(Component.LEFT_ALIGNMENT);
      headerPanel.add(readOnlyNote);
    }

    remoteOpenWarn.setForeground(WARN_COLOR);
    remoteOpenWarn.setBorder(JBUI.Borders.emptyTop(4));
    remoteOpenWarn.setAlignmentX(Component.LEFT_ALIGNMENT);
    remoteOpenWarn.setVisible(model.hasRemoteOpenOverwriteWarning());
    headerPanel.add(remoteOpenWarn);

    JPanel filterBar = new JPanel(new BorderLayout(JBUI.scale(8), 0));
    filterBar.setBorder(JBUI.Borders.emptyTop(6));
    SearchTextField searchField = new SearchTextField(false);
    searchField.getTextEditor().getEmptyText().setText("Filter by path...");
    searchField.addDocumentListener(
        new DocumentAdapter() {
          @Override
          protected void textChanged(@NotNull DocumentEvent e) {
            model.setSearchQuery(searchField.getText());
            tableModel.refresh();
          }
        });
    filterBar.add(searchField, BorderLayout.CENTER);

    JPanel chips = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0));
    ButtonGroup group = new ButtonGroup();
    addFilterButton(chips, group, "All", StatusFilter.ALL, true);
    addFilterButton(chips, group, "Conflicts", StatusFilter.CONFLICTS, false);
    addFilterButton(chips, group, "Local", StatusFilter.LOCAL, false);
    addFilterButton(chips, group, "Remote", StatusFilter.REMOTE, false);
    filterBar.add(chips, BorderLayout.EAST);
    filterBar.setAlignmentX(Component.LEFT_ALIGNMENT);
    headerPanel.add(filterBar);

    root.add(headerPanel, BorderLayout.NORTH);

    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setRowHeight(JBUI.scale(24));
    table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(330));
    table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(130));
    table.getColumnModel().getColumn(2).setPreferredWidth(JBUI.scale(140));
    table.getColumnModel().getColumn(3).setPreferredWidth(JBUI.scale(160));

    table
        .getColumnModel()
        .getColumn(1)
        .setCellRenderer(
            new DefaultTableCellRenderer() {
              @Override
              public Component getTableCellRendererComponent(
                  JTable t,
                  Object value,
                  boolean isSelected,
                  boolean hasFocus,
                  int row,
                  int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                Row r = tableModel.getRowAt(row);
                if (r != null && !isSelected) {
                  setForeground(statusColor(r.getEntry().getStatus()));
                }
                return this;
              }
            });

    table.getColumnModel().getColumn(2).setCellEditor(new ResolutionCellEditor(tableModel));
    tableModel.addTableModelListener(
        e -> remoteOpenWarn.setVisible(model.hasRemoteOpenOverwriteWarning()));

    table
        .getColumnModel()
        .getColumn(3)
        .setCellRenderer(
            new DefaultTableCellRenderer() {
              @Override
              public Component getTableCellRendererComponent(
                  JTable t,
                  Object value,
                  boolean isSelected,
                  boolean hasFocus,
                  int row,
                  int column) {
                super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
                if (!isSelected) {
                  setForeground(WARN_COLOR);
                }
                return this;
              }
            });

    table
        .getSelectionModel()
        .addListSelectionListener(
            e -> {
              if (!e.getValueIsAdjusting()) {
                updatePreview();
              }
            });

    previewArea.setEditable(false);
    previewArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, previewArea.getFont().getSize()));
    previewArea.setBackground(UIUtil.getTextFieldBackground());
    previewArea.setBorder(JBUI.Borders.empty(4, 6));

    previewHeader.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
    previewHeader.setBorder(JBUI.Borders.emptyBottom(4));

    JPanel previewPanel = new JPanel(new BorderLayout());
    previewPanel.add(previewHeader, BorderLayout.NORTH);
    previewPanel.add(new JBScrollPane(previewArea), BorderLayout.CENTER);

    JBSplitter splitter = new JBSplitter(true, 0.65f);
    splitter.setFirstComponent(new JBScrollPane(table));
    splitter.setSecondComponent(previewPanel);
    root.add(splitter, BorderLayout.CENTER);

    if (tableModel.getRowCount() > 0) {
      table.setRowSelectionInterval(0, 0);
    }
    updatePreview();

    return root;
  }

  @Override
  protected @Nullable JPanel createSouthAdditionalPanel() {
    JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));

    JButton acceptAllBtn = new JButton("Accept All Remote");
    acceptAllBtn.addActionListener(
        e -> {
          model.acceptAllRemote();
          tableModel.fireTableDataChanged();
        });
    panel.add(acceptAllBtn);

    JButton pushAllBtn = new JButton("Push All to Host");
    pushAllBtn.setEnabled(model.hasWriteAccess());
    pushAllBtn.addActionListener(
        e -> {
          model.pushAll();
          tableModel.fireTableDataChanged();
        });
    panel.add(pushAllBtn);

    JButton checkoutNewBtn = new JButton("Check Out to New Folder");
    checkoutNewBtn.addActionListener(e -> close(CHECKOUT_NEW_FOLDER_EXIT_CODE));
    panel.add(checkoutNewBtn);

    return panel;
  }

  @Override
  protected Action @NotNull [] createActions() {
    return new Action[] {getOKAction(), getCancelAction()};
  }

  private void addFilterButton(
      @NotNull JPanel parent,
      @NotNull ButtonGroup group,
      @NotNull String label,
      @NotNull StatusFilter filter,
      boolean selected) {
    JToggleButton btn = new JToggleButton(label, selected);
    btn.setFocusable(false);
    btn.addActionListener(
        e -> {
          model.setStatusFilter(filter);
          tableModel.refresh();
          if (tableModel.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
          } else {
            updatePreview();
          }
        });
    group.add(btn);
    parent.add(btn);
  }

  private void updatePreview() {
    int selected = table.getSelectedRow();
    Row row = tableModel.getRowAt(selected);
    if (row == null) {
      previewHeader.setText("Select a file to preview local content.");
      previewArea.setText("");
      return;
    }

    PreSyncFileEntry entry = row.getEntry();
    previewHeader.setText(
        entry.getRelativePath()
            + "  (local: "
            + (entry.isLocalExists() ? entry.getLocalSize() + " B" : "absent")
            + "  ·  remote: "
            + (entry.isRemoteExists() ? entry.getRemoteSize() + " B" : "absent")
            + ")");

    if (!entry.isLocalExists()) {
      previewArea.setText("[deleted locally]");
      return;
    }
    if (entry.isBinary()) {
      previewArea.setText("[binary file]");
      return;
    }

    Path root = row.getLocalRootPath();
    if (root == null) {
      previewArea.setText("[preview unavailable]");
      return;
    }

    Path file = root.resolve(PathUtils.fromPortableString(entry.getRelativePath())).normalize();
    if (!file.startsWith(root) || !Files.isRegularFile(file)) {
      previewArea.setText("[deleted locally]");
      return;
    }

    try (InputStream in = Files.newInputStream(file)) {
      byte[] buf = new byte[MAX_PREVIEW_BYTES];
      int total = 0;
      int read;
      while (total < buf.length && (read = in.read(buf, total, buf.length - total)) != -1) {
        total += read;
      }
      boolean truncated = in.read() != -1;
      String text = new String(buf, 0, total, StandardCharsets.UTF_8);
      if (truncated) {
        text += "\n\n... [truncated at 32 KB]";
      }
      previewArea.setText(text);
      previewArea.setCaretPosition(0);
    } catch (IOException e) {
      previewArea.setText("[could not read file: " + e.getMessage() + "]");
    }
  }

  private static Color statusColor(@NotNull FileSyncStatus status) {
    switch (status) {
      case CONFLICT:
      case MODIFIED:
        return CONFLICT_COLOR;
      case LOCAL_ONLY_CHANGED:
      case LOCAL_ONLY:
        return LOCAL_COLOR;
      case REMOTE_ONLY_CHANGED:
      case REMOTE_ONLY:
        return REMOTE_COLOR;
      default:
        return UIUtil.getLabelForeground();
    }
  }

  private static final class ResolutionCellEditor extends AbstractCellEditor
      implements TableCellEditor {
    private final ResolutionTableModel tableModel;
    private ComboBox<FileSyncResolution> currentCombo;

    ResolutionCellEditor(@NotNull ResolutionTableModel tableModel) {
      this.tableModel = tableModel;
    }

    @Override
    public Component getTableCellEditorComponent(
        JTable table, Object value, boolean isSelected, int row, int column) {
      Row r = tableModel.getRowAt(row);
      FileSyncResolution[] choices =
          r != null
              ? r.getAllowedResolutions()
              : new FileSyncResolution[] {
                FileSyncResolution.PULL, FileSyncResolution.EXCLUDE_LOCAL
              };
      currentCombo = new ComboBox<>(choices);
      if (value instanceof FileSyncResolution) {
        currentCombo.setSelectedItem(value);
      }
      currentCombo.addActionListener(e -> stopCellEditing());
      return currentCombo;
    }

    @Override
    public Object getCellEditorValue() {
      return currentCombo != null ? currentCombo.getSelectedItem() : FileSyncResolution.PULL;
    }
  }

  private static final class ResolutionTableModel extends AbstractTableModel {
    private static final String[] COLUMNS = {"Path", "Status", "Action", "Notice"};

    private final PreSyncResolutionModel model;
    private List<Row> visibleRows;

    ResolutionTableModel(@NotNull PreSyncResolutionModel model) {
      this.model = model;
      this.visibleRows = model.getVisibleRows();
    }

    void refresh() {
      this.visibleRows = model.getVisibleRows();
      fireTableDataChanged();
    }

    @Nullable
    Row getRowAt(int index) {
      return (index >= 0 && index < visibleRows.size()) ? visibleRows.get(index) : null;
    }

    @Override
    public int getRowCount() {
      return visibleRows.size();
    }

    @Override
    public int getColumnCount() {
      return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
      return COLUMNS[column];
    }

    @Override
    public boolean isCellEditable(int rowIndex, int columnIndex) {
      return columnIndex == 2;
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
      Row row = visibleRows.get(rowIndex);
      switch (columnIndex) {
        case 0:
          return model.isMultiProject()
              ? row.getReferencePointName() + ": " + row.getEntry().getRelativePath()
              : row.getEntry().getRelativePath();
        case 1:
          return PreSyncResolutionModel.formatStatusLabel(row.getEntry().getStatus());
        case 2:
          return row.getResolution();
        case 3:
          return model.getWarningText(row);
        default:
          return "";
      }
    }

    @Override
    public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
      if (columnIndex == 2 && aValue instanceof FileSyncResolution) {
        Row row = visibleRows.get(rowIndex);
        model.setResolution(row, (FileSyncResolution) aValue);
        fireTableRowsUpdated(rowIndex, rowIndex);
      }
    }
  }
}
