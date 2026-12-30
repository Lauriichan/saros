package saros.ui.dialogs;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.CellEditor;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ComboBoxCellEditor;
import org.eclipse.jface.viewers.EditingSupport;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import saros.negotiation.presync.FileSyncResolution;
import saros.negotiation.presync.FileSyncStatus;
import saros.negotiation.presync.PreSyncFileEntry;
import saros.ui.dialogs.PreSyncResolutionModel.FilterMode;
import saros.ui.dialogs.PreSyncResolutionModel.Row;
import saros.util.PathUtils;

/**
 * Dialog shown before incoming resource negotiation overwrites local files when Pre-Sync detects
 * conflicts, local-only modifications, or a server timeline change.
 */
public class PreSyncResolutionDialog extends TitleAreaDialog {

  public static final int CHECKOUT_NEW_FOLDER_ID = IDialogConstants.CLIENT_ID + 1;
  private static final int PREVIEW_MAX_BYTES = 32 * 1024;

  private final PreSyncResolutionModel model;
  private final Map<String, Path> localRootByRefPointId;

  private Label summaryLabel;
  private Text searchText;
  private TableViewer tableViewer;
  private Label previewHeaderLabel;
  private Text previewText;
  private Button pushAllButton;

  public PreSyncResolutionDialog(
      Shell parentShell,
      PreSyncResolutionModel model,
      Map<String, Path> localRootByRefPointId) {
    super(parentShell);
    this.model = model;
    this.localRootByRefPointId = localRootByRefPointId;
    setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
    setHelpAvailable(false);
  }

  public PreSyncResolutionModel getModel() {
    return model;
  }

  @Override
  protected Point getInitialSize() {
    return new Point(860, 620);
  }

  @Override
  public void create() {
    super.create();
    setTitle("Pre-Sync Changes Detected");
    setMessage(
        "Review diverging files before synchronizing. Choose PULL, PUSH, MERGE, or EXCLUDE_LOCAL per file.");
  }

  @Override
  protected void configureShell(Shell newShell) {
    super.configureShell(newShell);
    newShell.setText("Pre-Sync Resolution");
  }

  @Override
  protected Control createDialogArea(Composite parent) {
    Composite area = (Composite) super.createDialogArea(parent);

    Composite container = new Composite(area, SWT.NONE);
    GridLayout layout = new GridLayout(1, false);
    layout.marginWidth = 12;
    layout.marginHeight = 8;
    layout.verticalSpacing = 8;
    container.setLayout(layout);
    container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

    summaryLabel = new Label(container, SWT.WRAP);
    summaryLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    if (model.hasTimelineChanged()) {
      Label timelineLabel = new Label(container, SWT.WRAP);
      timelineLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
      timelineLabel.setForeground(getShell().getDisplay().getSystemColor(SWT.COLOR_DARK_YELLOW));
      timelineLabel.setText(
          "Warning: The remote timeline changed (possible rollback or reset). Verify each file before pushing or merging.");
    }

    if (!model.hasWriteAccess()) {
      Label readOnlyLabel = new Label(container, SWT.WRAP);
      readOnlyLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
      readOnlyLabel.setText(
          "Read-only access: PUSH and MERGE are disabled. Local-only or conflicting files can be pulled or excluded locally.");
    }

    createFilterBar(container);
    createTable(container);
    createPreviewPanel(container);

    refreshSummary();
    refreshTable();
    return area;
  }

