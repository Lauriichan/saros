package saros.editor.annotations;

import java.util.HashSet;
import java.util.Set;
import org.apache.log4j.Logger;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.preference.PreferenceConverter;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.editors.text.EditorsUI;
import org.eclipse.ui.texteditor.AbstractTextEditor;
import org.eclipse.ui.texteditor.AnnotationPreference;
import org.eclipse.ui.texteditor.AnnotationPreferenceLookup;
import saros.communication.InfoManager;
import saros.net.util.XMPPUtils;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.NicknameDisambiguator;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.User;
import saros.util.CoreUtils;

/**
 * Abstract base class for {@link Annotation}s.
 *
 * <p>Configuration of the annotations is done in the plugin-xml.
 */
public abstract class SarosAnnotation extends Annotation {
  private static final Logger log = Logger.getLogger(SarosAnnotation.class);

  /**
   * Constant representing the amount of configured annotations for each Saros annotation type in
   * the plugin.xml file.
   */
  public static final int SIZE = 5;

  /** Selection background tint ratio (60% user color over 40% editor background). */
  public static final double SELECTION_BLEND_RATIO = 0.60;

  /** Contribution background tint ratio (35% user color over 65% editor background). */
  public static final double CONTRIBUTION_BLEND_RATIO = 0.35;

  private static volatile Preferences colorPreferences;
  private static volatile InfoManager colorInfoManager;
  private static volatile XMPPContactsService colorContactsService;
  private static volatile ISarosSessionManager colorSessionManager;

  public static void configureColorSources(
      Preferences preferences, InfoManager infoManager, XMPPContactsService contactsService) {
    configureColorSources(preferences, infoManager, contactsService, colorSessionManager);
  }

  public static void configureColorSources(
      Preferences preferences,
      InfoManager infoManager,
      XMPPContactsService contactsService,
      ISarosSessionManager sessionManager) {
    colorPreferences = preferences;
    colorInfoManager = infoManager;
    colorContactsService = contactsService;
    colorSessionManager = sessionManager;
  }

  /**
   * Source of this annotation (JID).
   *
   * <p>All access should use getSource()
   */
  private User source;

  /**
   * Creates a SarosAnnotation.
   *
   * @param type of the {@link Annotation}.
   * @param isNumbered whether the type should be extended by the color ID of the source.
   * @param text for the tooltip.
   * @param source the user which created this annotation
   */
  public SarosAnnotation(String type, boolean isNumbered, String text, User source) {
    super(type, false, text);
    this.source = source;

    if (isNumbered) setType(getNumberedType(type, source.getColorID()));
  }

  public User getSource() {
    return source;
  }

  /**
   * Shorthand for <code>getUserColor(user.getColorID())</code>.
   *
   * <p><b>Important notice:</b> Every returned color instance allocates OS resources that need to
   * be disposed with {@link Color#dispose()}!
   *
   * @see #getUserColor(int)
   */
  public static Color getUserColor(User user) {
    if (user != null) {
      RGB custom = resolveCustomHexRgb(user);
      if (custom != null) {
        return new Color(Display.getDefault(), custom);
      }
    }
    return getUserColor(user.getColorID());
  }

  /** Returns the active selection blend ratio from preferences (falling back to 0.60). */
  public static double getSelectionBlendRatio() {
    return colorPreferences != null
        ? colorPreferences.getSelectionBlendRatio()
        : SELECTION_BLEND_RATIO;
  }

  /** Returns the active contribution blend ratio from preferences (falling back to 0.35). */
  public static double getContributionBlendRatio() {
    return colorPreferences != null
        ? colorPreferences.getContributionBlendRatio()
        : CONTRIBUTION_BLEND_RATIO;
  }

  /**
   * Returns the configured local display name (custom nickname from preferences if non-empty, else
   * {@code "Me"}).
   */
  public static String resolveLocalDisplayName() {
    if (colorPreferences != null) {
      return colorPreferences.getLocalDisplayName();
    }
    return "Me";
  }

  /**
   * Resolves a remote user's display name using local nickname overrides first, then the XMPP
   * roster nickname, and finally {@code fallback} (or the full bare JID).
   */
  public static String resolveDisplayName(JID jid, String fallback) {
    if (jid == null) {
      return fallback != null ? fallback : "";
    }
    if (colorPreferences != null) {
      String override = colorPreferences.getRemoteNickname(jid);
      if (!override.isEmpty()) {
        return override;
      }
      if (colorContactsService != null) {
        return colorPreferences.getDisplayName(jid, colorContactsService);
      }
    }
    if (fallback != null && !fallback.isEmpty()) {
      return fallback;
    }
    return XMPPUtils.getNickname(null, jid, jid.getBase());
  }

