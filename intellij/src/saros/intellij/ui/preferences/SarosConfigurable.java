package saros.intellij.ui.preferences;

import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.account.XMPPAccount;
import saros.account.XMPPAccountStore;
import saros.communication.InfoManager;
import saros.intellij.SarosComponent;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.net.xmpp.JID;
import saros.preferences.IPreferenceStore;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;

/**
 * IntelliJ Settings page under {@code Settings -> Tools -> Saros} exposing XMPP account management,
 * network/transfer options, and general/sound preferences.
 */
public class SarosConfigurable implements SearchableConfigurable {

  private static final String ID = "saros.settings";
  private static final String DISPLAY_NAME = "Saros";

  @Inject private XMPPAccountStore accountStore;
  @Inject private IPreferenceStore preferenceStore;
  @Inject private IntelliJPreferences intellijPreferences;
  @Inject private InfoManager infoManager;

  private JPanel rootPanel;
  private DefaultListModel<XMPPAccount> accountListModel;
  private JBList<XMPPAccount> accountList;

  private JBCheckBox forceIbbCheckBox;

  private JBCheckBox enableSoundsCheckBox;
  private JBCheckBox autoConnectCheckBox;
  private JBCheckBox instantSessionStartCheckBox;
  private JPanel colorPreviewSwatch;
  private JBTextField colorHexField;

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

    rootPanel = new JPanel();
    rootPanel.setLayout(new BoxLayout(rootPanel, BoxLayout.Y_AXIS));

    // --- XMPP Accounts ---
    JPanel accountsPanel = new JPanel(new BorderLayout(8, 8));
    accountsPanel.setBorder(BorderFactory.createTitledBorder("XMPP Accounts"));

    accountListModel = new DefaultListModel<>();
    accountList = new JBList<>(accountListModel);
    accountList.setCellRenderer(
        (list, value, index, isSelected, cellHasFocus) -> {
          String text = value.getUsername() + "@" + value.getDomain();
          if (value.equals(accountStore.getDefaultAccount())) {
            text += " (active)";
          }
          JBLabel label = new JBLabel(text);
          label.setOpaque(true);
          label.setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
          label.setForeground(isSelected ? list.getSelectionForeground() : list.getForeground());
          label.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
          return label;
        });
    JBScrollPane listScroll = new JBScrollPane(accountList);
    listScroll.setPreferredSize(new Dimension(400, 100));
    accountsPanel.add(listScroll, BorderLayout.CENTER);

    JPanel accountButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    JButton addButton = new JButton("Add...");
    addButton.addActionListener(e -> addAccount());
    JButton setActiveButton = new JButton("Set Active");
    setActiveButton.addActionListener(e -> setActiveAccount());
    JButton removeButton = new JButton("Remove");
    removeButton.addActionListener(e -> removeSelectedAccount());
    accountButtons.add(addButton);
    accountButtons.add(setActiveButton);
    accountButtons.add(removeButton);
    accountsPanel.add(accountButtons, BorderLayout.SOUTH);

    // --- Network ---
    forceIbbCheckBox = new JBCheckBox("Force IBB (In-Band Bytestream) file transfer");

    JPanel networkPanel =
        FormBuilder.createFormBuilder()
            .addComponent(forceIbbCheckBox)
            .addComponent(
                new JBLabel(
                    "Transfers always relay through your XMPP server (mediated SOCKS5 proxy when available, falling back to IBB)."))
            .getPanel();
    networkPanel.setBorder(BorderFactory.createTitledBorder("Network"));

    // --- General / Sounds / Color ---
    enableSoundsCheckBox = new JBCheckBox("Enable notification sounds");
    autoConnectCheckBox = new JBCheckBox("Auto-connect on startup (when supported)");
    instantSessionStartCheckBox = new JBCheckBox("Prefer instant session start");

    colorPreviewSwatch = new JPanel();
    colorPreviewSwatch.setPreferredSize(new Dimension(28, 22));
    colorPreviewSwatch.setMinimumSize(new Dimension(28, 22));
    colorPreviewSwatch.setBorder(BorderFactory.createLineBorder(Color.GRAY));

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

    JButton chooseColorButton = new JButton("Choose...");
    chooseColorButton.addActionListener(
        e -> {
          Color initial = ColorManager.parseHexColor(colorHexField.getText());
          Color picked =
              JColorChooser.showDialog(
                  rootPanel,
                  "Choose Saros User Color",
                  initial != null ? initial : new Color(0x4A, 0x90, 0xE2));
          if (picked != null) {
            colorHexField.setText(
                String.format("#%02X%02X%02X", picked.getRed(), picked.getGreen(), picked.getBlue()));
          }
        });

    JButton resetColorButton = new JButton("Reset");
    resetColorButton.addActionListener(e -> colorHexField.setText(""));

