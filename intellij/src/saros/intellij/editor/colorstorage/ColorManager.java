package saros.intellij.editor.colorstorage;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.HighlighterColors;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.communication.InfoManager;
import saros.context.ContainerContext;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.preferences.IntelliJPreferences;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;

/**
 * Intellij color manager. This specifies the available colors that are used for Saros highlights
 * and that are available for configuration inside the Color Scheme preferences.
 */
public final class ColorManager {

  /**
   * Key for the default selection color field. This value must match the option name for the
   * default selection color used in the color config files located in {@link colorSchemes}.
   */
  private static final String DEFAULT_SELECTION_KEY = "SAROS_DEFAULT_TEXT_SELECTION";
  /**
   * Key for the default contribution color field. This value must match the option name for the
   * default contribution color used in the color config files located in {@link colorSchemes}.
   */
  private static final String DEFAULT_CONTRIBUTION_KEY = "SAROS_DEFAULT_TEXT_CONTRIBUTION";
  /**
   * Prefix for the user selection color field. This value must match the prefix of the option names
   * for the user selection color used in the color config files located in {@link colorSchemes}.
   */
  private static final String SELECTION_KEY_PREFIX = "SAROS_TEXT_SELECTION_";
  /**
   * Prefix for the user contribution color field. This value must match the prefix of the option
   * names for the user contribution color used in the color config files located in {@link
   * colorSchemes}.
   */
  private static final String CONTRIBUTION_KEY_PREFIX = "SAROS_TEXT_CONTRIBUTION_";

  /** Number of supported users. */
  private static final int USER_COUNT = 5;

  /** Color keys for the default colors. Used if no color keys are available for a given id. */
  public static final ColorKeys DEFAULT_COLOR_KEYS = new DefaultColorKeys();
  /**
   * List of keys for supported colors. A user can select one of these colors by referencing the
   * {@link IdentifiableColorKeys#getId()}.
   */
  public static final List<IdentifiableColorKeys> COLOR_KEYS;

  /* Initialize COLOR_KEYS */
  static {
    List<IdentifiableColorKeys> colorKeys = new ArrayList<>();

    for (int i = 0; i < USER_COUNT; i++) {
      colorKeys.add(new IdentifiableColorKeys(i));
    }
    COLOR_KEYS = Collections.unmodifiableList(colorKeys);
  }

  /** Blend ratios for readable highlights on both dark and light editor themes. */
  public static final double SELECTION_BLEND_RATIO = 0.60;
  public static final double CONTRIBUTION_BLEND_RATIO = 0.35;

  @Nullable
  private static IntelliJPreferences getIntelliJPreferences(@NotNull ContainerContext context) {
    Preferences prefs = context.getComponent(Preferences.class);
    if (prefs instanceof IntelliJPreferences) {
      return (IntelliJPreferences) prefs;
    }
    return context.getComponent(IntelliJPreferences.class);
  }

  /** Returns the configured selection highlight blend ratio (defaults to 0.60). */
  public static double getSelectionBlendRatio() {
    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      IntelliJPreferences prefs = getIntelliJPreferences(context);
      if (prefs != null) {
        return prefs.getSelectionBlendRatio();
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is uninitialized (e.g. unit tests)
    }
    return SELECTION_BLEND_RATIO;
  }

  /** Returns the configured contribution highlight blend ratio (defaults to 0.35). */
  public static double getContributionBlendRatio() {
    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      IntelliJPreferences prefs = getIntelliJPreferences(context);
      if (prefs != null) {
        return prefs.getContributionBlendRatio();
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is uninitialized (e.g. unit tests)
    }
    return CONTRIBUTION_BLEND_RATIO;
  }

  private static final Color FALLBACK_DARK_BACKGROUND = new Color(0x2B, 0x2D, 0x30);

  /** Default palette colors for participants without a custom hex color, indexed by color ID. */
  private static final Color[] DEFAULT_PALETTE_COLORS = {
    new Color(0x2E, 0xA3, 0xB0),
    new Color(0xC9, 0xB8, 0x34),
    new Color(0x6F, 0xB8, 0x2A),
    new Color(0xC9, 0x4A, 0x42),
    new Color(0x52, 0x72, 0xC9)
  };

