package saros.intellij.ui.chat;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.communication.chat.muc.MultiUserChatPreferences;
import saros.negotiation.hooks.ISessionNegotiationHook;
import saros.negotiation.hooks.SessionNegotiationHookManager;
import saros.net.util.XMPPUtils;
import saros.net.xmpp.JID;
import saros.preferences.IPreferenceStore;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * Exchanges Multi-User Chat (MUC) room configuration between host and invited participants using
 * the same {@code "multiUserChat"} session negotiation hook as Eclipse so cross-IDE session chats
 * join the same room.
 */
public class IntellijMUCNegotiationManager {

  private static final Logger log = Logger.getLogger(IntellijMUCNegotiationManager.class);
  private static final String NOT_IN_SESSION = "NOT_IN_SESSION";

  private final ISarosSessionManager sessionManager;
  private final String password;
  private volatile MultiUserChatPreferences sessionPreferences;

  private final ISessionNegotiationHook negotiationHook =
      new ISessionNegotiationHook() {
        private static final String HOOK_IDENTIFIER = "multiUserChat";
        private static final String KEY_SERVICE = "service";
        private static final String KEY_ROOMNAME = "roomName";
        private static final String KEY_PASSWORD = "password";

        @Override
        public Map<String, String> tellClientPreferences() {
          return null;
        }

        @Override
        public void setInitialHostPreferences(IPreferenceStore hostPreferences) {
          // NOP
        }

        @Override
        public Map<String, String> considerClientPreferences(
            JID client, Map<String, String> input) {
          MultiUserChatPreferences own = getOwnPreferences();
          Map<String, String> map = new HashMap<>();
          map.put(KEY_PASSWORD, own.getPassword());
          map.put(KEY_ROOMNAME, own.getRoomName());
          map.put(KEY_SERVICE, own.getService());
          return map;
        }

        @Override
        public void applyActualParameters(
            Map<String, String> input,
            IPreferenceStore hostPreferences,
            IPreferenceStore clientPreferences) {
          if (input == null) {
            return;
          }
          String service = input.get(KEY_SERVICE);
          String roomName = input.get(KEY_ROOMNAME);
          String actualPassword = input.get(KEY_PASSWORD);
          if (service == null || roomName == null || actualPassword == null) {
            return;
          }
          setSessionPreferences(new MultiUserChatPreferences(service, roomName, actualPassword));
        }

        @Override
        public String getIdentifier() {
          return HOOK_IDENTIFIER;
        }
      };

  public IntellijMUCNegotiationManager(
      ISarosSessionManager sessionManager, SessionNegotiationHookManager hooks) {
    this.sessionManager = sessionManager;
    this.password = String.valueOf(new Random().nextInt());
    hooks.addHook(negotiationHook);
  }

  /** Returns the host's MUC room configuration for the active session. */
  @NotNull
  public MultiUserChatPreferences getOwnPreferences() {
    ISarosSession session = sessionManager.getSession();
    String service = XMPPUtils.getMultiUserChatService();
    if (service != null && service.isEmpty()) {
      service = null;
    }
    return new MultiUserChatPreferences(
        service, "SAROS_" + (session != null ? session.getID() : NOT_IN_SESSION), password);
  }

  @Nullable
  public MultiUserChatPreferences getSessionPreferences() {
    return sessionPreferences;
  }

  public void setSessionPreferences(@NotNull MultiUserChatPreferences remotePreferences) {
    log.debug(
        "Got host MUC config: service="
            + remotePreferences.getService()
            + " room="
            + remotePreferences.getRoomName());
    this.sessionPreferences = remotePreferences;
  }
}
