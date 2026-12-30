package saros.intellij.ui.dialogs;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.JBColor;
import com.intellij.ui.SideBorder;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSlider;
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
 * Native IntelliJ dialog for choosing a custom Saros participant color with curated palette
 * swatches, RGB sliders, live-synced {@code #RRGGBB} hex input, and a dark/light editor tint
 * preview.
 */
public class ChangeColorDialog extends DialogWrapper {

  private static final Color DARK_EDITOR_BG = new Color(0x2B, 0x2D, 0x30);
  private static final Color LIGHT_EDITOR_BG = new Color(0xFF, 0xFF, 0xFF);

  private static final Color[] PRESET_COLORS = {
    ColorManager.getDefaultPaletteColor(0),
    ColorManager.getDefaultPaletteColor(1),
    ColorManager.getDefaultPaletteColor(2),
    ColorManager.getDefaultPaletteColor(3),
    ColorManager.getDefaultPaletteColor(4),
    new Color(0xE0, 0x6C, 0x75),
    new Color(0xE5, 0xC0, 0x7B),
    new Color(0x98, 0xC3, 0x79),
    new Color(0x56, 0xB6, 0xC2),
    new Color(0x61, 0xAF, 0xEF),
    new Color(0xC6, 0x78, 0xDD),
    new Color(0xF7, 0x8C, 0x6C)
  };

  private final Color defaultColor;
  private final JSlider redSlider;
  private final JSlider greenSlider;
  private final JSlider blueSlider;
  private final JBLabel redValue;
  private final JBLabel greenValue;
  private final JBLabel blueValue;
  private final JPanel previewSwatch;
  private final JBTextField hexField;
  private final JBLabel darkSelectionPreview;
  private final JBLabel darkContribPreview;
  private final JBLabel lightSelectionPreview;
  private final JBLabel lightContribPreview;

  private Color currentColor;
  private boolean updating;

  public ChangeColorDialog(
      @Nullable Project project,
      @Nullable Component parent,
      @Nullable String initialHex,
      @NotNull Color defaultColor) {
    super(project, parent, false, IdeModalityType.IDE);
    this.defaultColor = defaultColor;

    Color parsedInitial = ColorManager.parseHexColor(initialHex);
    this.currentColor = parsedInitial != null ? parsedInitial : defaultColor;

    setTitle("Change Saros User Color");

    redSlider = createSlider(currentColor.getRed());
    greenSlider = createSlider(currentColor.getGreen());
    blueSlider = createSlider(currentColor.getBlue());
    redValue = new JBLabel(String.valueOf(currentColor.getRed()));
    greenValue = new JBLabel(String.valueOf(currentColor.getGreen()));
    blueValue = new JBLabel(String.valueOf(currentColor.getBlue()));

    previewSwatch = new JPanel();
    previewSwatch.setPreferredSize(new Dimension(JBUI.scale(32), JBUI.scale(24)));
    previewSwatch.setMinimumSize(new Dimension(JBUI.scale(32), JBUI.scale(24)));
    previewSwatch.setBorder(IdeBorderFactory.createBorder(SideBorder.ALL));
    previewSwatch.setOpaque(true);

    hexField = new JBTextField(9);
    hexField.setText(parsedInitial != null ? ColorManager.toHexString(parsedInitial) : "");

    darkSelectionPreview = createPreviewLabel(" Selection (60%) ", new Color(0xBC, 0xBE, 0xC4));
    darkContribPreview = createPreviewLabel(" Contribution (35%) ", new Color(0xBC, 0xBE, 0xC4));
    lightSelectionPreview = createPreviewLabel(" Selection (60%) ", new Color(0x1E, 0x1F, 0x22));
    lightContribPreview = createPreviewLabel(" Contribution (35%) ", new Color(0x1E, 0x1F, 0x22));

    redSlider.addChangeListener(e -> syncFromSliders());
    greenSlider.addChangeListener(e -> syncFromSliders());
    blueSlider.addChangeListener(e -> syncFromSliders());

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

    updatePreviews();
    init();
  }

  private static JSlider createSlider(int initial) {
    JSlider slider = new JSlider(0, 255, initial);
    slider.setPaintTicks(false);
    slider.setFocusable(false);
    return slider;
  }

  private static JBLabel createPreviewLabel(@NotNull String text, @NotNull Color fg) {
    JBLabel label = new JBLabel(text);
    label.setOpaque(true);
    label.setForeground(fg);
    label.setBorder(JBUI.Borders.empty(4, 6));
    return label;
  }

  private void setColorInternal(@NotNull Color color, boolean updateHexField) {
    updating = true;
    try {
      currentColor = color;
      redSlider.setValue(color.getRed());
      greenSlider.setValue(color.getGreen());
      blueSlider.setValue(color.getBlue());
      redValue.setText(String.valueOf(color.getRed()));
      greenValue.setText(String.valueOf(color.getGreen()));
      blueValue.setText(String.valueOf(color.getBlue()));
      if (updateHexField) {
        hexField.setText(ColorManager.toHexString(color));
      }
      updatePreviews();
    } finally {
      updating = false;
    }
  }

  private void syncFromSliders() {
    if (updating) {
      return;
    }
    setColorInternal(
        new Color(redSlider.getValue(), greenSlider.getValue(), blueSlider.getValue()), true);
  }

  private void syncFromHexField() {
    if (updating) {
      return;
    }
    String raw = hexField.getText().trim();
    Color parsed = ColorManager.parseHexColor(raw);
    if (parsed != null) {
      setColorInternal(parsed, false);
    } else if (raw.isEmpty()) {
      setColorInternal(defaultColor, false);
    }
  }

  private void updatePreviews() {
    previewSwatch.setBackground(currentColor);
    String normalized = Preferences.normalizeHexColor(hexField.getText());
    previewSwatch.setToolTipText(normalized.isEmpty() ? "Default palette color" : normalized);
    previewSwatch.repaint();

    darkSelectionPreview.setBackground(
        ColorManager.blendColors(DARK_EDITOR_BG, currentColor, ColorManager.SELECTION_BLEND_RATIO));
    darkContribPreview.setBackground(
        ColorManager.blendColors(
            DARK_EDITOR_BG, currentColor, ColorManager.CONTRIBUTION_BLEND_RATIO));
    lightSelectionPreview.setBackground(
        ColorManager.blendColors(
            LIGHT_EDITOR_BG, currentColor, ColorManager.SELECTION_BLEND_RATIO));
    lightContribPreview.setBackground(
        ColorManager.blendColors(
            LIGHT_EDITOR_BG, currentColor, ColorManager.CONTRIBUTION_BLEND_RATIO));
  }

  @Override
  protected @Nullable JComponent createCenterPanel() {
    JPanel root = new JPanel();
    root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
    root.setBorder(JBUI.Borders.empty(4));

    // Curated swatches
    JPanel swatchGrid = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(4)));
    swatchGrid.setBorder(IdeBorderFactory.createTitledBorder("Palette"));
    for (Color preset : PRESET_COLORS) {
      JPanel swatch = new JPanel();
      swatch.setPreferredSize(new Dimension(JBUI.scale(24), JBUI.scale(24)));
      swatch.setBackground(preset);
      swatch.setBorder(BorderFactory.createLineBorder(new JBColor(new Color(0, 0, 0, 70), new Color(255, 255, 255, 70)), 1));
      swatch.setToolTipText(ColorManager.toHexString(preset));
      swatch.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
      swatch.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
              setColorInternal(preset, true);
            }
          });
      swatchGrid.add(swatch);
    }

    // RGB sliders
    JPanel slidersPanel =
        FormBuilder.createFormBuilder()
            .addLabeledComponent("R:", wrapSlider(redSlider, redValue))
            .addLabeledComponent("G:", wrapSlider(greenSlider, greenValue))
            .addLabeledComponent("B:", wrapSlider(blueSlider, blueValue))
            .getPanel();
    slidersPanel.setBorder(IdeBorderFactory.createTitledBorder("Adjust Color"));

    // Hex row
    JButton resetButton = new JButton("Reset");
    resetButton.addActionListener(
        e -> {
          updating = true;
          try {
            hexField.setText("");
            currentColor = defaultColor;
            redSlider.setValue(defaultColor.getRed());
            greenSlider.setValue(defaultColor.getGreen());
            blueSlider.setValue(defaultColor.getBlue());
            redValue.setText(String.valueOf(defaultColor.getRed()));
            greenValue.setText(String.valueOf(defaultColor.getGreen()));
            blueValue.setText(String.valueOf(defaultColor.getBlue()));
            updatePreviews();
          } finally {
            updating = false;
          }
        });

    JPanel hexRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(2)));
    hexRow.add(new JBLabel("Hex (#RRGGBB):"));
    hexRow.add(previewSwatch);
    hexRow.add(hexField);
    hexRow.add(resetButton);

    // Editor highlight tint preview
    JPanel darkBox = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(6)));
    darkBox.setBackground(DARK_EDITOR_BG);
    darkBox.add(new JBLabel("Dark:") {{ setForeground(new Color(0xBC, 0xBE, 0xC4)); }});
    darkBox.add(darkSelectionPreview);
    darkBox.add(darkContribPreview);

    JPanel lightBox = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(6)));
    lightBox.setBackground(LIGHT_EDITOR_BG);
    lightBox.add(new JBLabel("Light:") {{ setForeground(new Color(0x1E, 0x1F, 0x22)); }});
    lightBox.add(lightSelectionPreview);
    lightBox.add(lightContribPreview);

    JPanel previewPanel = new JPanel(new GridLayout(2, 1, 0, JBUI.scale(4)));
    previewPanel.setBorder(IdeBorderFactory.createTitledBorder("Editor Highlight Preview"));
    previewPanel.add(darkBox);
    previewPanel.add(lightBox);

    root.add(swatchGrid);
    root.add(Box.createVerticalStrut(JBUI.scale(6)));
    root.add(slidersPanel);
    root.add(Box.createVerticalStrut(JBUI.scale(4)));
    root.add(hexRow);
    root.add(Box.createVerticalStrut(JBUI.scale(6)));
    root.add(previewPanel);

    return root;
  }

  private static JPanel wrapSlider(@NotNull JSlider slider, @NotNull JBLabel readout) {
    JPanel row = new JPanel(new BorderLayout(JBUI.scale(8), 0));
    readout.setPreferredSize(new Dimension(JBUI.scale(28), readout.getPreferredSize().height));
    row.add(slider, BorderLayout.CENTER);
    row.add(readout, BorderLayout.EAST);
    return row;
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
        saros.editor.IEditorManager editorManager =
            IntellijApplicationLifecycle.getInstance()
                .getSarosContext()
                .getComponent(saros.editor.IEditorManager.class);
        if (editorManager instanceof saros.intellij.editor.EditorManager) {
          ((saros.intellij.editor.EditorManager) editorManager).refreshLocalSelectionColors();
        }
      }
    }
    saros.intellij.editor.LocalSelectionHighlighterManager.getInstance().refreshAll();

    if (afterApply != null) {
      afterApply.run();
    }
    return true;
  }
}
