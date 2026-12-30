package saros.ui.dialogs;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import saros.negotiation.presync.PreSyncMergeHelper;
import saros.negotiation.presync.PreSyncMergeHelper.HunkChoice;
import saros.negotiation.presync.PreSyncMergeHelper.MergeHunk;
import saros.negotiation.presync.PreSyncMergeItem;

/**
 * Pure-SWT merge dialog (no {@code org.eclipse.compare} dependency) for files marked {@link
 * saros.negotiation.presync.FileSyncResolution#MERGE} during Pre-Sync.
 */
public class PreSyncMergeDialog extends TitleAreaDialog {

  private final PreSyncMergeItem item;
  private final String localText;
  private final String remoteText;
  private final List<MergeHunk> hunks;
  private final List<HunkChoice> diffChoices = new ArrayList<>();
  private final List<Button[]> hunkButtons = new ArrayList<>();

  private Text mergedTextWidget;
  private String mergedText;

  public PreSyncMergeDialog(Shell parentShell, PreSyncMergeItem item, Charset charset) {
    super(parentShell);
    this.item = item;
    Charset effectiveCharset = charset != null ? charset : StandardCharsets.UTF_8;
    this.localText = item.getLocalText(effectiveCharset);
    this.remoteText = item.getRemoteText(effectiveCharset);
    this.hunks = PreSyncMergeHelper.computeHunks(localText, remoteText);
    for (MergeHunk hunk : hunks) {
      if (hunk.isDiff()) {
        diffChoices.add(HunkChoice.REMOTE);
      }
    }
    this.mergedText = PreSyncMergeHelper.buildMergedText(hunks, diffChoices);
    setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
    setHelpAvailable(false);
  }

  public String getMergedText() {
    return mergedText;
  }

  @Override
  protected Point getInitialSize() {
    return new Point(980, 720);
  }

  @Override
  public void create() {
    super.create();
    String projectName =
        item.getReferencePoint() != null
            ? item.getReferencePoint().getName()
            : item.getReferencePointId();
    setTitle("Merge Changes: " + projectName + "/" + item.getPortablePath());
    setMessage(
        "Pick Local, Remote, or Both for each difference hunk, or edit the merged result directly before syncing.");
  }

  @Override
  protected void configureShell(Shell newShell) {
    super.configureShell(newShell);
    newShell.setText("Saros Pre-Sync Merge");
  }

  @Override
  protected Control createDialogArea(Composite parent) {
    Composite area = (Composite) super.createDialogArea(parent);

    Composite container = new Composite(area, SWT.NONE);
    GridLayout layout = new GridLayout(1, false);
    layout.marginWidth = 10;
    layout.marginHeight = 8;
    layout.verticalSpacing = 6;
    container.setLayout(layout);
    container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

    createBulkChoiceBar(container);

    SashForm verticalSash = new SashForm(container, SWT.VERTICAL);
    verticalSash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

    createHunksPane(verticalSash);
    createSideBySidePreviewPane(verticalSash);
    createMergedEditorPane(verticalSash);

    verticalSash.setWeights(new int[] {36, 32, 32});
    return area;
  }

