package saros.preferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import saros.net.xmpp.JID;

/**
 * Computes deterministic disambiguation suffixes ({@code "#1"}, {@code "#2"}, ...) for contacts or
 * session participants that share the same display name (case-insensitively).
 */
public final class NicknameDisambiguator {

  private NicknameDisambiguator() {
    // utility class
  }

  /**
   * Computes {@code "#1"}, {@code "#2"}, ... suffixes (without leading space) for every bare JID
   * whose trimmed display name collides case-insensitively with at least one other distinct bare
   * JID. Unique and blank names are omitted from the returned map.
   *
   * @param bareJidToDisplayName mapping of JID string (bare or full) to display name
   * @return unmodifiable map of lowercased bare JID to disambiguation suffix (e.g. {@code "#1"})
   */
  public static Map<String, String> computeSuffixes(Map<String, String> bareJidToDisplayName) {
    if (bareJidToDisplayName == null || bareJidToDisplayName.isEmpty()) {
      return Collections.emptyMap();
    }

    // Deduplicate by lowercased bare JID in sorted order for deterministic numbering
    Map<String, String> normalized = new TreeMap<>();
    for (Map.Entry<String, String> entry : bareJidToDisplayName.entrySet()) {
      String rawJid = entry.getKey();
      String rawName = entry.getValue();
      if (rawJid == null || rawName == null) {
        continue;
      }
      String trimmedJid = rawJid.trim();
      String trimmedName = rawName.trim();
      if (trimmedJid.isEmpty() || trimmedName.isEmpty()) {
        continue;
      }
      String bareKey = new JID(trimmedJid).getBase().toLowerCase(Locale.ROOT);
      normalized.putIfAbsent(bareKey, trimmedName);
    }

    Map<String, List<String>> groups = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : normalized.entrySet()) {
      String nameKey = entry.getValue().toLowerCase(Locale.ROOT);
      groups.computeIfAbsent(nameKey, k -> new ArrayList<>()).add(entry.getKey());
    }

    Map<String, String> suffixes = new TreeMap<>();
    for (List<String> jids : groups.values()) {
      if (jids.size() < 2) {
        continue;
      }
      // Lists are already sorted alphabetically by bare JID because normalized is a TreeMap
      for (int i = 0; i < jids.size(); i++) {
        suffixes.put(jids.get(i), "#" + (i + 1));
      }
    }

    return Collections.unmodifiableMap(suffixes);
  }

  /**
   * Returns {@code "#1"}, {@code "#2"}, ... for {@code targetJid} if its resolved display name
   * collides with another distinct bare JID in {@code allJids}, or {@code ""} if unique.
   *
   * <p>{@code targetJid} is automatically included in the candidate set even if missing from {@code
   * allJids}. Duplicate JIDs differing only by resource or casing collapse to a single bare JID.
   */
  public static String getSuffix(
      JID targetJid, Collection<JID> allJids, Function<JID, String> nameResolver) {
    if (targetJid == null || nameResolver == null) {
      return "";
    }

    Map<String, JID> uniqueBareJids = new TreeMap<>();
    if (allJids != null) {
      for (JID jid : allJids) {
        if (jid == null) {
          continue;
        }
        String key = jid.getBase().toLowerCase(Locale.ROOT);
        uniqueBareJids.putIfAbsent(key, jid.getBareJID());
      }
    }

    String targetKey = targetJid.getBase().toLowerCase(Locale.ROOT);
    uniqueBareJids.putIfAbsent(targetKey, targetJid.getBareJID());

    Map<String, String> names = new TreeMap<>();
    for (Map.Entry<String, JID> entry : uniqueBareJids.entrySet()) {
      String resolved = nameResolver.apply(entry.getValue());
      if (resolved != null) {
        String trimmed = resolved.trim();
        if (!trimmed.isEmpty()) {
          names.put(entry.getKey(), trimmed);
        }
      }
    }

    return computeSuffixes(names).getOrDefault(targetKey, "");
  }

  /** Formats {@code displayName} with an optional trailing {@code " #N"} suffix. */
  public static String formatFull(String displayName, String suffix) {
    if (displayName == null) {
      return "";
    }
    return suffix != null && !suffix.isEmpty() ? displayName + " " + suffix : displayName;
  }
}
