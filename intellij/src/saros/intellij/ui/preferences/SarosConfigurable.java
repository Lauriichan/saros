package saros.intellij.ui.preferences;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Locale;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.communication.InfoManager;
import saros.intellij.SarosComponent;
import saros.intellij.editor.LocalSelectionHighlighterManager;
import saros.intellij.editor.annotations.AnnotationManager;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.dialogs.AddAccountDialog;
import saros.intellij.ui.dialogs.ChangeColorDialog;
import saros.intellij.ui.sounds.SoundPlayer;
import saros.intellij.ui.sounds.Sounds;
import saros.preferences.IPreferenceStore;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * IntelliJ Settings page under {@code Settings -> Tools -> Saros} covering XMPP accounts,
 * connection/network, personalization/selection appearance, and session/notification settings.
 */
public class SarosConfigurable implements SearchableConfigurable {

  private static final String ID = "saros.settings";
  private static final String DISPLAY_NAME = "Saros";

  @Inject private XMPPAccountStore accountStore;
  @Inject private IPreferenceStore preferenceStore;
  @Inject private IntelliJPreferences intellijPreferences;
  @Inject private InfoManager infoManager;
  @Inject private ISarosSessionManager sessionManager;

  private JPanel rootPanel;
  private DefaultListModel<XMPPAccount> accountListModel;
  private JBList<XMPPAccount> accountList;

  private enum AutoStopOption {
    PROMPT(IntelliJPreferences.AUTO_STOP_PROMPT, "Prompt"),
    ALWAYS(IntelliJPreferences.AUTO_STOP_ALWAYS, "Always"),
    NEVER(IntelliJPreferences.AUTO_STOP_NEVER, "Never");

    final String value;
    final String label;

    AutoStopOption(String value, String label) {
      this.value = value;
      this.label = label;
    }

    static AutoStopOption fromValue(@Nullable String raw) {
      String normalized = IntelliJPreferences.normalizeAutoStopMode(raw);
      for (AutoStopOption option : values()) {
        if (option.value.equals(normalized)) {
          return option;
        }
      }
      return PROMPT;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private JBCheckBox autoConnectCheckBox;
  private JBCheckBox forceIbbCheckBox;

  private JBTextField nicknameField;
  private JPanel colorPreviewSwatch;
  private JBTextField colorHexField;
  private JSlider tintSlider;
  private JBLabel tintValueLabel;
  private JBCheckBox alwaysUseSarosColorCheckBox;
  private JBCheckBox showContributionAnnotationsCheckBox;

  private JBCheckBox instantSessionStartCheckBox;
  private ComboBox<AutoStopOption> autoStopEmptySessionCombo;

  private static final class SoundEventRow {
    final String builtInSound;
    final JBCheckBox checkBox;
    final JBTextField pathField;
    final JButton browseButton;
    final JButton testButton;
    final JButton resetButton;
    final JPanel fileRowPanel;

    SoundEventRow(
        @NotNull String label, @NotNull String builtInSound, @NotNull JPanel parentForChooser) {
      this.builtInSound = builtInSound;
      this.checkBox = new JBCheckBox(label);
      this.checkBox.setBorder(JBUI.Borders.emptyLeft(20));

      this.pathField = new JBTextField(24);
      this.pathField.getEmptyText().setText("Default sound");

      this.browseButton = new JButton("Browse…");
      this.browseButton.addActionListener(
          e -> {
            FileChooserDescriptor descriptor =
                FileChooserDescriptorFactory.createSingleFileDescriptor()
                    .withTitle("Choose Notification Sound")
                    .withDescription("Select a .wav, .aiff, or .au audio file")
                    .withFileFilter(
                        vf -> {
                          String ext = vf.getExtension();
                          if (ext == null) {
                            return false;
                          }
                          String lower = ext.toLowerCase(Locale.ROOT);
                          return lower.equals("wav")
                              || lower.equals("aiff")
                              || lower.equals("aif")
                              || lower.equals("au");
                        });
            VirtualFile chosen =
                FileChooser.chooseFile(descriptor, parentForChooser, null, null);
            if (chosen != null) {
              pathField.setText(chosen.getPath());
            }
          });

      this.testButton = new JButton("Test");
      this.testButton.addActionListener(
          e -> SoundPlayer.playPreview(this.builtInSound, pathField.getText().trim()));

      this.resetButton = new JButton("Reset");
      this.resetButton.addActionListener(e -> pathField.setText(""));

      JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0));
      buttons.add(browseButton);
      buttons.add(testButton);
      buttons.add(resetButton);

      this.fileRowPanel = new JPanel(new BorderLayout(JBUI.scale(6), 0));
      this.fileRowPanel.setBorder(JBUI.Borders.empty(0, 40, 4, 0));
      this.fileRowPanel.add(pathField, BorderLayout.CENTER);
      this.fileRowPanel.add(buttons, BorderLayout.EAST);
    }

