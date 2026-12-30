package saros.ui.wizards.pages;

import java.nio.charset.Charset;
import java.text.MessageFormat;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Path;
import org.eclipse.jface.dialogs.IDialogPage;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.dialogs.ContainerSelectionDialog;
import saros.ui.widgets.wizard.ReferencePointOptionComposite.LocalRepresentationOption;
import saros.exception.IllegalInputException;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ResourceConverter;
import saros.negotiation.ResourceNegotiationData;
import saros.negotiation.additional_resource_data.AbstractPossibleRepresentationProvider;
import saros.negotiation.additional_resource_data.ProjectType;
import saros.net.IConnectionManager;
import saros.net.xmpp.JID;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.ui.ImageManager;
import saros.ui.Messages;
import saros.ui.util.SWTUtils;
import saros.ui.util.WizardUtils;
import saros.ui.widgets.wizard.ReferencePointOptionResult;

/**
 * A wizard page that allows to choose how to represent the shared reference points in the local
 * workspace using a unified per-row table for both single and multiple projects.
 */
// TODO add logic to help user differentiate multiple reference points with the same name
public class LocalRepresentationSelectionPage extends WizardPage {
  private final JID peer;

  private final ISarosSession session;

  /**
   * Map containing the mapping from the remote reference point id to the remote reference point
   * name.
   */
  private final Map<String, String> remoteReferencePointIdToNameMapping;

  private final Map<String, List<Pair<String, String>>>
      referencePointIdPossibleRepresentationMapping;

  private final Map<String, ProjectType> referencePointIdProjectTypeMapping;

  private final Map<String, BulkRow> bulkRows = new HashMap<>();

  private static final class BulkRow {
    final String referencePointId;
    final String remoteName;
    final Combo modeCombo;
    final Text targetText;
    final Button browseButton;
    String baseFolder = "";

    BulkRow(
        String referencePointId,
        String remoteName,
        Combo modeCombo,
        Text targetText,
        Button browseButton) {
      this.referencePointId = referencePointId;
      this.remoteName = remoteName;
      this.modeCombo = modeCombo;
      this.targetText = targetText;
      this.browseButton = browseButton;
    }

    LocalRepresentationOption getMode() {
      return modeCombo.getSelectionIndex() == 1
          ? LocalRepresentationOption.EXISTING_DIRECTORY
          : LocalRepresentationOption.NEW_PROJECT;
    }

    void setNewProject(String name) {
      modeCombo.select(0);
      targetText.setText(name != null ? name : remoteName);
      browseButton.setEnabled(false);
    }

    void setExisting(String path) {
      modeCombo.select(1);
      targetText.setText(stripLeadingSeparators(path));
      browseButton.setEnabled(true);
    }

    ReferencePointOptionResult getResult() {
      LocalRepresentationOption mode = getMode();
      String text = targetText.getText().trim();
      if (mode == LocalRepresentationOption.EXISTING_DIRECTORY) {
        return new ReferencePointOptionResult(
            mode, null, null, null, stripLeadingSeparators(text));
      }
      return new ReferencePointOptionResult(mode, text, null, null, null);
    }
  }

  static String stripLeadingSeparators(String path) {
    if (path == null) {
      return "";
    }
    int i = 0;
    while (i < path.length() && (path.charAt(i) == '/' || path.charAt(i) == '\\')) {
      i++;
    }
    return path.substring(i);
  }

  /** Map containing the current error messages for every reference point id. */
  private final Map<String, String> currentErrors;

  /**
   * Map containing the desired path for specific reference point names.
   *
   * <p>This mapping is created by saving which paths specific reference points were mapped to in
   * previous sessions.
   */
  private final Map<String, String> previousReferencePointPathMapping;

  private Preferences preferences;

  private final IConnectionManager connectionManager;

  private final Set<String> unsupportedCharsets;

