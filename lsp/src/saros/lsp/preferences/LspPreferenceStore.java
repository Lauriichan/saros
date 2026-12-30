package saros.lsp.preferences;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.log4j.Logger;
import saros.preferences.IPreferenceChangeListener;
import saros.preferences.IPreferenceStore;
import saros.preferences.PreferenceChangeEvent;

/**
 * Thread-safe {@link IPreferenceStore} persisted to {@code ~/.saros/lsp-preferences.properties} (or
 * a custom path for testing).
 */
public class LspPreferenceStore implements IPreferenceStore {

  private static final Logger log = Logger.getLogger(LspPreferenceStore.class);

  private final Path storagePath;
  private final Properties values = new Properties();
  private final Properties defaults = new Properties();
  private final List<IPreferenceChangeListener> listeners = new CopyOnWriteArrayList<>();

  public LspPreferenceStore() {
    this(defaultStoragePath());
  }

  public LspPreferenceStore(Path storagePath) {
    this.storagePath = storagePath;
    load();
  }

  public static Path defaultStoragePath() {
    return Paths.get(System.getProperty("user.home"), ".saros", "lsp-preferences.properties");
  }

  public Path getStoragePath() {
    return storagePath;
  }

  private synchronized void load() {
    if (storagePath == null || !Files.isRegularFile(storagePath)) {
      return;
    }
    try (InputStream in = Files.newInputStream(storagePath)) {
      values.load(in);
    } catch (IOException e) {
      log.warn("Could not load LSP preferences from " + storagePath, e);
    }
  }

  private synchronized void save() {
    if (storagePath == null) {
      return;
    }
    Path parent = storagePath.getParent();
    Path tmp = null;
    try {
      if (parent != null) {
        Files.createDirectories(parent);
      }
      tmp = Files.createTempFile(parent, "lsp-preferences", ".tmp");
      try (OutputStream out = Files.newOutputStream(tmp)) {
        values.store(out, "Saros LSP preferences");
      }
      try {
        Files.move(
            tmp,
            storagePath,
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicFallback) {
        Files.move(tmp, storagePath, StandardCopyOption.REPLACE_EXISTING);
      }
      tmp = null;
    } catch (IOException e) {
      log.warn("Could not persist LSP preferences to " + storagePath, e);
    } finally {
      if (tmp != null) {
        try {
          Files.deleteIfExists(tmp);
        } catch (IOException ignored) {
          // best effort cleanup
        }
      }
    }
  }

  private void fireChanged(String name, Object oldValue, Object newValue) {
    if (Objects.equals(oldValue, newValue)) {
      return;
    }
    PreferenceChangeEvent event = new PreferenceChangeEvent(name, oldValue, newValue);
    for (IPreferenceChangeListener listener : listeners) {
      listener.preferenceChange(event);
    }
  }

  @Override
  public void addPreferenceChangeListener(IPreferenceChangeListener listener) {
    if (listener != null) {
      listeners.add(listener);
    }
  }

  @Override
  public void removePreferenceChangeListener(IPreferenceChangeListener listener) {
    listeners.remove(listener);
  }

  private synchronized String rawGet(String name) {
    String val = values.getProperty(name);
    if (val != null) {
      return val;
    }
    return defaults.getProperty(name);
  }

  @Override
  public boolean getBoolean(String name) {
    String val = rawGet(name);
    return val != null && Boolean.parseBoolean(val);
  }

  @Override
  public synchronized boolean getDefaultBoolean(String name) {
    String val = defaults.getProperty(name);
    return val != null && Boolean.parseBoolean(val);
  }

  @Override
  public int getInt(String name) {
    String val = rawGet(name);
    if (val == null) {
      return 0;
    }
    try {
      return Integer.parseInt(val.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  @Override
  public synchronized int getDefaultInt(String name) {
    String val = defaults.getProperty(name);
    if (val == null) {
      return 0;
    }
    try {
      return Integer.parseInt(val.trim());
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  @Override
  public long getLong(String name) {
    String val = rawGet(name);
    if (val == null) {
      return 0L;
    }
    try {
      return Long.parseLong(val.trim());
    } catch (NumberFormatException e) {
      return 0L;
    }
  }

  @Override
  public synchronized long getDefaultLong(String name) {
    String val = defaults.getProperty(name);
    if (val == null) {
      return 0L;
    }
    try {
      return Long.parseLong(val.trim());
    } catch (NumberFormatException e) {
      return 0L;
    }
  }

  @Override
  public String getString(String name) {
    String val = rawGet(name);
    return val == null ? "" : val;
  }

  @Override
  public synchronized String getDefaultString(String name) {
    String val = defaults.getProperty(name);
    return val == null ? "" : val;
  }

  @Override
  public void setValue(String name, int value) {
    int oldValue;
    synchronized (this) {
      oldValue = getInt(name);
      values.setProperty(name, Integer.toString(value));
      save();
    }
    fireChanged(name, oldValue, value);
  }

  @Override
  public synchronized void setDefault(String name, int value) {
    defaults.setProperty(name, Integer.toString(value));
  }

  @Override
  public void setValue(String name, long value) {
    long oldValue;
    synchronized (this) {
      oldValue = getLong(name);
      values.setProperty(name, Long.toString(value));
      save();
    }
    fireChanged(name, oldValue, value);
  }

  @Override
  public synchronized void setDefault(String name, long value) {
    defaults.setProperty(name, Long.toString(value));
  }

  @Override
  public void setValue(String name, String value) {
    Objects.requireNonNull(value, "preference value must not be null");
    String oldValue;
    synchronized (this) {
      oldValue = getString(name);
      values.setProperty(name, value);
      save();
    }
    fireChanged(name, oldValue, value);
  }

  @Override
  public synchronized void setDefault(String name, String value) {
    Objects.requireNonNull(value, "default preference value must not be null");
    defaults.setProperty(name, value);
  }

  @Override
  public void setValue(String name, boolean value) {
    boolean oldValue;
    synchronized (this) {
      oldValue = getBoolean(name);
      values.setProperty(name, Boolean.toString(value));
      save();
    }
    fireChanged(name, oldValue, value);
  }

  @Override
  public synchronized void setDefault(String name, boolean value) {
    defaults.setProperty(name, Boolean.toString(value));
  }
}
