package saros.preferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import saros.editor.colorstorage.UserColorID;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;

/**
 * Preferences provide methods to get and set preferences on an IDE-specific level (i.e. they are
 * shared for all Saros instances of one IDE).
 *
 * <p>These Preferences are stored using an {@link IPreferenceStore}.
 */
public abstract class Preferences {

  protected final IPreferenceStore store;

  public Preferences(IPreferenceStore store) {
    this.store = store;
  }

  /**
   * Returns whether debug mode for SMACK is enabled or not.
   *
   * @return true if debug is enabled.
   */
  public boolean isSmackDebugModeEnabled() {
    return store.getBoolean(PreferenceConstants.SMACK_DEBUG_MODE);
  }

  /** @return Saros's XMPP server DNS address. */
  public String getSarosXMPPServer() {
    return "saros-con.imp.fu-berlin.de";
  }

  /**
   * @return the default server.<br>
   *     Is never empty or null.
   */
  public String getDefaultServer() {
    return getSarosXMPPServer();
  }

  /**
   * Returns whether auto-connect is enabled or not.
   *
   * @return true if auto-connect is enabled.
   */
  public boolean isAutoConnecting() {
    return store.getBoolean(PreferenceConstants.AUTO_CONNECT);
  }

  /**
   * Returns whether port mapping is enabled or not by evaluating the stored deviceID to be empty or
   * not.
   *
   * @return true if port mapping is enabled, false otherwise
   */
  public boolean isAutoPortmappingEnabled() {
    return !store.getString(PreferenceConstants.AUTO_PORTMAPPING_DEVICEID).isEmpty();
  }

  /** @return the Socks5 candidates for the Socks5 proxy */
  public List<String> getSocks5Candidates() {
    String addresses = store.getString(PreferenceConstants.LOCAL_SOCKS5_PROXY_CANDIDATES);

    List<String> result = new ArrayList<String>();

    for (String address : addresses.split(",")) {
      address = address.trim();

      if (address.isEmpty()) continue;

      result.add(address);
    }

    return result;
  }

  /**
   * Returns whether the external address of the gateway should be used as a Socks5 candidate or
   * not.
   *
   * @return true if external address of the gateway should be used as a Socks5 candidate, false
   *     otherwise
   */
  public boolean useExternalGatewayAddress() {
    return store.getBoolean(PreferenceConstants.LOCAL_SOCKS5_PROXY_USE_UPNP_EXTERNAL_ADDRESS);
  }

  /**
   * Returns the device ID of the gateway to perform port mapping on.
   *
   * @return Device ID of the gateway or empty String if disabled.
   */
  public String getAutoPortmappingGatewayID() {
    return store.getString(PreferenceConstants.AUTO_PORTMAPPING_DEVICEID);
  }

  /** @return the last port of the auto port mapping. */
  public int getAutoPortmappingLastPort() {
    return store.getInt(PreferenceConstants.AUTO_PORTMAPPING_LASTMAPPEDPORT);
  }

  /**
   * Returns the Skype user name or an empty string if none was specified.
   *
   * @return the user name.for Skype or an empty string
   */
  public String getSkypeUserName() {
    return store.getString(PreferenceConstants.SKYPE_USERNAME);
  }

  /**
   * Returns the port for SOCKS5 file transfer. If {@link
   * PreferenceConstants#USE_NEXT_PORTS_FOR_FILE_TRANSFER} is set, a negative number is returned
   * (smacks will try next free ports above this number)
   *
   * @return port for smacks configuration (negative if to try out ports above)
   */
  public int getFileTransferPort() {
    int port = store.getInt(PreferenceConstants.FILE_TRANSFER_PORT);

    if (store.getBoolean(PreferenceConstants.USE_NEXT_PORTS_FOR_FILE_TRANSFER)) return -port;
    else return port;
  }

  /**
   * Returns whether force In-Band Bytestreams (IBB) transport is enabled or not.
   *
   * @return true if force In-Band Bytestreams (IBB) transport is enabled.
   */
  public boolean forceIBBTransport() {
    return store.getBoolean(PreferenceConstants.FORCE_IBB_CONNECTIONS);
  }