  public LocalRepresentationSelectionPage(
      ISarosSession session,
      IConnectionManager connectionManager,
      Preferences preferences,
      JID peer,
      List<ResourceNegotiationData> resourceNegotiationData,
      Map<String, String> previousReferencePointPathMapping) {

    super(Messages.LocalRepresentationSelectionPage_page_name);

    this.session = session;
    this.connectionManager = connectionManager;
    this.preferences = preferences;
    this.peer = peer;

    this.previousReferencePointPathMapping =
        previousReferencePointPathMapping != null
            ? previousReferencePointPathMapping
            : Collections.emptyMap();

    this.remoteReferencePointIdToNameMapping = new HashMap<>();
    this.referencePointIdPossibleRepresentationMapping = new HashMap<>();
    this.referencePointIdProjectTypeMapping = new HashMap<>();
    this.currentErrors = new HashMap<>();
    this.unsupportedCharsets = new HashSet<>();

    for (ResourceNegotiationData data : resourceNegotiationData) {
      String referencePointId = data.getReferencePointID();

      remoteReferencePointIdToNameMapping.put(referencePointId, data.getReferencePointName());

      List<Pair<String, String>> possibleRepresentations =
          AbstractPossibleRepresentationProvider.getPossibleRepresentations(data);
      referencePointIdPossibleRepresentationMapping.put(referencePointId, possibleRepresentations);

      referencePointIdProjectTypeMapping.put(referencePointId, ProjectType.resolve(data));

      unsupportedCharsets.addAll(getUnsupportedCharsets(data.getFileList().getEncodings()));
    }

    setPageComplete(false);
    setTitle(
        remoteReferencePointIdToNameMapping.size() > 1
            ? "Select local projects"
            : "Select local project");
  }

  /**
   * Returns the result of the reference point option page for the given ID.
   *
   * @param referencePointId the ID of the reference point
   * @return the result of the reference point option page for the given ID
   */
  public ReferencePointOptionResult getResult(String referencePointId) {
    return bulkRows.get(referencePointId).getResult();
  }

  @Override
  public void performHelp() {
    SWTUtils.openExternalBrowser(Messages.LocalRepresentationSelectionPage_saros_url);
  }

  @Override
  public void createControl(Composite parent) {
    Composite composite =
        new Composite(parent, SWT.NONE) {
          // dirty hack - if someone knows how to do it right with layout please change this
          @Override
          public Point computeSize(int wHint, int hHint, boolean changed) {
            Point result = super.computeSize(wHint, hHint, changed);

            int maxSize = 800; // prevent the TAB folder exploding horizontal

            if (result.x < maxSize) return result;

            result.x = maxSize;

            return result;
          }
        };

    setControl(composite);

    composite.setLayout(new GridLayout());

    if (remoteReferencePointIdToNameMapping.size() > 1) {
      createBulkApplyBar(composite);
    }
    createBulkTable(composite);

    updateConnectionStatus();

    // invokes updatePageComplete for every reference point id
    preselectValues();
  }

