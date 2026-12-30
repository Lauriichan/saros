package saros.preferences;

/**
 * This class provide constants for the preferences. This ensure the correct usage, when they are
 * loaded and stored.
 */
public class PreferenceConstants {

  private PreferenceConstants() {
    // hide constructor
  }

  public static final String AUTO_CONNECT = "autoconnect";

  public static final String AUTO_PORTMAPPING_DEVICEID = "autoportmappingdeviceid";

  public static final String AUTO_PORTMAPPING_LASTMAPPEDPORT = "autoportmappinglastmappedport";

  public static final String SKYPE_USERNAME = "skypename";

  public static final String SERVER_SUPPORT = "server_support";

  public static final String CONCURRENT_UNDO = "concurrent_undo";

  public static final String SMACK_DEBUG_MODE = "smack_debug_mode";

  public static final String FILE_TRANSFER_PORT = "port";

  public static final String USE_NEXT_PORTS_FOR_FILE_TRANSFER = "use_next_ports_for_file_transfer";

  public static final String FORCE_IBB_CONNECTIONS = "chatfiletransfer";

  public static final String LOCAL_SOCKS5_PROXY_DISABLED = " local_socks5_proxy_disabled";

  public static final String LOCAL_SOCKS5_PROXY_USE_UPNP_EXTERNAL_ADDRESS =
      "local_socks5_proxy_use_upnp_external_address";

  public static final String LOCAL_SOCKS5_PROXY_CANDIDATES = "local_socks5_proxy_candidates";

  public static final String STUN = "stun_server";

  public static final String STUN_PORT = "stun_server_port";

  /** color ID that should be used in a session if it is not already occupied */
  public static final String FAVORITE_SESSION_COLOR_ID = "favorite.session.color.id";

  /** Custom hex user color ({@code #RRGGBB}) preferred over the default 5-color palette. */
  public static final String FAVORITE_SESSION_COLOR_HEX = "favorite.session.color.hex";

  /** {@code InfoManager} key used to broadcast a user's custom hex color ({@code #RRGGBB}). */
  public static final String USER_COLOR_HEX_KEY = "color_hex";

  public static final String SESSION_NICKNAME = "session.nickname";

  /** Local display nickname shown in the session tree and chat (defaults to {@code "Me"}). */
  public static final String LOCAL_NICKNAME = "local.nickname";

  /** Editor highlight tint strength in percent ({@code 10..100}, default {@code 60}). */
  public static final String HIGHLIGHT_TINT_PERCENT = "highlight.tint.percent";

  /** Per-IDE default XMPP account JID ({@code username@domain}), overriding shared {@code config.dat}. */
  public static final String DEFAULT_ACCOUNT_JID = "DEFAULT_ACCOUNT_JID";

  /** Encoded map of local per-JID nickname overrides (no XMPP friend request required). */
  public static final String REMOTE_NICKNAMES = "REMOTE_NICKNAMES";

  /** Optional custom audio file path for outgoing chat message notifications. */
  public static final String SOUND_FILE_MESSAGE_SENT = "sound.file.message.sent";

  /** Optional custom audio file path for incoming chat message notifications. */
  public static final String SOUND_FILE_MESSAGE_RECEIVED = "sound.file.message.received";

  /** Optional custom audio file path for contact-online notifications. */
  public static final String SOUND_FILE_CONTACT_ONLINE = "sound.file.contact.online";

  /** Optional custom audio file path for contact-offline notifications. */
  public static final String SOUND_FILE_CONTACT_OFFLINE = "sound.file.contact.offline";

  public static final String INSTANT_SESSION_START_PREFERRED = "instant_session_start_preferred";
}
