package saros.lsp.chat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.log4j.Logger;
import org.jivesoftware.smackx.ChatState;
import saros.communication.chat.IChat;
import saros.communication.chat.IChatListener;
import saros.communication.chat.IChatServiceListener;
import saros.communication.chat.muc.MultiUserChatPreferences;
import saros.communication.chat.muc.MultiUserChatService;
import saros.communication.chat.single.SingleUserChatService;
import saros.lsp.preferences.LspPreferences;
import saros.lsp.protocol.SarosProtocol.ChatMessageInfo;
import saros.lsp.session.LspClientBridge;
import saros.lsp.sound.LspSoundPlayer;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.NicknameDisambiguator;
import saros.preferences.Preferences;

/**
 * Wires {@link MultiUserChatService} and {@link SingleUserChatService}, maintains per-thread chat
 * history ({@code "session"} for MUC or bare JID for 1-on-1), and pushes {@code saros/chatMessage}
 * notifications to the connected LSP client.
 */
public class LspChatManager {

  public static final String SESSION_THREAD_ID = "session";
  private static final Logger log = Logger.getLogger(LspChatManager.class);

  private final MultiUserChatService mucService;
  private final SingleUserChatService sucService;
  private final LspMUCNegotiationManager mucNegotiationManager;
  private final Preferences preferences;
  private final LspClientBridge clientBridge;

  private final Map<String, List<ChatMessageInfo>> historyByThread = new ConcurrentHashMap<>();
  private final Map<String, IChat> directChats = new ConcurrentHashMap<>();
  private final Map<String, String> colorByJid = new ConcurrentHashMap<>();
  private final Map<String, String> nicknameByJid = new ConcurrentHashMap<>();
  private volatile IChat sessionChat;
  private volatile String localBareJid = "";
  private volatile XMPPContactsService contactsService;

  public LspChatManager(
      MultiUserChatService mucService,
      SingleUserChatService sucService,
      LspMUCNegotiationManager mucNegotiationManager,
      Preferences preferences,
      LspClientBridge clientBridge) {
    this.mucService = mucService;
    this.sucService = sucService;
    this.mucNegotiationManager = mucNegotiationManager;
    this.preferences = preferences;
    this.clientBridge = clientBridge;

    if (sucService != null) {
      sucService.addChatServiceListener(
          new IChatServiceListener() {
            @Override
            public void chatCreated(IChat chat, boolean createdLocally) {
              String threadId = resolveDirectThreadId(chat);
              if (threadId != null) {
                directChats.put(threadId, chat);
                attachChatListener(chat, threadId);
              }
            }

            @Override
            public void chatDestroyed(IChat chat) {
              String threadId = resolveDirectThreadId(chat);
              if (threadId != null) {
                directChats.remove(threadId);
              }
            }

            @Override
            public void chatAborted(IChat chat, Optional<String> errorMessage) {
              log.warn("Direct chat aborted: " + errorMessage.orElse(""));
            }
          });
    }
  }

  public void setLocalBareJid(String bareJid) {
    this.localBareJid = bareJid == null ? "" : bareJid;
  }

  public void setContactsService(XMPPContactsService contactsService) {
    this.contactsService = contactsService;
  }

  public void updateColor(String bareJid, String colorHex) {
    if (bareJid != null && colorHex != null && !colorHex.isBlank()) {
      colorByJid.put(bareJid, colorHex);
    }
  }

  public void updateNickname(String bareJid, String nickname) {
    if (bareJid != null) {
      if (nickname == null || nickname.isBlank()) {
        nicknameByJid.remove(bareJid);
      } else {
        nicknameByJid.put(bareJid, nickname.trim());
      }
    }
  }