  private void createFilterBar(Composite parent) {
    Composite bar = new Composite(parent, SWT.NONE);
    GridLayout barLayout = new GridLayout(8, false);
    barLayout.marginWidth = 0;
    barLayout.marginHeight = 0;
    barLayout.horizontalSpacing = 6;
    bar.setLayout(barLayout);
    bar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    searchText = new Text(bar, SWT.SEARCH | SWT.CANCEL | SWT.BORDER);
    searchText.setMessage("Filter by path...");
    GridData searchData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    searchData.widthHint = 200;
    searchText.setLayoutData(searchData);
    searchText.addModifyListener(
        e -> {
          model.setSearchQuery(searchText.getText());
          refreshTable();
        });

    createFilterButton(bar, "All", FilterMode.ALL, true);
    createFilterButton(bar, "Conflicts", FilterMode.CONFLICTS, false);
    createFilterButton(bar, "Local", FilterMode.LOCAL, false);
    createFilterButton(bar, "Remote", FilterMode.REMOTE, false);

    Label spacer = new Label(bar, SWT.NONE);
    spacer.setLayoutData(new GridData(8, SWT.DEFAULT));

    Button acceptRemoteButton = new Button(bar, SWT.PUSH);
    acceptRemoteButton.setText("Accept All Remote");
    acceptRemoteButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            model.acceptAllRemote();
            refreshTable();
            refreshSummary();
          }
        });

    pushAllButton = new Button(bar, SWT.PUSH);
    pushAllButton.setText("Push All to Host");
    pushAllButton.setEnabled(model.hasWriteAccess());
    pushAllButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            model.pushAll();
            refreshTable();
            refreshSummary();
          }
        });
  }

  private void createFilterButton(Composite parent, String text, FilterMode mode, boolean selected) {
    Button button = new Button(parent, SWT.RADIO);
    button.setText(text);
    button.setSelection(selected);
    button.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            if (button.getSelection()) {
              model.setFilterMode(mode);
              refreshTable();
            }
          }
        });
  }

  private void createTable(Composite parent) {
    tableViewer = new TableViewer(parent, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE | SWT.V_SCROLL);
    Table table = tableViewer.getTable();
    table.setHeaderVisible(true);
    table.setLinesVisible(true);
    GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
    gd.heightHint = 250;
    table.setLayoutData(gd);
    tableViewer.setContentProvider(ArrayContentProvider.getInstance());

    TableViewerColumn pathCol = new TableViewerColumn(tableViewer, SWT.LEFT);
    pathCol.getColumn().setText("Path");
    pathCol.getColumn().setWidth(360);
    pathCol.setLabelProvider(
        new ColumnLabelProvider() {
          @Override
          public String getText(Object element) {
            Row row = (Row) element;
            return model.hasMultipleProjects()
                ? row.getReferencePointName() + ": " + row.getRelativePath()
                : row.getRelativePath();
          }
        });

    TableViewerColumn statusCol = new TableViewerColumn(tableViewer, SWT.LEFT);
    statusCol.getColumn().setText("Status");
    statusCol.getColumn().setWidth(180);
    statusCol.setLabelProvider(
        new ColumnLabelProvider() {
          @Override
          public String getText(Object element) {
            Row row = (Row) element;
            return formatStatus(row.getStatus());
          }
        });

    TableViewerColumn actionCol = new TableViewerColumn(tableViewer, SWT.LEFT);
    actionCol.getColumn().setText("Action");
    actionCol.getColumn().setWidth(140);
    actionCol.setLabelProvider(
        new ColumnLabelProvider() {
          @Override
          public String getText(Object element) {
            return ((Row) element).getResolution().name();
          }
        });
    actionCol.setEditingSupport(new ResolutionEditingSupport(tableViewer));

    TableViewerColumn warningCol = new TableViewerColumn(tableViewer, SWT.LEFT);
    warningCol.getColumn().setText("Notes");
    warningCol.getColumn().setWidth(140);
    warningCol.setLabelProvider(
        new ColumnLabelProvider() {
          @Override
          public String getText(Object element) {
            Row row = (Row) element;
            if (row.hasRemoteOpenOverwriteWarning()) {
              return "Open by " + String.join(", ", row.getEntry().getOpenByRemoteUsers());
            }
            return "";
          }

          @Override
          public Color getForeground(Object element) {
            Row row = (Row) element;
            if (row.hasRemoteOpenOverwriteWarning()) {
              return getShell().getDisplay().getSystemColor(SWT.COLOR_DARK_YELLOW);
            }
            return null;
          }
        });

    tableViewer.addSelectionChangedListener(
        event -> {
          IStructuredSelection sel = event.getStructuredSelection();
          Row selected = sel.getFirstElement() instanceof Row ? (Row) sel.getFirstElement() : null;
          updatePreview(selected);
        });
  }

  private void createPreviewPanel(Composite parent) {
    previewHeaderLabel = new Label(parent, SWT.NONE);
    previewHeaderLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    previewHeaderLabel.setText("Local preview: select a file above");

    previewText =
        new Text(parent, SWT.MULTI | SWT.READ_ONLY | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    GridData gd = new GridData(SWT.FILL, SWT.FILL, true, false);
    gd.heightHint = 120;
    previewText.setLayoutData(gd);
  }

  private void updatePreview(Row row) {
    if (previewText == null || previewText.isDisposed()) {
      return;
    }
    if (row == null) {
      previewHeaderLabel.setText("Local preview: select a file above");
      previewText.setText("");
      return;
    }

    PreSyncFileEntry entry = row.getEntry();
    String header =
        "Local preview: "
            + row.getRelativePath()
            + " (local: "
            + PreSyncResolutionModel.formatSize(entry.getLocalSize())
            + ", remote: "
            + PreSyncResolutionModel.formatSize(entry.getRemoteSize())
            + ")";
    previewHeaderLabel.setText(header);

    if (!entry.isLocalExists()) {
      previewText.setText("[deleted locally]");
      return;
    }
    if (entry.isBinary()) {
      previewText.setText("[binary file]");
      return;
    }

    Path root = localRootByRefPointId != null ? localRootByRefPointId.get(row.getReferencePointId()) : null;
    if (root == null) {
      previewText.setText("[preview unavailable]");
      return;
    }
    Path file = root.resolve(PathUtils.fromPortableString(row.getRelativePath()));
    if (!Files.isRegularFile(file)) {
      previewText.setText("[deleted locally]");
      return;
    }
    try (InputStream in = Files.newInputStream(file)) {
      byte[] buf = new byte[PREVIEW_MAX_BYTES + 1];
      int total = 0;
      int read;
      while (total < buf.length && (read = in.read(buf, total, buf.length - total)) != -1) {
        total += read;
      }
      boolean truncated = total > PREVIEW_MAX_BYTES;
      int length = truncated ? PREVIEW_MAX_BYTES : total;
      for (int i = 0; i < length; i++) {
        if (buf[i] == 0) {
          previewText.setText("[binary file]");
          return;
        }
      }
      String text = new String(buf, 0, length, StandardCharsets.UTF_8);
      if (truncated) {
        text += "\n... [truncated at 32 KB]";
      }
      previewText.setText(text);
    } catch (IOException e) {
      previewText.setText("[could not read preview: " + e.getMessage() + "]");
    }
  }

  private void refreshSummary() {
    if (summaryLabel == null || summaryLabel.isDisposed()) {
      return;
    }
    String text =
        String.format(
            "Conflicts: %d    Local changes: %d    Remote changes: %d",
            model.getConflictCount(), model.getLocalCount(), model.getRemoteCount());
    int openWarnings = model.getRemoteOpenPushWarningCount();
    if (openWarnings > 0) {
      text += String.format("    (%d PUSH/MERGE file(s) currently open remotely)", openWarnings);
    }
    summaryLabel.setText(text);
  }

  private void refreshTable() {
    if (tableViewer == null || tableViewer.getTable().isDisposed()) {
      return;
    }
    List<Row> rows = model.getFilteredRows();
    tableViewer.setInput(rows);
    tableViewer.refresh(true);
    if (!rows.isEmpty()) {
      IStructuredSelection sel = tableViewer.getStructuredSelection();
      if (sel.isEmpty()) {
        updatePreview(null);
      }
    } else {
      updatePreview(null);
    }
  }

  private static String formatStatus(FileSyncStatus status) {
    switch (status) {
      case CONFLICT:
        return "Conflict";
      case MODIFIED:
        return "Modified (both differ)";
      case LOCAL_ONLY_CHANGED:
        return "Local change";
      case LOCAL_ONLY:
        return "Local only";
      case REMOTE_ONLY_CHANGED:
        return "Remote change";
      case REMOTE_ONLY:
        return "Remote only";
      case IDENTICAL:
      default:
        return "Identical";
    }
  }

  @Override
  protected void createButtonsForButtonBar(Composite parent) {
    createButton(parent, CHECKOUT_NEW_FOLDER_ID, "Check Out to New Folder", false);
    createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
    createButton(parent, IDialogConstants.OK_ID, "Synchronize", true);
  }

  @Override
  protected void buttonPressed(int buttonId) {
    if (buttonId == CHECKOUT_NEW_FOLDER_ID) {
      setReturnCode(CHECKOUT_NEW_FOLDER_ID);
      close();
      return;
    }
    super.buttonPressed(buttonId);
  }

  private final class ResolutionEditingSupport extends EditingSupport {
    private final Map<Integer, ComboBoxCellEditor> editorsByKey = new java.util.HashMap<>();
    private final Table table;

    ResolutionEditingSupport(TableViewer viewer) {
      super(viewer);
      this.table = viewer.getTable();
    }

    @Override
    protected CellEditor getCellEditor(Object element) {
      Row row = (Row) element;
      FileSyncResolution[] allowed = row.getAllowedResolutions();
      return editorsByKey.computeIfAbsent(
          allowed.length,
          len -> {
            String[] labels = new String[len];
            for (int i = 0; i < len; i++) {
              labels[i] = allowed[i].name();
            }
            return new ComboBoxCellEditor(table, labels, SWT.READ_ONLY);
          });
    }

    @Override
    protected boolean canEdit(Object element) {
      return element instanceof Row;
    }

    @Override
    protected Object getValue(Object element) {
      Row row = (Row) element;
      FileSyncResolution[] allowed = row.getAllowedResolutions();
      for (int i = 0; i < allowed.length; i++) {
        if (allowed[i] == row.getResolution()) {
          return i;
        }
      }
      return 0;
    }

    @Override
    protected void setValue(Object element, Object value) {
      if (!(element instanceof Row) || !(value instanceof Integer)) {
        return;
      }
      Row row = (Row) element;
      FileSyncResolution[] allowed = row.getAllowedResolutions();
      int idx = (Integer) value;
      if (idx < 0 || idx >= allowed.length) {
        return;
      }
      model.setResolution(row.getReferencePointId(), row.getRelativePath(), allowed[idx]);
      tableViewer.update(row, null);
      refreshSummary();
    }
  }
}
