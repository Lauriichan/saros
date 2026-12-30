package saros.ui.preference_pages;

import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.ColorDialog;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Scale;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import saros.SarosPluginContext;
import saros.annotations.Component;
import saros.communication.InfoManager;
import saros.editor.annotations.SarosAnnotation;
import saros.preferences.EclipsePreferenceConstants;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;
import saros.ui.Messages;
import saros.ui.widgets.ColorChooser;
import saros.ui.widgets.ColorChooser.ColorSelectionListener;

/**
 * This class is responsible for allowing the user to select his / her favorite color that should be
 * used (if available) when starting or joining a Saros session and for allowing the user to choose
 * the visible annotations.
 */
@Component(module = "prefs")
public final class PersonalizationPreferencePage extends PreferencePage
    implements IWorkbenchPreferencePage {

  // TODO move to a central class
  private static int DEFAULT_COLOR_ID = -1;

  @Inject private IPreferenceStore preferenceStore;

  @Inject private Preferences preferences;

  @Inject private InfoManager infoManager;

  @Inject private ISarosSessionManager sessionManager;

  private ColorChooser colorChooser;

  private Text localNicknameText;
  private Text customHexColorText;
  private Label customColorPreview;
  private Color customColorPreviewHandle;
  private Scale highlightTintScale;
  private Label highlightTintValueLabel;
  private Button alwaysUseSarosColorForSelections;
  private Button localSelectionOverrideSyntax;

  private int chosenFavoriteColorID = DEFAULT_COLOR_ID;

  private Button showBalloonNotifications;
  private Button showContributionAnnotation;
  private Button showSelectionFillUpAnnotation;

  private Button enableSoundEvents;
  private Button playSoundEventChatMessageSent;
  private Button playSoundEventChatMessageReceived;
  private Button playSoundEventContactComesOnline;
  private Button playSoundEventContactGoesOffline;

  public PersonalizationPreferencePage() {
    SarosPluginContext.initComponent(this);
  }

  @Override
  public void init(IWorkbench workbench) {
    // NOP
  }

  @Override
  public final boolean performOk() {
    String rawNickname = localNicknameText != null ? localNicknameText.getText().trim() : "";
    if (preferences != null) {
      preferences.setLocalNickname(rawNickname);
    } else {
      preferenceStore.setValue(PreferenceConstants.LOCAL_NICKNAME, rawNickname);
    }

    String rawHex = customHexColorText != null ? customHexColorText.getText().trim() : "";
    String normalizedHex = Preferences.normalizeHexColor(rawHex);
    if (!rawHex.isEmpty() && normalizedHex.isEmpty()) {
      setErrorMessage("Invalid hex color. Please use format #RRGGBB (e.g. #4A90E2).");
      return false;
    }
    setErrorMessage(null);

    if (preferences != null) {
      preferences.setFavoriteColorHex(normalizedHex);
    } else {
      preferenceStore.setValue(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX, normalizedHex);
    }

    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, normalizedHex.isEmpty() ? null : normalizedHex);
    }

    int tintPercent =
        highlightTintScale != null && !highlightTintScale.isDisposed()
            ? highlightTintScale.getSelection()
            : 60;
    if (preferences != null) {
      preferences.setHighlightTintPercent(tintPercent);
    } else {
      preferenceStore.setValue(PreferenceConstants.HIGHLIGHT_TINT_PERCENT, tintPercent);
    }

    if (alwaysUseSarosColorForSelections != null
        && !alwaysUseSarosColorForSelections.isDisposed()) {
      preferenceStore.setValue(
          EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS,
          alwaysUseSarosColorForSelections.getSelection());
    }

    if (localSelectionOverrideSyntax != null && !localSelectionOverrideSyntax.isDisposed()) {
      preferenceStore.setValue(
          EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX,
          localSelectionOverrideSyntax.getSelection());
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
          }
        }
      }
    }

    if (chosenFavoriteColorID != DEFAULT_COLOR_ID) {
      preferenceStore.setValue(
          PreferenceConstants.FAVORITE_SESSION_COLOR_ID, chosenFavoriteColorID);
    }

    preferenceStore.setValue(
        EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION,
        showBalloonNotifications.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS,
        showContributionAnnotation.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS,
        showSelectionFillUpAnnotation.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SOUND_ENABLED, enableSoundEvents.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_SENT,
        playSoundEventChatMessageSent.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_RECEIVED,
        playSoundEventChatMessageReceived.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_ONLINE,
        playSoundEventContactComesOnline.getSelection());

    preferenceStore.setValue(
        EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_OFFLINE,
        playSoundEventContactGoesOffline.getSelection());

    return super.performOk();
  }

  @Override
  protected final void performDefaults() {

    colorChooser.selectColor(DEFAULT_COLOR_ID);

    if (customHexColorText != null) {
      customHexColorText.setText("");
      updateCustomColorPreview("");
    }

    showBalloonNotifications.setSelection(
        preferenceStore.getDefaultBoolean(EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION));

    showContributionAnnotation.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS));

    showSelectionFillUpAnnotation.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS));

    enableSoundEvents.setSelection(
        preferenceStore.getDefaultBoolean(EclipsePreferenceConstants.SOUND_ENABLED));

    playSoundEventChatMessageSent.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_SENT));

    playSoundEventChatMessageReceived.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_RECEIVED));

    playSoundEventContactComesOnline.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_ONLINE));

    playSoundEventContactGoesOffline.setSelection(
        preferenceStore.getDefaultBoolean(
            EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_OFFLINE));

    updateSoundEventButtonStates();

    super.performDefaults();
  }

  @Override
  protected Control createContents(Composite parent) {
    Composite composite = new Composite(parent, SWT.NONE);
    GridLayout layout = new GridLayout(1, true);
    layout.verticalSpacing = 15;
    composite.setLayout(layout);

    createSoundNotificationGroup(composite);
    createVisibleInformationGroup(composite);
    createVisualAppearanceGroup(composite);
    return composite;
  }

  private void createVisibleInformationGroup(Composite parent) {
    final Group group = new Group(parent, SWT.NONE);
    group.setText(Messages.PersonalizationPreferencePage_visible_information_group_text);
    group.setLayout(new GridLayout(1, false));
    group.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    showBalloonNotifications = new Button(group, SWT.CHECK);
    showBalloonNotifications.setText(
        Messages.PersonalizationPreferencePage_enable_balloon_notifications);

    showBalloonNotifications.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.ENABLE_BALLOON_NOTIFICATION));

    showContributionAnnotation = new Button(group, SWT.CHECK);
    showContributionAnnotation.setText(
        Messages.PersonalizationPreferencePage_enable_contribution_annotation);

    showContributionAnnotation.setToolTipText(
        Messages.PersonalizationPreferencePage_show_contribution_annotations_tooltip);

    showContributionAnnotation.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SHOW_CONTRIBUTION_ANNOTATIONS));

    showSelectionFillUpAnnotation = new Button(group, SWT.CHECK);
    showSelectionFillUpAnnotation.setText(
        Messages.PersonalizationPreferencePage_enable_selectionfillup_annotation);

    showSelectionFillUpAnnotation.setToolTipText(
        Messages.PersonalizationPreferencePage_show_selectionfillup_annotations_tooltip);

    showSelectionFillUpAnnotation.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SHOW_SELECTIONFILLUP_ANNOTATIONS));
  }

  private void createSoundNotificationGroup(Composite parent) {
    final Group group = new Group(parent, SWT.NONE);

    group.setText(Messages.PersonalizationPreferencePage_sound_notification_group_text);
    group.setLayout(new GridLayout(1, false));
    group.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    enableSoundEvents = new Button(group, SWT.CHECK);
    enableSoundEvents.setText(Messages.PersonalizationPreferencePage_enable_sound_button_text);

    enableSoundEvents.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent event) {
            updateSoundEventButtonStates();
          }
        });

    Composite soundEvents = new Composite(group, SWT.NONE);
    GridLayout layout = new GridLayout(4, false);
    layout.horizontalSpacing = 8;
    layout.marginWidth = 0;

    soundEvents.setLayout(layout);

    // row 1

    // col 1
    Label chatEvents = new Label(soundEvents, SWT.NONE);
    chatEvents.setText(Messages.PersonalizationPreferencePage_sound_notification_chat_label_text);

    playSoundEventChatMessageReceived = new Button(soundEvents, SWT.CHECK);

    // col 2
    playSoundEventChatMessageReceived.setText(
        Messages.PersonalizationPreferencePage_enable_sound_on_message_receive_button_text);

    // col 3
    Label contactEvents = new Label(soundEvents, SWT.NONE);
    contactEvents.setText(
        Messages.PersonalizationPreferencePage_sound_notification_contacts_label_text);

    // col 4
    playSoundEventContactComesOnline = new Button(soundEvents, SWT.CHECK);

    playSoundEventContactComesOnline.setText(
        Messages.PersonalizationPreferencePage_enable_sound_on_contact_goes_online_button_text);

    // row 2

    // col 1 dummy
    new Label(soundEvents, SWT.NONE);

    // col 2
    playSoundEventChatMessageSent = new Button(soundEvents, SWT.CHECK);

    playSoundEventChatMessageSent.setText(
        Messages.PersonalizationPreferencePage_enable_sound_on_message_send_button_text);

    // col 3 dummy
    new Label(soundEvents, SWT.NONE);

    // col 4

    playSoundEventContactGoesOffline = new Button(soundEvents, SWT.CHECK);

    playSoundEventContactGoesOffline.setText(
        Messages.PersonalizationPreferencePage_enable_sound_on_contact_goes_offline_button_text);

    enableSoundEvents.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SOUND_ENABLED));

    playSoundEventChatMessageSent.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_SENT));

    playSoundEventChatMessageReceived.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SOUND_PLAY_EVENT_MESSAGE_RECEIVED));

    playSoundEventContactComesOnline.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_ONLINE));

    playSoundEventContactGoesOffline.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.SOUND_PLAY_EVENT_CONTACT_OFFLINE));

    updateSoundEventButtonStates();
  }

  private void createVisualAppearanceGroup(Composite parent) {
    final Group group = new Group(parent, SWT.NONE);

    group.setText(Messages.PersonalizationPreferencePage_visible_appearance_group_text);
    group.setLayout(new GridLayout(1, false));
    group.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    new Label(group, SWT.NONE)
        .setText(Messages.PersonalizationPreferencePage_visible_appearance_set_color_label_text);

    colorChooser = new ColorChooser(group, SWT.NONE);

    int currentColor = preferenceStore.getInt(PreferenceConstants.FAVORITE_SESSION_COLOR_ID);

    colorChooser.selectColor(currentColor);

    ColorSelectionListener colorSelectionListener =
        new ColorSelectionListener() {
          @Override
          public void selectionChanged(int colorId) {
            chosenFavoriteColorID = colorId;
          }
        };

    colorChooser.addSelectionListener(colorSelectionListener);

    Composite nicknameRow = new Composite(group, SWT.NONE);
    GridLayout nicknameLayout = new GridLayout(2, false);
    nicknameLayout.marginWidth = 0;
    nicknameRow.setLayout(nicknameLayout);
    nicknameRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label nicknameLabel = new Label(nicknameRow, SWT.NONE);
    nicknameLabel.setText("Display nickname:");

    localNicknameText = new Text(nicknameRow, SWT.SINGLE | SWT.BORDER);
    GridData nicknameData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    nicknameData.widthHint = 180;
    localNicknameText.setLayoutData(nicknameData);
    localNicknameText.setMessage("Me");
    String initialNickname =
        preferences != null
            ? preferences.getLocalNickname()
            : preferenceStore.getString(PreferenceConstants.LOCAL_NICKNAME);
    localNicknameText.setText(initialNickname != null ? initialNickname : "");

    Composite customColorRow = new Composite(group, SWT.NONE);
    GridLayout rowLayout = new GridLayout(5, false);
    rowLayout.marginWidth = 0;
    customColorRow.setLayout(rowLayout);
    customColorRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label customLabel = new Label(customColorRow, SWT.NONE);
    customLabel.setText("Custom color (hex):");

    customColorPreview = new Label(customColorRow, SWT.BORDER);
    GridData previewData = new GridData(24, 18);
    customColorPreview.setLayoutData(previewData);

    customHexColorText = new Text(customColorRow, SWT.SINGLE | SWT.BORDER);
    GridData textData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    textData.widthHint = 90;
    customHexColorText.setLayoutData(textData);
    String initialHex =
        preferences != null
            ? preferences.getFavoriteColorHex()
            : Preferences.normalizeHexColor(
                preferenceStore.getString(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX));
    customHexColorText.setText(initialHex);
    customHexColorText.addModifyListener(e -> updateCustomColorPreview(customHexColorText.getText()));
    updateCustomColorPreview(initialHex);

    Button chooseButton = new Button(customColorRow, SWT.PUSH);
    chooseButton.setText("Choose...");
    chooseButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            ColorDialog dialog = new ColorDialog(getShell());
            RGB current = SarosAnnotation.parseHexRgb(customHexColorText.getText());
            if (current != null) {
              dialog.setRGB(current);
            }
            RGB selected = dialog.open();
            if (selected != null) {
              String hex =
                  String.format("#%02X%02X%02X", selected.red, selected.green, selected.blue);
              customHexColorText.setText(hex);
            }
          }
        });

    Button resetButton = new Button(customColorRow, SWT.PUSH);
    resetButton.setText("Reset");
    resetButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            customHexColorText.setText("");
          }
        });

    customColorPreview.addDisposeListener(e -> disposePreviewColor());

    Composite tintRow = new Composite(group, SWT.NONE);
    GridLayout tintLayout = new GridLayout(3, false);
    tintLayout.marginWidth = 0;
    tintRow.setLayout(tintLayout);
    tintRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label tintLabel = new Label(tintRow, SWT.NONE);
    tintLabel.setText("Highlight tint:");

    int initialTint = preferences != null ? preferences.getHighlightTintPercent() : 60;
    highlightTintScale = new Scale(tintRow, SWT.HORIZONTAL);
    highlightTintScale.setMinimum(10);
    highlightTintScale.setMaximum(100);
    highlightTintScale.setIncrement(1);
    highlightTintScale.setPageIncrement(10);
    highlightTintScale.setSelection(initialTint);
    GridData scaleData = new GridData(SWT.FILL, SWT.CENTER, true, false);
    scaleData.widthHint = 160;
    highlightTintScale.setLayoutData(scaleData);

    highlightTintValueLabel = new Label(tintRow, SWT.RIGHT);
    highlightTintValueLabel.setText(initialTint + "%");
    GridData valueData = new GridData(42, SWT.DEFAULT);
    highlightTintValueLabel.setLayoutData(valueData);

    highlightTintScale.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            highlightTintValueLabel.setText(highlightTintScale.getSelection() + "%");
          }
        });

    alwaysUseSarosColorForSelections = new Button(group, SWT.CHECK);
    alwaysUseSarosColorForSelections.setText(
        "Always use Saros color for editor selections (even outside sessions)");
    alwaysUseSarosColorForSelections.setSelection(
        preferenceStore.getBoolean(
            EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS));
    alwaysUseSarosColorForSelections.setLayoutData(
        new GridData(SWT.FILL, SWT.CENTER, true, false));

    localSelectionOverrideSyntax = new Button(group, SWT.CHECK);
    localSelectionOverrideSyntax.setText("Override syntax highlighting in own selection");
    localSelectionOverrideSyntax.setSelection(
        preferenceStore.getBoolean(EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX));
    localSelectionOverrideSyntax.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
  }

  private void updateCustomColorPreview(String rawHex) {
    if (customColorPreview == null || customColorPreview.isDisposed()) {
      return;
    }
    disposePreviewColor();
    RGB rgb = SarosAnnotation.parseHexRgb(rawHex);
    if (rgb != null) {
      customColorPreviewHandle = new Color(customColorPreview.getDisplay(), rgb);
      customColorPreview.setBackground(customColorPreviewHandle);
    } else {
      customColorPreview.setBackground(null);
    }
  }

  private void disposePreviewColor() {
    if (customColorPreviewHandle != null && !customColorPreviewHandle.isDisposed()) {
      customColorPreviewHandle.dispose();
    }
    customColorPreviewHandle = null;
  }

  private void updateSoundEventButtonStates() {
    boolean enabled = enableSoundEvents.getSelection();

    playSoundEventChatMessageSent.setEnabled(enabled);
    playSoundEventChatMessageReceived.setEnabled(enabled);
    playSoundEventContactComesOnline.setEnabled(enabled);
    playSoundEventContactGoesOffline.setEnabled(enabled);
  }
}