    void setEnabledState(boolean masterEnabled) {
      checkBox.setEnabled(masterEnabled);
      boolean rowEnabled = masterEnabled && checkBox.isSelected();
      pathField.setEnabled(rowEnabled);
      browseButton.setEnabled(rowEnabled);
      testButton.setEnabled(rowEnabled);
      resetButton.setEnabled(rowEnabled);
    }
  }

  private JBCheckBox enableBalloonNotificationsCheckBox;
  private JBCheckBox enableSoundsCheckBox;
  private SoundEventRow soundMessageSentRow;
  private SoundEventRow soundMessageReceivedRow;
  private SoundEventRow soundContactOnlineRow;
  private SoundEventRow soundContactOfflineRow;

  private void ensureInjected() {
    if (preferenceStore == null || accountStore == null || intellijPreferences == null) {
      SarosComponent.ensureInitialized();
      SarosPluginContext.initComponent(this);
    }
  }

  @Override
  public @NotNull String getId() {
    return ID;
  }

  @Override
  public String getDisplayName() {
    return DISPLAY_NAME;
  }

  @Override
  public @Nullable JComponent createComponent() {
    ensureInjected();

    // --- XMPP Accounts ---
    accountListModel = new DefaultListModel<>();
    accountList = new JBList<>(accountListModel);
    accountList.setEmptyText("No XMPP accounts configured. Click + to add one.");
    accountList.setCellRenderer(
        new ColoredListCellRenderer<XMPPAccount>() {
          @Override
          protected void customizeCellRenderer(
              @NotNull JList<? extends XMPPAccount> list,
              XMPPAccount value,
              int index,
              boolean selected,
              boolean hasFocus) {
            setIcon(AllIcons.General.User);
            append(
                value.getUsername() + "@" + value.getDomain(),
                SimpleTextAttributes.REGULAR_ATTRIBUTES);
            if (value.equals(accountStore.getDefaultAccount())) {
              append(" (active)", SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
          }
        });

    JPanel accountsPanel =
        ToolbarDecorator.createDecorator(accountList)
            .disableUpDownActions()
            .setAddAction(button -> addAccount())
            .setEditAction(button -> editSelectedAccount())
            .setRemoveAction(button -> removeSelectedAccount())
            .addExtraAction(
                new AnAction("Set Active", "Set selected account as active", AllIcons.Actions.Checked) {
                  @Override
                  public void actionPerformed(@NotNull AnActionEvent e) {
                    setActiveAccount();
                  }

                  @Override
                  public void update(@NotNull AnActionEvent e) {
                    XMPPAccount selected = accountList.getSelectedValue();
                    e.getPresentation()
                        .setEnabled(
                            selected != null && !selected.equals(accountStore.getDefaultAccount()));
                  }

                  @Override
                  public @NotNull ActionUpdateThread getActionUpdateThread() {
                    return ActionUpdateThread.EDT;
                  }
                })
            .createPanel();
    accountsPanel.setPreferredSize(new Dimension(JBUI.scale(440), JBUI.scale(130)));

    JBLabel accountsNote =
        new JBLabel(
            "Shared across Eclipse, IntelliJ, and VS Code (~/.saros/config.dat); the active account is stored per IDE.");
    accountsNote.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);

    // --- Connection & Network ---
    autoConnectCheckBox = new JBCheckBox("Auto-connect on startup");
    forceIbbCheckBox = new JBCheckBox("Force XMPP In-Band Bytestreams (IBB)");
    JBLabel networkNote =
        new JBLabel(
            "Transfers always relay through your XMPP server (mediated SOCKS5 proxy when available, falling back to IBB).");
    networkNote.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);

    // --- Personalization / Appearance ---
    nicknameField = new JBTextField(16);
    nicknameField.getEmptyText().setText("Me");

    colorPreviewSwatch = new JPanel();
    colorPreviewSwatch.setPreferredSize(new Dimension(JBUI.scale(28), JBUI.scale(22)));
    colorPreviewSwatch.setMinimumSize(new Dimension(JBUI.scale(28), JBUI.scale(22)));
    colorPreviewSwatch.setBorder(IdeBorderFactory.createBorder());

    colorHexField = new JBTextField(9);
    colorHexField
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent e) {
                updateColorPreview();
              }

