package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.communication.InfoManager;
import saros.context.ContainerContext;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.editor.annotations.AnnotationManager;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

/**
 * Reusable dialog for selecting a custom Saros participant color using an embedded {@link
 * JColorChooser} synchronized live with a {@code #RRGGBB} hex text field and preview swatch.
 */
public class ChangeColorDialog extends DialogWrapper {

  private final Color defaultColor;
  private final JColorChooser colorChooser;
  private final JPanel previewSwatch;
  private final JBTextField hexField;

  private boolean updatingFromPicker;
  private boolean updatingFromField;

  public ChangeColorDialog(
      @Nullable Project project,
      @Nullable Component parent,
      @Nullable String initialHex,
      @NotNull Color defaultColor) {
    super(project, parent, false, IdeModalityType.IDE);
    this.defaultColor = defaultColor;

    Color parsedInitial = ColorManager.parseHexColor(initialHex);
    Color startColor = parsedInitial != null ? parsedInitial : defaultColor;

    setTitle("Change Saros User Color");

    colorChooser = new JColorChooser(startColor);
    colorChooser.setPreviewPanel(new JPanel());

    previewSwatch = new JPanel();
    previewSwatch.setPreferredSize(new Dimension(32, 24));
    previewSwatch.setMinimumSize(new Dimension(32, 24));
    previewSwatch.setBorder(BorderFactory.createLineBorder(Color.GRAY));
    previewSwatch.setOpaque(true);
    previewSwatch.setBackground(startColor);

    hexField = new JBTextField(9);
    hexField.setText(parsedInitial != null ? ColorManager.toHexString(parsedInitial) : "");
    updatePreviewTooltip();

    colorChooser
        .getSelectionModel()
        .addChangeListener(
            e -> {
              if (updatingFromField) {
                return;
              }
              Color picked = colorChooser.getColor();
              if (picked == null) {
                return;
              }
              updatingFromPicker = true;
              try {
                hexField.setText(ColorManager.toHexString(picked));
                previewSwatch.setOpaque(true);
                previewSwatch.setBackground(picked);
                updatePreviewTooltip();
                previewSwatch.repaint();
              } finally {
                updatingFromPicker = false;
              }
            });

    hexField
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent e) {
                syncFromHexField();
              }

              @Override
              public void removeUpdate(DocumentEvent e) {
                syncFromHexField();
              }

              @Override
              public void changedUpdate(DocumentEvent e) {
                syncFromHexField();
              }
            });

    init();
  }

  private void syncFromHexField() {
    if (updatingFromPicker) {
      return;
    }
    String raw = hexField.getText().trim();
    Color parsed = ColorManager.parseHexColor(raw);
    updatingFromField = true;
    try {
      if (parsed != null) {
        colorChooser.setColor(parsed);
        previewSwatch.setOpaque(true);
        previewSwatch.setBackground(parsed);
      } else if (raw.isEmpty()) {
        colorChooser.setColor(defaultColor);
        previewSwatch.setOpaque(true);
        previewSwatch.setBackground(defaultColor);
      }
      updatePreviewTooltip();
      previewSwatch.repaint();
    } finally {
      updatingFromField = false;
    }
  }

  private void updatePreviewTooltip() {
    String normalized = Preferences.normalizeHexColor(hexField.getText());
    previewSwatch.setToolTipText(normalized.isEmpty() ? "Default palette color" : normalized);
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel root = new JPanel(new BorderLayout(8, 8));
    root.add(colorChooser, BorderLayout.CENTER);

    JButton resetButton = new JButton("Reset");
    resetButton.addActionListener(
        e -> {
          updatingFromField = true;
          try {
            colorChooser.setColor(defaultColor);
            previewSwatch.setOpaque(true);
            previewSwatch.setBackground(defaultColor);
            hexField.setText("");
            updatePreviewTooltip();
            previewSwatch.repaint();
          } finally {
            updatingFromField = false;
          }
        });

    JPanel hexRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
    hexRow.add(new JBLabel("Hex (#RRGGBB):"));
    hexRow.add(previewSwatch);
    hexRow.add(hexField);
    hexRow.add(resetButton);
    root.add(hexRow, BorderLayout.SOUTH);

    return root;
  }

  @Override
  protected @Nullable ValidationInfo doValidate() {
    String raw = hexField.getText().trim();
    if (!raw.isEmpty() && Preferences.normalizeHexColor(raw).isEmpty()) {
      return new ValidationInfo("Enter a valid hex color (#RRGGBB) or leave empty.", hexField);
    }
    return null;
  }

  /**
   * Returns the normalized {@code #RRGGBB} hex string selected by the user, or {@code ""} if reset
   * to the default palette color.
   */
  @NotNull
  public String getSelectedHex() {
    return Preferences.normalizeHexColor(hexField.getText());
  }

  /**
   * Opens {@link ChangeColorDialog} for the local user, persists the chosen color to preferences,
   * publishes it via {@link InfoManager}, reloads active editor annotations, and runs {@code
   * afterApply} if provided.
   *
   * @return {@code true} if the user confirmed with OK, {@code false} if canceled.
   */
  public static boolean showAndApply(
      @Nullable Project project,
      @Nullable Component parent,
      @Nullable User localUser,
      @Nullable Runnable afterApply) {
    ContainerContext context;
    try {
      context = IntellijApplicationLifecycle.getInstance().getSarosContext();
    } catch (RuntimeException ignored) {
      return false;
    }

    IntelliJPreferences preferences = context.getComponent(IntelliJPreferences.class);
    InfoManager infoManager = context.getComponent(InfoManager.class);
    ISarosSessionManager sessionManager = context.getComponent(ISarosSessionManager.class);

    String initialHex = preferences != null ? preferences.getFavoriteColorHex() : "";
    Color defaultColor =
        localUser != null
            ? ColorManager.getDefaultPaletteColor(localUser.getColorID())
            : ColorManager.getDefaultPaletteColor(0);

    ChangeColorDialog dialog = new ChangeColorDialog(project, parent, initialHex, defaultColor);
    if (!dialog.showAndGet()) {
      return false;
    }

    String hex = dialog.getSelectedHex();
    if (preferences != null) {
      preferences.setFavoriteColorHex(hex);
    }
    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, hex.isEmpty() ? null : hex);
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

    if (afterApply != null) {
      afterApply.run();
    }
    return true;
  }
}
