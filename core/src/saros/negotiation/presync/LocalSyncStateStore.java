package saros.negotiation.presync;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.apache.log4j.Logger;
import saros.filesystem.IReferencePoint;
import saros.net.xmpp.JID;
import saros.util.PathUtils;

/**
 * Thread-safe, strictly local store persisting per-project Pre-Sync checksum baselines under {@code
 * ~/.saros/sync-state/<sha256>.json} with zero external JSON dependencies.
 */
public final class LocalSyncStateStore {

  private static final Logger log = Logger.getLogger(LocalSyncStateStore.class);

  private static final int SCHEMA_VERSION = 1;
  private static final LocalSyncStateStore DEFAULT_INSTANCE =
      new LocalSyncStateStore(resolveDefaultBaseDir());

  private final Path baseDir;
  private final Object ioLock = new Object();
  private final ConcurrentMap<IReferencePoint, Binding> bindings = new ConcurrentHashMap<>();

  /** Stored Adler-32 LF and optional CRLF checksums for one synced file. */
  public static final class StoredChecksum {
    private final long lf;
    private final Long crlf;

    public StoredChecksum(long lf, Long crlf) {
      this.lf = lf;
      this.crlf = crlf;
    }

    public long getLf() {
      return lf;
    }

    public Long getCrlf() {
      return crlf;
    }

