package saros.ui.widgets.chat.parts;

import java.net.URL;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Sash;
import saros.editor.annotations.SarosAnnotation;
import saros.net.xmpp.JID;
import saros.ui.util.SWTUtils;
import saros.ui.widgets.chat.events.IChatDisplayListener;

/**
 * Compact, theme-aware chat display rendering messages in the unified Saros format with
 * luminance-guaranteed contrast on both Dark and Light Eclipse themes:
 *
 * <ul>
 *   <li>Normal messages: {@code [Today HH:mm] boldColoredName: message}
 *   <li>System messages: {@code [Today HH:mm] italic muted system message}
 * </ul>
 */
public class IRCStyleChatDisplay extends Composite implements IChatDisplay {

  private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");
  private static final DateTimeFormatter DATE_FORMATTER =
      DateTimeFormatter.ofPattern("dd.MM.yyyy");

  static final RGB DARK_BG_RGB = new RGB(45, 45, 48);
  static final RGB DARK_BODY_FG_RGB = new RGB(224, 224, 224);
  static final RGB DARK_MUTED_FG_RGB = new RGB(148, 148, 148);

  static final RGB LIGHT_BG_RGB = new RGB(255, 255, 255);
  static final RGB LIGHT_BODY_FG_RGB = new RGB(30, 30, 30);
  static final RGB LIGHT_MUTED_FG_RGB = new RGB(115, 115, 115);

  static final RGB DARK_SEPARATOR_RGB = new RGB(92, 92, 98);
  static final RGB LIGHT_SEPARATOR_RGB = new RGB(196, 196, 200);

  private static final String SASH_PAINTED_KEY = "saros.sashPainted";

  private final StyledText display;
  private final List<ChatEntry> entries = new ArrayList<>();

  private Color bgColor;
  private Color bodyFgColor;
  private Color mutedFgColor;

  private static final class ChatEntry {
    final boolean system;
    final Object entity;
    String name;
    final String message;
    final Date time;
    Color color;

    ChatEntry(boolean system, Object entity, String name, String message, Date time, Color color) {
      this.system = system;
      this.entity = entity;
      this.name = name != null ? name : "";
      this.message = message != null ? message : "";
      this.time = time != null ? time : new Date();
      this.color = color;
    }
  }

  public IRCStyleChatDisplay(final Composite parent, final int style) {
    super(parent, SWT.NONE);
    setLayout(new FillLayout());

    display =
        new StyledText(
            this,
            SWT.FULL_SELECTION
                | SWT.MULTI
                | SWT.READ_ONLY
                | SWT.WRAP
                | SWT.V_SCROLL
                | (style & SWT.BORDER));
    display.setMargins(8, 8, 8, 8);
    display.setLineSpacing(3);

    refreshPalette();
    addListener(
        SWT.Skin,
        e -> {
          refreshPalette();
          rebuild();
        });
    getDisplay()
        .asyncExec(
            () -> {
              if (!isDisposed()) {
                refreshPalette();
                rebuild();
              }
            });
    addDisposeListener(e -> disposePalette());

    addListener(SWT.Activate, e -> display.setFocus());
    addHyperLinkListener(display);
  }