  /**
   * Returns whether concurrent undo is enabled or not.
   *
   * @return true if concurrent undo is enabled.
   */
  public boolean isConcurrentUndoActivated() {
    return store.getBoolean(PreferenceConstants.CONCURRENT_UNDO);
  }

  /**
   * Returns whether local SOCKS5 proxy is enabled or not.
   *
   * @return true if local SOCKS5 proxy is enabled.
   */
  public boolean isLocalSOCKS5ProxyEnabled() {
    return !store.getBoolean(PreferenceConstants.LOCAL_SOCKS5_PROXY_DISABLED);
  }

  /** @return Stun IP address. */
  public String getStunIP() {
    return store.getString(PreferenceConstants.STUN);
  }

  /** @return Stun Port. */
  public int getStunPort() {
    return store.getInt(PreferenceConstants.STUN_PORT);
  }

  /**
   * Returns the favorite color ID that should be used during a session.
   *
   * @return the favorite color ID or {@value UserColorID#UNKNOWN} if no favorite color ID is
   *     available
   */
  public int getFavoriteColorID() {
    return store.getInt(PreferenceConstants.FAVORITE_SESSION_COLOR_ID);
  }

  /**
   * Returns the user's preferred custom hex color in {@code #RRGGBB} format, or an empty string if
   * none is configured or the stored value is invalid.
   */
  public String getFavoriteColorHex() {
    return normalizeHexColor(store.getString(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX));
  }

  /**
   * Stores the user's preferred custom hex color after normalizing it to {@code #RRGGBB}. Passing
   * {@code null}, empty string, or an invalid value clears it to {@code ""}.
   */
  public void setFavoriteColorHex(String hex) {
    store.setValue(PreferenceConstants.FAVORITE_SESSION_COLOR_HEX, normalizeHexColor(hex));
  }

  /**
   * Validates and normalizes a hex color string to uppercase {@code #RRGGBB}. Accepts {@code
   * #RRGGBB}, {@code RRGGBB}, {@code #RGB}, or {@code RGB}. Returns {@code ""} for {@code null},
   * blank, or invalid input.
   */
  public static String normalizeHexColor(String input) {
    if (input == null) {
      return "";
    }

    String trimmed = input.trim();
    if (trimmed.isEmpty()) {
      return "";
    }

    if (trimmed.startsWith("#")) {
      trimmed = trimmed.substring(1);
    }

    if (trimmed.length() == 3) {
      char r = trimmed.charAt(0);
      char g = trimmed.charAt(1);
      char b = trimmed.charAt(2);
      if (!isHexDigit(r) || !isHexDigit(g) || !isHexDigit(b)) {
        return "";
      }
      return ("#" + r + r + g + g + b + b).toUpperCase(java.util.Locale.ROOT);
    }

    if (trimmed.length() == 6) {
      for (int i = 0; i < 6; i++) {
        if (!isHexDigit(trimmed.charAt(i))) {
          return "";
        }
      }
      return ("#" + trimmed).toUpperCase(java.util.Locale.ROOT);
    }

    return "";
  }

  private static boolean isHexDigit(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
  }

  /** Returns the configured local display nickname, or {@code ""} if unset. */
  public String getLocalNickname() {
    String nick = store.getString(PreferenceConstants.LOCAL_NICKNAME);
    return nick == null ? "" : nick.trim();
  }

  /** Stores the local display nickname (trimmed; {@code null}/blank clears it). */
  public void setLocalNickname(String nickname) {
    store.setValue(PreferenceConstants.LOCAL_NICKNAME, nickname == null ? "" : nickname.trim());
  }

  /** Returns the configured local nickname if non-empty, otherwise {@code "Me"}. */
  public String getLocalDisplayName() {
    String nick = getLocalNickname();
    return nick.isEmpty() ? "Me" : nick;
  }

