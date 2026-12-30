package saros.ui.preference_pages;

import java.io.IOException;
import java.text.MessageFormat;
import org.apache.log4j.Logger;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.MessageDialogWithToggle;
import org.eclipse.jface.preference.IPersistentPreferenceStore;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.events.MouseAdapter;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Scale;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import saros.Saros;
import saros.SarosPluginContext;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.annotations.Component;
import saros.communication.InfoManager;
import saros.editor.AlwaysUseSarosSelectionColorManager;
import saros.editor.annotations.SarosAnnotation;
import saros.preferences.EclipsePreferenceConstants;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;
import saros.session.internal.SarosSession;
import saros.ui.Messages;
import saros.ui.sounds.SoundPlayer;
import saros.ui.sounds.Sounds;
import saros.ui.util.WizardUtils;
import saros.ui.wizards.ColorChooserWizard;

/**
 * Unified Saros preferences page containing all active, non-obsolete Eclipse settings organized
 * under borderless titled-separator headers.
 */
@Component(module = "prefs")
public final class GeneralPreferencePage extends PreferencePage
    implements IWorkbenchPreferencePage {

  private static final Logger log = Logger.getLogger(GeneralPreferencePage.class);
  private static final int DEFAULT_COLOR_ID = -1;
  private static final int DEFAULT_HIGHLIGHT_TINT = 60;
  private static final int MIN_HIGHLIGHT_TINT = 10;
  private static final int MAX_HIGHLIGHT_TINT = 100;

  @Inject private Saros saros;

  @Inject private IPreferenceStore preferenceStore;

  @Inject private Preferences preferences;

  @Inject private InfoManager infoManager;

  @Inject private ISarosSessionManager sessionManager;

  @Inject private XMPPAccountStore accountStore;

  private Font boldFont;
  private Font italicFont;
  private boolean debugMode;

  // Accounts
  private Table accountTable;
  private Button addAccountButton;
  private Button editAccountButton;
  private Button setDefaultAccountButton;
  private Button deleteAccountButton;

  // Connection & Network
  private Button autoConnectButton;
  private Button forceIbbButton;

  // Session Behavior
  private Button autoStopAlwaysButton;
  private Button autoStopNeverButton;
  private Button autoStopPromptButton;
  private Button instantSessionStartButton;

  // Appearance & Editor
  private Text localNicknameText;
  private Canvas userColorSwatch;
  private Label userColorHexLabel;
  private Scale highlightTintScale;
  private Label highlightTintValueLabel;
  private Button alwaysUseSarosColorForSelections;
  private Button localSelectionOverrideSyntax;
  private Button showContributionAnnotationsButton;
  private Button showSelectionFillUpAnnotationsButton;

  private String selectedHex = "";
  private int chosenFavoriteColorID = DEFAULT_COLOR_ID;
  private boolean colorResetRequested;

  // Notifications & Sounds
  private Button showBalloonNotificationsButton;
  private Button playSoundsButton;
  private SoundEventRow soundMessageSentRow;
  private SoundEventRow soundMessageReceivedRow;
  private SoundEventRow soundContactOnlineRow;
  private SoundEventRow soundContactOfflineRow;

  private static final class SoundEventRow {
    final String enabledPrefKey;
    final String filePrefKey;
    final String builtInSound;
    final Button checkbox;
    final Text pathText;
    final Button browseButton;
    final Button testButton;
    final Button resetButton;

    SoundEventRow(
        String enabledPrefKey,
        String filePrefKey,
        String builtInSound,
        Button checkbox,
        Text pathText,
        Button browseButton,
        Button testButton,
        Button resetButton) {
      this.enabledPrefKey = enabledPrefKey;
      this.filePrefKey = filePrefKey;
      this.builtInSound = builtInSound;
      this.checkbox = checkbox;
      this.pathText = pathText;
      this.browseButton = browseButton;
      this.testButton = testButton;
      this.resetButton = resetButton;
    }

    void updateEnablement(boolean masterEnabled) {
      checkbox.setEnabled(masterEnabled);
      boolean rowEnabled = masterEnabled && checkbox.getSelection();
      pathText.setEnabled(rowEnabled);
      browseButton.setEnabled(rowEnabled);
      testButton.setEnabled(rowEnabled);
      resetButton.setEnabled(rowEnabled);
    }

    void load(IPreferenceStore store) {
      checkbox.setSelection(store.getBoolean(enabledPrefKey));
      String file = store.getString(filePrefKey);
      pathText.setText(file != null ? file : "");
    }

    void save(IPreferenceStore store) {
      store.setValue(enabledPrefKey, checkbox.getSelection());
      store.setValue(filePrefKey, pathText.getText().trim());
    }

    void loadDefaults(IPreferenceStore store) {
      checkbox.setSelection(store.getDefaultBoolean(enabledPrefKey));
      String file = store.getDefaultString(filePrefKey);
      pathText.setText(file != null ? file : "");
    }
  }

  // Advanced (assert/debug mode only)
  private Button smackDebugModeButton;

  public GeneralPreferencePage() {
    SarosPluginContext.initComponent(this);
    setPreferenceStore(preferenceStore != null ? preferenceStore : saros.getPreferenceStore());
  }

  @Override
  public void init(IWorkbench workbench) {
    // Nothing to initialize
  }

  @Override
  protected Control createContents(Composite parent) {
    boolean assertionsEnabled = false;
    assert (assertionsEnabled = true) == true;
    debugMode = assertionsEnabled;

    ScrolledComposite scrolled = new ScrolledComposite(parent, SWT.V_SCROLL);
    scrolled.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    scrolled.setExpandHorizontal(true);
    scrolled.setExpandVertical(true);
    if (scrolled.getVerticalBar() != null) {
      scrolled.getVerticalBar().setIncrement(16);
      scrolled.getVerticalBar().setPageIncrement(120);
    }

    Composite container = new Composite(scrolled, SWT.NONE);
    GridLayout layout = new GridLayout(1, false);
    layout.marginWidth = 0;
    layout.marginHeight = 0;
    layout.marginRight = 8;
    layout.verticalSpacing = 8;
    container.setLayout(layout);

    container.addDisposeListener(e -> disposeFonts());

    createAccountsSection(container);
    createConnectionSection(container);
    createSessionBehaviorSection(container);
    createAppearanceSection(container);
    createNotificationsSection(container);
    if (debugMode) {
      createAdvancedSection(container);
    }

    scrolled.setContent(container);
    scrolled.addListener(
        SWT.Resize,
        e -> {
          int width = scrolled.getClientArea().width;
          if (width > 0) {
            Point size = container.computeSize(width, SWT.DEFAULT, true);
            scrolled.setMinSize(width, size.y);
          }
        });
    scrolled.setMinSize(container.computeSize(SWT.DEFAULT, SWT.DEFAULT, true));

    loadFromPreferences();
    return scrolled;
  }

  private Composite createSectionHeader(Composite parent, String title, boolean first) {
    Composite header = new Composite(parent, SWT.NONE);
    GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
    gd.verticalIndent = first ? 0 : 10;
    header.setLayoutData(gd);
    GridLayout layout = new GridLayout(2, false);
    layout.marginWidth = 0;
    layout.marginHeight = 0;
    layout.horizontalSpacing = 8;
    header.setLayout(layout);

    Label titleLabel = new Label(header, SWT.NONE);
    titleLabel.setText(title);
    titleLabel.setFont(getBoldFont(titleLabel));

    Label separator = new Label(header, SWT.SEPARATOR | SWT.HORIZONTAL);
    separator.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    return header;
  }

  private Composite createSectionBody(Composite parent, int columns) {
    Composite body = new Composite(parent, SWT.NONE);
    GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
    gd.horizontalIndent = 10;
    body.setLayoutData(gd);
    GridLayout layout = new GridLayout(columns, false);
    layout.marginWidth = 0;
    layout.marginHeight = 2;
    layout.verticalSpacing = 6;
    layout.horizontalSpacing = 8;
    body.setLayout(layout);
    return body;
  }

  private void createAccountsSection(Composite parent) {
    createSectionHeader(parent, "Accounts", true);

    Composite body = createSectionBody(parent, 2);

    accountTable =
        new Table(body, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE | SWT.V_SCROLL | SWT.H_SCROLL);
    accountTable.setHeaderVisible(true);
    accountTable.setLinesVisible(false);
    GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true);
    tableData.heightHint = 108;
    tableData.widthHint = 320;
    accountTable.setLayoutData(tableData);

    TableColumn accountColumn = new TableColumn(accountTable, SWT.LEFT);
    accountColumn.setText("Account");
    accountColumn.setWidth(250);

    TableColumn statusColumn = new TableColumn(accountTable, SWT.LEFT);
    statusColumn.setText("Status");
    statusColumn.setWidth(80);

    accountTable.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            updateAccountButtons();
          }
        });
    accountTable.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseDoubleClick(MouseEvent e) {
            editSelectedAccount();
          }
        });

    Composite buttons = new Composite(body, SWT.NONE);
    GridLayout btnLayout = new GridLayout(1, true);
    btnLayout.marginWidth = 0;
    btnLayout.marginHeight = 0;
    btnLayout.verticalSpacing = 5;
    buttons.setLayout(btnLayout);
    buttons.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));

    addAccountButton = createActionButton(buttons, "Add\u2026");
    addAccountButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            WizardUtils.openAddXMPPAccountWizard();
            refreshAccountsTable(getSelectedAccount());
          }
        });

    editAccountButton = createActionButton(buttons, "Edit\u2026");
    editAccountButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            editSelectedAccount();
          }
        });

    setDefaultAccountButton = createActionButton(buttons, "Set Default");
    setDefaultAccountButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            XMPPAccount selected = getSelectedAccount();
            if (selected == null) {
              return;
            }
            accountStore.setDefaultAccount(selected);
            refreshAccountsTable(selected);
          }
        });

    deleteAccountButton = createActionButton(buttons, "Delete");
    deleteAccountButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            XMPPAccount selected = getSelectedAccount();
            if (selected == null) {
              return;
            }
            if (MessageDialog.openQuestion(
                getShell(),
                Messages.GeneralPreferencePage_REMOVE_ACCOUNT_DIALOG_TITLE,
                MessageFormat.format(
                    Messages.GeneralPreferencePage_REMOVE_ACCOUNT_DIALOG_MESSAGE,
                    formatAccountJid(selected)))) {
              accountStore.deleteAccount(selected);
              refreshAccountsTable(null);
            }
          }
        });

    Label sharedNote = new Label(body, SWT.WRAP);
    GridData noteData = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
    sharedNote.setLayoutData(noteData);
    sharedNote.setFont(getItalicFont(sharedNote));
    sharedNote.setText(
        "Accounts are shared across IDEs (~/.saros/config.dat). The default account is stored per IDE.");

    refreshAccountsTable(null);
  }

  private Button createActionButton(Composite parent, String text) {
    Button button = new Button(parent, SWT.PUSH);
    button.setText(text);
    GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
    gd.widthHint = 100;
    button.setLayoutData(gd);
    return button;
  }

  private void editSelectedAccount() {
    XMPPAccount selected = getSelectedAccount();
    if (selected == null) {
      return;
    }
    if (WizardUtils.openEditXMPPAccountWizard(selected) != null) {
      refreshAccountsTable(selected);
    }
  }

  private XMPPAccount getSelectedAccount() {
    if (accountTable == null || accountTable.isDisposed()) {
      return null;
    }
    int idx = accountTable.getSelectionIndex();
    if (idx < 0 || idx >= accountTable.getItemCount()) {
      return null;
    }
    Object data = accountTable.getItem(idx).getData();
    return data instanceof XMPPAccount ? (XMPPAccount) data : null;
  }

  private void refreshAccountsTable(XMPPAccount toSelect) {
    if (accountTable == null || accountTable.isDisposed() || accountStore == null) {
      return;
    }
    XMPPAccount defaultAccount = accountStore.getDefaultAccount();
    accountTable.removeAll();
    int selectIdx = -1;
    int idx = 0;
    for (XMPPAccount account : accountStore.getAllAccounts()) {
      TableItem item = new TableItem(accountTable, SWT.NONE);
      item.setText(0, formatAccountJid(account));
      item.setText(1, account.equals(defaultAccount) ? "Default" : "");
      item.setData(account);
      if (toSelect != null && account.equals(toSelect)) {
        selectIdx = idx;
      }
      idx++;
    }
    if (selectIdx >= 0) {
      accountTable.select(selectIdx);
    }
    updateAccountButtons();
  }

  private void updateAccountButtons() {
    XMPPAccount selected = getSelectedAccount();
    boolean hasSelection = selected != null;
    XMPPAccount defaultAccount = accountStore != null ? accountStore.getDefaultAccount() : null;
    editAccountButton.setEnabled(hasSelection);
    deleteAccountButton.setEnabled(hasSelection);
    setDefaultAccountButton.setEnabled(hasSelection && !selected.equals(defaultAccount));
  }

  private static String formatAccountJid(XMPPAccount account) {
    return account.getUsername() + "@" + account.getDomain();
  }

  private void createConnectionSection(Composite parent) {
    createSectionHeader(parent, "Connection & Network", false);

    Composite body = createSectionBody(parent, 1);

    autoConnectButton = new Button(body, SWT.CHECK);
    autoConnectButton.setText("Auto-connect on startup");
    autoConnectButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    forceIbbButton = new Button(body, SWT.CHECK);
    forceIbbButton.setText("Force XMPP In-Band Bytestreams (IBB)");
    forceIbbButton.setToolTipText(
        "Saros routes session traffic via the XMPP server's SOCKS5 proxy when available, falling back to XMPP IBB otherwise.");
    forceIbbButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
  }

  private void createSessionBehaviorSection(Composite parent) {
    createSectionHeader(parent, "Session Behavior", false);

    Composite body = createSectionBody(parent, 2);

    Label autoStopLabel = new Label(body, SWT.NONE);
    autoStopLabel.setText("Automatically stop empty session:");

    Composite radios = new Composite(body, SWT.NONE);
    GridLayout radioLayout = new GridLayout(3, false);
    radioLayout.marginWidth = 0;
    radioLayout.marginHeight = 0;
    radioLayout.horizontalSpacing = 12;
    radios.setLayout(radioLayout);
    radios.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    autoStopAlwaysButton = new Button(radios, SWT.RADIO);
    autoStopAlwaysButton.setText("Always");

    autoStopNeverButton = new Button(radios, SWT.RADIO);
    autoStopNeverButton.setText("Never");

    autoStopPromptButton = new Button(radios, SWT.RADIO);
    autoStopPromptButton.setText("Prompt");

    instantSessionStartButton = new Button(body, SWT.CHECK);
    instantSessionStartButton.setText("Prefer instant session start");
    instantSessionStartButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
  }

  private void createAppearanceSection(Composite parent) {
    createSectionHeader(parent, "Appearance & Editor", false);

    Composite body = createSectionBody(parent, 2);

    Label nicknameLabel = new Label(body, SWT.NONE);
    nicknameLabel.setText("Local nickname:");

    localNicknameText = new Text(body, SWT.SINGLE | SWT.BORDER);
    GridData nicknameData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    nicknameData.widthHint = 200;
    localNicknameText.setLayoutData(nicknameData);
    localNicknameText.setMessage("Me");

    Label colorLabel = new Label(body, SWT.NONE);
    colorLabel.setText("User color:");

    Composite colorRow = new Composite(body, SWT.NONE);
    GridLayout colorRowLayout = new GridLayout(4, false);
    colorRowLayout.marginWidth = 0;
    colorRowLayout.marginHeight = 0;
    colorRowLayout.horizontalSpacing = 8;
    colorRow.setLayout(colorRowLayout);
    colorRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    userColorSwatch = new Canvas(colorRow, SWT.NONE);
    GridData swatchData = new GridData(28, 18);
    userColorSwatch.setLayoutData(swatchData);
    userColorSwatch.addPaintListener(
        e -> {
          Display display = userColorSwatch.getDisplay();
          RGB rgb = resolvePreviewRgb();
          Color fill = new Color(display, rgb);
          try {
            int w = userColorSwatch.getSize().x;
            int h = userColorSwatch.getSize().y;
            e.gc.setBackground(fill);
            e.gc.fillRectangle(0, 0, w, h);
            e.gc.setForeground(display.getSystemColor(SWT.COLOR_WIDGET_BORDER));
            e.gc.drawRectangle(0, 0, w - 1, h - 1);
          } finally {
            fill.dispose();
          }
        });

    userColorHexLabel = new Label(colorRow, SWT.NONE);
    GridData hexData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    hexData.widthHint = 128;
    userColorHexLabel.setLayoutData(hexData);

    Button changeColorButton = new Button(colorRow, SWT.PUSH);
    changeColorButton.setText("Change Color\u2026");
    changeColorButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            ColorChooserWizard wizard = new ColorChooserWizard(selectedHex);
            WizardDialog dialog = new WizardDialog(getShell(), wizard);
            dialog.setHelpAvailable(false);
            dialog.setBlockOnOpen(true);
            if (dialog.open() == Window.OK) {
              String hex = wizard.getChosenHexColor();
              selectedHex = hex != null ? Preferences.normalizeHexColor(hex) : "";
              int colorId = wizard.getChosenColor();
              if (colorId >= 0 && colorId < SarosAnnotation.SIZE) {
                chosenFavoriteColorID = colorId;
              }
              colorResetRequested = selectedHex.isEmpty() && colorId < 0;
              updateColorPreview();
            }
          }
        });

    Button resetColorButton = new Button(colorRow, SWT.PUSH);
    resetColorButton.setText("Reset");
    resetColorButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            selectedHex = "";
            chosenFavoriteColorID = DEFAULT_COLOR_ID;
            colorResetRequested = true;
            updateColorPreview();
          }
        });

    Label tintLabel = new Label(body, SWT.NONE);
    tintLabel.setText("Highlight tint:");

    Composite tintRow = new Composite(body, SWT.NONE);
    GridLayout tintLayout = new GridLayout(2, false);
    tintLayout.marginWidth = 0;
    tintLayout.marginHeight = 0;
    tintLayout.horizontalSpacing = 8;
    tintRow.setLayout(tintLayout);
    tintRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    highlightTintScale = new Scale(tintRow, SWT.HORIZONTAL);
    highlightTintScale.setMinimum(MIN_HIGHLIGHT_TINT);
    highlightTintScale.setMaximum(MAX_HIGHLIGHT_TINT);
    highlightTintScale.setIncrement(1);
    highlightTintScale.setPageIncrement(10);
    GridData scaleData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    scaleData.widthHint = 180;
    highlightTintScale.setLayoutData(scaleData);

    highlightTintValueLabel = new Label(tintRow, SWT.RIGHT);
    GridData valueData = new GridData(42, SWT.DEFAULT);
    highlightTintValueLabel.setLayoutData(valueData);

    highlightTintScale.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            highlightTintValueLabel.setText(highlightTintScale.getSelection() + "%");
          }
        });

    alwaysUseSarosColorForSelections = new Button(body, SWT.CHECK);
    alwaysUseSarosColorForSelections.setText(
        "Always use Saros color for editor selections (even outside sessions)");
    alwaysUseSarosColorForSelections.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

    localSelectionOverrideSyntax = new Button(body, SWT.CHECK);
    localSelectionOverrideSyntax.setText("Override syntax highlighting in own selection");
    localSelectionOverrideSyntax.setToolTipText(
        "Only affects your own selection; remote participants' selections keep syntax highlighting.");
    localSelectionOverrideSyntax.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

    showContributionAnnotationsButton = new Button(body, SWT.CHECK);
    showContributionAnnotationsButton.setText("Show text contribution annotations");
    showContributionAnnotationsButton.setToolTipText(
        Messages.PersonalizationPreferencePage_show_contribution_annotations_tooltip);
    showContributionAnnotationsButton.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

    showSelectionFillUpAnnotationsButton = new Button(body, SWT.CHECK);
    showSelectionFillUpAnnotationsButton.setText("Fill remote selections to full line width");
    showSelectionFillUpAnnotationsButton.setToolTipText(
        Messages.PersonalizationPreferencePage_show_selectionfillup_annotations_tooltip);
    showSelectionFillUpAnnotationsButton.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
  }

  private void createNotificationsSection(Composite parent) {
    createSectionHeader(parent, "Notifications & Sounds", false);

    Composite body = createSectionBody(parent, 1);

    showBalloonNotificationsButton = new Button(body, SWT.CHECK);
    showBalloonNotificationsButton.setText("Show balloon notifications");
    showBalloonNotificationsButton.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false));

    playSoundsButton = new Button(body, SWT.CHECK);
    playSoundsButton.setText("Play notification sounds");
    playSoundsButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    playSoundsButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            updateSoundSubButtons();
          }
        });

    Composite soundEvents = new Composite(body, SWT.NONE);
    GridLayout soundLayout = new GridLayout(1, false);
    soundLayout.marginWidth = 0;
    soundLayout.marginHeight = 0;
    soundLayout.verticalSpacing = 4;
    soundEvents.setLayout(soundLayout);
    GridData soundData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    soundData.horizontalIndent = 16;
    soundEvents.setLayoutData(soundData);

    soundMessageSentRow =
        createSoundEventRow(
            soundEvents,
            "Message sent",
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_SENT,
            PreferenceConstants.SOUND_FILE_MESSAGE_SENT,
            Sounds.MESSAGE_SENT);
    soundMessageReceivedRow =
        createSoundEventRow(
            soundEvents,
            "Message received",
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_RECEIVED,
            PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED,
            Sounds.MESSAGE_RECEIVED);
    soundContactOnlineRow =
        createSoundEventRow(
            soundEvents,
            "Contact comes online",
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_ONLINE,
            PreferenceConstants.SOUND_FILE_CONTACT_ONLINE,
            Sounds.USER_ONLINE);
    soundContactOfflineRow =
        createSoundEventRow(
            soundEvents,
            "Contact goes offline",
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_OFFLINE,
            PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE,
            Sounds.USER_OFFLINE);
  }

  private SoundEventRow createSoundEventRow(
      Composite parent,
      String label,
      String enabledPrefKey,
      String filePrefKey,
      String builtInSound) {
    Button checkbox = new Button(parent, SWT.CHECK);
    checkbox.setText(label);
    checkbox.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    checkbox.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            updateSoundSubButtons();
          }
        });

    Composite fileRow = new Composite(parent, SWT.NONE);
    GridLayout rowLayout = new GridLayout(4, false);
    rowLayout.marginWidth = 0;
    rowLayout.marginHeight = 0;
    rowLayout.horizontalSpacing = 6;
    fileRow.setLayout(rowLayout);
    GridData rowData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    rowData.horizontalIndent = 18;
    fileRow.setLayoutData(rowData);

    Text pathText = new Text(fileRow, SWT.SINGLE | SWT.BORDER);
    pathText.setMessage("Default sound");
    GridData textData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    textData.widthHint = 220;
    pathText.setLayoutData(textData);

    Button browseButton = new Button(fileRow, SWT.PUSH);
    browseButton.setText("Browse\u2026");
    browseButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            FileDialog dialog = new FileDialog(getShell(), SWT.OPEN);
            dialog.setText("Select Notification Sound");
            dialog.setFilterExtensions(new String[] {"*.wav;*.aiff;*.au", "*.*"});
            dialog.setFilterNames(
                new String[] {"Audio Files (*.wav, *.aiff, *.au)", "All Files (*.*)"});
            String existing = pathText.getText().trim();
            if (!existing.isEmpty()) {
              dialog.setFileName(existing);
            }
            String chosen = dialog.open();
            if (chosen != null) {
              pathText.setText(chosen);
            }
          }
        });

    Button testButton = new Button(fileRow, SWT.PUSH);
    testButton.setText("\u25B6 Test");
    testButton.setToolTipText("Preview sound");
    testButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            SoundPlayer.playPreview(builtInSound, pathText.getText().trim());
          }
        });

    Button resetButton = new Button(fileRow, SWT.PUSH);
    resetButton.setText("Reset");
    resetButton.setToolTipText("Reset to built-in default sound");
    resetButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            pathText.setText("");
          }
        });

    return new SoundEventRow(
        enabledPrefKey, filePrefKey, builtInSound, checkbox, pathText, browseButton, testButton, resetButton);
  }

  private void createAdvancedSection(Composite parent) {
    createSectionHeader(parent, "Advanced", false);

    Composite body = createSectionBody(parent, 1);

    smackDebugModeButton = new Button(body, SWT.CHECK);
    smackDebugModeButton.setText(Messages.AdvancedPreferencePage_show_xmpp_debug);
    smackDebugModeButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
  }

  private void updateSoundSubButtons() {
    boolean enabled =
        playSoundsButton != null && !playSoundsButton.isDisposed() && playSoundsButton.getSelection();
    soundMessageSentRow.updateEnablement(enabled);
    soundMessageReceivedRow.updateEnablement(enabled);
    soundContactOnlineRow.updateEnablement(enabled);
    soundContactOfflineRow.updateEnablement(enabled);
  }

  private void setAutoStopSelection(String value) {
    boolean isAlways = MessageDialogWithToggle.ALWAYS.equals(value);
    boolean isNever = MessageDialogWithToggle.NEVER.equals(value);
    autoStopAlwaysButton.setSelection(isAlways);
    autoStopNeverButton.setSelection(isNever);
    autoStopPromptButton.setSelection(!isAlways && !isNever);
  }

  private String getAutoStopSelection() {
    if (autoStopAlwaysButton.getSelection()) {
      return MessageDialogWithToggle.ALWAYS;
    }
    if (autoStopNeverButton.getSelection()) {
      return MessageDialogWithToggle.NEVER;
    }
    return MessageDialogWithToggle.PROMPT;
  }

  private void loadFromPreferences() {
    IPreferenceStore store = getPreferenceStore();

    autoConnectButton.setSelection(store.getBoolean(PreferenceConstants.AUTO_CONNECT));
    forceIbbButton.setSelection(store.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));

    setAutoStopSelection(store.getString(EclipsePreferenceConstants.AUTO_STOP_EMPTY_SESSION));
    instantSessionStartButton.setSelection(
        store.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED));

    String initialNickname =
        preferences != null
            ? preferences.getLocalNickname()
            : store.getString(PreferenceConstants.LOCAL_NICKNAME);
    localNicknameText.setText(initialNickname != null ? initialNickname : "");

    selectedHex =
        preferences != null
            ? preferences.getFavoriteColorHex()
            : Preferences.normalizeHexColor(
                store.getString(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX));
    chosenFavoriteColorID = store.getInt(PreferenceConstants.FAVORITE_SESSION_COLOR_ID);
    colorResetRequested = false;
    updateColorPreview();

    int initialTint =
        preferences != null
            ? preferences.getHighlightTintPercent()
            : clampTint(store.getInt(PreferenceConstants.HIGHLIGHT_TINT_PERCENT));
    highlightTintScale.setSelection(initialTint);
    highlightTintValueLabel.setText(initialTint + "%");

    alwaysUseSarosColorForSelections.setSelection(
        store.getBoolean(EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS));
    localSelectionOverrideSyntax.setSelection(
        store.getBoolean(EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX));
    showContributionAnnotationsButton.setSelection(
        store.getBoolean(EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS));
    showSelectionFillUpAnnotationsButton.setSelection(
        store.getBoolean(EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS));

    showBalloonNotificationsButton.setSelection(
        store.getBoolean(EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION));
    playSoundsButton.setSelection(store.getBoolean(EclipsePreferenceConstants.SOUND_ENABLED));
    soundMessageSentRow.load(store);
    soundMessageReceivedRow.load(store);
    soundContactOnlineRow.load(store);
    soundContactOfflineRow.load(store);
    updateSoundSubButtons();

    if (debugMode && smackDebugModeButton != null) {
      smackDebugModeButton.setSelection(store.getBoolean(PreferenceConstants.SMACK_DEBUG_MODE));
    }
  }

  private RGB resolvePreviewRgb() {
    return AlwaysUseSarosSelectionColorManager.selectFallbackUserRgb(
        selectedHex,
        chosenFavoriteColorID,
        colorId -> {
          Color c = null;
          try {
            c = SarosAnnotation.getUserColor(colorId);
            return c != null && !c.isDisposed() ? c.getRGB() : null;
          } catch (RuntimeException ignored) {
            return null;
          } finally {
            if (c != null && !c.isDisposed()) {
              c.dispose();
            }
          }
        });
  }

  private void updateColorPreview() {
    if (userColorSwatch != null && !userColorSwatch.isDisposed()) {
      userColorSwatch.redraw();
    }
    if (userColorHexLabel != null && !userColorHexLabel.isDisposed()) {
      RGB rgb = resolvePreviewRgb();
      String hex = String.format("#%02X%02X%02X", rgb.red, rgb.green, rgb.blue);
      userColorHexLabel.setText(selectedHex.isEmpty() ? "Default (" + hex + ")" : hex);
    }
  }

  private static int clampTint(int value) {
    if (value <= 0) {
      return DEFAULT_HIGHLIGHT_TINT;
    }
    return Math.max(MIN_HIGHLIGHT_TINT, Math.min(MAX_HIGHLIGHT_TINT, value));
  }

  @Override
  public boolean performOk() {
    IPreferenceStore store = getPreferenceStore();

    // Connection & Network
    store.setValue(PreferenceConstants.AUTO_CONNECT, autoConnectButton.getSelection());
    store.setValue(PreferenceConstants.FORCE_IBB_CONNECTIONS, forceIbbButton.getSelection());

    // Session Behavior
    store.setValue(EclipsePreferenceConstants.AUTO_STOP_EMPTY_SESSION, getAutoStopSelection());
    store.setValue(
        PreferenceConstants.INSTANT_SESSION_START_PREFERRED,
        instantSessionStartButton.getSelection());

    // Appearance & Editor
    String nickname = localNicknameText != null ? localNicknameText.getText().trim() : "";
    if (preferences != null) {
      preferences.setLocalNickname(nickname);
    } else {
      store.setValue(PreferenceConstants.LOCAL_NICKNAME, nickname);
    }

    String normalizedHex = Preferences.normalizeHexColor(selectedHex);
    if (preferences != null) {
      preferences.setFavoriteColorHex(normalizedHex);
    } else {
      store.setValue(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX, normalizedHex);
    }

    if (colorResetRequested) {
      store.setToDefault(PreferenceConstants.FAVORITE_SESSION_COLOR_ID);
    } else if (chosenFavoriteColorID >= 0 && chosenFavoriteColorID < SarosAnnotation.SIZE) {
      store.setValue(PreferenceConstants.FAVORITE_SESSION_COLOR_ID, chosenFavoriteColorID);
    }

    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, normalizedHex.isEmpty() ? null : normalizedHex);
    }

    int tintPercent =
        highlightTintScale != null && !highlightTintScale.isDisposed()
            ? highlightTintScale.getSelection()
            : DEFAULT_HIGHLIGHT_TINT;
    if (preferences != null) {
      preferences.setHighlightTintPercent(tintPercent);
    } else {
      store.setValue(PreferenceConstants.HIGHLIGHT_TINT_PERCENT, tintPercent);
    }

    store.setValue(
        EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS,
        alwaysUseSarosColorForSelections.getSelection());
    store.setValue(
        EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX,
        localSelectionOverrideSyntax.getSelection());
    store.setValue(
        EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS,
        showContributionAnnotationsButton.getSelection());
    store.setValue(
        EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS,
        showSelectionFillUpAnnotationsButton.getSelection());

    // Notifications & Sounds
    store.setValue(
        EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION,
        showBalloonNotificationsButton.getSelection());
    store.setValue(EclipsePreferenceConstants.SOUND_ENABLED, playSoundsButton.getSelection());
    soundMessageSentRow.save(store);
    soundMessageReceivedRow.save(store);
    soundContactOnlineRow.save(store);
    soundContactOfflineRow.save(store);

    // Advanced
    if (debugMode && smackDebugModeButton != null) {
      store.setValue(
          PreferenceConstants.SMACK_DEBUG_MODE, smackDebugModeButton.getSelection());
    }

    if (sessionManager != null) {
      ISarosSession session = sessionManager.getSession();
      if (session != null) {
        for (User user : session.getUsers()) {
          RGB customRgb = SarosAnnotation.resolveCustomHexRgb(user);
          if (customRgb != null) {
            SarosAnnotation.applyCustomColorToEditorsUi(
                String.format("#%02X%02X%02X", customRgb.red, customRgb.green, customRgb.blue),
                user.getColorID());
          } else {
            SarosAnnotation.resetUserColorToDefault(user.getColorID());
          }
        }
        if (session instanceof SarosSession && session.getLocalUser() != null) {
          ((SarosSession) session).userColorChanged(session.getLocalUser());
        }
      }
    }

    if (store instanceof IPersistentPreferenceStore) {
      try {
        ((IPersistentPreferenceStore) store).save();
      } catch (IOException e) {
        log.warn("Could not flush Saros preferences to disk", e);
      }
    }

    colorResetRequested = false;
    return super.performOk();
  }

  @Override
  protected void performApply() {
    performOk();
  }

  @Override
  protected void performDefaults() {
    IPreferenceStore store = getPreferenceStore();

    autoConnectButton.setSelection(store.getDefaultBoolean(PreferenceConstants.AUTO_CONNECT));
    forceIbbButton.setSelection(store.getDefaultBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));

    setAutoStopSelection(
        store.getDefaultString(EclipsePreferenceConstants.AUTO_STOP_EMPTY_SESSION));
    instantSessionStartButton.setSelection(
        store.getDefaultBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED));

    localNicknameText.setText("");

    selectedHex = "";
    chosenFavoriteColorID = DEFAULT_COLOR_ID;
    colorResetRequested = true;
    updateColorPreview();

    int defaultTint = clampTint(store.getDefaultInt(PreferenceConstants.HIGHLIGHT_TINT_PERCENT));
    highlightTintScale.setSelection(defaultTint);
    highlightTintValueLabel.setText(defaultTint + "%");

    alwaysUseSarosColorForSelections.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS));
    localSelectionOverrideSyntax.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX));
    showContributionAnnotationsButton.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS));
    showSelectionFillUpAnnotationsButton.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS));

    showBalloonNotificationsButton.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION));
    playSoundsButton.setSelection(
        store.getDefaultBoolean(EclipsePreferenceConstants.SOUND_ENABLED));
    soundMessageSentRow.loadDefaults(store);
    soundMessageReceivedRow.loadDefaults(store);
    soundContactOnlineRow.loadDefaults(store);
    soundContactOfflineRow.loadDefaults(store);
    updateSoundSubButtons();

    if (debugMode && smackDebugModeButton != null) {
      smackDebugModeButton.setSelection(
          store.getDefaultBoolean(PreferenceConstants.SMACK_DEBUG_MODE));
    }

    super.performDefaults();
  }

  private Font getBoldFont(Control control) {
    if (boldFont == null || boldFont.isDisposed()) {
      FontData[] data = control.getFont().getFontData();
      for (FontData fd : data) {
        fd.setStyle(fd.getStyle() | SWT.BOLD);
      }
      boldFont = new Font(control.getDisplay(), data);
    }
    return boldFont;
  }

  private Font getItalicFont(Control control) {
    if (italicFont == null || italicFont.isDisposed()) {
      FontData[] data = control.getFont().getFontData();
      for (FontData fd : data) {
        fd.setStyle(fd.getStyle() | SWT.ITALIC);
      }
      italicFont = new Font(control.getDisplay(), data);
    }
    return italicFont;
  }

  private void disposeFonts() {
    if (boldFont != null && !boldFont.isDisposed()) {
      boldFont.dispose();
    }
    boldFont = null;
    if (italicFont != null && !italicFont.isDisposed()) {
      italicFont.dispose();
    }
    italicFont = null;
  }
}
