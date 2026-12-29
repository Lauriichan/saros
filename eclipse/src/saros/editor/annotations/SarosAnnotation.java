package saros.editor.annotations;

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
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.session.User;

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

  public static void configureColorSources(
      Preferences preferences, InfoManager infoManager, XMPPContactsService contactsService) {
    colorPreferences = preferences;
    colorInfoManager = infoManager;
    colorContactsService = contactsService;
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

  /** Resolves a user's custom hex RGB from local preferences or remote {@link InfoManager}. */
  public static RGB resolveCustomHexRgb(User user) {
    if (user == null) {
      return null;
    }
    if (user.isLocal() && colorPreferences != null) {
      return parseHexRgb(colorPreferences.getFavoriteColorHex());
    }
    if (!user.isLocal() && colorInfoManager != null && colorContactsService != null) {
      XMPPContact contact = colorContactsService.getContact(user.getJID().getBase()).orElse(null);
      if (contact != null) {
        String hex =
            colorInfoManager
                .getRemoteInfo(contact, PreferenceConstants.USER_COLOR_HEX_KEY)
                .orElse("");
        return parseHexRgb(hex);
      }
    }
    return null;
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
        store, lookup, SelectionAnnotation.TYPE, colorId, blendRgb(bg, custom, SELECTION_BLEND_RATIO));
    updateAnnotationPrefColor(
        store,
        lookup,
        ContributionAnnotation.TYPE,
        colorId,
        blendRgb(bg, custom, CONTRIBUTION_BLEND_RATIO));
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
    return getColor(ContributionAnnotation.TYPE, colorID);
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
      rgb = blendRgb(getEditorBackgroundRgb(), rgb, SELECTION_BLEND_RATIO);
    } else if (ContributionAnnotation.TYPE.equals(type)) {
      rgb = blendRgb(getEditorBackgroundRgb(), rgb, CONTRIBUTION_BLEND_RATIO);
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
