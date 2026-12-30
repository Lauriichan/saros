package saros.communication;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import org.apache.log4j.Logger;
import org.jivesoftware.smack.PacketListener;
import org.jivesoftware.smack.filter.AndFilter;
import org.jivesoftware.smack.packet.IQ;
import org.jivesoftware.smack.packet.Packet;
import saros.communication.extensions.InfoExchangeExtension;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.IContactsUpdate;
import saros.net.xmpp.contact.IContactsUpdate.UpdateType;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;

/**
 * This Component exchanges information in a key-value form with other contacts outside of Sessions.
 *
 * <p>Every info set via {@link #setLocalInfo(String, String)} is send / updated to available
 * contacts with Saros support. Retrieval of available data with {@link #getRemoteInfo(XMPPContact,
 * String)}.
 */
public class InfoManager {
  private static final Logger log = Logger.getLogger(InfoManager.class);

  private final ITransmitter transmitter;
  private final XMPPContactsService contactsService;

  /** Listener notified when a remote contact's advertised info key/value changes. */
  @FunctionalInterface
  public interface InfoListener {
    void infoChanged(XMPPContact contact, String key, String value);
  }

  /**
   * Listener notified when a remote peer's advertised info key/value changes (including non-roster
   * session participants).
   */
  @FunctionalInterface
  public interface JidInfoListener {
    void infoChanged(JID jid, String key, String value);
  }

  private final ConcurrentHashMap<String, String> localInfo = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<XMPPContact, ClientInfo> remoteInfo = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, ClientInfo> remoteInfoByBareJid =
      new ConcurrentHashMap<>();
  private final Set<JID> sessionPeerJids = ConcurrentHashMap.newKeySet();
  private final List<InfoListener> listeners = new CopyOnWriteArrayList<>();
  private final List<JidInfoListener> jidListeners = new CopyOnWriteArrayList<>();

  private final PacketListener infoListener =
      packet -> {
        log.debug("received info from " + packet.getFrom());
        handleInfo(packet);
      };

  private final IContactsUpdate contactsUpdateListener =
      (contact, updateType) -> {
        if (updateType == UpdateType.STATUS || updateType == UpdateType.ADDED) {
          if (contact.map(c -> c.getStatus().isOnline()).orElse(false)) sendInfo(contact.get());
          else if (updateType == UpdateType.STATUS) {
            contact.ifPresent(this::removeRemoteInfo);
          }
        } else if (updateType == UpdateType.REMOVED) {
          contact.ifPresent(this::removeRemoteInfo);
        } else if (updateType == UpdateType.NOT_CONNECTED) {
          remoteInfo.clear();
          remoteInfoByBareJid.clear();
          sessionPeerJids.clear();
        }
      };

  private void removeRemoteInfo(XMPPContact contact) {
    remoteInfo.remove(contact);
    JID bareJid = contact.getBareJid();
    if (bareJid != null) {
      remoteInfoByBareJid.remove(normalizeBareJid(bareJid));
    }
  }

  private final class ClientInfo {
    private final Map<String, String> infos;

    private ClientInfo(Map<String, String> infos) {
      this.infos = new HashMap<>(infos);
    }

    private String getInfo(String key) {
      return infos.get(key);
    }
  }

  public InfoManager(
      IReceiver receiver, ITransmitter transmitter, XMPPContactsService contactsService) {
    this(receiver, transmitter, contactsService, null);
  }

  public InfoManager(
      IReceiver receiver,
      ITransmitter transmitter,
      XMPPContactsService contactsService,
      Preferences preferences) {
    this.transmitter = transmitter;
    this.contactsService = contactsService;
    if (preferences != null) {
      String colorHex = preferences.getFavoriteColorHex();
      if (colorHex != null && !colorHex.isEmpty()) {
        localInfo.put(PreferenceConstants.USER_COLOR_HEX_KEY, colorHex);
      }
    }
    contactsService.addListener(contactsUpdateListener);

    receiver.addPacketListener(
        infoListener,
        new AndFilter(
            InfoExchangeExtension.PROVIDER.getIQFilter(),
            packet -> ((IQ) packet).getType() == IQ.Type.SET));
  }

  /**
   * If available get Information received from other Contacts.
   *
   * @param contact
   * @param key
   * @return Optional the String associated with this contact and key
   */
  public Optional<String> getRemoteInfo(XMPPContact contact, String key) {
    if (contact == null) return Optional.empty();
    ClientInfo clientInfo = remoteInfo.get(contact);
    if (clientInfo != null) return Optional.ofNullable(clientInfo.getInfo(key));
    return getRemoteInfo(contact.getBareJid(), key);
  }

  /**
   * If available, get information received from the given remote JID (works for both roster
   * contacts and non-roster session participants).
   */
  public Optional<String> getRemoteInfo(JID jid, String key) {
    if (jid == null) return Optional.empty();
    ClientInfo clientInfo = remoteInfoByBareJid.get(normalizeBareJid(jid));
    if (clientInfo == null) return Optional.empty();
    return Optional.ofNullable(clientInfo.getInfo(key));
  }