  private void createBulkApplyBar(Composite parent) {
    Composite bar = new Composite(parent, SWT.NONE);
    GridLayout layout = new GridLayout(3, false);
    layout.marginWidth = 0;
    layout.marginHeight = 2;
    layout.horizontalSpacing = 8;
    bar.setLayout(layout);
    bar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

    Label label = new Label(bar, SWT.NONE);
    label.setText("Apply to all:");

    Button autoButton = new Button(bar, SWT.PUSH);
    autoButton.setText("Auto (Existing / New Project)");
    autoButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            for (BulkRow row : bulkRows.values()) {
              IProject existing = ResourcesPlugin.getWorkspace().getRoot().getProject(row.remoteName);
              if (existing.exists()) {
                row.setExisting(existing.getName());
              } else {
                row.setNewProject(row.remoteName);
              }
            }
            updatePageComplete(null);
          }
        });

    Button allNewProjectsButton = new Button(bar, SWT.PUSH);
    allNewProjectsButton.setText("All New Projects");
    allNewProjectsButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            for (BulkRow row : bulkRows.values()) {
              row.setNewProject(row.remoteName);
            }
            updatePageComplete(null);
          }
        });
  }

  private void createBulkTable(Composite parent) {
    ScrolledComposite scrolled =
        new ScrolledComposite(parent, SWT.V_SCROLL | SWT.H_SCROLL | SWT.BORDER);
    scrolled.setExpandHorizontal(true);
    scrolled.setExpandVertical(true);
    GridData scrollGd = new GridData(SWT.FILL, SWT.FILL, true, true);
    scrollGd.heightHint = remoteReferencePointIdToNameMapping.size() > 1 ? 280 : 100;
    scrolled.setLayoutData(scrollGd);

    Composite table = new Composite(scrolled, SWT.NONE);
    GridLayout tableLayout = new GridLayout(4, false);
    tableLayout.horizontalSpacing = 8;
    tableLayout.verticalSpacing = 6;
    tableLayout.marginWidth = 8;
    tableLayout.marginHeight = 8;
    table.setLayout(tableLayout);

    // Header row
    Label hProj = new Label(table, SWT.NONE);
    hProj.setText("Project");
    Label hMode = new Label(table, SWT.NONE);
    hMode.setText("Mode");
    Label hPath = new Label(table, SWT.NONE);
    hPath.setText("Target");
    new Label(table, SWT.NONE);

    for (String referencePointID : remoteReferencePointIdToNameMapping.keySet()) {
      String remoteName = remoteReferencePointIdToNameMapping.get(referencePointID);
      ProjectType projectType = referencePointIdProjectTypeMapping.get(referencePointID);
      String displayLabel =
          (projectType != null && projectType != ProjectType.GENERIC)
              ? remoteName + " (" + projectType.getDisplayName() + ")"
              : remoteName;

      Label nameLabel = new Label(table, SWT.NONE);
      nameLabel.setText(displayLabel);
      GridData nameGd = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
      nameGd.widthHint = 170;
      nameLabel.setLayoutData(nameGd);

      Combo modeCombo = new Combo(table, SWT.DROP_DOWN | SWT.READ_ONLY);
      modeCombo.setItems("New project", "Existing");
      modeCombo.select(0);
      modeCombo.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));

      Text targetText = new Text(table, SWT.SINGLE | SWT.BORDER);
      GridData textGd = new GridData(SWT.FILL, SWT.CENTER, true, false);
      textGd.widthHint = 220;
      targetText.setLayoutData(textGd);
      targetText.setText(remoteName);

      Button browseBtn = new Button(table, SWT.PUSH);
      browseBtn.setText("\u2026");
      browseBtn.setToolTipText("Browse workspace container");
      browseBtn.setEnabled(false);

      BulkRow row = new BulkRow(referencePointID, remoteName, modeCombo, targetText, browseBtn);
      bulkRows.put(referencePointID, row);

      modeCombo.addSelectionListener(
          new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
              LocalRepresentationOption mode = row.getMode();
              browseBtn.setEnabled(mode != LocalRepresentationOption.NEW_PROJECT);
              if (mode == LocalRepresentationOption.NEW_PROJECT
                  && targetText.getText().trim().isEmpty()) {
                targetText.setText(remoteName);
              } else if (mode == LocalRepresentationOption.EXISTING_DIRECTORY) {
                String cleaned = stripLeadingSeparators(targetText.getText());
                if (!cleaned.equals(targetText.getText())) {
                  targetText.setText(cleaned);
                }
              }
              updatePageComplete(referencePointID);
            }
          });
      targetText.addModifyListener(e -> updatePageComplete(referencePointID));
      browseBtn.addSelectionListener(
          new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
              ContainerSelectionDialog dialog =
                  new ContainerSelectionDialog(
                      getShell(),
                      null,
                      false,
                      Messages.ReferencePointOptionComposite_select_existing_directory);
              dialog.open();
              Object[] result = dialog.getResult();
              if (result != null && result.length > 0 && result[0] instanceof IPath) {
                targetText.setText(stripLeadingSeparators(((IPath) result[0]).toPortableString()));
              }
            }
          });
    }

    scrolled.setContent(table);
    scrolled.setMinSize(table.computeSize(SWT.DEFAULT, SWT.DEFAULT));
  }

  /**
   * Checks whether the current selection for the given reference point ID is valid.
   *
   * @param referencePointId the ID of the reference point whose input to check
   * @return the error message describing why the input is invalid or <code>null</code> if the input
   *     is valid
   */
  private String isReferencePointRepresentationSelectionValid(String referencePointId) {
    String referencePointName = remoteReferencePointIdToNameMapping.get(referencePointId);

    ReferencePointOptionResult result = getResult(referencePointId);

    IContainer selectedContainer;
    try {
      selectedContainer = result.getSelectedContainerHandle(referencePointName);

    } catch (IllegalInputException e) {
      return e.getMessage();
    }

    IPath selectedPath = selectedContainer.getFullPath();

    // check for clashes in current selection
    for (Entry<String, IPath> entry : getOtherReferencePointPaths(referencePointId).entrySet()) {
      String otherReferencePointName = remoteReferencePointIdToNameMapping.get(entry.getKey());
      IPath otherReferencePointPath = entry.getValue();

      if (selectedPath.equals(otherReferencePointPath)) {
        return MessageFormat.format(
            Messages.LocalRepresentationSelectionPage_error_reference_point_path_clash,
            selectedPath.toOSString(),
            referencePointName,
            otherReferencePointName);

      } else if (otherReferencePointPath.isPrefixOf(selectedPath)) {
        return MessageFormat.format(
            Messages.LocalRepresentationSelectionPage_error_nested_selected_reference_point_paths,
            selectedPath.toOSString(),
            referencePointName,
            otherReferencePointName);
      }
    }

    // check for clashes with already shared reference points
    for (IReferencePoint sharedReferencePoint : session.getReferencePoints()) {
      IContainer referencePointDelegate = ResourceConverter.getDelegate(sharedReferencePoint);
      IPath referencePointPath = referencePointDelegate.getFullPath();

      if (referencePointPath.equals(selectedPath)) {
        return MessageFormat.format(
            Messages.LocalRepresentationSelectionPage_error_existing_reference_point_path_clash,
            selectedPath.toOSString(),
            referencePointName,
            sharedReferencePoint.getName());

      } else if (referencePointPath.isPrefixOf(selectedPath)) {
        return MessageFormat.format(
            Messages.LocalRepresentationSelectionPage_error_child_of_existing_reference_point,
            selectedPath.toOSString(),
            referencePointName,
            sharedReferencePoint.getName());

      } else if (selectedPath.isPrefixOf(referencePointPath)) {
        return MessageFormat.format(
            Messages.LocalRepresentationSelectionPage_error_parent_of_existing_reference_point,
            selectedPath.toOSString(),
            referencePointName,
            sharedReferencePoint.getName());
      }
    }

    return null;
  }

  /**
   * Updates the page completion of the wizard.
   *
   * <p>Updates the validity state of all tabs. Updates the shown error messages, prioritizing
   * errors for the given reference point ID.
   *
   * @param prioritizedReferencePointId the ID of the reference point whose error messages to
   *     prioritize or <code>null</code> if not reference point should be prioritized
   * @see #updateErrorMessage(String)
   */
  private void updatePageComplete(String prioritizedReferencePointId) {
    // also update all others because errors may be no longer valid
    for (String referencePointId : remoteReferencePointIdToNameMapping.keySet()) {
      updateReferencePointSelectionStatus(referencePointId);
    }

    if (!currentErrors.isEmpty()) {
      updateErrorMessage(prioritizedReferencePointId);

      setPageComplete(false);

      return;
    }

    setErrorMessage(null);

    String warningMessage;

    if (!unsupportedCharsets.isEmpty()) {
      warningMessage =
          MessageFormat.format(
              Messages.LocalRepresentationSelectionPage_warning_unsupported_encoding_found,
              StringUtils.join(unsupportedCharsets, ", "));

    } else {
      warningMessage = null;
    }

    setMessage(warningMessage, WARNING);

    setPageComplete(true);
  }

  /**
   * Updates the shown error message.
   *
   * <p>If there are not error messages, nothing is displayed.
   *
   * <p>If there is an error message for the given reference point id, it is displayed. Otherwise,
   * one of the held error messages is displayed. Which error message in particular is displayed is
   * not strictly defined. If the currently displayed error message is still valid, it is kept.
   *
   * @param prioritizedReferencePointId the ID of the reference point whose error messages to
   *     prioritize or <code>null</code> if no reference point should be prioritized
   */
  private void updateErrorMessage(String prioritizedReferencePointId) {
    if (currentErrors.isEmpty()) {
      setErrorMessage(null);

      return;
    }

    String prioritizedErrorMessage =
        prioritizedReferencePointId == null ? null : currentErrors.get(prioritizedReferencePointId);

    if (prioritizedErrorMessage != null) {
      setErrorMessage(prioritizedErrorMessage);

    } else {
      String displayedErrorMessage = getErrorMessage();

      // only set new error message if current message is not valid
      if (displayedErrorMessage == null
          || displayedErrorMessage.isEmpty()
          || !currentErrors.containsValue(displayedErrorMessage)) {

        setErrorMessage(currentErrors.values().iterator().next());
      }
    }
  }

  /**
   * Updates the validity status of the reference point selection tab for the given ID.
   *
   * <p>If the reference point selection tab selection is valid, the error message entry is dropped
   * (if present). Otherwise, the new error message is entered into the list of current errors. Any
   * existing error messages for the tab are overwritten.
   *
   * @param referencePointID the ID of the reference point tab to update
   * @see #isReferencePointRepresentationSelectionValid(String)
   */
  private void updateReferencePointSelectionStatus(String referencePointID) {
    String errorMessage = isReferencePointRepresentationSelectionValid(referencePointID);

    if (errorMessage != null) {
      currentErrors.put(referencePointID, errorMessage);

    } else {
      currentErrors.remove(referencePointID);
    }
  }

  /**
   * Sets preselected values for all contained reference point option composites and then runs the
   * input validation. The preselected values do not have to be valid.
   *
   * <p>Sets the reference point name as the default value for the new project and new directory
   * name.
   *
   * <p>If there is a previous path mapping for the reference point name, the option to use an
   * existing directory using that path is selected. Otherwise, if a proposed resource
   * representations applies to the local workspace, the option to use an existing directory using
   * the proposed resource is selected.
   */
  private void preselectValues() {
    // try to assign local names for the remaining remote reference points
    for (String referencePointId : remoteReferencePointIdToNameMapping.keySet()) {
      String remoteReferencePointName = remoteReferencePointIdToNameMapping.get(referencePointId);
      BulkRow bulkRow = bulkRows.get(referencePointId);
      if (bulkRow == null) {
        continue;
      }

      bulkRow.setNewProject(remoteReferencePointName);

      String previousReferencePointPath =
          previousReferencePointPathMapping.get(remoteReferencePointName);

      /*
       * only use previous mapping if it does not clash with the current mapping
       */
      if (previousReferencePointPath != null) {
        IContainer desiredContainer =
            ReferencePointOptionResult.getContainerForPath(previousReferencePointPath);

        if (desiredContainer != null && desiredContainer.exists()) {
          bulkRow.setExisting(desiredContainer.getFullPath().toPortableString());
        }

      } else {

        boolean matched = false;
        for (Pair<String, String> possibleRepresentation :
            referencePointIdPossibleRepresentationMapping.get(referencePointId)) {

          String projectName = possibleRepresentation.getLeft();
          String projectRelativePath = possibleRepresentation.getRight();

          IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);

          if (!project.exists()) {
            continue;
          }

          if (projectRelativePath.isEmpty()) {
            bulkRow.setExisting(project.getName());
            matched = true;
            break;
          }

          IContainer container = project.getFolder(Path.fromPortableString(projectRelativePath));

          if (container.exists()) {
            bulkRow.setExisting(container.getFullPath().toPortableString());
            matched = true;
            break;
          }
        }

        if (!matched) {
          IProject sameNameProject =
              ResourcesPlugin.getWorkspace().getRoot().getProject(remoteReferencePointName);
          if (sameNameProject.exists()) {
            bulkRow.setExisting(sameNameProject.getName());
          }
        }
      }
    }

    // validate initial input state
    updatePageComplete(null);
  }

  /**
   * Returns the paths currently selected to represent other the shared reference points of the
   * negotiation.
   *
   * @param excludedReferencePointId the ID of the reference point ot exclude from the list
   * @return the paths currently selected to represent other the shared reference points of the
   *     negotiation
   */
  private Map<String, IPath> getOtherReferencePointPaths(String excludedReferencePointId) {
    Map<String, IPath> otherReferencePointPaths = new HashMap<>();

    for (String referencePointId : remoteReferencePointIdToNameMapping.keySet()) {

      if (referencePointId.equals(excludedReferencePointId)) {
        continue;
      }

      ReferencePointOptionResult result = getResult(referencePointId);

      IContainer chosenContainer;
      try {
        chosenContainer =
            result.getSelectedContainerHandle(
                remoteReferencePointIdToNameMapping.get(referencePointId));

      } catch (IllegalInputException e) {
        continue;
      }

      otherReferencePointPaths.put(referencePointId, chosenContainer.getFullPath());
    }

    return otherReferencePointPaths;
  }

  /** get transfer mode and set header information of the wizard. */
  private void updateConnectionStatus() {

    // FIXME we are using Smack for File transfer so we might end up with other transfer modes
    switch (connectionManager.getTransferMode(ISarosSession.SESSION_CONNECTION_ID, peer)) {
      case SOCKS5_MEDIATED:
        if (preferences.isLocalSOCKS5ProxyEnabled())
          setDescription(Messages.LocalRepresentationSelectionPage_description_socks5proxy);
        else setDescription(Messages.LocalRepresentationSelectionPage_description_file_transfer);
        setImageDescriptor(ImageManager.getImageDescriptor("icons/wizban/socks5m.png"));
        break;

      case SOCKS5_DIRECT:
        // all is fine
      case NONE:
        // lost data connection
        break;

      case IBB:
        if (preferences.forceIBBTransport()) {
          setDescription(Messages.LocalRepresentationSelectionPage_direct_filetransfer_deactivated);
        } else {
          setDescription(Messages.LocalRepresentationSelectionPage_direct_filetransfer_nan);
        }

        new FlashTask(
                this,
                1000,
                ImageManager.getImage("icons/wizban/ibb.png"),
                ImageManager.getImage("icons/wizban/ibbFaded.png"))
            .run();

        break;
      default:
        setDescription(Messages.LocalRepresentationSelectionPage_unknown_transport_method);
        break;
    }
  }

  /**
   * Returns all charsets from the given set that are not available on the current JVM.
   *
   * @param charsets the charsets to check
   * @return the charsets not supported by the local JVM
   */
  private Set<String> getUnsupportedCharsets(Set<String> charsets) {
    Set<String> missingCharsets = new HashSet<>();

    for (String charset : charsets) {
      try {
        Charset.forName(charset);
      } catch (Exception e) {
        missingCharsets.add(charset);
      }
    }

    return missingCharsets;
  }

  private static class FlashTask implements Runnable {

    private final ImageDescriptor[] states;
    private final Display display;
    private final Control control;
    private final IDialogPage page;
    private final int delay;

    int state = 0;

    public FlashTask(IDialogPage page, int delay, Image... images) {
      this.page = page;
      this.delay = delay;

      control = page.getControl();
      display = page.getControl().getDisplay();
      states = new ImageDescriptor[images.length];

      for (int i = 0; i < states.length; i++)
        states[i] = ImageDescriptor.createFromImage(images[i]);

      control.addDisposeListener(
          e -> {
            for (Image image : images) {
              if (image != null && !image.isDisposed()) {
                image.dispose();
              }
            }
          });
    }

    @Override
    public void run() {
      if (display.isDisposed() || control.isDisposed()) return;

      state %= states.length;

      page.setImageDescriptor(states[state++]);
      display.timerExec(delay, this);
    }
  }
}
