package saros.intellij.ui.util;

import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.NicknameDisambiguator;
import saros.preferences.Preferences;
import saros.session.ISarosSession;
import saros.session.User;

/**
 * Resolves remote display names and deterministic duplicate-nickname disambiguation suffixes
 * ({@code #1}, {@code #2}, ...) across IntelliJ tree views, chat, and remote cursor pills.
 */
public final class IntellijDisplayNames {

  private IntellijDisplayNames() {}

  /** Collects bare JIDs from all known roster contacts and active session participants. */
  @NotNull
  public static List<JID> collectKnownJids(
      @Nullable XMPPContactsService contactsService, @Nullable ISarosSession session) {
    List<JID> all = new ArrayList<>();
    if (contactsService != null) {
      for (XMPPContact contact : contactsService.getAllContacts()) {
        if (contact != null && contact.getBareJid() != null) {
          all.add(contact.getBareJid());
        }
      }
    }
    if (session != null) {
      for (User user : session.getUsers()) {
        if (user != null && user.getJID() != null) {
          all.add(user.getJID());
        }
      }
    }
    return all;
  }

  /**
   * Returns the deterministic disambiguation suffix ({@code "#1"}, {@code "#2"}, ...) for {@code
   * targetJid}, or {@code ""} when its resolved display name is unique.
   */
  @NotNull
  public static String getSuffix(
      @Nullable JID targetJid,
      @Nullable Preferences preferences,
      @Nullable XMPPContactsService contactsService,
      @Nullable ISarosSession session) {
    if (targetJid == null || preferences == null) {
      return "";
    }
    return NicknameDisambiguator.getSuffix(
        targetJid,
        collectKnownJids(contactsService, session),
        jid -> preferences.getDisplayName(jid, contactsService));
  }

  /** Returns the resolved remote display name formatted with its disambiguation suffix if any. */
  @NotNull
  public static String formatFullRemoteName(
      @NotNull JID targetJid,
      @Nullable Preferences preferences,
      @Nullable XMPPContactsService contactsService,
      @Nullable ISarosSession session) {
    if (preferences == null) {
      return targetJid.getBase();
    }
    String base = preferences.getDisplayName(targetJid, contactsService);
    String suffix = getSuffix(targetJid, preferences, contactsService, session);
    return NicknameDisambiguator.formatFull(base, suffix);
  }
}