  /**
   * Set a Information that should be broadcasted to other Contacts.
   *
   * @param key
   * @param value if null key is removed from local info
   */
  public void setLocalInfo(String key, String value) {
    Objects.requireNonNull(key, "key is null");

    if (value == null) localInfo.remove(key);
    else localInfo.put(key, value);

    // send new info to all known online contacts (even before they send us info first)
    Set<XMPPContact> targets = new LinkedHashSet<>(remoteInfo.keySet());
    List<XMPPContact> allContacts = contactsService.getAllContacts();
    if (allContacts != null) {
      for (XMPPContact contact : allContacts) {
        if (contact != null && contact.getStatus().isOnline()) {
          targets.add(contact);
        }
      }
    }
    Set<String> sentFullJids = new HashSet<>();
    for (XMPPContact contact : targets) {
      contact
          .getSarosJid()
          .ifPresent(
              sarosJid -> {
                if (sentFullJids.add(sarosJid.toString().toLowerCase(Locale.ROOT))) {
                  sendInfo(sarosJid);
                }
              });
    }
    for (JID peerJid : sessionPeerJids) {
      if (peerJid != null
          && !peerJid.isBareJID()
          && sentFullJids.add(peerJid.toString().toLowerCase(Locale.ROOT))) {
        sendInfo(peerJid);
      }
    }
  }

  /**
   * Registers a resource-qualified session peer so local info updates (such as {@code color_hex})
   * are immediately sent to non-roster participants as well.
   */
  public void registerSessionPeer(JID fullJid) {
    if (fullJid == null || fullJid.isBareJID()) {
      return;
    }
    sessionPeerJids.add(fullJid);
    sendInfo(fullJid);
  }

  /** Unregisters a previously registered session peer. */
  public void unregisterSessionPeer(JID fullJid) {
    if (fullJid == null) {
      return;
    }
    sessionPeerJids.remove(fullJid);
  }

  /** Clears all registered session peers. */
  public void clearSessionPeers() {
    sessionPeerJids.clear();
  }

  public void addInfoListener(InfoListener listener) {
    if (listener != null) {
      listeners.add(listener);
    }
  }

  public void removeInfoListener(InfoListener listener) {
    listeners.remove(listener);
  }

  public void addJidInfoListener(JidInfoListener listener) {
    if (listener != null) {
      jidListeners.add(listener);
    }
  }

  public void removeJidInfoListener(JidInfoListener listener) {
    jidListeners.remove(listener);
  }

  private void handleInfo(Packet packet) {
    String from = packet.getFrom();
    JID fromJid = (from != null && !from.isEmpty()) ? new JID(from) : null;
    String bareKey = fromJid != null ? normalizeBareJid(fromJid) : null;

    InfoExchangeExtension info = InfoExchangeExtension.PROVIDER.getPayload(packet);
    if (info == null) {
      log.warn("from: " + from + ", InfoExchangeExtension packet is malformed");
      return;
    }

    log.debug("received: " + info.getData());
    Map<String, String> newData = info.getData();
    ClientInfo newClientInfo = new ClientInfo(newData);
    ClientInfo previousByJid =
        bareKey != null ? remoteInfoByBareJid.put(bareKey, newClientInfo) : null;

    if (fromJid != null && !jidListeners.isEmpty()) {
      JID bareJid = fromJid.getBareJID();
      notifyInfoDiff(
          newData, previousByJid, (key, value) -> notifyJidInfoChanged(bareJid, key, value));
    }

    Optional<XMPPContact> contact = contactsService.getContact(from);
    if (contact.isPresent()) {
      XMPPContact sender = contact.get();
      ClientInfo previous = remoteInfo.put(sender, newClientInfo);

      if (!listeners.isEmpty()) {
        notifyInfoDiff(newData, previous, (key, value) -> notifyInfoChanged(sender, key, value));
      }
    }

    if (previousByJid == null && !localInfo.isEmpty()) {
      if (contact.isPresent()) {
        sendInfo(contact.get());
      } else if (fromJid != null && !fromJid.isBareJID()) {
        sendInfo(fromJid);
      }
    }
  }

  private static void notifyInfoDiff(
      Map<String, String> newData, ClientInfo previous, BiConsumer<String, String> consumer) {
    for (Map.Entry<String, String> entry : newData.entrySet()) {
      String key = entry.getKey();
      String newValue = entry.getValue();
      String oldValue = previous != null ? previous.getInfo(key) : null;
      if (!Objects.equals(oldValue, newValue)) {
        consumer.accept(key, newValue);
      }
    }
    if (previous != null) {
      for (String oldKey : previous.infos.keySet()) {
        if (!newData.containsKey(oldKey)) {
          consumer.accept(oldKey, null);
        }
      }
    }
  }

  private void notifyInfoChanged(XMPPContact contact, String key, String value) {
    for (InfoListener listener : listeners) {
      try {
        listener.infoChanged(contact, key, value);
      } catch (RuntimeException e) {
        log.error("error notifying InfoListener " + listener, e);
      }
    }
  }

  private void notifyJidInfoChanged(JID bareJid, String key, String value) {
    for (JidInfoListener listener : jidListeners) {
      try {
        listener.infoChanged(bareJid, key, value);
      } catch (RuntimeException e) {
        log.error("error notifying JidInfoListener " + listener, e);
      }
    }
  }

  private static String normalizeBareJid(JID jid) {
    return jid.getBase().toLowerCase(Locale.ROOT);
  }

  /**
   * Sends Info Packet to a Contact if it has Saros Support.
   *
   * @param contact
   */
  public void sendInfo(XMPPContact contact) {
    if (contact == null) return;
    contact.getSarosJid().ifPresent(this::sendInfo);
  }

  /** Sends Info Packet to a resource-qualified JID (supports non-roster session participants). */
  public void sendInfo(JID fullJid) {
    if (fullJid == null || fullJid.isBareJID()) return;
    String to = fullJid.toString();

    IQ packet = InfoExchangeExtension.PROVIDER.createIQ(new InfoExchangeExtension(localInfo));
    packet.setType(IQ.Type.SET);
    packet.setTo(to);
    try {
      transmitter.sendPacket(packet);
    } catch (IOException e) {
      log.error("could not send info packet to " + to, e);
    }
  }
}
