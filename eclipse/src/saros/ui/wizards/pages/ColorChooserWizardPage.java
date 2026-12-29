package saros.ui.wizards.pages;

import org.eclipse.jface.wizard.WizardPage;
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
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import saros.editor.annotations.SarosAnnotation;
import saros.editor.colorstorage.UserColorID;
import saros.preferences.Preferences;
import saros.ui.widgets.ColorChooser;
import saros.ui.widgets.ColorChooser.ColorSelectionListener;

public class ColorChooserWizardPage extends WizardPage {

  private ColorChooser colorChooser;
  private int selectedColor = UserColorID.UNKNOWN;
  private String selectedHexColor = "";
  private final String initialHexColor;
  private final boolean hideUnavailableColors;

  private Text hexColorText;
  private Label colorPreview;
  private Color colorPreviewHandle;

  public ColorChooserWizardPage(boolean hideUnavailableColors) {
    this(hideUnavailableColors, "");
  }

  public ColorChooserWizardPage(boolean hideUnavailableColors, String initialHexColor) {
    super(ColorChooserWizardPage.class.getName());
    this.hideUnavailableColors = hideUnavailableColors;
    this.initialHexColor = initialHexColor != null ? initialHexColor : "";
    this.selectedHexColor = Preferences.normalizeHexColor(this.initialHexColor);
  }

  @Override
  public void createControl(Composite parent) {
    Composite composite = new Composite(parent, SWT.NONE);
    GridLayout layout = new GridLayout(1, false);
    layout.verticalSpacing = 12;
    composite.setLayout(layout);

    colorChooser = new ColorChooser(composite, SWT.NONE);
    colorChooser.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, false));

    if (hideUnavailableColors) colorChooser.updateColorEnablement();

    ColorSelectionListener listener =
        new ColorSelectionListener() {
          @Override
          public void selectionChanged(int colorId) {
            selectedColor = colorId;
            updateCompletion();
          }
        };

    colorChooser.addSelectionListener(listener);

    if (selectedColor != UserColorID.UNKNOWN) colorChooser.selectColor(selectedColor);

    Composite customRow = new Composite(composite, SWT.NONE);
    GridLayout rowLayout = new GridLayout(5, false);
    rowLayout.marginWidth = 0;
    customRow.setLayout(rowLayout);
    customRow.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, false));

    Label hexLabel = new Label(customRow, SWT.NONE);
    hexLabel.setText("Custom color (hex):");

    colorPreview = new Label(customRow, SWT.BORDER);
    colorPreview.setLayoutData(new GridData(24, 18));

    hexColorText = new Text(customRow, SWT.SINGLE | SWT.BORDER);
    GridData textData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
    textData.widthHint = 90;
    hexColorText.setLayoutData(textData);
    hexColorText.setText(selectedHexColor);
    hexColorText.addModifyListener(
        e -> {
          String raw = hexColorText.getText().trim();
          selectedHexColor = Preferences.normalizeHexColor(raw);
          updatePreview(raw);
          if (!raw.isEmpty() && selectedHexColor.isEmpty()) {
            setErrorMessage("Invalid hex color. Please use format #RRGGBB (e.g. #4A90E2).");
          } else {
            setErrorMessage(null);
          }
          updateCompletion();
        });
    updatePreview(selectedHexColor);

    Button chooseButton = new Button(customRow, SWT.PUSH);
    chooseButton.setText("Choose...");
    chooseButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            ColorDialog dialog = new ColorDialog(getShell());
            RGB current = SarosAnnotation.parseHexRgb(hexColorText.getText());
            if (current != null) {
              dialog.setRGB(current);
            }
            RGB selected = dialog.open();
            if (selected != null) {
              hexColorText.setText(
                  String.format("#%02X%02X%02X", selected.red, selected.green, selected.blue));
            }
          }
        });

    Button resetButton = new Button(customRow, SWT.PUSH);
    resetButton.setText("Reset");
    resetButton.addSelectionListener(
        new SelectionAdapter() {
          @Override
          public void widgetSelected(SelectionEvent e) {
            hexColorText.setText("");
          }
        });

    colorPreview.addDisposeListener(e -> disposePreviewColor());

    updateCompletion();
    setControl(composite);
  }

  private void updateCompletion() {
    String raw = hexColorText != null ? hexColorText.getText().trim() : selectedHexColor;
    boolean validHex = !raw.isEmpty() && !selectedHexColor.isEmpty();
    boolean invalidHex = !raw.isEmpty() && selectedHexColor.isEmpty();
    boolean validSwatch = selectedColor >= 0 && selectedColor < SarosAnnotation.SIZE;
    setPageComplete(!invalidHex && (validHex || validSwatch));
  }

  private void updatePreview(String rawHex) {
    if (colorPreview == null || colorPreview.isDisposed()) {
      return;
    }
    disposePreviewColor();
    RGB rgb = SarosAnnotation.parseHexRgb(rawHex);
    if (rgb != null) {
      colorPreviewHandle = new Color(colorPreview.getDisplay(), rgb);
      colorPreview.setBackground(colorPreviewHandle);
    } else {
      colorPreview.setBackground(null);
    }
  }

  private void disposePreviewColor() {
    if (colorPreviewHandle != null && !colorPreviewHandle.isDisposed()) {
      colorPreviewHandle.dispose();
    }
    colorPreviewHandle = null;
  }

  public int getSelectedColor() {
    return selectedColor;
  }

  public String getSelectedHexColor() {
    return selectedHexColor;
  }
}