  /**
   * Returns the local nickname override configured for the given remote user (keyed
   * case-insensitively by bare JID), or {@code ""} if {@code jid} is {@code null} or unset.
   */
  public String getRemoteNickname(JID jid) {
    if (jid == null) {
      return "";
    }
    String key = normalizeRemoteNicknameKey(jid);
    String value = loadRemoteNicknames().get(key);
    if (value == null) {
      return "";
    }
    return value.trim();
  }

  /**
   * Stores or clears a local nickname override for the given remote user without sending any XMPP
   * subscription request. Passing {@code null} or blank {@code nickname} removes the override.
   */
  public void setRemoteNickname(JID jid, String nickname) {
    if (jid == null) {
      return;
    }
    String key = normalizeRemoteNicknameKey(jid);
    Map<String, String> nicknames = loadRemoteNicknames();
    String trimmed = nickname == null ? "" : nickname.trim();
    if (trimmed.isEmpty()) {
      nicknames.remove(key);
    } else {
      nicknames.put(key, trimmed);
    }
    store.setValue(PreferenceConstants.REMOTE_NICKNAMES, encodeRemoteNicknames(nicknames));
  }

  /**
   * Resolves a remote user's display name using precedence: local override &gt; XMPP roster
   * nickname &gt; full bare JID. Returns {@code ""} if {@code jid} is {@code null}.
   */
  public String getDisplayName(JID jid, XMPPContactsService contactsService) {
    if (jid == null) {
      return "";
    }
    String override = getRemoteNickname(jid);
    if (!override.isEmpty()) {
      return override;
    }
    String bareJid = jid.getBase();
    if (contactsService != null) {
      String rosterNickname =
          contactsService
              .getContact(bareJid)
              .flatMap(XMPPContact::getNickname)
              .map(String::trim)
              .orElse("");
      if (!rosterNickname.isEmpty()) {
        return rosterNickname;
      }
    }
    return bareJid;
  }

  private static String normalizeRemoteNicknameKey(JID jid) {
    return jid.getBase().toLowerCase(Locale.ROOT);
  }

  private Map<String, String> loadRemoteNicknames() {
    Map<String, String> result = new TreeMap<>();
    String raw = store.getString(PreferenceConstants.REMOTE_NICKNAMES);
    if (raw == null || raw.isEmpty()) {
      return result;
    }
    for (String line : raw.split("\n", -1)) {
      if (line.endsWith("\r")) {
        line = line.substring(0, line.length() - 1);
      }
      if (line.isEmpty()) {
        continue;
      }
      int sep = findUnescapedEquals(line);
      if (sep <= 0) {
        continue;
      }
      String key = unescapeRemoteNicknamePart(line.substring(0, sep));
      String value = unescapeRemoteNicknamePart(line.substring(sep + 1)).trim();
      if (!key.isEmpty() && !value.isEmpty()) {
        result.put(key.toLowerCase(Locale.ROOT), value);
      }
    }
    return result;
  }

  private static String encodeRemoteNicknames(Map<String, String> nicknames) {
    if (nicknames.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (Map.Entry<String, String> entry : nicknames.entrySet()) {
      if (sb.length() > 0) {
        sb.append('\n');
      }
      sb.append(escapeRemoteNicknamePart(entry.getKey()))
          .append('=')
          .append(escapeRemoteNicknamePart(entry.getValue()));
    }
    return sb.toString();
  }

  private static int findUnescapedEquals(String line) {
    boolean escaped = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (escaped) {
        escaped = false;
      } else if (c == '\\') {
        escaped = true;
      } else if (c == '=') {
        return i;
      }
    }
    return -1;
  }

  private static String escapeRemoteNicknamePart(String part) {
    StringBuilder sb = new StringBuilder(part.length());
    for (int i = 0; i < part.length(); i++) {
      char c = part.charAt(i);
      switch (c) {
        case '\\':
          sb.append("\\\\");
          break;
        case '\n':
          sb.append("\\n");
          break;
        case '\r':
          sb.append("\\r");
          break;
        case '=':
          sb.append("\\=");
          break;
        default:
          sb.append(c);
          break;
      }
    }
    return sb.toString();
  }