  public void joinSessionChat(boolean isHost) {
    if (mucService == null) {
      return;
    }
    MultiUserChatPreferences prefs =
        isHost
            ? mucNegotiationManager.getOwnPreferences()
            : mucNegotiationManager.getSessionPreferences();
    if (prefs == null) {
      prefs = mucNegotiationManager.getOwnPreferences();
    }
    if (prefs == null || prefs.getService() == null) {
      log.warn("MUC service unavailable; session chat will use local history fallback");
      return;
    }
    IChat chat = mucService.createChat(prefs);
    if (chat != null) {
      this.sessionChat = chat;
      attachChatListener(chat, SESSION_THREAD_ID);
    }
  }

  public void leaveSessionChat() {
    IChat chat = this.sessionChat;
    this.sessionChat = null;
    if (chat != null && mucService != null) {
      try {
        mucService.destroyChat(chat);
      } catch (RuntimeException e) {
        log.warn("Error leaving MUC session chat", e);
      }
    }
    mucNegotiationManager.clearSessionPreferences();
  }

  public List<ChatMessageInfo> openDirectChat(String bareJid) {
    String normalized = bareJid == null ? "" : new JID(bareJid).getBareJID().toString();
    if (!normalized.isEmpty() && sucService != null && !directChats.containsKey(normalized)) {
      IChat chat = sucService.createChat(new JID(normalized));
      if (chat != null) {
        directChats.put(normalized, chat);
        attachChatListener(chat, normalized);
      }
    }
    return getHistory(normalized);
  }

  public boolean sendMessage(String threadId, String text) {
    if (threadId == null || text == null || text.isBlank()) {
      return false;
    }
    if (SESSION_THREAD_ID.equals(threadId)) {
      if (sessionChat != null) {
        try {
          sessionChat.sendMessage(text);
          playMessageSentSound();
          return true;
        } catch (Exception e) {
          log.warn("Failed to send MUC message", e);
        }
      }
      // Record locally when MUC is unavailable
      recordAndNotify(
          SESSION_THREAD_ID,
          localBareJid,
          resolveDisplayName(localBareJid),
          resolveColor(localBareJid),
          text,
          System.currentTimeMillis(),
          false);
      playMessageSentSound();
      return true;
    }

    String normalized = new JID(threadId).getBareJID().toString();
    IChat direct = directChats.get(normalized);
    if (direct == null && sucService != null) {
      direct = sucService.createChat(new JID(normalized));
      if (direct != null) {
        directChats.put(normalized, direct);
        attachChatListener(direct, normalized);
      }
    }
    if (direct != null) {
      try {
        direct.sendMessage(text);
        playMessageSentSound();
        return true;
      } catch (Exception e) {
        log.warn("Failed to send direct chat message to " + normalized, e);
      }
    }
    return false;
  }

  public void recordSystemMessage(String threadId, String senderJid, String text) {
    String bare = senderJid == null ? "" : new JID(senderJid).getBareJID().toString();
    recordAndNotify(
        threadId,
        bare,
        resolveDisplayName(bare),
        resolveColor(bare),
        text,
        System.currentTimeMillis(),
        true);
  }

  public List<ChatMessageInfo> getHistory(String threadId) {
    if (threadId == null) {
      return Collections.emptyList();
    }
    List<ChatMessageInfo> list = historyByThread.get(threadId);
    if (list == null) {
      return Collections.emptyList();
    }
    return new ArrayList<>(list);
  }

  private void attachChatListener(IChat chat, String threadId) {
    chat.addChatListener(
        new IChatListener() {
          @Override
          public void messageReceived(JID sender, String message) {
            String bare = sender != null ? sender.getBareJID().toString() : "";
            recordAndNotify(
                threadId,
                bare,
                resolveDisplayName(bare),
                resolveColor(bare),
                message,
                new Date().getTime(),
                false);
            if (!bare.isEmpty() && !bare.equals(localBareJid)) {
              playMessageReceivedSound();
            }
          }

          @Override
          public void stateChanged(JID jid, ChatState state) {
            // ignored
          }

          @Override
          public void connected(JID jid) {
            String bare = jid != null ? jid.getBareJID().toString() : "";
            if (!bare.isEmpty() && !bare.equals(localBareJid)) {
              recordSystemMessage(threadId, bare, "joined.");
            }
          }

          @Override
          public void disconnected(JID jid) {
            String bare = jid != null ? jid.getBareJID().toString() : "";
            if (!bare.isEmpty() && !bare.equals(localBareJid)) {
              recordSystemMessage(threadId, bare, "left.");
            }
          }
        });
  }

