package saros.intellij.preferences;

import java.util.Locale;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.intellij.IntellijApplicationLifecycle;
import saros.preferences.IPreferenceStore;
import saros.preferences.PreferenceInitializer;
import saros.preferences.Preferences;

/**
 * IntelliJ implementation of the {@link Preferences} abstract class, that uses an {@link
 * PropertiesComponentAdapter}.
 *
 * <p>Preferences that are custom to IntelliJ may be defined here.
 */
public class IntelliJPreferences extends Preferences {

  public static final String SHOW_CONTRIBUTION_ANNOTATIONS = "show.contribution.annotations";
  public static final String AUTO_STOP_EMPTY_SESSION = "auto.stop.empty.session";
  public static final String ENABLE_BALLOON_NOTIFICATION = "enable_balloon_notification";

  public static final String AUTO_STOP_PROMPT = "prompt";
  public static final String AUTO_STOP_ALWAYS = "always";
  public static final String AUTO_STOP_NEVER = "never";

  public static final String SOUND_ENABLED = "saros.intellij.sound.enabled";
  public static final String SOUND_PLAY_EVENT_MESSAGE_SENT = "sound.play.event.message.sent";
  public static final String SOUND_PLAY_EVENT_MESSAGE_RECEIVED =
      "sound.play.event.message.received";
  public static final String SOUND_PLAY_EVENT_CONTACT_ONLINE = "sound.play.event.contact.online";
  public static final String SOUND_PLAY_EVENT_CONTACT_OFFLINE = "sound.play.event.contact.offline";

  public static final String ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS =
      "saros.intellij.selection.always_use_saros_color";

  public IntelliJPreferences(PropertiesComponentAdapter store) {
    super(store);
    PreferenceInitializer.initialize(store);
    initIntelliJDefaults(store);
  }

  private IntelliJPreferences(IPreferenceStore store, boolean initDefaults) {
    super(store);
    if (initDefaults) {
      PreferenceInitializer.initialize(store);
      initIntelliJDefaults(store);
    }
  }

  /** Creates an instance backed by an arbitrary store (for unit tests without IDE services). */
  public static IntelliJPreferences createForTesting(IPreferenceStore store) {
    return new IntelliJPreferences(store, true);
  }

  private static void initIntelliJDefaults(IPreferenceStore store) {
    store.setDefault(SHOW_CONTRIBUTION_ANNOTATIONS, true);
    store.setDefault(AUTO_STOP_EMPTY_SESSION, AUTO_STOP_PROMPT);
    store.setDefault(ENABLE_BALLOON_NOTIFICATION, true);
    store.setDefault(SOUND_ENABLED, true);
    store.setDefault(SOUND_PLAY_EVENT_MESSAGE_SENT, true);
    store.setDefault(SOUND_PLAY_EVENT_MESSAGE_RECEIVED, true);
    store.setDefault(SOUND_PLAY_EVENT_CONTACT_ONLINE, true);
    store.setDefault(SOUND_PLAY_EVENT_CONTACT_OFFLINE, true);
    store.setDefault(ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS, false);
  }

  /**
   * Returns the active {@link IntelliJPreferences} instance from the Saros context, or {@code null}
   * if the lifecycle is not yet initialized (e.g. in unit tests).
   */
  @Nullable
  public static IntelliJPreferences getActiveInstance() {
    try {
      saros.context.ContainerContext context =
          IntellijApplicationLifecycle.getInstance().getSarosContext();
      Preferences prefs = context.getComponent(Preferences.class);
      if (prefs instanceof IntelliJPreferences) {
        return (IntelliJPreferences) prefs;
      }
      return context.getComponent(IntelliJPreferences.class);
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  public static @NotNull String normalizeAutoStopMode(@Nullable String mode) {
    if (mode == null) {
      return AUTO_STOP_PROMPT;
    }
    String normalized = mode.trim().toLowerCase(Locale.ROOT);
    if (AUTO_STOP_ALWAYS.equals(normalized)) {
      return AUTO_STOP_ALWAYS;
    }
    if (AUTO_STOP_NEVER.equals(normalized)) {
      return AUTO_STOP_NEVER;
    }
    return AUTO_STOP_PROMPT;
  }

  public boolean isShowContributionAnnotations() {
    return store.getBoolean(SHOW_CONTRIBUTION_ANNOTATIONS);
  }

  public void setShowContributionAnnotations(boolean show) {
    store.setValue(SHOW_CONTRIBUTION_ANNOTATIONS, show);
  }

  public @NotNull String getAutoStopEmptySession() {
    return normalizeAutoStopMode(store.getString(AUTO_STOP_EMPTY_SESSION));
  }

  public void setAutoStopEmptySession(@Nullable String mode) {
    store.setValue(AUTO_STOP_EMPTY_SESSION, normalizeAutoStopMode(mode));
  }

  public boolean isBalloonNotificationEnabled() {
    return store.getBoolean(ENABLE_BALLOON_NOTIFICATION);
  }

  public void setBalloonNotificationEnabled(boolean enabled) {
    store.setValue(ENABLE_BALLOON_NOTIFICATION, enabled);
  }

  public boolean isSoundEnabled() {
    return store.getBoolean(SOUND_ENABLED);
  }

  public void setSoundEnabled(boolean enabled) {
    store.setValue(SOUND_ENABLED, enabled);
  }

  public boolean isSoundPlayEventMessageSent() {
    return store.getBoolean(SOUND_PLAY_EVENT_MESSAGE_SENT);
  }

  public void setSoundPlayEventMessageSent(boolean enabled) {
    store.setValue(SOUND_PLAY_EVENT_MESSAGE_SENT, enabled);
  }

  public boolean isSoundPlayEventMessageReceived() {
    return store.getBoolean(SOUND_PLAY_EVENT_MESSAGE_RECEIVED);
  }

  public void setSoundPlayEventMessageReceived(boolean enabled) {
    store.setValue(SOUND_PLAY_EVENT_MESSAGE_RECEIVED, enabled);
  }

  public boolean isSoundPlayEventContactOnline() {
    return store.getBoolean(SOUND_PLAY_EVENT_CONTACT_ONLINE);
  }

  public void setSoundPlayEventContactOnline(boolean enabled) {
    store.setValue(SOUND_PLAY_EVENT_CONTACT_ONLINE, enabled);
  }

  public boolean isSoundPlayEventContactOffline() {
    return store.getBoolean(SOUND_PLAY_EVENT_CONTACT_OFFLINE);
  }

  public void setSoundPlayEventContactOffline(boolean enabled) {
    store.setValue(SOUND_PLAY_EVENT_CONTACT_OFFLINE, enabled);
  }

  public boolean isAlwaysUseSarosColorForSelections() {
    return store.getBoolean(ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS);
  }

  public void setAlwaysUseSarosColorForSelections(boolean enabled) {
    store.setValue(ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS, enabled);
  }
}