  /** Resolves a session {@link User}'s display name (local nickname or remote override first). */
  public static String resolveUserDisplayName(User user) {
    if (user == null) {
      return "";
    }
    if (user.isLocal()) {
      return resolveLocalDisplayName();
    }
    return resolveDisplayName(user.getJID(), CoreUtils.determineUserDisplayName(user));
  }

  /**
   * Returns a deterministic disambiguation suffix ({@code "#1"}, {@code "#2"}, ...) when multiple
   * known remote contacts or session participants share the same display name, or {@code ""} when
   * unique (and always {@code ""} for the local user).
   */
  public static String resolveDisambiguationSuffix(JID targetJid) {
    if (targetJid == null || colorPreferences == null) {
      return "";
    }
    JID targetBare = targetJid.getBareJID();
    ISarosSession session = colorSessionManager != null ? colorSessionManager.getSession() : null;
    if (session != null && session.getLocalUser() != null && session.getLocalUser().getJID() != null) {
      if (targetBare.equals(session.getLocalUser().getJID().getBareJID())) {
        return "";
      }
    }

    Set<JID> allJids = new HashSet<>();
    if (colorContactsService != null) {
      for (XMPPContact contact : colorContactsService.getAllContacts()) {
        if (contact != null && contact.getBareJid() != null) {
          allJids.add(contact.getBareJid());
        }
      }
    }
    if (session != null) {
      for (User u : session.getUsers()) {
        if (u != null && !u.isLocal() && u.getJID() != null) {
          allJids.add(u.getJID().getBareJID());
        }
      }
    }
    allJids.add(targetBare);
    return NicknameDisambiguator.getSuffix(
        targetBare, allJids, jid -> colorPreferences.getDisplayName(jid, colorContactsService));
  }

  /** Resolves a user's custom hex RGB from local preferences or remote {@link InfoManager}. */
  public static RGB resolveCustomHexRgb(User user) {
    if (user == null) {
      return null;
    }
    if (user.isLocal() && colorPreferences != null) {
      return parseHexRgb(colorPreferences.getFavoriteColorHex());
    }
    if (!user.isLocal() && colorInfoManager != null) {
      if (user.getJID() != null) {
        String hex =
            colorInfoManager
                .getRemoteInfo(user.getJID(), PreferenceConstants.USER_COLOR_HEX_KEY)
                .orElse("");
        RGB rgb = parseHexRgb(hex);
        if (rgb != null) {
          return rgb;
        }
      }
      if (colorContactsService != null && user.getJID() != null) {
        XMPPContact contact = colorContactsService.getContact(user.getJID().getBase()).orElse(null);
        if (contact != null) {
          String hex =
              colorInfoManager
                  .getRemoteInfo(contact, PreferenceConstants.USER_COLOR_HEX_KEY)
                  .orElse("");
          return parseHexRgb(hex);
        }
      }
    }
    return null;
  }

  /**
   * Resets Eclipse's {@link EditorsUI} annotation colors for a single user {@code colorId} back to
   * the defaults declared in {@code plugin.xml}.
   */
  public static void resetUserColorToDefault(int colorId) {
    if (colorId < 0 || colorId >= SIZE) {
      return;
    }
    IPreferenceStore store = EditorsUI.getPreferenceStore();
    AnnotationPreferenceLookup lookup = EditorsUI.getAnnotationPreferenceLookup();
    String[] types = {
      SelectionAnnotation.TYPE, ContributionAnnotation.TYPE, ViewportAnnotation.TYPE
    };
    for (String type : types) {
      AnnotationPreference ap = lookup.getAnnotationPreference(getNumberedType(type, colorId));
      if (ap != null) {
        store.setToDefault(ap.getColorPreferenceKey());
      }
    }
  }

