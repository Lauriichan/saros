package saros.intellij.editor.colorstorage;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.HighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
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
  public static final double SELECTION_BLEND_RATIO = 0.32;
  public static final double CONTRIBUTION_BLEND_RATIO = 0.18;

  private static final Color FALLBACK_DARK_BACKGROUND = new Color(0x2B, 0x2D, 0x30);

  private ColorManager() {}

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
        IntelliJPreferences prefs = context.getComponent(IntelliJPreferences.class);
        return prefs != null ? parseHexColor(prefs.getFavoriteColorHex()) : null;
      }

      InfoManager infoManager = context.getComponent(InfoManager.class);
      XMPPContactsService contactsService = context.getComponent(XMPPContactsService.class);
      if (infoManager == null || contactsService == null) {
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