  private static String unescapeRemoteNicknamePart(String part) {
    StringBuilder sb = new StringBuilder(part.length());
    for (int i = 0; i < part.length(); i++) {
      char c = part.charAt(i);
      if (c == '\\' && i + 1 < part.length()) {
        char next = part.charAt(++i);
        switch (next) {
          case 'n':
            sb.append('\n');
            break;
          case 'r':
            sb.append('\r');
            break;
          case '\\':
            sb.append('\\');
            break;
          case '=':
            sb.append('=');
            break;
          default:
            sb.append(next);
            break;
        }
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  /**
   * Returns the configured highlight tint percentage clamped to {@code 10..100} (defaults to {@code
   * 60} when unset or {@code <= 0}).
   */
  public int getHighlightTintPercent() {
    int value = store.getInt(PreferenceConstants.HIGHLIGHT_TINT_PERCENT);
    if (value <= 0) {
      return 60;
    }
    return Math.max(10, Math.min(100, value));
  }

  /** Stores the highlight tint percentage clamped to {@code 10..100}. */
  public void setHighlightTintPercent(int percent) {
    store.setValue(
        PreferenceConstants.HIGHLIGHT_TINT_PERCENT, Math.max(10, Math.min(100, percent)));
  }

  /** Returns the selection highlight blend ratio ({@code 0.10..1.00}, default {@code 0.60}). */
  public double getSelectionBlendRatio() {
    return getHighlightTintPercent() / 100.0;
  }

  /**
   * Returns the contribution highlight blend ratio scaled proportionally to {@link
   * #getSelectionBlendRatio()} (default {@code ~0.35} at 60%).
   */
  public double getContributionBlendRatio() {
    return Math.min(1.0, (getHighlightTintPercent() / 100.0) * 0.58);
  }

  /** Returns the custom sound file path for outgoing chat messages, or {@code ""} for default. */
  public String getSoundFileMessageSent() {
    return getTrimmedString(PreferenceConstants.SOUND_FILE_MESSAGE_SENT);
  }

  /** Sets or clears the custom sound file path for outgoing chat messages. */
  public void setSoundFileMessageSent(String path) {
    setTrimmedString(PreferenceConstants.SOUND_FILE_MESSAGE_SENT, path);
  }

  /** Returns the custom sound file path for incoming chat messages, or {@code ""} for default. */
  public String getSoundFileMessageReceived() {
    return getTrimmedString(PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED);
  }

  /** Sets or clears the custom sound file path for incoming chat messages. */
  public void setSoundFileMessageReceived(String path) {
    setTrimmedString(PreferenceConstants.SOUND_FILE_MESSAGE_RECEIVED, path);
  }

  /** Returns the custom sound file path for contact-online events, or {@code ""} for default. */
  public String getSoundFileContactOnline() {
    return getTrimmedString(PreferenceConstants.SOUND_FILE_CONTACT_ONLINE);
  }

  /** Sets or clears the custom sound file path for contact-online events. */
  public void setSoundFileContactOnline(String path) {
    setTrimmedString(PreferenceConstants.SOUND_FILE_CONTACT_ONLINE, path);
  }

  /** Returns the custom sound file path for contact-offline events, or {@code ""} for default. */
  public String getSoundFileContactOffline() {
    return getTrimmedString(PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE);
  }

  /** Sets or clears the custom sound file path for contact-offline events. */
  public void setSoundFileContactOffline(String path) {
    setTrimmedString(PreferenceConstants.SOUND_FILE_CONTACT_OFFLINE, path);
  }

  private String getTrimmedString(String key) {
    String value = store.getString(key);
    return value == null ? "" : value.trim();
  }

  private void setTrimmedString(String key, String value) {
    store.setValue(key, value == null ? "" : value.trim());
  }

  /**
   * Returns the preference for instant session start feature.
   *
   * @return true if instant session start is preferred
   */
  public boolean isInstantSessionStartPreferred() {
    return store.getBoolean(PreferenceConstants.INSTANT_SESSION_START_PREFERRED);
  }
}