  /**
   * Detects whether the nearest {@link CTabFolder} (or styled ancestor) uses a dark background
   * based on perceptual luminance.
   */
  public static boolean isDarkTheme(final Control control) {
    if (control == null || control.isDisposed()) {
      return false;
    }
    Composite tabFolder = null;
    Composite cursor = control.getParent();
    while (cursor != null && !cursor.isDisposed()) {
      if (cursor instanceof CTabFolder) {
        tabFolder = cursor;
        break;
      }
      cursor = cursor.getParent();
    }
    Composite source = tabFolder != null ? tabFolder : control.getParent();
    while (source != null && !source.isDisposed()) {
      Color bg = source.getBackground();
      if (bg != null && !bg.isDisposed()) {
        RGB rgb = bg.getRGB();
        return (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128.0;
      }
      source = source.getParent();
    }
    return false;
  }

  /**
   * Applies consistent, luminance-guaranteed background and foreground colors onto dynamically
   * created SWT controls so Session Chat and every 1-on-1 Contact Chat match cleanly on both Dark
   * and Light Eclipse themes.
   */
  public static void applyThemeColors(final Control target) {
    if (target == null || target.isDisposed()) {
      return;
    }
    boolean dark = isDarkTheme(target);
    Display disp = target.getDisplay();
    Color bg = new Color(disp, dark ? DARK_BG_RGB : LIGHT_BG_RGB);
    Color fg = new Color(disp, dark ? DARK_BODY_FG_RGB : LIGHT_BODY_FG_RGB);
    target.setBackground(bg);
    target.setForeground(fg);
    target.addDisposeListener(
        e -> {
          if (!bg.isDisposed()) bg.dispose();
          if (!fg.isDisposed()) fg.dispose();
        });
  }

  /**
   * Styles a {@link SashForm} divider with a theme-aware contrasting color and paints each {@link
   * Sash} child directly so Eclipse Dark CSS or Win32 native themes cannot wash it out.
   */
  public static void applySeparatorTheme(final SashForm sashForm) {
    if (sashForm == null || sashForm.isDisposed()) {
      return;
    }
    final Color[] sepHolder = new Color[1];
    final Runnable apply =
        () -> {
          if (sashForm.isDisposed()) {
            return;
          }
          boolean dark = isDarkTheme(sashForm);
          RGB targetRgb = dark ? DARK_SEPARATOR_RGB : LIGHT_SEPARATOR_RGB;
          Color oldColor = sepHolder[0];
          Color activeColor = oldColor;
          boolean replaced = false;
          if (activeColor == null
              || activeColor.isDisposed()
              || !targetRgb.equals(activeColor.getRGB())) {
            activeColor = new Color(sashForm.getDisplay(), targetRgb);
            sepHolder[0] = activeColor;
            replaced = true;
          }
          sashForm.setBackground(activeColor);
          final Color paintColor = activeColor;
          for (Control child : sashForm.getChildren()) {
            if (child instanceof Sash && !child.isDisposed()) {
              if (!Boolean.TRUE.equals(child.getData(SASH_PAINTED_KEY))) {
                child.setData(SASH_PAINTED_KEY, Boolean.TRUE);
                child.addListener(
                    SWT.Paint,
                    e -> {
                      Color c = sepHolder[0];
                      if (c == null || c.isDisposed() || child.isDisposed()) {
                        return;
                      }
                      Point size = child.getSize();
                      e.gc.setBackground(c);
                      e.gc.fillRectangle(0, 0, size.x, size.y);
                    });
              }
              if (!paintColor.equals(child.getBackground())) {
                child.setBackground(paintColor);
              }
              child.redraw();
            }
          }
          if (replaced && oldColor != null && !oldColor.isDisposed()) {
            oldColor.dispose();
          }
        };

    apply.run();
    sashForm.addListener(SWT.Skin, e -> apply.run());
    sashForm.addListener(SWT.Resize, e -> apply.run());
    sashForm.addDisposeListener(
        e -> {
          Color oldColor = sepHolder[0];
          sepHolder[0] = null;
          if (oldColor != null && !oldColor.isDisposed()) {
            oldColor.dispose();
          }
        });
    Display display = sashForm.getDisplay();
    if (display != null && !display.isDisposed()) {
      display.asyncExec(
          () -> {
            if (!sashForm.isDisposed()) {
              apply.run();
            }
          });
    }
  }

  private void refreshPalette() {
    if (isDisposed() || display.isDisposed()) {
      return;
    }
    disposePalette();
    boolean dark = isDarkTheme(this);
    Display disp = display.getDisplay();
    bgColor = new Color(disp, dark ? DARK_BG_RGB : LIGHT_BG_RGB);
    bodyFgColor = new Color(disp, dark ? DARK_BODY_FG_RGB : LIGHT_BODY_FG_RGB);
    mutedFgColor = new Color(disp, dark ? DARK_MUTED_FG_RGB : LIGHT_MUTED_FG_RGB);

    super.setBackground(bgColor);
    display.setBackground(bgColor);
    display.setForeground(bodyFgColor);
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
  public void addChatDisplayListener(final IChatDisplayListener listener) {
    // NOP
  }

  @Override
  public void removeChatDisplayListener(final IChatDisplayListener listener) {
    // NOP
  }

  @Override
  public void addMessage(
      final Object entity,
      final String name,
      final String message,
      final Date time,
      final Color color) {
    ChatEntry entry = new ChatEntry(false, entity, name, message, time, color);
    entries.add(entry);
    appendEntry(entry, entries.size() > 1);
    scrollToBottom();
  }

  @Override
  public void addSystemMessage(final String message, final Date time) {
    ChatEntry entry = new ChatEntry(true, null, "", message, time, null);
    entries.add(entry);
    appendEntry(entry, entries.size() > 1);
    scrollToBottom();
  }

  @Override
  public void clear() {
    entries.clear();
    if (!display.isDisposed()) {
      display.setText("");
    }
  }

  @Override
  public void updateEntityName(final Object entity, final String name) {
    if (entity == null || name == null) {
      return;
    }
    boolean changed = false;
    for (ChatEntry entry : entries) {
      if (!entry.system && entity.equals(entry.entity) && !name.equals(entry.name)) {
        entry.name = name;
        changed = true;
      }
    }
    if (changed) {
      rebuild();
    }
  }

  @Override
  public void updateEntityColor(final Object entity, final Color color) {
    if (entity == null) {
      return;
    }
    boolean changed = false;
    for (ChatEntry entry : entries) {
      if (!entry.system && entity.equals(entry.entity)) {
        entry.color = color;
        changed = true;
      }
    }
    if (changed) {
      rebuild();
    }
  }

  /** Rebuilds chat entries so updated names, colors, or disambiguation suffixes appear live. */
  public void refresh() {
    rebuild();
  }

  private void rebuild() {
    if (display.isDisposed()) {
      return;
    }
    display.setText("");
    for (int i = 0; i < entries.size(); i++) {
      appendEntry(entries.get(i), i > 0);
    }
    scrollToBottom();
  }

  private void appendEntry(final ChatEntry entry, final boolean prependNewline) {
    if (display.isDisposed()) {
      return;
    }
    if (mutedFgColor == null || mutedFgColor.isDisposed()) {
      refreshPalette();
    }

    if (prependNewline) {
      display.append("\n");
    }

    int lineStart = display.getCharCount();
    String timestamp = formatTimestamp(entry.time);
    display.append(timestamp);
    StyleRange tsStyle = new StyleRange();
    tsStyle.start = lineStart;
    tsStyle.length = timestamp.length();
    tsStyle.foreground = mutedFgColor;
    display.setStyleRange(tsStyle);

    if (entry.system) {
      int msgStart = display.getCharCount();
      display.append(entry.message);
      StyleRange sysStyle = new StyleRange();
      sysStyle.start = msgStart;
      sysStyle.length = entry.message.length();
      sysStyle.foreground = mutedFgColor;
      sysStyle.fontStyle = SWT.ITALIC;
      display.setStyleRange(sysStyle);
      return;
    }

    int senderStart = display.getCharCount();
    String senderName = entry.name;
    String disambigSuffix =
        entry.entity instanceof JID
            ? SarosAnnotation.resolveDisambiguationSuffix((JID) entry.entity)
            : "";
    Color senderColor =
        (entry.color != null && !entry.color.isDisposed()) ? entry.color : bodyFgColor;
    display.append(senderName);
    StyleRange senderStyle = new StyleRange();
    senderStyle.start = senderStart;
    senderStyle.length = senderName.length();
    senderStyle.fontStyle = SWT.BOLD;
    senderStyle.foreground = senderColor;
    display.setStyleRange(senderStyle);

    if (!disambigSuffix.isEmpty()) {
      int suffixStart = display.getCharCount();
      String suffixText = " " + disambigSuffix;
      display.append(suffixText);
      StyleRange suffixStyle = new StyleRange();
      suffixStyle.start = suffixStart;
      suffixStyle.length = suffixText.length();
      suffixStyle.foreground = mutedFgColor;
      display.setStyleRange(suffixStyle);
    }

    int colonStart = display.getCharCount();
    display.append(": ");
    StyleRange colonStyle = new StyleRange();
    colonStyle.start = colonStart;
    colonStyle.length = 2;
    colonStyle.fontStyle = SWT.BOLD;
    colonStyle.foreground = senderColor;
    display.setStyleRange(colonStyle);

    int bodyStart = display.getCharCount();
    display.append(entry.message);
    if (!entry.message.isEmpty()) {
      StyleRange bodyStyle = new StyleRange();
      bodyStyle.start = bodyStart;
      bodyStyle.length = entry.message.length();
      bodyStyle.foreground = bodyFgColor;
      display.setStyleRange(bodyStyle);
    }
    decorateLinks(bodyStart, entry.message);
  }

  static String formatTimestamp(final Date date) {
    Date safe = date != null ? date : new Date();
    ZoneId zone = ZoneId.systemDefault();
    ZonedDateTime zdt = safe.toInstant().atZone(zone);
    LocalDate msgDate = zdt.toLocalDate();
    LocalDate today = LocalDate.now(zone);
    String time = TIME_FORMATTER.format(zdt);
    if (msgDate.equals(today)) {
      return "[Today " + time + "] ";
    }
    if (msgDate.equals(today.minusDays(1))) {
      return "[Yesterday " + time + "] ";
    }
    return "[" + DATE_FORMATTER.format(msgDate) + " " + time + "] ";
  }

  private void scrollToBottom() {
    if (!display.isDisposed()) {
      display.setTopIndex(Math.max(0, display.getLineCount() - 1));
    }
  }

  private void decorateLinks(final int bodyStart, final String content) {
    int idx = 0;
    int len = content.length();
    while (idx < len) {
      while (idx < len && Character.isWhitespace(content.charAt(idx))) {
        idx++;
      }
      int start = idx;
      while (idx < len && !Character.isWhitespace(content.charAt(idx))) {
        idx++;
      }
      if (idx > start) {
        String word = content.substring(start, idx);
        if (isValidURL(word)) {
          StyleRange style = new StyleRange();
          style.start = bodyStart + start;
          style.length = word.length();
          style.underline = true;
          style.underlineStyle = SWT.UNDERLINE_LINK;
          style.foreground = bodyFgColor;
          style.data = word;
          display.setStyleRange(style);
        }
      }
    }
  }

  private void addHyperLinkListener(final StyledText text) {
    text.addListener(
        SWT.MouseDown,
        event -> {
          try {
            int offset = text.getOffsetAtLocation(new Point(event.x, event.y));
            StyleRange style = text.getStyleRangeAtOffset(offset);
            if (style != null && style.underline && style.underlineStyle == SWT.UNDERLINE_LINK) {
              String url = (String) style.data;
              SWTUtils.openInternalBrowser(url, url);
            }
          } catch (IllegalArgumentException e) {
            // No character under click position
          }
        });
  }

  private boolean isValidURL(final String urlString) {
    try {
      final URL url = new URL(urlString);
      final String host = url.getHost();
      return host != null && !host.isEmpty();
    } catch (Exception e) {
      return false;
    }
  }
}