  private void recordAndNotify(
      String threadId,
      String senderJid,
      String senderName,
      String colorHex,
      String text,
      long timestamp,
      boolean system) {
    String suffix = resolveDisambiguationSuffix(senderJid);
    ChatMessageInfo info =
        new ChatMessageInfo(
            threadId, senderJid, senderName, suffix, colorHex, text, timestamp, system);
    historyByThread.computeIfAbsent(threadId, k -> new CopyOnWriteArrayList<>()).add(info);
    if (clientBridge != null) {
      clientBridge.notifyChatMessage(info);
    }
  }

  private String resolveDisambiguationSuffix(String bareJid) {
    if (bareJid == null || bareJid.isBlank()) {
      return "";
    }
    List<JID> allJids = new ArrayList<>();
    if (contactsService != null) {
      for (XMPPContact contact : contactsService.getAllContacts()) {
        allJids.add(contact.getBareJid());
      }
    }
    for (String known : nicknameByJid.keySet()) {
      allJids.add(new JID(known));
    }
    if (localBareJid != null && !localBareJid.isBlank()) {
      allJids.add(new JID(localBareJid));
    }
    return NicknameDisambiguator.getSuffix(
        new JID(bareJid), allJids, jid -> resolveDisplayName(jid.getBareJID().toString()));
  }

  private String resolveDisplayName(String bareJid) {
    if (bareJid != null && bareJid.equals(localBareJid)) {
      return preferences != null ? preferences.getLocalDisplayName() : "Me";
    }
    if (bareJid == null || bareJid.isBlank()) {
      return "";
    }
    if (preferences != null) {
      String resolved = preferences.getDisplayName(new JID(bareJid), contactsService);
      if (!resolved.equals(bareJid)) {
        return resolved;
      }
    }
    String nick = nicknameByJid.get(bareJid);
    if (nick != null && !nick.isBlank()) {
      return nick;
    }
    return bareJid;
  }

  private void playMessageSentSound() {
    if (preferences instanceof LspPreferences) {
      LspPreferences lspPrefs = (LspPreferences) preferences;
      if (lspPrefs.isSoundEnabled() && lspPrefs.isSoundOnMessageSent()) {
        LspSoundPlayer.playMessageSent(lspPrefs.getSoundFileMessageSent());
      }
    }
  }

  private void playMessageReceivedSound() {
    if (preferences instanceof LspPreferences) {
      LspPreferences lspPrefs = (LspPreferences) preferences;
      if (lspPrefs.isSoundEnabled() && lspPrefs.isSoundOnMessageReceived()) {
        LspSoundPlayer.playMessageReceived(lspPrefs.getSoundFileMessageReceived());
      }
    }
  }

  private String resolveColor(String bareJid) {
    if (bareJid != null && bareJid.equals(localBareJid) && preferences != null) {
      String hex = preferences.getFavoriteColorHex();
      if (!hex.isEmpty()) {
        return hex;
      }
    }
    String cached = bareJid != null ? colorByJid.get(bareJid) : null;
    return (cached != null && !cached.isBlank()) ? cached : "#4A90E2";
  }

  private static String resolveDirectThreadId(IChat chat) {
    if (chat == null || chat.getParticipants() == null) {
      return null;
    }
    for (JID jid : chat.getParticipants()) {
      return jid.getBareJID().toString();
    }
    return null;
  }
}