  /**
   * Applies a custom hex color (softly tinted onto the active editor background) directly into
   * Eclipse's {@link EditorsUI} preference store for the given {@code colorId} so annotation
   * painters update immediately.
   */
  public static void applyCustomColorToEditorsUi(String hex, int colorId) {
    RGB custom = parseHexRgb(hex);
    if (custom == null || colorId < 0 || colorId >= SIZE) {
      return;
    }

    IPreferenceStore store = EditorsUI.getPreferenceStore();
    AnnotationPreferenceLookup lookup = EditorsUI.getAnnotationPreferenceLookup();
    RGB bg = getEditorBackgroundRgb();

    updateAnnotationPrefColor(
        store,
        lookup,
        SelectionAnnotation.TYPE,
        colorId,
        blendRgb(bg, custom, getSelectionBlendRatio()));
    updateAnnotationPrefColor(
        store,
        lookup,
        ContributionAnnotation.TYPE,
        colorId,
        blendRgb(bg, custom, getContributionBlendRatio()));
    updateAnnotationPrefColor(store, lookup, ViewportAnnotation.TYPE, colorId, custom);
  }

  private static void updateAnnotationPrefColor(
      IPreferenceStore store,
      AnnotationPreferenceLookup lookup,
      String type,
      int colorId,
      RGB rgb) {
    AnnotationPreference ap = lookup.getAnnotationPreference(getNumberedType(type, colorId));
    if (ap != null) {
      PreferenceConverter.setValue(store, ap.getColorPreferenceKey(), rgb);
    }
  }

  /**
   * Returns the color that corresponds to a user.
   *
   * <p><b>Important notice:</b> Every returned color instance allocates OS resources that need to
   * be disposed with {@link Color#dispose()}!
   *
   * @param colorID the color id of the user
   * @return the corresponding color
   */
  public static Color getUserColor(int colorID) {
    return getColor(ViewportAnnotation.TYPE, colorID);
  }

  /**
   * Returns the color for the given annotation type and user color id.
   *
   *<p>E.g: <code>getColor("saros.annotations.viewport", 2)
   * <p><b>Important notice:</b> Every returned color instance allocates OS resources that need to
   * be disposed with {@link Color#dispose()}!
   *
   * @see Annotation#getType()
   * @param type annotation type as defined in the plugin.xml
   * @param colorId the color id
   * @return the corresponding color or a default one if no color is stored
   */
  public static Color getColor(final String type, final int colorId) {

    final String typeToLookup = getNumberedType(type, colorId);

    final AnnotationPreference ap =
        EditorsUI.getAnnotationPreferenceLookup().getAnnotationPreference(typeToLookup);

    if (ap == null)
      throw new IllegalArgumentException(
          "could not read color value of annotation '"
              + typeToLookup
              + "' because it does not exists");

    RGB rgb =
        PreferenceConverter.getColor(EditorsUI.getPreferenceStore(), ap.getColorPreferenceKey());

    if (rgb == PreferenceConverter.COLOR_DEFAULT_DEFAULT) { // NOPMD
      rgb = ap.getColorPreferenceValue();
    }

    if (rgb == null)
      throw new IllegalArgumentException(
          "annotation '" + typeToLookup + "' does not have a default color");

    if (SelectionAnnotation.TYPE.equals(type)) {
      rgb = blendRgb(getEditorBackgroundRgb(), rgb, getSelectionBlendRatio());
    } else if (ContributionAnnotation.TYPE.equals(type)) {
      rgb = blendRgb(getEditorBackgroundRgb(), rgb, getContributionBlendRatio());
    }

    return new Color(Display.getDefault(), rgb);
  }

  /**
   * Returns the raw annotation color stored in {@link EditorsUI} (or its default from {@code
   * plugin.xml}) without applying an additional blend pass. Used by {@link SelectionFillUpStrategy}
   * so fill-up rectangles match {@code AnnotationPainter}'s {@link SelectionAnnotation} highlight
   * pixel-for-pixel.
   *
   * <p><b>Important notice:</b> Every returned color instance allocates OS resources that need to
   * be disposed with {@link Color#dispose()}!
   */
  public static Color getRawColor(final String type, final int colorId) {
    final String typeToLookup = getNumberedType(type, colorId);
    final AnnotationPreference ap =
        EditorsUI.getAnnotationPreferenceLookup().getAnnotationPreference(typeToLookup);
    if (ap == null) {
      throw new IllegalArgumentException(
          "could not read color value of annotation '"
              + typeToLookup
              + "' because it does not exists");
    }

    RGB rgb =
        PreferenceConverter.getColor(EditorsUI.getPreferenceStore(), ap.getColorPreferenceKey());
    if (rgb == PreferenceConverter.COLOR_DEFAULT_DEFAULT) { // NOPMD
      rgb = ap.getColorPreferenceValue();
    }
    if (rgb == null) {
      throw new IllegalArgumentException(
          "annotation '" + typeToLookup + "' does not have a default color");
    }
    return new Color(Display.getDefault(), rgb);
  }