  private void createBulkChoiceBar(Composite parent) {
    Composite bar = new Composite(parent, SWT.NONE);
    GridLayout barLayout = new GridLayout(4, false);
    barLayout.marginWidth = 0;
    barLayout.marginHeight = 0;
    barLayout.horizontalSpacing = 8;
    bar.setLayout(barLayout);
    bar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label label = new Label(bar, SWT.NONE);
    label.setText(diffChoices.size() + " difference hunk(s):");

    Button allLocal = new Button(bar, SWT.PUSH);
    allLocal.setText("Use All Local");
    allLocal.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            setAllChoices(HunkChoice.LOCAL);
          }
        });

    Button allRemote = new Button(bar, SWT.PUSH);
    allRemote.setText("Use All Remote");
    allRemote.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            setAllChoices(HunkChoice.REMOTE);
          }
        });

    Button allBoth = new Button(bar, SWT.PUSH);
    allBoth.setText("Keep All Both");
    allBoth.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            setAllChoices(HunkChoice.BOTH);
          }
        });
  }

  private void createHunksPane(Composite parent) {
    ScrolledComposite scrolled = new ScrolledComposite(parent, SWT.BORDER | SWT.V_SCROLL);
    scrolled.setExpandHorizontal(true);
    scrolled.setExpandVertical(true);

    Composite list = new Composite(scrolled, SWT.NONE);
    GridLayout layout = new GridLayout(1, false);
    layout.marginWidth = 6;
    layout.marginHeight = 6;
    layout.verticalSpacing = 6;
    list.setLayout(layout);

    int diffIndex = 0;
    for (MergeHunk hunk : hunks) {
      if (!hunk.isDiff()) {
        continue;
      }
      final int idx = diffIndex++;

      Composite card = new Composite(list, SWT.BORDER);
      GridLayout cardLayout = new GridLayout(2, false);
      cardLayout.marginWidth = 6;
      cardLayout.marginHeight = 4;
      cardLayout.horizontalSpacing = 8;
      cardLayout.verticalSpacing = 3;
      card.setLayout(cardLayout);
      card.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

      Label header = new Label(card, SWT.NONE);
      header.setText("Hunk #" + (idx + 1));

      Composite choices = new Composite(card, SWT.NONE);
      GridLayout choiceLayout = new GridLayout(3, false);
      choiceLayout.marginWidth = 0;
      choiceLayout.marginHeight = 0;
      choiceLayout.horizontalSpacing = 8;
      choices.setLayout(choiceLayout);
      choices.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false));

      Button localBtn = createHunkChoiceButton(choices, "Local", idx, HunkChoice.LOCAL);
      Button remoteBtn = createHunkChoiceButton(choices, "Remote", idx, HunkChoice.REMOTE);
      Button bothBtn = createHunkChoiceButton(choices, "Both", idx, HunkChoice.BOTH);
      remoteBtn.setSelection(true);
      hunkButtons.add(new Button[] {localBtn, remoteBtn, bothBtn});

      Label localPreview = new Label(card, SWT.WRAP);
      localPreview.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1));
      localPreview.setText("Local: " + summarizeLines(hunk.getLocalLines()));

      Label remotePreview = new Label(card, SWT.WRAP);
      remotePreview.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1));
      remotePreview.setText("Remote: " + summarizeLines(hunk.getRemoteLines()));
    }

    if (diffIndex == 0) {
      Label empty = new Label(list, SWT.NONE);
      empty.setText("No line differences found.");
    }

    scrolled.setContent(list);
    scrolled.addListener(
        SWT.Resize,
        e -> {
          int w = scrolled.getClientArea().width;
          if (w > 0) {
            scrolled.setMinSize(list.computeSize(w, SWT.DEFAULT, true));
          }
        });
    scrolled.setMinSize(list.computeSize(SWT.DEFAULT, SWT.DEFAULT, true));
  }

  private Button createHunkChoiceButton(
      Composite parent, String label, int diffIndex, HunkChoice choice) {
    Button button = new Button(parent, SWT.RADIO);
    button.setText(label);
    button.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            if (button.getSelection()) {
              diffChoices.set(diffIndex, choice);
              rebuildMergedText();
            }
          }
        });
    return button;
  }

  private void createSideBySidePreviewPane(Composite parent) {
    SashForm horizontalSash = new SashForm(parent, SWT.HORIZONTAL);

    Composite localBox = new Composite(horizontalSash, SWT.NONE);
    localBox.setLayout(new GridLayout(1, false));
    Label localLabel = new Label(localBox, SWT.NONE);
    localLabel.setText("Local (Your Changes)");
    Text localPane =
        new Text(localBox, SWT.MULTI | SWT.READ_ONLY | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    localPane.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    localPane.setText(localText);

    Composite remoteBox = new Composite(horizontalSash, SWT.NONE);
    remoteBox.setLayout(new GridLayout(1, false));
    Label remoteLabel = new Label(remoteBox, SWT.NONE);
    remoteLabel.setText("Remote (Session)");
    Text remotePane =
        new Text(remoteBox, SWT.MULTI | SWT.READ_ONLY | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    remotePane.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    remotePane.setText(remoteText);

    horizontalSash.setWeights(new int[] {50, 50});
  }

  private void createMergedEditorPane(Composite parent) {
    Composite mergedBox = new Composite(parent, SWT.NONE);
    mergedBox.setLayout(new GridLayout(1, false));
    Label mergedLabel = new Label(mergedBox, SWT.NONE);
    mergedLabel.setText("Merged Result (editable)");
    mergedTextWidget =
        new Text(mergedBox, SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
    mergedTextWidget.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    mergedTextWidget.setText(mergedText);
  }

  private void setAllChoices(HunkChoice choice) {
    Collections.fill(diffChoices, choice);
    int idx = choice == HunkChoice.LOCAL ? 0 : choice == HunkChoice.BOTH ? 2 : 1;
    for (Button[] group : hunkButtons) {
      for (int i = 0; i < group.length; i++) {
        if (!group[i].isDisposed()) {
          group[i].setSelection(i == idx);
        }
      }
    }
    rebuildMergedText();
  }

  private void rebuildMergedText() {
    mergedText = PreSyncMergeHelper.buildMergedText(hunks, diffChoices);
    if (mergedTextWidget != null && !mergedTextWidget.isDisposed()) {
      mergedTextWidget.setText(mergedText);
    }
  }

  private static String summarizeLines(List<String> lines) {
    if (lines == null || lines.isEmpty()) {
      return "(empty)";
    }
    String joined = String.join(" | ", lines);
    if (joined.length() > 160) {
      return joined.substring(0, 157) + "...";
    }
    return joined;
  }

  @Override
  protected void createButtonsForButtonBar(Composite parent) {
    createButton(parent, IDialogConstants.CANCEL_ID, "Cancel (Save .backup)", false);
    createButton(parent, IDialogConstants.OK_ID, "Apply & Sync", true);
  }

  @Override
  protected void okPressed() {
    if (mergedTextWidget != null && !mergedTextWidget.isDisposed()) {
      mergedText = mergedTextWidget.getText();
    }
    super.okPressed();
  }
}
