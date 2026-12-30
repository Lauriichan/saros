package saros.lsp.preferences;

import java.util.Locale;
import saros.preferences.IPreferenceStore;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;

/** LSP-specific {@link Preferences} backed by {@link LspPreferenceStore}. */
public class LspPreferences extends Preferences {

  public static final String KEY_AUTO_STOP_EMPTY_SESSION = "auto.stop.empty.session";
  public static final String KEY_SHOW_CONTRIBUTION_HIGHLIGHTS = "show.contribution.highlights";
  public static final String KEY_ENABLE_NOTIFICATIONS = "enable.notifications";
  public static final String KEY_SOUND_ENABLED = "sound.enabled";
  public static final String KEY_SOUND_ON_MESSAGE_SENT = "sound.on.message.sent";
  public static final String KEY_SOUND_ON_MESSAGE_RECEIVED = "sound.on.message.received";
  public static final String KEY_SOUND_ON_CONTACT_ONLINE = "sound.on.contact.online";
  public static final String KEY_SOUND_ON_CONTACT_OFFLINE = "sound.on.contact.offline";

  public static final String AUTO_STOP_PROMPT = "prompt";
  public static final String AUTO_STOP_ALWAYS = "always";
  public static final String AUTO_STOP_NEVER = "never";

  public LspPreferences(IPreferenceStore store) {
    super(store);
    store.setDefault(PreferenceConstants.HIGHLIGHT_TINT_PERCENT, 60);
    store.setDefault(PreferenceConstants.FORCE_IBB_CONNECTIONS, true);
    store.setDefault(PreferenceConstants.LOCAL_SOCKS5_PROXY_DISABLED, true);
    store.setDefault(PreferenceConstants.INSTANT_SESSION_START_PREFERRED, true);
    store.setDefault(PreferenceConstants.FAVORITE_SESSION_COLOR_ID, -1);
    store.setDefault(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX, "");
    store.setDefault(PreferenceConstants.LOCAL_NICKNAME, "");
    store.setDefault(KEY_AUTO_STOP_EMPTY_SESSION, AUTO_STOP_PROMPT);
    store.setDefault(KEY_SHOW_CONTRIBUTION_HIGHLIGHTS, true);
    store.setDefault(KEY_ENABLE_NOTIFICATIONS, true);
    store.setDefault(KEY_SOUND_ENABLED, true);
    store.setDefault(KEY_SOUND_ON_MESSAGE_SENT, true);
    store.setDefault(KEY_SOUND_ON_MESSAGE_RECEIVED, true);
    store.setDefault(KEY_SOUND_ON_CONTACT_ONLINE, true);
    store.setDefault(KEY_SOUND_ON_CONTACT_OFFLINE, true);
    store.setDefault(PreferenceConstants.SOUND_FILE_MESSAGE_SENT, "");
    store.setDefault(PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED, "");
    store.setDefault(PreferenceConstants.SOUND_FILE_CONTACT_ONLINE, "");
    store.setDefault(PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE, "");
  }

  /** Enables or disables forcing In-Band Bytestreams (IBB) relay transport. */
  public void setForceIBBTransport(boolean force) {
    store.setValue(PreferenceConstants.FORCE_IBB_CONNECTIONS, force);
  }

  public boolean isInstantSessionStartPreferred() {
    return store.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED);
  }

  public void setInstantSessionStartPreferred(boolean preferred) {
    store.setValue(PreferenceConstants.INSTANT_SESSION_START_PREFERRED, preferred);
  }

  public String getAutoStopEmptySession() {
    return normalizeAutoStopMode(store.getString(KEY_AUTO_STOP_EMPTY_SESSION));
  }

  public void setAutoStopEmptySession(String mode) {
    store.setValue(KEY_AUTO_STOP_EMPTY_SESSION, normalizeAutoStopMode(mode));
  }

  public static String normalizeAutoStopMode(String mode) {
    if (mode == null) {
      return AUTO_STOP_PROMPT;
    }
    String lower = mode.trim().toLowerCase(Locale.ROOT);
    if (AUTO_STOP_ALWAYS.equals(lower) || AUTO_STOP_NEVER.equals(lower)) {
      return lower;
    }
    return AUTO_STOP_PROMPT;
  }

  public boolean isShowContributionHighlights() {
    return store.getBoolean(KEY_SHOW_CONTRIBUTION_HIGHLIGHTS);
  }

  public void setShowContributionHighlights(boolean show) {
    store.setValue(KEY_SHOW_CONTRIBUTION_HIGHLIGHTS, show);
  }

  public boolean isEnableNotifications() {
    return store.getBoolean(KEY_ENABLE_NOTIFICATIONS);
  }

  public void setEnableNotifications(boolean enabled) {
    store.setValue(KEY_ENABLE_NOTIFICATIONS, enabled);
  }

  public boolean isSoundEnabled() {
    return store.getBoolean(KEY_SOUND_ENABLED);
  }

  public void setSoundEnabled(boolean enabled) {
    store.setValue(KEY_SOUND_ENABLED, enabled);
  }

  public boolean isSoundOnMessageSent() {
    return store.getBoolean(KEY_SOUND_ON_MESSAGE_SENT);
  }

  public void setSoundOnMessageSent(boolean enabled) {
    store.setValue(KEY_SOUND_ON_MESSAGE_SENT, enabled);
  }

  public boolean isSoundOnMessageReceived() {
    return store.getBoolean(KEY_SOUND_ON_MESSAGE_RECEIVED);
  }

  public void setSoundOnMessageReceived(boolean enabled) {
    store.setValue(KEY_SOUND_ON_MESSAGE_RECEIVED, enabled);
  }

  public boolean isSoundOnContactOnline() {
    return store.getBoolean(KEY_SOUND_ON_CONTACT_ONLINE);
  }

  public void setSoundOnContactOnline(boolean enabled) {
    store.setValue(KEY_SOUND_ON_CONTACT_ONLINE, enabled);
  }

  public boolean isSoundOnContactOffline() {
    return store.getBoolean(KEY_SOUND_ON_CONTACT_OFFLINE);
  }

  public void setSoundOnContactOffline(boolean enabled) {
    store.setValue(KEY_SOUND_ON_CONTACT_OFFLINE, enabled);
  }
}
