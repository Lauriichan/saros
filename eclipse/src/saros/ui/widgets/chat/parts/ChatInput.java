package saros.ui.widgets.chat.parts;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.events.FocusEvent;
import org.eclipse.swt.events.FocusListener;
import org.eclipse.swt.events.KeyListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import saros.ui.Messages;

/** This control displays an input field for text input with luminance-guaranteed theme colors. */
public class ChatInput extends Composite {
  /** When no message is entered, display this hint */
  public static final String HINT_TEXT = Messages.ChatInput_hint_text;

  /** When no message is entered, use this color to display the hint */
  public static final Color HINT_COLOR =
      Display.getDefault().getSystemColor(SWT.COLOR_TITLE_INACTIVE_FOREGROUND);

  /** Color of entered message */
  public static final Color TEXT_COLOR =
      Display.getDefault().getSystemColor(SWT.COLOR_WIDGET_FOREGROUND);

  protected StyledText text;
  protected boolean isHintShown;

  private Color bgColor;
  private Color bodyFgColor;
  private Color mutedFgColor;

  public ChatInput(Composite parent, int style) {
    super(parent, SWT.NONE);
    setLayout(new FillLayout());

    text = new StyledText(this, style);
    text.setMargins(8, 6, 8, 6);

    refreshPalette();
    addListener(SWT.Skin, e -> refreshPalette());
    getDisplay()
        .asyncExec(
            () -> {
              if (!isDisposed()) {
                refreshPalette();
              }
            });
    addDisposeListener(e -> disposePalette());

    text.addFocusListener(
        new FocusListener() {
          @Override
          public void focusLost(FocusEvent e) {
            if (text.getText().length() == 0) showHint();
          }

          @Override
          public void focusGained(FocusEvent e) {
            if (isHintShown) hideHint();
          }
        });

    showHint();
  }

  private void refreshPalette() {
    if (isDisposed() || text.isDisposed()) {
      return;
    }
    disposePalette();
    boolean dark = IRCStyleChatDisplay.isDarkTheme(this);
    Display disp = text.getDisplay();
    bgColor =
        new Color(disp, dark ? IRCStyleChatDisplay.DARK_BG_RGB : IRCStyleChatDisplay.LIGHT_BG_RGB);
    bodyFgColor =
        new Color(
            disp,
            dark ? IRCStyleChatDisplay.DARK_BODY_FG_RGB : IRCStyleChatDisplay.LIGHT_BODY_FG_RGB);
    mutedFgColor =
        new Color(
            disp,
            dark ? IRCStyleChatDisplay.DARK_MUTED_FG_RGB : IRCStyleChatDisplay.LIGHT_MUTED_FG_RGB);

    super.setBackground(bgColor);
    text.setBackground(bgColor);
    text.setForeground(isHintShown ? mutedFgColor : bodyFgColor);
  }

  private void disposePalette() {
    if (bgColor != null && !bgColor.isDisposed()) bgColor.dispose();
    if (bodyFgColor != null && !bodyFgColor.isDisposed()) bodyFgColor.dispose();
    if (mutedFgColor != null && !mutedFgColor.isDisposed()) mutedFgColor.dispose();
    bgColor = null;
    bodyFgColor = null;
    mutedFgColor = null;
  }

  @Override
  public void setBackground(Color color) {
    super.setBackground(color);
    text.setBackground(color);
  }

  @Override
  public void addKeyListener(KeyListener listener) {
    text.addKeyListener(listener);
  }

  protected void showHint() {
    if (mutedFgColor == null || mutedFgColor.isDisposed()) {
      refreshPalette();
    }
    text.setForeground(mutedFgColor);
    text.setText(HINT_TEXT);
    isHintShown = true;
  }

  protected void hideHint() {
    if (bodyFgColor == null || bodyFgColor.isDisposed()) {
      refreshPalette();
    }
    text.setForeground(bodyFgColor);
    text.setText("");
    isHintShown = false;
  }

  /**
   * Sets the widgets text
   *
   * @param string the new text
   */
  public void setText(String string) {
    text.setText(string);
  }

  /**
   * Return entered text in the widget
   *
   * @return the entered text
   */
  public String getText() {
    return text.getText();
  }

  @Override
  public boolean setFocus() {
    return text.setFocus();
  }

  @Override
  public void setEnabled(boolean enabled) {
    super.setEnabled(enabled);

    if (enabled) showHint();
    else hideHint();

    refreshPalette();
  }
}