    JPanel colorRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    colorRow.add(colorPreviewSwatch);
    colorRow.add(colorHexField);
    colorRow.add(chooseColorButton);
    colorRow.add(resetColorButton);

    JPanel generalPanel =
        FormBuilder.createFormBuilder()
            .addComponent(enableSoundsCheckBox)
            .addComponent(autoConnectCheckBox)
            .addComponent(instantSessionStartCheckBox)
            .addLabeledComponent("User color (#RRGGBB):", colorRow)
            .getPanel();
    generalPanel.setBorder(BorderFactory.createTitledBorder("General"));

    rootPanel.add(accountsPanel);
    rootPanel.add(Box.createVerticalStrut(8));
    rootPanel.add(networkPanel);
    rootPanel.add(Box.createVerticalStrut(8));
    rootPanel.add(generalPanel);
    rootPanel.add(Box.createVerticalGlue());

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
    String jidInput =
        Messages.showInputDialog(
            rootPanel, "Enter XMPP JID (user@domain):", "Add XMPP Account", null);
    if (jidInput == null || jidInput.trim().isEmpty()) {
      return;
    }
    JID jid = new JID(jidInput.trim());
    if (!jid.isValid() || jid.getName().isEmpty()) {
      Messages.showErrorDialog(rootPanel, "Invalid JID: " + jidInput, "Add XMPP Account");
      return;
    }
    String password =
        Messages.showPasswordDialog("Enter password for " + jidInput + ":", "Password");
    if (password == null || password.isEmpty()) {
      return;
    }
    String server =
        Messages.showInputDialog(
            rootPanel,
            "Optional server hostname (leave blank for DNS lookup):",
            "XMPP Server",
            null);
    if (server == null) {
      return;
    }
    int port = 0;
    if (!server.trim().isEmpty()) {
      String portText =
          Messages.showInputDialog(rootPanel, "Server port (0 for default):", "Server Port", null);
      if (portText == null) {
        return;
      }
      try {
        port = Integer.parseInt(portText.trim());
      } catch (NumberFormatException e) {
        Messages.showErrorDialog(rootPanel, "Invalid port: " + portText, "Add XMPP Account");
        return;
      }
    }
    try {
      accountStore.createAccount(
          jid.getName(), password, jid.getDomain(), server.trim(), port, true, true);
      reloadAccounts();
    } catch (IllegalArgumentException e) {
      Messages.showErrorDialog(rootPanel, e.getMessage(), "Add XMPP Account");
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

  @Override
  public boolean isModified() {
    if (forceIbbCheckBox == null) {
      return false;
    }
    ensureInjected();
    String currentHex = intellijPreferences.getFavoriteColorHex();
    String enteredHex = colorHexField.getText().trim();
    return forceIbbCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS)
        || enableSoundsCheckBox.isSelected() != intellijPreferences.isSoundEnabled()
        || autoConnectCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.AUTO_CONNECT)
        || instantSessionStartCheckBox.isSelected()
            != preferenceStore.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED)
        || !enteredHex.equalsIgnoreCase(currentHex == null ? "" : currentHex);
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

    intellijPreferences.setSoundEnabled(enableSoundsCheckBox.isSelected());
    preferenceStore.setValue(PreferenceConstants.AUTO_CONNECT, autoConnectCheckBox.isSelected());
    preferenceStore.setValue(
        PreferenceConstants.INSTANT_SESSION_START_PREFERRED,
        instantSessionStartCheckBox.isSelected());
    intellijPreferences.setFavoriteColorHex(normalizedHex);
    colorHexField.setText(normalizedHex);

    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, normalizedHex.isEmpty() ? null : normalizedHex);
    }
  }

  @Override
  public void reset() {
    if (forceIbbCheckBox == null) {
      return;
    }
    ensureInjected();
    reloadAccounts();

    forceIbbCheckBox.setSelected(
        preferenceStore.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS));

    enableSoundsCheckBox.setSelected(intellijPreferences.isSoundEnabled());
    autoConnectCheckBox.setSelected(preferenceStore.getBoolean(PreferenceConstants.AUTO_CONNECT));
    instantSessionStartCheckBox.setSelected(
        preferenceStore.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED));
    String savedHex = intellijPreferences.getFavoriteColorHex();
    colorHexField.setText(savedHex == null ? "" : savedHex);
    updateColorPreview();
  }

  @Override
  public void disposeUIResources() {
    rootPanel = null;
    accountListModel = null;
    accountList = null;
    forceIbbCheckBox = null;
    enableSoundsCheckBox = null;
    autoConnectCheckBox = null;
    instantSessionStartCheckBox = null;
    colorPreviewSwatch = null;
    colorHexField = null;
  }
}