  private static final Color DEFAULT_FALLBACK_COLOR = new Color(0x80, 0x80, 0x80);
  private static final int SWATCH_SIZE = 12;

  private ColorManager() {}

  /** Returns the default palette color for the given {@code colorId}. */
  @NotNull
  public static Color getDefaultPaletteColor(int colorId) {
    if (colorId >= 0 && colorId < DEFAULT_PALETTE_COLORS.length) {
      return DEFAULT_PALETTE_COLORS[colorId];
    }
    return DEFAULT_FALLBACK_COLOR;
  }

  /** Returns whether the user's Saros selection color should apply to all editors (even outside sessions). */
  public static boolean isAlwaysUseSarosColorForSelections() {
    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      IntelliJPreferences prefs = getIntelliJPreferences(context);
      if (prefs != null) {
        return prefs.isAlwaysUseSarosColorForSelections();
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is uninitialized (e.g. unit tests)
    }
    return false;
  }

  /**
   * Returns the effective display color for the local user (custom hex preference if configured,
   * otherwise the local user's session palette color).
   */
  @Nullable
  public static Color getLocalUserColor() {
    return getLocalUserColor(false);
  }

  /**
   * Returns the effective display color for the local user, optionally falling back to palette
   * color 0 when outside a session (for {@code ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS}).
   */
  @Nullable
  public static Color getLocalUserColor(boolean allowFallbackWhenNoSession) {
    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      IntelliJPreferences prefs = getIntelliJPreferences(context);
      Color custom = prefs != null ? parseHexColor(prefs.getFavoriteColorHex()) : null;
      if (custom != null) {
        return custom;
      }

      ISarosSessionManager sessionManager = context.getComponent(ISarosSessionManager.class);
      if (sessionManager != null) {
        ISarosSession session = sessionManager.getSession();
        if (session != null) {
          return getDefaultPaletteColor(session.getLocalUser().getColorID());
        }
      }
    } catch (RuntimeException ignored) {
      // Fallback when lifecycle is uninitialized (e.g. unit tests)
    }
    return allowFallbackWhenNoSession ? getDefaultPaletteColor(0) : null;
  }

  /**
   * Returns the local user's selection background color blended against {@code scheme}'s default
   * background using {@link #getSelectionBlendRatio()}, or {@code null} if no local Saros color
   * can be resolved.
   */
  @Nullable
  public static Color getLocalUserSelectionBackground(@NotNull EditorColorsScheme scheme) {
    return getLocalUserSelectionBackground(scheme, false);
  }

  /**
   * Returns the local user's selection background color blended against {@code scheme}'s default
   * background, optionally falling back to palette color 0 outside a session.
   */
  @Nullable
  public static Color getLocalUserSelectionBackground(
      @NotNull EditorColorsScheme scheme, boolean allowFallbackWhenNoSession) {
    Color accent = getLocalUserColor(allowFallbackWhenNoSession);
    if (accent == null) {
      return null;
    }
    Color editorBg = scheme.getDefaultBackground();
    if (editorBg == null) {
      editorBg = FALLBACK_DARK_BACKGROUND;
    }
    return blendColors(editorBg, accent, getSelectionBlendRatio());
  }

  /**
   * Returns the effective display color for {@code user}: their custom hex color if configured,
   * otherwise the default palette color for {@link User#getColorID()}.
   */
  @NotNull
  public static Color getUserColor(@NotNull User user) {
    Color custom = getCustomUserColor(user);
    return custom != null ? custom : getDefaultPaletteColor(user.getColorID());
  }

  /** Formats {@code color} as an uppercase {@code #RRGGBB} hex string. */
  @NotNull
  public static String toHexString(@NotNull Color color) {
    return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
  }

  /** Creates a compact 12x12 rounded color swatch icon with a subtle border. */
  @NotNull
  public static ImageIcon createColorSwatchIcon(@NotNull Color color) {
    BufferedImage img = new BufferedImage(SWATCH_SIZE, SWATCH_SIZE, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g2 = img.createGraphics();
    try {
      g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g2.setColor(color);
      g2.fillRoundRect(1, 1, SWATCH_SIZE - 2, SWATCH_SIZE - 2, 4, 4);
      g2.setColor(new Color(0, 0, 0, 90));
      g2.drawRoundRect(1, 1, SWATCH_SIZE - 2, SWATCH_SIZE - 2, 4, 4);
    } finally {
      g2.dispose();
    }
    return new ImageIcon(img);
  }

  /**
   * Creates a composite session-tree icon displaying {@code baseAvatar} followed by a 3px gap and
   * the 12x12 rounded user color swatch.
   */
  @NotNull
  public static ImageIcon createUserTreeIcon(@Nullable Icon baseAvatar, @NotNull Color swatchColor) {
    if (baseAvatar == null) {
      return createColorSwatchIcon(swatchColor);
    }
    int avatarW = baseAvatar.getIconWidth();
    int avatarH = baseAvatar.getIconHeight();
    int gap = 3;
    int totalW = avatarW + gap + SWATCH_SIZE;
    int totalH = Math.max(avatarH, SWATCH_SIZE);

    BufferedImage img = new BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g2 = img.createGraphics();
    try {
      g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      baseAvatar.paintIcon(null, g2, 0, (totalH - avatarH) / 2);
      int sx = avatarW + gap;
      int sy = (totalH - SWATCH_SIZE) / 2;
      g2.setColor(swatchColor);
      g2.fillRoundRect(sx + 1, sy + 1, SWATCH_SIZE - 2, SWATCH_SIZE - 2, 4, 4);
      g2.setColor(new Color(0, 0, 0, 90));
      g2.drawRoundRect(sx + 1, sy + 1, SWATCH_SIZE - 2, SWATCH_SIZE - 2, 4, 4);
    } finally {
      g2.dispose();
    }
    return new ImageIcon(img);
  }

  /** Blends {@code accent} into {@code background} using {@code ratio} in {@code [0, 1]}. */
  @NotNull
  public static Color blendColors(@NotNull Color background, @NotNull Color accent, double ratio) {
    double clamped = Math.max(0.0, Math.min(1.0, ratio));
    int r = (int) Math.round(background.getRed() * (1.0 - clamped) + accent.getRed() * clamped);
    int g = (int) Math.round(background.getGreen() * (1.0 - clamped) + accent.getGreen() * clamped);
    int b = (int) Math.round(background.getBlue() * (1.0 - clamped) + accent.getBlue() * clamped);
    return new Color(r, g, b);
  }

  /** Parses a hex color string via {@link Preferences#normalizeHexColor(String)}. */
  @Nullable
  public static Color parseHexColor(@Nullable String hex) {
    String normalized = Preferences.normalizeHexColor(hex);
    if (normalized.isEmpty()) {
      return null;
    }
    return Color.decode(normalized);
  }

  /**
   * Returns the custom hex color configured for {@code user} (local preferences or remote {@link
   * InfoManager} metadata), or {@code null} if none is configured.
   */
  @Nullable
  public static Color getCustomUserColor(@NotNull User user) {
    try {
      ContainerContext context = IntellijApplicationLifecycle.getInstance().getSarosContext();
      if (user.isLocal()) {
        IntelliJPreferences prefs = getIntelliJPreferences(context);
        return prefs != null ? parseHexColor(prefs.getFavoriteColorHex()) : null;
      }

      InfoManager infoManager = context.getComponent(InfoManager.class);
      if (infoManager == null) {
        return null;
      }

      Optional<String> directHex =
          infoManager.getRemoteInfo(user.getJID(), PreferenceConstants.USER_COLOR_HEX_KEY);
      if (directHex.isPresent()) {
        return parseHexColor(directHex.get());
      }

      XMPPContactsService contactsService = context.getComponent(XMPPContactsService.class);
      if (contactsService == null) {
        return null;
      }

      Optional<XMPPContact> contact = contactsService.getContact(user.getJID().getBase());
      if (!contact.isPresent()) {
        return null;
      }

      return infoManager
          .getRemoteInfo(contact.get(), PreferenceConstants.USER_COLOR_HEX_KEY)
          .map(ColorManager::parseHexColor)
          .orElse(null);
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  /** Returns soft, readable {@link TextAttributes} blended into the editor's active background. */
  @NotNull
  public static TextAttributes createSoftHighlightAttributes(
      @NotNull Editor editor,
      @NotNull TextAttributes baseAttributes,
      @Nullable Color customUserColor,
      double blendRatio) {
    Color editorBg = editor.getColorsScheme().getDefaultBackground();
    if (editorBg == null) {
      editorBg = FALLBACK_DARK_BACKGROUND;
    }

    Color accent = customUserColor != null ? customUserColor : baseAttributes.getBackgroundColor();
    if (accent == null) {
      return baseAttributes;
    }

    Color softBg = blendColors(editorBg, accent, blendRatio);
    return new TextAttributes(
        null,
        softBg,
        baseAttributes.getEffectColor(),
        baseAttributes.getEffectType(),
        baseAttributes.getFontType());
  }

  /**
   * Returns {@link ColorKeys} for the given {@code colorId}. If no keys were found for the given
   * {@code colorId}, this method returns the default {@link ColorKeys} instance.
   *
   * @param colorId ID of the color keys to retrieve.
   * @return The {@link ColorKeys} matching the given {@code colorId} or the default color keys.
   *     This method always returns a non-{@code null} value.
   */
  @NotNull
  public static ColorKeys getColorKeys(final int colorId) {
    return COLOR_KEYS
        .stream()
        .filter(x -> x.getId() == colorId)
        .findFirst()
        .map(ColorKeys.class::cast)
        .orElse(DEFAULT_COLOR_KEYS);
  }

  /**
   * Set of Intellij attribute keys that are used to define appearance of Saros users inside the
   * IDE.
   */
  public interface ColorKeys {

    /**
     * Returns the Intellij color key of the {@link TextAttributes} that should be used for
     * highlighting the selection of a user.
     *
     * @return attribute key used for text selection highlighting. Always non-null.
     */
    @NotNull
    TextAttributesKey getSelectionColorKey();

    /**
     * Returns the Intellij color key of the {@link TextAttributes} that should be used for
     * highlighting recent code contributions of a user.
     *
     * @return attribute key used for text contribution highlighting. Always non-null.
     */
    @NotNull
    TextAttributesKey getContributionColorKey();
  }

  /** A set of Intellij color keys that can be referenced using a color ID. */
  public static class IdentifiableColorKeys implements ColorKeys {
    /** ID of this color key set. Used for being referenced by a Saros user. */
    private final int id;

    @NotNull private final TextAttributesKey selectionColorKey;
    @NotNull private final TextAttributesKey contributionColorKey;

    private IdentifiableColorKeys(final int id) {
      this.id = id;

      final String selectionKeyName = SELECTION_KEY_PREFIX + id;
      final String contributionKeyName = CONTRIBUTION_KEY_PREFIX + id;

      this.selectionColorKey =
          TextAttributesKey.createTextAttributesKey(selectionKeyName, HighlighterColors.TEXT);
      this.contributionColorKey =
          TextAttributesKey.createTextAttributesKey(contributionKeyName, HighlighterColors.TEXT);
    }

    @NotNull
    @Override
    public TextAttributesKey getSelectionColorKey() {
      return selectionColorKey;
    }

    @NotNull
    @Override
    public TextAttributesKey getContributionColorKey() {
      return contributionColorKey;
    }

    /**
     * Returns the ID of this color.
     *
     * @return ID of this color.
     */
    public int getId() {
      return id;
    }
  }

  /**
   * Holds Intellij color keys that are used if no matching {@link IdentifiableColorKeys} was found.
   * These color keys are used if user specific color keys have been requested, but no color keys
   * matching a given user ID were found.
   */
  private static final class DefaultColorKeys implements ColorKeys {

    private static final TextAttributesKey DEFAULT_SELECTION_COLOR_KEY =
        TextAttributesKey.createTextAttributesKey(DEFAULT_SELECTION_KEY, HighlighterColors.TEXT);
    private static final TextAttributesKey DEFAULT_CONTRIBUTION_COLOR_KEY =
        TextAttributesKey.createTextAttributesKey(DEFAULT_CONTRIBUTION_KEY, HighlighterColors.TEXT);

    @NotNull
    @Override
    public TextAttributesKey getSelectionColorKey() {
      return DEFAULT_SELECTION_COLOR_KEY;
    }

    @NotNull
    @Override
    public TextAttributesKey getContributionColorKey() {
      return DEFAULT_CONTRIBUTION_COLOR_KEY;
    }
  }
}
