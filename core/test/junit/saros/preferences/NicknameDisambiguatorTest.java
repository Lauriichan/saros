package saros.preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import saros.net.xmpp.JID;

public class NicknameDisambiguatorTest {

  @Test
  public void testComputeSuffixesUniqueNamesReturnEmpty() {
    Map<String, String> names = new LinkedHashMap<>();
    names.put("alice@example.com", "Alice");
    names.put("bob@example.com", "Bob");
    names.put("carol@example.com", "   ");
    names.put("dave@example.com", null);

    assertTrue(NicknameDisambiguator.computeSuffixes(names).isEmpty());
    assertTrue(NicknameDisambiguator.computeSuffixes(Collections.emptyMap()).isEmpty());
    assertTrue(NicknameDisambiguator.computeSuffixes(null).isEmpty());
  }

  @Test
  public void testComputeSuffixesCaseInsensitiveDuplicatesSortedByBareJid() {
    Map<String, String> names = new LinkedHashMap<>();
    names.put("charlie@example.com", "  ALICE ");
    names.put("alice@example.com", "Alice");
    names.put("bob@example.com", "alice");
    names.put("unique@example.com", "Unique");

    Map<String, String> suffixes = NicknameDisambiguator.computeSuffixes(names);
    assertEquals(3, suffixes.size());
    assertEquals("#1", suffixes.get("alice@example.com"));
    assertEquals("#2", suffixes.get("bob@example.com"));
    assertEquals("#3", suffixes.get("charlie@example.com"));
    assertEquals(null, suffixes.get("unique@example.com"));
  }

  @Test
  public void testDuplicateResourcesCollapseToSingleBareJid() {
    Map<String, String> names = new LinkedHashMap<>();
    names.put("Alice@Example.COM/Eclipse", "Alice");
    names.put("alice@example.com/IntelliJ", "Alice");

    assertTrue(NicknameDisambiguator.computeSuffixes(names).isEmpty());

    JID eclipse = new JID("Alice@Example.COM/Eclipse");
    JID intellij = new JID("alice@example.com/IntelliJ");
    assertEquals(
        "", NicknameDisambiguator.getSuffix(eclipse, Arrays.asList(eclipse, intellij), j -> "Alice"));
  }

  @Test
  public void testGetSuffixIncludesTargetAndHandlesNullsAndBlanks() {
    JID bob = new JID("bob@example.com/Saros");
    JID alice = new JID("alice@example.com/Saros");
    JID carol = new JID("carol@example.com/Saros");

    Map<String, String> resolved = new HashMap<>();
    resolved.put("alice@example.com", "Dev");
    resolved.put("bob@example.com", "dev");
    resolved.put("carol@example.com", "   ");

    // Target missing from allJids is still included automatically
    assertEquals(
        "#2",
        NicknameDisambiguator.getSuffix(
            bob,
            Arrays.asList(alice, carol, null),
            jid -> resolved.getOrDefault(jid.getBase(), "")));
    assertEquals(
        "#1",
        NicknameDisambiguator.getSuffix(
            alice,
            Collections.singletonList(bob),
            jid -> resolved.getOrDefault(jid.getBase(), "")));
    assertEquals(
        "",
        NicknameDisambiguator.getSuffix(
            carol,
            Arrays.asList(alice, bob),
            jid -> resolved.getOrDefault(jid.getBase(), "")));
    assertEquals("", NicknameDisambiguator.getSuffix(null, Arrays.asList(alice, bob), j -> "Dev"));
    assertEquals("", NicknameDisambiguator.getSuffix(alice, Arrays.asList(alice, bob), null));
  }

  @Test
  public void testFormatFull() {
    assertEquals("Alice #1", NicknameDisambiguator.formatFull("Alice", "#1"));
    assertEquals("Alice", NicknameDisambiguator.formatFull("Alice", ""));
    assertEquals("Alice", NicknameDisambiguator.formatFull("Alice", null));
    assertEquals("", NicknameDisambiguator.formatFull(null, "#1"));
  }
}
