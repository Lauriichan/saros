package saros.ui.wizards.pages;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MouseAdapter;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.ColorDialog;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Scale;
import org.eclipse.swt.widgets.Text;
import saros.editor.annotations.SarosAnnotation;
import saros.editor.colorstorage.UserColorID;
import saros.preferences.Preferences;

/**
 * Modern Saros user color picker wizard page with 12 curated vibrant preset swatches (2x6 grid),
 * live RGB sliders, bidirectionally synced {@code #RRGGBB} hex field, system {@link ColorDialog}
 * picker, reset button, and a live 60%/35% dark &amp; light editor highlight tint preview.
 */
public class ColorChooserWizardPage extends WizardPage {

  private static final RGB DARK_EDITOR_BG = new RGB(43, 45, 48);
  private static final RGB DARK_EDITOR_FG = new RGB(220, 220, 220);
  private static final RGB LIGHT_EDITOR_BG = new RGB(255, 255, 255);
  private static final RGB LIGHT_EDITOR_FG = new RGB(30, 30, 30);

  /** 12 curated vibrant presets matching IntelliJ's {@code ChangeColorDialog}. */
  private static final RGB[] PRESET_COLORS = {
    new RGB(141, 206, 231), // Saros default 1
    new RGB(191, 187, 130), // Saros default 2
    new RGB(186, 220, 81), // Saros default 3
    new RGB(237, 237, 169), // Saros default 4
    new RGB(137, 180, 178), // Saros default 5
    new RGB(0xE0, 0x6C, 0x75), // Coral Red
    new RGB(0xE5, 0xC0, 0x7B), // Warm Amber
    new RGB(0x98, 0xC3, 0x79), // Soft Green
    new RGB(0x56, 0xB6, 0xC2), // Cyan Teal
    new RGB(0x61, 0xAF, 0xEF), // Sky Blue
    new RGB(0xC6, 0x78, 0xDD), // Orchid Purple
    new RGB(0xF7, 0x8C, 0x6C) // Peach Orange
  };

  private static final RGB DEFAULT_RGB = PRESET_COLORS[0];

  private int selectedColor = UserColorID.UNKNOWN;
  private String selectedHexColor;
  private RGB currentRgb;
  private boolean updating;

  private final List<Color> staticColors = new ArrayList<>();
  private final List<Color> dynamicColors = new ArrayList<>();
  private final List<Canvas> swatchCanvases = new ArrayList<>();

  private Scale redScale;
  private Scale greenScale;
  private Scale blueScale;
  private Label redValueLabel;
  private Label greenValueLabel;
  private Label blueValueLabel;
  private Text hexColorText;
  private Canvas previewSwatch;
  private Canvas darkPreviewCanvas;
  private Canvas lightPreviewCanvas;

  public ColorChooserWizardPage(boolean hideUnavailableColors) {
    this(hideUnavailableColors, "");
  }

  public ColorChooserWizardPage(boolean hideUnavailableColors, String initialHexColor) {
    super(ColorChooserWizardPage.class.getName());
    String raw = initialHexColor != null ? initialHexColor : "";
    this.selectedHexColor = Preferences.normalizeHexColor(raw);
    RGB parsed = SarosAnnotation.parseHexRgb(this.selectedHexColor);
    this.currentRgb = parsed != null ? parsed : DEFAULT_RGB;
  }