  /**
   * Softly blends {@code accent} into {@code base} using {@code ratio} in {@code [0, 1]} so
   * highlight backgrounds stay readable on both dark and light themes.
   */
  public static RGB blendRgb(RGB base, RGB accent, double ratio) {
    double clamped = Math.max(0.0, Math.min(1.0, ratio));
    int r = (int) Math.round(base.red * (1.0 - clamped) + accent.red * clamped);
    int g = (int) Math.round(base.green * (1.0 - clamped) + accent.green * clamped);
    int b = (int) Math.round(base.blue * (1.0 - clamped) + accent.blue * clamped);
    return new RGB(
        Math.max(0, Math.min(255, r)),
        Math.max(0, Math.min(255, g)),
        Math.max(0, Math.min(255, b)));
  }

  /** Parses a hex color string via {@link Preferences#normalizeHexColor(String)}. */
  public static RGB parseHexRgb(String hex) {
    String normalized = Preferences.normalizeHexColor(hex);
    if (normalized.isEmpty()) {
      return null;
    }
    int r = Integer.parseInt(normalized.substring(1, 3), 16);
    int g = Integer.parseInt(normalized.substring(3, 5), 16);
    int b = Integer.parseInt(normalized.substring(5, 7), 16);
    return new RGB(r, g, b);
  }

  private static RGB getEditorBackgroundRgb() {
    try {
      IPreferenceStore store = EditorsUI.getPreferenceStore();
      if (store != null
          && !store.getBoolean(AbstractTextEditor.PREFERENCE_COLOR_BACKGROUND_SYSTEM_DEFAULT)) {
        RGB bg =
            PreferenceConverter.getColor(store, AbstractTextEditor.PREFERENCE_COLOR_BACKGROUND);
        if (bg != null && bg != PreferenceConverter.COLOR_DEFAULT_DEFAULT) {
          return bg;
        }
      }
      Display display = Display.getDefault();
      if (display != null && !display.isDisposed()) {
        return display.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
      }
    } catch (RuntimeException e) {
      log.debug("Could not determine editor background color", e);
    }
    return new RGB(43, 45, 48);
  }

  /**
   * Loads the default colors from the plugin.xml and overwrites possible errors in the EditorsUI
   * preference store.
   */
  public static void resetColors() {

    log.debug("resetting annotation colors");

    final IPreferenceStore preferenceStore = EditorsUI.getPreferenceStore();

    final AnnotationPreferenceLookup lookup = EditorsUI.getAnnotationPreferenceLookup();

    final String[] annotationTypesToReset = {
      SelectionAnnotation.TYPE, ViewportAnnotation.TYPE, ContributionAnnotation.TYPE
    };

    for (int i = 0; i <= SIZE; ++i) {

      for (String annotationType : annotationTypesToReset) {

        final String annotationTypeToLookup = getNumberedType(annotationType, i);

        final AnnotationPreference preference =
            lookup.getAnnotationPreference(annotationTypeToLookup);

        if (preference == null) {
          log.warn("could not reset color for annotation type: " + annotationTypeToLookup);
          continue;
        }

        preferenceStore.setToDefault(preference.getColorPreferenceKey());

        if (log.isTraceEnabled()) {
          log.trace(
              "reset "
                  + annotationTypeToLookup
                  + " to: "
                  + preferenceStore.getString(preference.getColorPreferenceKey()));
        }
      }
    }
  }

  /**
   * Creates a per-user type from a base type and a color id.
   *
   * <p>Typically used to distinguish annotations stemming from different users (in contexts where
   * the user himself is not important, but his color is).
   *
   * @param type The type String of an annotation without a user- (or color-)specification
   * @param colorID The specificator. This method can cope with non-color ids.
   */
  public static String getNumberedType(final String type, final int colorID) {

    final String colorIDSuffix;

    if (colorID < 0 || colorID >= SIZE) colorIDSuffix = "default";
    else colorIDSuffix = String.valueOf(colorID + 1);

    return type + "." + colorIDSuffix;
  }
}
