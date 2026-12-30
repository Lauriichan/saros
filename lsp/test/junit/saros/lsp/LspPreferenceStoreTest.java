package saros.lsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.lsp.preferences.LspPreferenceStore;
import saros.lsp.preferences.LspPreferences;

public class LspPreferenceStoreTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testDefaultsAndPersistence() throws Exception {
    Path file = tempFolder.newFolder().toPath().resolve("lsp-preferences.properties");
    LspPreferenceStore store = new LspPreferenceStore(file);
    LspPreferences prefs = new LspPreferences(store);

    assertEquals("Me", prefs.getLocalDisplayName());
    assertEquals("", prefs.getLocalNickname());
    assertEquals("", prefs.getFavoriteColorHex());
    assertEquals(60, prefs.getHighlightTintPercent());
    assertEquals(0.60, prefs.getSelectionBlendRatio(), 0.001);
    assertTrue(prefs.forceIBBTransport());

    AtomicInteger changeCount = new AtomicInteger();
    store.addPreferenceChangeListener(e -> changeCount.incrementAndGet());

    prefs.setLocalNickname("  Alice  ");
    prefs.setFavoriteColorHex("ff00aa");
    prefs.setHighlightTintPercent(150); // clamped to 100
    prefs.setForceIBBTransport(false);

    assertTrue(Files.isRegularFile(file));
    assertTrue(changeCount.get() >= 4);

    // Reload from disk in a fresh store instance
    LspPreferenceStore reloadedStore = new LspPreferenceStore(file);
    LspPreferences reloaded = new LspPreferences(reloadedStore);

    assertEquals("Alice", reloaded.getLocalNickname());
    assertEquals("Alice", reloaded.getLocalDisplayName());
    assertEquals("#FF00AA", reloaded.getFavoriteColorHex());
    assertEquals(100, reloaded.getHighlightTintPercent());
    assertFalse(reloaded.forceIBBTransport());

    reloaded.setHighlightTintPercent(2); // clamped to 10
    assertEquals(10, reloaded.getHighlightTintPercent());
    assertEquals(0.10, reloaded.getSelectionBlendRatio(), 0.001);
  }
}