  @Override
  public void createControl(Composite parent) {
    Display display = parent.getDisplay();

    Composite composite = new Composite(parent, SWT.NONE);
    GridLayout rootLayout = new GridLayout(1, false);
    rootLayout.verticalSpacing = 10;
    rootLayout.marginWidth = 8;
    rootLayout.marginHeight = 8;
    composite.setLayout(rootLayout);

    composite.addDisposeListener(
        e -> {
          disposeDynamicColors();
          for (Color c : staticColors) {
            if (c != null && !c.isDisposed()) {
              c.dispose();
            }
          }
          staticColors.clear();
        });

    // 1. Curated 2x6 Palette Swatches
    Group paletteGroup = new Group(composite, SWT.NONE);
    paletteGroup.setText("Palette");
    paletteGroup.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
    GridLayout gridLayout = new GridLayout(6, true);
    gridLayout.horizontalSpacing = 8;
    gridLayout.verticalSpacing = 8;
    gridLayout.marginWidth = 10;
    gridLayout.marginHeight = 8;
    paletteGroup.setLayout(gridLayout);

    for (int i = 0; i < PRESET_COLORS.length; i++) {
      final int index = i;
      final RGB preset = PRESET_COLORS[i];
      Canvas swatch = new Canvas(paletteGroup, SWT.NONE);
      GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
      gd.widthHint = 34;
      gd.heightHint = 26;
      swatch.setLayoutData(gd);
      swatch.setToolTipText(toHex(preset));
      swatch.setCursor(display.getSystemCursor(SWT.CURSOR_HAND));
      swatch.addPaintListener(
          e -> {
            Color fill = new Color(display, preset);
            try {
              e.gc.setBackground(fill);
              e.gc.fillRectangle(0, 0, swatch.getSize().x, swatch.getSize().y);
              boolean isSelected = preset.equals(currentRgb);
              Color border =
                  isSelected
                      ? display.getSystemColor(SWT.COLOR_WHITE)
                      : display.getSystemColor(SWT.COLOR_WIDGET_BORDER);
              e.gc.setForeground(border);
              e.gc.setLineWidth(isSelected ? 2 : 1);
              int offset = isSelected ? 1 : 0;
              e.gc.drawRectangle(
                  offset,
                  offset,
                  swatch.getSize().x - 1 - 2 * offset,
                  swatch.getSize().y - 1 - 2 * offset);
              if (isSelected) {
                e.gc.setForeground(display.getSystemColor(SWT.COLOR_BLACK));
                e.gc.setLineWidth(1);
                e.gc.drawRectangle(2, 2, swatch.getSize().x - 5, swatch.getSize().y - 5);
              }
            } finally {
              fill.dispose();
            }
          });
      swatch.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mouseUp(MouseEvent e) {
              if (index < SarosAnnotation.SIZE) {
                selectedColor = index;
              }
              setColorInternal(preset, true);
            }
          });
      swatchCanvases.add(swatch);
    }

    // 2. Live RGB Sliders
    Group slidersGroup = new Group(composite, SWT.NONE);
    slidersGroup.setText("Adjust Color");
    slidersGroup.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
    GridLayout slidersLayout = new GridLayout(3, false);
    slidersLayout.horizontalSpacing = 8;
    slidersLayout.verticalSpacing = 4;
    slidersLayout.marginWidth = 10;
    slidersLayout.marginHeight = 8;
    slidersGroup.setLayout(slidersLayout);

    redScale = createSliderRow(slidersGroup, "R:", currentRgb.red, v -> redValueLabel = v);
    greenScale = createSliderRow(slidersGroup, "G:", currentRgb.green, v -> greenValueLabel = v);
    blueScale = createSliderRow(slidersGroup, "B:", currentRgb.blue, v -> blueValueLabel = v);

    SelectionAdapter sliderListener =
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            if (!updating) {
              setColorInternal(
                  new RGB(
                      redScale.getSelection(),
                      greenScale.getSelection(),
                      blueScale.getSelection()),
                  true);
            }
          }
        };
    redScale.addSelectionListener(sliderListener);
    greenScale.addSelectionListener(sliderListener);
    blueScale.addSelectionListener(sliderListener);

    // 3. Hex Input + Preview Swatch + System Picker + Reset
    Composite hexRow = new Composite(composite, SWT.NONE);
    GridLayout rowLayout = new GridLayout(5, false);
    rowLayout.marginWidth = 2;
    rowLayout.marginHeight = 0;
    rowLayout.horizontalSpacing = 8;
    hexRow.setLayout(rowLayout);
    hexRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label hexLabel = new Label(hexRow, SWT.NONE);
    hexLabel.setText("Hex (#RRGGBB):");

    previewSwatch = new Canvas(hexRow, SWT.BORDER);
    GridData previewData = new GridData(32, 24);
    previewSwatch.setLayoutData(previewData);
    previewSwatch.addPaintListener(
        e -> {
          Color fill = new Color(display, currentRgb);
          try {
            e.gc.setBackground(fill);
            e.gc.fillRectangle(0, 0, previewSwatch.getSize().x, previewSwatch.getSize().y);
          } finally {
            fill.dispose();
          }
        });

    hexColorText = new Text(hexRow, SWT.SINGLE | SWT.BORDER);
    GridData textData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    textData.widthHint = 92;
    hexColorText.setLayoutData(textData);
    hexColorText.setText(selectedHexColor);
    hexColorText.addModifyListener(
        e -> {
          if (updating) {
            return;
          }
          String raw = hexColorText.getText().trim();
          selectedHexColor = Preferences.normalizeHexColor(raw);
          if (!raw.isEmpty() && selectedHexColor.isEmpty()) {
            setErrorMessage("Enter a valid hex color (#RRGGBB) or leave empty.");
          } else {
            setErrorMessage(null);
            RGB parsed = SarosAnnotation.parseHexRgb(selectedHexColor);
            if (parsed != null) {
              setColorInternal(parsed, false);
            } else if (raw.isEmpty()) {
              setColorInternal(DEFAULT_RGB, false);
            }
          }
          updateCompletion();
        });

    Button systemPickerButton = new Button(hexRow, SWT.PUSH);
    systemPickerButton.setText("System Picker\u2026");
    systemPickerButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            ColorDialog dialog = new ColorDialog(getShell());
            dialog.setRGB(currentRgb);
            RGB chosen = dialog.open();
            if (chosen != null) {
              setColorInternal(chosen, true);
            }
          }
        });

    Button resetButton = new Button(hexRow, SWT.PUSH);
    resetButton.setText("Reset");
    resetButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            updating = true;
            try {
              hexColorText.setText("");
              selectedHexColor = "";
              selectedColor = UserColorID.UNKNOWN;
              currentRgb = DEFAULT_RGB;
              syncSliderControls(DEFAULT_RGB);
              setErrorMessage(null);
              updatePreviews();
              updateCompletion();
            } finally {
              updating = false;
            }
          }
        });

    // 4. Live 60% / 35% Editor Highlight Tint Preview
    Group previewGroup = new Group(composite, SWT.NONE);
    previewGroup.setText("Editor Highlight Preview");
    previewGroup.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
    GridLayout previewGroupLayout = new GridLayout(1, false);
    previewGroupLayout.verticalSpacing = 6;
    previewGroupLayout.marginWidth = 10;
    previewGroupLayout.marginHeight = 8;
    previewGroup.setLayout(previewGroupLayout);

    darkPreviewCanvas = createThemePreviewRow(previewGroup, "Dark:", DARK_EDITOR_BG, DARK_EDITOR_FG);
    lightPreviewCanvas =
        createThemePreviewRow(previewGroup, "Light:", LIGHT_EDITOR_BG, LIGHT_EDITOR_FG);

    updatePreviews();
    updateCompletion();
    setControl(composite);
  }

  private Canvas createThemePreviewRow(Composite parent, String title, RGB bgRgb, RGB fgRgb) {
    Canvas canvas = new Canvas(parent, SWT.NONE);
    GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
    gd.heightHint = 30;
    canvas.setLayoutData(gd);
    canvas.addPaintListener(
        e -> {
          int w = canvas.getSize().x;
          int h = canvas.getSize().y;
          Display display = canvas.getDisplay();
          double selRatio = SarosAnnotation.getSelectionBlendRatio();
          double contribRatio = SarosAnnotation.getContributionBlendRatio();
          int selPct = (int) Math.round(selRatio * 100.0);
          int contribPct = (int) Math.round(contribRatio * 100.0);

          Color bg = new Color(display, bgRgb);
          Color fg = new Color(display, fgRgb);
          Color selBg = new Color(display, SarosAnnotation.blendRgb(bgRgb, currentRgb, selRatio));
          Color contribBg =
              new Color(display, SarosAnnotation.blendRgb(bgRgb, currentRgb, contribRatio));
          try {
            e.gc.setBackground(bg);
            e.gc.fillRectangle(0, 0, w, h);

            int textY = (h - e.gc.getFontMetrics().getHeight()) / 2;
            e.gc.setForeground(fg);
            e.gc.drawString(title, 8, textY, true);

            int chipsStart = 58;
            int gap = 8;
            int chipW = Math.max(80, (w - chipsStart - gap - 8) / 2);
            int chipY = 4;
            int chipH = h - 8;

            e.gc.setBackground(selBg);
            e.gc.fillRectangle(chipsStart, chipY, chipW, chipH);
            e.gc.setForeground(fg);
            e.gc.drawString("Selection (" + selPct + "%)", chipsStart + 8, textY, true);

            int secondX = chipsStart + chipW + gap;
            e.gc.setBackground(contribBg);
            e.gc.fillRectangle(secondX, chipY, chipW, chipH);
            e.gc.setForeground(fg);
            e.gc.drawString("Contribution (" + contribPct + "%)", secondX + 8, textY, true);
          } finally {
            bg.dispose();
            fg.dispose();
            selBg.dispose();
            contribBg.dispose();
          }
        });
    return canvas;
  }

  private Scale createSliderRow(
      Composite parent, String labelText, int initial, java.util.function.Consumer<Label> ref) {
    Label lbl = new Label(parent, SWT.NONE);
    lbl.setText(labelText);

    Scale scale = new Scale(parent, SWT.HORIZONTAL);
    scale.setMinimum(0);
    scale.setMaximum(255);
    scale.setIncrement(1);
    scale.setPageIncrement(16);
    scale.setSelection(initial);
    scale.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

    Label valueLbl = new Label(parent, SWT.RIGHT);
    valueLbl.setText(String.valueOf(initial));
    GridData valGd = new GridData(32, SWT.DEFAULT);
    valueLbl.setLayoutData(valGd);
    ref.accept(valueLbl);
    return scale;
  }

  private void setColorInternal(RGB rgb, boolean updateHexField) {
    updating = true;
    try {
      currentRgb = rgb;
      syncSliderControls(rgb);
      if (updateHexField && hexColorText != null && !hexColorText.isDisposed()) {
        String hex = toHex(rgb);
        selectedHexColor = hex;
        hexColorText.setText(hex);
      }
      setErrorMessage(null);
      updatePreviews();
      updateCompletion();
    } finally {
      updating = false;
    }
  }

  private void syncSliderControls(RGB rgb) {
    if (redScale != null && !redScale.isDisposed()) {
      redScale.setSelection(rgb.red);
      greenScale.setSelection(rgb.green);
      blueScale.setSelection(rgb.blue);
      redValueLabel.setText(String.valueOf(rgb.red));
      greenValueLabel.setText(String.valueOf(rgb.green));
      blueValueLabel.setText(String.valueOf(rgb.blue));
    }
  }

  private void updatePreviews() {
    if (previewSwatch == null || previewSwatch.isDisposed()) {
      return;
    }
    Display display = previewSwatch.getDisplay();
    previewSwatch.setToolTipText(
        selectedHexColor.isEmpty() ? "Default palette color" : selectedHexColor);
    previewSwatch.redraw();

    for (Canvas swatch : swatchCanvases) {
      if (!swatch.isDisposed()) {
        swatch.redraw();
      }
    }

    if (darkPreviewCanvas != null && !darkPreviewCanvas.isDisposed()) {
      darkPreviewCanvas.redraw();
    }
    if (lightPreviewCanvas != null && !lightPreviewCanvas.isDisposed()) {
      lightPreviewCanvas.redraw();
    }
  }

  private void updateCompletion() {
    String raw = hexColorText != null ? hexColorText.getText().trim() : selectedHexColor;
    boolean invalidHex = !raw.isEmpty() && selectedHexColor.isEmpty();
    setPageComplete(!invalidHex);
  }

  private static Color newColor(List<Color> pool, Display display, RGB rgb) {
    Color c = new Color(display, rgb);
    pool.add(c);
    return c;
  }

  private void disposeDynamicColors() {
    for (Color c : dynamicColors) {
      if (c != null && !c.isDisposed()) {
        c.dispose();
      }
    }
    dynamicColors.clear();
  }

  private static String toHex(RGB rgb) {
    return String.format("#%02X%02X%02X", rgb.red, rgb.green, rgb.blue);
  }

  public int getSelectedColor() {
    return selectedColor;
  }

  public String getSelectedHexColor() {
    return selectedHexColor;
  }
}