              @Override
              public void removeUpdate(DocumentEvent e) {
                updateColorPreview();
              }

              @Override
              public void changedUpdate(DocumentEvent e) {
                updateColorPreview();
              }
            });

    JButton changeColorButton = new JButton("Change Color...");
    changeColorButton.addActionListener(
        e -> {
          ChangeColorDialog dialog =
              new ChangeColorDialog(
                  null, rootPanel, colorHexField.getText(), ColorManager.getDefaultPaletteColor(0));
          if (dialog.showAndGet()) {
            colorHexField.setText(dialog.getSelectedHex());
          }
        });

    JButton resetColorButton = new JButton("Reset");
    resetColorButton.addActionListener(e -> colorHexField.setText(""));

    JPanel colorRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
    colorRow.add(colorPreviewSwatch);
    colorRow.add(colorHexField);
    colorRow.add(changeColorButton);
    colorRow.add(resetColorButton);

    tintSlider = new JSlider(10, 100, 60);
    tintSlider.setFocusable(false);
    tintValueLabel = new JBLabel("60%");
    tintValueLabel.setPreferredSize(
        new Dimension(JBUI.scale(40), tintValueLabel.getPreferredSize().height));
    tintSlider.addChangeListener(e -> tintValueLabel.setText(tintSlider.getValue() + "%"));

    JPanel tintRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
    tintRow.add(tintSlider);
    tintRow.add(tintValueLabel);

    alwaysUseSarosColorCheckBox =
        new JBCheckBox("Always use Saros color for editor selections (even outside sessions)");
    showContributionAnnotationsCheckBox =
        new JBCheckBox("Show contribution highlights in editor");

    // --- Session Behavior ---
    instantSessionStartCheckBox = new JBCheckBox("Prefer instant session start");
    autoStopEmptySessionCombo = new ComboBox<>(AutoStopOption.values());

    // --- Notifications & Sounds ---
    enableBalloonNotificationsCheckBox = new JBCheckBox("Show popup notifications");
    enableSoundsCheckBox = new JBCheckBox("Enable notification sounds");
    JPanel chooserAnchor = new JPanel(new BorderLayout());
    soundMessageSentRow =
        new SoundEventRow(
            "Play sound when chat message is sent", Sounds.MESSAGE_SENT, chooserAnchor);
    soundMessageReceivedRow =
        new SoundEventRow(
            "Play sound when chat message is received", Sounds.MESSAGE_RECEIVED, chooserAnchor);
    soundContactOnlineRow =
        new SoundEventRow(
            "Play sound when contact comes online", Sounds.USER_ONLINE, chooserAnchor);
    soundContactOfflineRow =
        new SoundEventRow(
            "Play sound when contact goes offline", Sounds.USER_OFFLINE, chooserAnchor);
    enableSoundsCheckBox.addActionListener(e -> updateSoundSubCheckboxStates());
    soundMessageSentRow.checkBox.addActionListener(e -> updateSoundSubCheckboxStates());
    soundMessageReceivedRow.checkBox.addActionListener(e -> updateSoundSubCheckboxStates());
    soundContactOnlineRow.checkBox.addActionListener(e -> updateSoundSubCheckboxStates());
    soundContactOfflineRow.checkBox.addActionListener(e -> updateSoundSubCheckboxStates());

    JPanel formPanel =
        FormBuilder.createFormBuilder()
            .addComponent(new TitledSeparator("XMPP Accounts"))
            .addComponent(accountsPanel)
            .addComponent(accountsNote)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(new TitledSeparator("Connection & Network"))
            .addComponent(autoConnectCheckBox)
            .addComponent(forceIbbCheckBox)
            .addComponent(networkNote)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(new TitledSeparator("Personalization & Appearance"))
            .addLabeledComponent("Display nickname:", nicknameField)
            .addLabeledComponent("User color (#RRGGBB):", colorRow)
            .addLabeledComponent("Highlight tint:", tintRow)
            .addComponent(alwaysUseSarosColorCheckBox)
            .addComponent(showContributionAnnotationsCheckBox)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(new TitledSeparator("Session Behavior"))
            .addComponent(instantSessionStartCheckBox)
            .addLabeledComponent(
                "When last participant leaves a hosted session:", autoStopEmptySessionCombo)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(new TitledSeparator("Notifications & Sounds"))
            .addComponent(enableBalloonNotificationsCheckBox)
            .addComponent(enableSoundsCheckBox)
            .addComponent(soundMessageSentRow.checkBox)
            .addComponent(soundMessageSentRow.fileRowPanel)
            .addComponent(soundMessageReceivedRow.checkBox)
            .addComponent(soundMessageReceivedRow.fileRowPanel)
            .addComponent(soundContactOnlineRow.checkBox)
            .addComponent(soundContactOnlineRow.fileRowPanel)
            .addComponent(soundContactOfflineRow.checkBox)
            .addComponent(soundContactOfflineRow.fileRowPanel)
            .addComponentFillVertically(new JPanel(), 0)
            .getPanel();
    chooserAnchor.add(formPanel, BorderLayout.CENTER);
    rootPanel = chooserAnchor;
    rootPanel.setBorder(JBUI.Borders.empty(4));

    reset();
    return rootPanel;
  }

  private void reloadAccounts() {
    accountListModel.clear();
    List<XMPPAccount> accounts = accountStore.getAllAccounts();
    for (XMPPAccount account : accounts) {
      accountListModel.addElement(account);
    }
  }

  private void addAccount() {
    try {
      XMPPAccount created = AddAccountDialog.showAndCreateAccount(null, rootPanel, accountStore);
      if (created != null) {
        reloadAccounts();
      }
    } catch (IllegalArgumentException e) {
      Messages.showErrorDialog(rootPanel, e.getMessage(), "Add XMPP Account");
    }
  }

  private void editSelectedAccount() {
    XMPPAccount selected = accountList.getSelectedValue();
    if (selected == null) {
      return;
    }
    try {
      if (AddAccountDialog.showAndEditAccount(null, rootPanel, accountStore, selected)) {
        reloadAccounts();
      }
    } catch (IllegalArgumentException e) {
      Messages.showErrorDialog(rootPanel, e.getMessage(), "Edit XMPP Account");
    }
  }

  private void setActiveAccount() {
    XMPPAccount selected = accountList.getSelectedValue();
    if (selected == null) {
      return;
    }
    accountStore.setDefaultAccount(selected);
    accountList.repaint();
  }

  private void removeSelectedAccount() {
    XMPPAccount selected = accountList.getSelectedValue();
    if (selected == null) {
      return;
    }
    String bareJid = selected.getUsername() + "@" + selected.getDomain();
    int choice =
        Messages.showYesNoDialog(
            rootPanel,
            "Remove XMPP account '" + bareJid + "'?",
            "Remove XMPP Account",
            Messages.getQuestionIcon());
    if (choice != Messages.YES) {
      return;
    }
    accountStore.deleteAccount(selected);
    reloadAccounts();
  }

  private void updateColorPreview() {
    if (colorPreviewSwatch == null || colorHexField == null) {
      return;
    }
    Color parsed = ColorManager.parseHexColor(colorHexField.getText());
    if (parsed != null) {
      colorPreviewSwatch.setOpaque(true);
      colorPreviewSwatch.setBackground(parsed);
      colorPreviewSwatch.setToolTipText(Preferences.normalizeHexColor(colorHexField.getText()));
    } else {
      colorPreviewSwatch.setOpaque(false);
      colorPreviewSwatch.setToolTipText("Default palette color");
    }
    colorPreviewSwatch.repaint();
  }

  private void updateSoundSubCheckboxStates() {
    if (enableSoundsCheckBox == null) {
      return;
    }
    boolean enabled = enableSoundsCheckBox.isSelected();
    soundMessageSentRow.setEnabledState(enabled);
    soundMessageReceivedRow.setEnabledState(enabled);
    soundContactOnlineRow.setEnabledState(enabled);
    soundContactOfflineRow.setEnabledState(enabled);
  }

  @Override
  public boolean isModified() {
    if (forceIbbCheckBox == null) {
      return false;
    }
    ensureInjected();
    String currentHex = intellijPreferences.getFavoriteColorHex();
    String enteredHex = colorHexField.getText().trim();
    String currentNick = intellijPreferences.getLocalNickname();
    String enteredNick = nicknameField.getText().trim();
    AutoStopOption selectedAutoStop = (AutoStopOption) autoStopEmptySessionCombo.getSelectedItem();
    String enteredAutoStop =
        selectedAutoStop != null ? selectedAutoStop.value : IntelliJPreferences.AUTO_STOP_PROMPT;
    return forceIbbCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS)
        || autoConnectCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.AUTO_CONNECT)
        || instantSessionStartCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED)
        || !enteredAutoStop.equals(intellijPreferences.getAutoStopEmptySession())
        || alwaysUseSarosColorCheckBox.isSelected()
            != intellijPreferences.isAlwaysUseSarosColorForSelections()
        || showContributionAnnotationsCheckBox.isSelected()
            != intellijPreferences.isShowContributionAnnotations()
        || enableBalloonNotificationsCheckBox.isSelected()
            != intellijPreferences.isBalloonNotificationEnabled()
        || enableSoundsCheckBox.isSelected() != intellijPreferences.isSoundEnabled()
        || soundMessageSentRow.checkBox.isSelected()
            != intellijPreferences.isSoundPlayEventMessageSent()
        || soundMessageReceivedRow.checkBox.isSelected()
            != intellijPreferences.isSoundPlayEventMessageReceived()
        || soundContactOnlineRow.checkBox.isSelected()
            != intellijPreferences.isSoundPlayEventContactOnline()
        || soundContactOfflineRow.checkBox.isSelected()
            != intellijPreferences.isSoundPlayEventContactOffline()
        || !soundMessageSentRow
            .pathField
            .getText()
            .trim()
            .equals(intellijPreferences.getSoundFileMessageSent())
        || !soundMessageReceivedRow
            .pathField
            .getText()
            .trim()
            .equals(intellijPreferences.getSoundFileMessageReceived())
        || !soundContactOnlineRow
            .pathField
            .getText()
            .trim()
            .equals(intellijPreferences.getSoundFileContactOnline())
        || !soundContactOfflineRow
            .pathField
            .getText()
            .trim()
            .equals(intellijPreferences.getSoundFileContactOffline())
        || !enteredNick.equals(currentNick == null ? "" : currentNick)
        || !enteredHex.equalsIgnoreCase(currentHex == null ? "" : currentHex)
        || (tintSlider != null
            && tintSlider.getValue() != intellijPreferences.getHighlightTintPercent());
  }

  @Override
  public void apply() throws ConfigurationException {
    ensureInjected();
    String rawHex = colorHexField.getText().trim();
    String normalizedHex = Preferences.normalizeHexColor(rawHex);
    if (!rawHex.isEmpty() && normalizedHex.isEmpty()) {
      throw new ConfigurationException(
          "User color must be a valid hex color (#RRGGBB) or empty: " + rawHex);
    }

    preferenceStore.setValue(
        PreferenceConstants.FORCE_IBB_CONNECTIONS, forceIbbCheckBox.isSelected());
    preferenceStore.setValue(PreferenceConstants.AUTO_CONNECT, autoConnectCheckBox.isSelected());
    preferenceStore.setValue(
        PreferenceConstants.INSTANT_SESSION_START_PREFERRED,
        instantSessionStartCheckBox.isSelected());

    AutoStopOption selectedAutoStop = (AutoStopOption) autoStopEmptySessionCombo.getSelectedItem();
    intellijPreferences.setAutoStopEmptySession(
        selectedAutoStop != null ? selectedAutoStop.value : IntelliJPreferences.AUTO_STOP_PROMPT);

    intellijPreferences.setLocalNickname(nicknameField.getText().trim());
    intellijPreferences.setFavoriteColorHex(normalizedHex);
    intellijPreferences.setAlwaysUseSarosColorForSelections(alwaysUseSarosColorCheckBox.isSelected());
    intellijPreferences.setShowContributionAnnotations(
        showContributionAnnotationsCheckBox.isSelected());
    if (tintSlider != null) {
      intellijPreferences.setHighlightTintPercent(tintSlider.getValue());
    }
    colorHexField.setText(normalizedHex);

    intellijPreferences.setBalloonNotificationEnabled(
        enableBalloonNotificationsCheckBox.isSelected());
    intellijPreferences.setSoundEnabled(enableSoundsCheckBox.isSelected());
    intellijPreferences.setSoundPlayEventMessageSent(soundMessageSentRow.checkBox.isSelected());
    intellijPreferences.setSoundPlayEventMessageReceived(
        soundMessageReceivedRow.checkBox.isSelected());
    intellijPreferences.setSoundPlayEventContactOnline(soundContactOnlineRow.checkBox.isSelected());
    intellijPreferences.setSoundPlayEventContactOffline(
        soundContactOfflineRow.checkBox.isSelected());

    String sentPath = soundMessageSentRow.pathField.getText().trim();
    String receivedPath = soundMessageReceivedRow.pathField.getText().trim();
    String onlinePath = soundContactOnlineRow.pathField.getText().trim();
    String offlinePath = soundContactOfflineRow.pathField.getText().trim();
    intellijPreferences.setSoundFileMessageSent(sentPath);
    intellijPreferences.setSoundFileMessageReceived(receivedPath);
    intellijPreferences.setSoundFileContactOnline(onlinePath);
    intellijPreferences.setSoundFileContactOffline(offlinePath);
    soundMessageSentRow.pathField.setText(sentPath);
    soundMessageReceivedRow.pathField.setText(receivedPath);
    soundContactOnlineRow.pathField.setText(onlinePath);
    soundContactOfflineRow.pathField.setText(offlinePath);

    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, normalizedHex.isEmpty() ? null : normalizedHex);
    }

    if (sessionManager != null) {
      ISarosSession session = sessionManager.getSession();
      if (session != null) {
        AnnotationManager annotationManager = session.getComponent(AnnotationManager.class);
        if (annotationManager != null) {
          annotationManager.reloadAnnotations();
        }
      }
    }

    LocalSelectionHighlighterManager.getInstance().refreshAll();
    saros.intellij.ui.tree.SessionAndContactsTreeView.refreshAllOpenViews();
    saros.intellij.ui.SarosChatToolWindowFactory.refreshAllOpenChatPanels();
  }

  @Override
  public void reset() {
    if (forceIbbCheckBox == null) {
      return;
    }
    ensureInjected();
    reloadAccounts();

    autoConnectCheckBox.setSelected(preferenceStore.getBoolean(PreferenceConstants.AUTO_CONNECT));
    forceIbbCheckBox.setSelected(
        preferenceStore.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));

    nicknameField.setText(intellijPreferences.getLocalNickname());
    String savedHex = intellijPreferences.getFavoriteColorHex();
    colorHexField.setText(savedHex == null ? "" : savedHex);
    if (tintSlider != null && tintValueLabel != null) {
      int tint = intellijPreferences.getHighlightTintPercent();
      tintSlider.setValue(tint);
      tintValueLabel.setText(tint + "%");
    }
    alwaysUseSarosColorCheckBox.setSelected(intellijPreferences.isAlwaysUseSarosColorForSelections());
    showContributionAnnotationsCheckBox.setSelected(
        intellijPreferences.isShowContributionAnnotations());

    instantSessionStartCheckBox.setSelected(
        preferenceStore.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED));
    autoStopEmptySessionCombo.setSelectedItem(
        AutoStopOption.fromValue(intellijPreferences.getAutoStopEmptySession()));

    enableBalloonNotificationsCheckBox.setSelected(
        intellijPreferences.isBalloonNotificationEnabled());
    enableSoundsCheckBox.setSelected(intellijPreferences.isSoundEnabled());
    soundMessageSentRow.checkBox.setSelected(intellijPreferences.isSoundPlayEventMessageSent());
    soundMessageReceivedRow.checkBox.setSelected(
        intellijPreferences.isSoundPlayEventMessageReceived());
    soundContactOnlineRow.checkBox.setSelected(intellijPreferences.isSoundPlayEventContactOnline());
    soundContactOfflineRow.checkBox.setSelected(
        intellijPreferences.isSoundPlayEventContactOffline());
    soundMessageSentRow.pathField.setText(intellijPreferences.getSoundFileMessageSent());
    soundMessageReceivedRow.pathField.setText(intellijPreferences.getSoundFileMessageReceived());
    soundContactOnlineRow.pathField.setText(intellijPreferences.getSoundFileContactOnline());
    soundContactOfflineRow.pathField.setText(intellijPreferences.getSoundFileContactOffline());
    updateSoundSubCheckboxStates();
    updateColorPreview();
  }

  @Override
  public void disposeUIResources() {
    rootPanel = null;
    accountListModel = null;
    accountList = null;
    autoConnectCheckBox = null;
    forceIbbCheckBox = null;
    nicknameField = null;
    colorPreviewSwatch = null;
    colorHexField = null;
    tintSlider = null;
    tintValueLabel = null;
    alwaysUseSarosColorCheckBox = null;
    showContributionAnnotationsCheckBox = null;
    instantSessionStartCheckBox = null;
    autoStopEmptySessionCombo = null;
    enableBalloonNotificationsCheckBox = null;
    enableSoundsCheckBox = null;
    soundMessageSentRow = null;
    soundMessageReceivedRow = null;
    soundContactOnlineRow = null;
    soundContactOfflineRow = null;
  }
}