    public static StoredChecksum from(SyncChecksumUtil.FileChecksums checksums) {
      Objects.requireNonNull(checksums, "checksums is null");
      return new StoredChecksum(checksums.getLfChecksum(), checksums.getCrlfChecksum());
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof StoredChecksum)) return false;
      StoredChecksum other = (StoredChecksum) obj;
      return lf == other.lf && Objects.equals(crlf, other.crlf);
    }

    @Override
    public int hashCode() {
      return Objects.hash(lf, crlf);
    }

    @Override
    public String toString() {
      return "StoredChecksum[lf=" + lf + ", crlf=" + crlf + "]";
    }
  }

  /** Identifies a unique local project binding for sync-state persistence. */
  public static final class Binding {
    private final String peerBareJid;
    private final String projectId;
    private final Path localRootPath;

    public Binding(String peerBareJid, String projectId, Path localRootPath) {
      this.peerBareJid = normalizeBareJid(peerBareJid);
      this.projectId = projectId == null ? "" : projectId.trim();
      this.localRootPath =
          localRootPath == null ? null : localRootPath.toAbsolutePath().normalize();
    }

    public String getPeerBareJid() {
      return peerBareJid;
    }

    public String getProjectId() {
      return projectId;
    }

    public Path getLocalRootPath() {
      return localRootPath;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof Binding)) return false;
      Binding other = (Binding) obj;
      return Objects.equals(peerBareJid, other.peerBareJid)
          && Objects.equals(projectId, other.projectId)
          && Objects.equals(localRootPath, other.localRootPath);
    }

    @Override
    public int hashCode() {
      return Objects.hash(peerBareJid, projectId, localRootPath);
    }

    @Override
    public String toString() {
      return "Binding[peer=" + peerBareJid + ", projectId=" + projectId + ", root=" + localRootPath + "]";
    }
  }

  /** Immutable snapshot of a project's persisted local sync baseline. */
  public static final class SyncStateSnapshot {
    private final Map<String, StoredChecksum> checksums;
    private final String lastSyncedEventId;
    private final String lastSyncedAuditGeneration;

    public SyncStateSnapshot(
        Map<String, StoredChecksum> checksums,
        String lastSyncedEventId,
        String lastSyncedAuditGeneration) {
      Map<String, StoredChecksum> copy = new TreeMap<>();
      if (checksums != null) {
        for (Map.Entry<String, StoredChecksum> entry : checksums.entrySet()) {
          if (entry.getKey() != null && !entry.getKey().isEmpty() && entry.getValue() != null) {
            copy.put(entry.getKey(), entry.getValue());
          }
        }
      }
      this.checksums = Collections.unmodifiableMap(copy);
      this.lastSyncedEventId = lastSyncedEventId;
      this.lastSyncedAuditGeneration = lastSyncedAuditGeneration;
    }

    public static SyncStateSnapshot empty() {
      return new SyncStateSnapshot(Collections.emptyMap(), null, null);
    }

    public Map<String, StoredChecksum> getChecksums() {
      return checksums;
    }

    public String getLastSyncedEventId() {
      return lastSyncedEventId;
    }

    public String getLastSyncedAuditGeneration() {
      return lastSyncedAuditGeneration;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof SyncStateSnapshot)) return false;
      SyncStateSnapshot other = (SyncStateSnapshot) obj;
      return Objects.equals(checksums, other.checksums)
          && Objects.equals(lastSyncedEventId, other.lastSyncedEventId)
          && Objects.equals(lastSyncedAuditGeneration, other.lastSyncedAuditGeneration);
    }

    @Override
    public int hashCode() {
      return Objects.hash(checksums, lastSyncedEventId, lastSyncedAuditGeneration);
    }
  }

  public LocalSyncStateStore(Path baseDir) {
    this.baseDir = Objects.requireNonNull(baseDir, "baseDir is null").toAbsolutePath().normalize();
  }

  public static LocalSyncStateStore getDefaultInstance() {
    return DEFAULT_INSTANCE;
  }

  public Path getBaseDir() {
    return baseDir;
  }

  public Path getStateFile(Binding binding) {
    Objects.requireNonNull(binding, "binding is null");
    String normalizedPath = normalizePathForKey(binding.getLocalRootPath());
    String rawKey = binding.getPeerBareJid() + "\n" + binding.getProjectId() + "\n" + normalizedPath;
    return baseDir.resolve(sha256Hex(rawKey) + ".json");
  }

  public SyncStateSnapshot load(Binding binding) {
    if (binding == null) {
      return SyncStateSnapshot.empty();
    }
    Path file = getStateFile(binding);
    synchronized (ioLock) {
      if (!Files.isRegularFile(file)) {
        return SyncStateSnapshot.empty();
      }
      try {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        return parseSnapshot(json);
      } catch (IOException | RuntimeException e) {
        log.warn("Could not read sync state file " + file + ": " + e.getMessage());
        return SyncStateSnapshot.empty();
      }
    }
  }

  public void save(Binding binding, SyncStateSnapshot snapshot) {
    if (binding == null || snapshot == null) {
      return;
    }
    Path target = getStateFile(binding);
    String json = serializeSnapshot(snapshot);
    synchronized (ioLock) {
      Path tempFile = null;
      try {
        Files.createDirectories(baseDir);
        tempFile = Files.createTempFile(baseDir, "sync-state-", ".tmp");
        Files.writeString(tempFile, json, StandardCharsets.UTF_8);
        try {
          Files.move(
              tempFile,
              target,
              StandardCopyOption.REPLACE_EXISTING,
              StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFallback) {
          Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        }
        tempFile = null;
      } catch (IOException e) {
        log.warn("Could not save sync state file " + target + ": " + e.getMessage(), e);
      } finally {
        if (tempFile != null) {
          try {
            Files.deleteIfExists(tempFile);
          } catch (IOException ignored) {
            // best effort cleanup
          }
        }
      }
    }
  }

  public void updateFile(Binding binding, Path relativePath, Path localFile) {
    if (binding == null || relativePath == null) {
      return;
    }
    String portable = PathUtils.toPortableString(relativePath);
    if (portable.isEmpty()) {
      return;
    }
    if (localFile == null || !Files.isRegularFile(localFile)) {
      removeFile(binding, relativePath);
      return;
    }

    SyncChecksumUtil.FileChecksums computed;
    try {
      computed = SyncChecksumUtil.compute(localFile);
    } catch (IOException e) {
      log.warn("Could not compute sync checksum for " + localFile + ": " + e.getMessage());
      return;
    }
    updateChecksum(binding, portable, StoredChecksum.from(computed));
  }

  void updateChecksum(Binding binding, String portablePath, StoredChecksum checksum) {
    if (binding == null || portablePath == null || portablePath.isEmpty() || checksum == null) {
      return;
    }
    synchronized (ioLock) {
      SyncStateSnapshot current = load(binding);
      StoredChecksum existing = current.getChecksums().get(portablePath);
      if (checksum.equals(existing)) {
        return;
      }
      Map<String, StoredChecksum> updated = new TreeMap<>(current.getChecksums());
      updated.put(portablePath, checksum);
      save(
          binding,
          new SyncStateSnapshot(
              updated, current.getLastSyncedEventId(), current.getLastSyncedAuditGeneration()));
    }
  }

  public void removeFile(Binding binding, Path relativePath) {
    if (binding == null || relativePath == null) {
      return;
    }
    String portable = PathUtils.toPortableString(relativePath);
    if (portable.isEmpty()) {
      return;
    }
    synchronized (ioLock) {
      SyncStateSnapshot current = load(binding);
      if (!current.getChecksums().containsKey(portable)) {
        return;
      }
      Map<String, StoredChecksum> updated = new TreeMap<>(current.getChecksums());
      updated.remove(portable);
      save(
          binding,
          new SyncStateSnapshot(
              updated, current.getLastSyncedEventId(), current.getLastSyncedAuditGeneration()));
    }
  }

  void removeFolder(Binding binding, Path relativeFolderPath) {
    if (binding == null || relativeFolderPath == null) {
      return;
    }
    String portable = PathUtils.toPortableString(relativeFolderPath);
    if (portable.isEmpty()) {
      return;
    }
    String prefix = portable.endsWith("/") ? portable : portable + "/";
    synchronized (ioLock) {
      SyncStateSnapshot current = load(binding);
      Map<String, StoredChecksum> updated = new TreeMap<>(current.getChecksums());
      boolean changed =
          updated.keySet().removeIf(key -> key.equals(portable) || key.startsWith(prefix));
      if (!changed) {
        return;
      }
      save(
          binding,
          new SyncStateSnapshot(
              updated, current.getLastSyncedEventId(), current.getLastSyncedAuditGeneration()));
    }
  }

  public void registerBinding(IReferencePoint refPoint, Binding binding) {
    if (refPoint == null || binding == null) {
      return;
    }
    bindings.put(refPoint, binding);
  }

  public Binding getBinding(IReferencePoint refPoint) {
    if (refPoint == null) {
      return null;
    }
    return bindings.get(refPoint);
  }

  public void unregisterBinding(IReferencePoint refPoint) {
    if (refPoint == null) {
      return;
    }
    bindings.remove(refPoint);
  }

  private static Path resolveDefaultBaseDir() {
    String os = System.getProperty("os.name");
    boolean isWindows = os != null && os.toLowerCase(Locale.ROOT).contains("windows");
    String home = null;
    if (isWindows) {
      String userProfile = System.getenv("USERPROFILE");
      if (userProfile != null) {
        File dir = new File(userProfile);
        if (dir.exists() && dir.isDirectory()) {
          home = userProfile;
        }
      }
    }
    if (home == null) {
      home = System.getProperty("user.home", ".");
    }
    return Paths.get(home, ".saros", "sync-state");
  }

  private static String normalizeBareJid(String jid) {
    if (jid == null) {
      return "";
    }
    String trimmed = jid.trim();
    if (trimmed.isEmpty()) {
      return "";
    }
    return new JID(trimmed).getBase().toLowerCase(Locale.ROOT);
  }

  private static String normalizePathForKey(Path path) {
    if (path == null) {
      return "";
    }
    String portable = path.toAbsolutePath().normalize().toString().replace('\\', '/');
    if (portable.length() >= 2
        && portable.charAt(1) == ':'
        && ((portable.charAt(0) >= 'A' && portable.charAt(0) <= 'Z')
            || (portable.charAt(0) >= 'a' && portable.charAt(0) <= 'z'))) {
      return Character.toLowerCase(portable.charAt(0)) + portable.substring(1);
    }
    return portable;
  }

  private static String sha256Hex(String input) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        int v = b & 0xFF;
        if (v < 16) {
          sb.append('0');
        }
        sb.append(Integer.toHexString(v));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  static String serializeSnapshot(SyncStateSnapshot snapshot) {
    StringBuilder sb = new StringBuilder(256);
    sb.append("{\n");
    sb.append("  \"version\": ").append(SCHEMA_VERSION).append(",\n");
    sb.append("  \"lastSyncedEventId\": ");
    appendJsonStringOrNull(sb, snapshot.getLastSyncedEventId());
    sb.append(",\n");
    sb.append("  \"lastSyncedAuditGeneration\": ");
    appendJsonStringOrNull(sb, snapshot.getLastSyncedAuditGeneration());
    sb.append(",\n");
    sb.append("  \"checksums\": {");
    Map<String, StoredChecksum> checksums = snapshot.getChecksums();
    if (!checksums.isEmpty()) {
      sb.append('\n');
      int i = 0;
      for (Map.Entry<String, StoredChecksum> entry : checksums.entrySet()) {
        if (i++ > 0) {
          sb.append(",\n");
        }
        sb.append("    ");
        appendJsonString(sb, entry.getKey());
        sb.append(": {\"lf\": ")
            .append(entry.getValue().getLf())
            .append(", \"crlf\": ")
            .append(entry.getValue().getCrlf() == null ? "null" : entry.getValue().getCrlf())
            .append('}');
      }
      sb.append("\n  ");
    }
    sb.append("}\n}\n");
    return sb.toString();
  }

  private static void appendJsonStringOrNull(StringBuilder sb, String value) {
    if (value == null) {
      sb.append("null");
    } else {
      appendJsonString(sb, value);
    }
  }

  private static void appendJsonString(StringBuilder sb, String value) {
    sb.append('"');
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"':
          sb.append("\\\"");
          break;
        case '\\':
          sb.append("\\\\");
          break;
        case '\b':
          sb.append("\\b");
          break;
        case '\f':
          sb.append("\\f");
          break;
        case '\n':
          sb.append("\\n");
          break;
        case '\r':
          sb.append("\\r");
          break;
        case '\t':
          sb.append("\\t");
          break;
        default:
          if (c < 0x20) {
            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
          break;
      }
    }
    sb.append('"');
  }

  static SyncStateSnapshot parseSnapshot(String json) {
    JsonParser parser = new JsonParser(json);
    Object rootObj = parser.parseValue();
    parser.skipWhitespace();
    if (!parser.isAtEnd()) {
      throw new IllegalArgumentException("Trailing content after JSON object");
    }
    if (!(rootObj instanceof Map)) {
      throw new IllegalArgumentException("Expected top-level JSON object");
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> root = (Map<String, Object>) rootObj;

    String lastEventId = asNullableString(root.get("lastSyncedEventId"));
    String lastGeneration = asNullableString(root.get("lastSyncedAuditGeneration"));
    Map<String, StoredChecksum> checksums = new TreeMap<>();

    Object checksumsObj = root.get("checksums");
    if (checksumsObj instanceof Map) {
      @SuppressWarnings("unchecked")
      Map<String, Object> map = (Map<String, Object>) checksumsObj;
      for (Map.Entry<String, Object> entry : map.entrySet()) {
        if (entry.getValue() instanceof Map) {
          @SuppressWarnings("unchecked")
          Map<String, Object> vals = (Map<String, Object>) entry.getValue();
          Object lfObj = vals.get("lf");
          if (lfObj instanceof Number) {
            long lf = ((Number) lfObj).longValue();
            Object crlfObj = vals.get("crlf");
            Long crlf = crlfObj instanceof Number ? ((Number) crlfObj).longValue() : null;
            checksums.put(entry.getKey(), new StoredChecksum(lf, crlf));
          }
        }
      }
    }
    return new SyncStateSnapshot(checksums, lastEventId, lastGeneration);
  }

  private static String asNullableString(Object value) {
    return value instanceof String ? (String) value : null;
  }

  private static final class JsonParser {
    private final String src;
    private int pos;

    JsonParser(String src) {
      this.src = src == null ? "" : src;
    }

    boolean isAtEnd() {
      return pos >= src.length();
    }

    void skipWhitespace() {
      while (pos < src.length()) {
        char c = src.charAt(pos);
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
          pos++;
        } else {
          break;
        }
      }
    }

    Object parseValue() {
      skipWhitespace();
      if (isAtEnd()) {
        throw new IllegalArgumentException("Unexpected end of JSON");
      }
      char c = src.charAt(pos);
      if (c == '{') return parseObject();
      if (c == '[') return parseArray();
      if (c == '"') return parseString();
      if (c == 't') return parseLiteral("true", Boolean.TRUE);
      if (c == 'f') return parseLiteral("false", Boolean.FALSE);
      if (c == 'n') return parseLiteral("null", null);
      if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
      throw new IllegalArgumentException("Unexpected character '" + c + "' at index " + pos);
    }

    private Object parseLiteral(String literal, Object value) {
      if (!src.startsWith(literal, pos)) {
        throw new IllegalArgumentException("Expected " + literal + " at index " + pos);
      }
      pos += literal.length();
      return value;
    }

    private Map<String, Object> parseObject() {
      pos++; // '{'
      Map<String, Object> map = new TreeMap<>();
      skipWhitespace();
      if (pos < src.length() && src.charAt(pos) == '}') {
        pos++;
        return map;
      }
      while (true) {
        skipWhitespace();
        if (isAtEnd() || src.charAt(pos) != '"') {
          throw new IllegalArgumentException("Expected string key at index " + pos);
        }
        String key = parseString();
        skipWhitespace();
        if (isAtEnd() || src.charAt(pos) != ':') {
          throw new IllegalArgumentException("Expected ':' at index " + pos);
        }
        pos++;
        Object val = parseValue();
        map.put(key, val);
        skipWhitespace();
        if (isAtEnd()) {
          throw new IllegalArgumentException("Unterminated JSON object");
        }
        char sep = src.charAt(pos++);
        if (sep == '}') {
          return map;
        }
        if (sep != ',') {
          throw new IllegalArgumentException("Expected ',' or '}' at index " + (pos - 1));
        }
      }
    }

    private Object parseArray() {
      pos++; // '['
      java.util.List<Object> list = new java.util.ArrayList<>();
      skipWhitespace();
      if (pos < src.length() && src.charAt(pos) == ']') {
        pos++;
        return list;
      }
      while (true) {
        list.add(parseValue());
        skipWhitespace();
        if (isAtEnd()) {
          throw new IllegalArgumentException("Unterminated JSON array");
        }
        char sep = src.charAt(pos++);
        if (sep == ']') {
          return list;
        }
        if (sep != ',') {
          throw new IllegalArgumentException("Expected ',' or ']' at index " + (pos - 1));
        }
      }
    }

    private String parseString() {
      pos++; // '"'
      StringBuilder sb = new StringBuilder();
      while (pos < src.length()) {
        char c = src.charAt(pos++);
        if (c == '"') {
          return sb.toString();
        }
        if (c == '\\') {
          if (pos >= src.length()) {
            throw new IllegalArgumentException("Unterminated escape sequence");
          }
          char esc = src.charAt(pos++);
          switch (esc) {
            case '"':
              sb.append('"');
              break;
            case '\\':
              sb.append('\\');
              break;
            case '/':
              sb.append('/');
              break;
            case 'b':
              sb.append('\b');
              break;
            case 'f':
              sb.append('\f');
              break;
            case 'n':
              sb.append('\n');
              break;
            case 'r':
              sb.append('\r');
              break;
            case 't':
              sb.append('\t');
              break;
            case 'u':
              if (pos + 4 > src.length()) {
                throw new IllegalArgumentException("Invalid unicode escape at index " + pos);
              }
              String hex = src.substring(pos, pos + 4);
              sb.append((char) Integer.parseInt(hex, 16));
              pos += 4;
              break;
            default:
              throw new IllegalArgumentException("Invalid escape '\\" + esc + "'");
          }
        } else {
          sb.append(c);
        }
      }
      throw new IllegalArgumentException("Unterminated JSON string");
    }

    private Number parseNumber() {
      int start = pos;
      if (src.charAt(pos) == '-') {
        pos++;
      }
      while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
        pos++;
      }
      String num = src.substring(start, pos);
      return Long.parseLong(num);
    }
  }
}
