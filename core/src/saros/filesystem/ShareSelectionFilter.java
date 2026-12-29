package saros.filesystem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.apache.log4j.Logger;
import saros.util.PathUtils;

/**
 * Immutable, thread-safe user override filter for which resources of an {@link IReferencePoint}
 * should be shared during session negotiation.
 *
 * <p>Evaluation order for a normalized relative path:
 *
 * <ol>
 *   <li>If the path is {@link #isConfigFile(Path) .sarosignore}, always returns {@code true}
 *       (never shared, sent, or deleted).
 *   <li>If the path is empty (the reference point root itself), returns {@code false}.
 *   <li>Exact match: if in {@link #getExplicitlyExcluded()}, returns {@code true}; if in {@link
 *       #getExplicitlyIncluded()}, returns {@code false}.
 *   <li>If {@link #isExcludeUnlistedRootFiles()} is {@code true} and the path is a direct child of
 *       the root ({@code getNameCount() == 1}), returns {@code true}.
 *   <li>Walk up parent directories from deepest to top-level: if a parent is in {@link
 *       #getExplicitlyExcluded()}, returns {@code true}; if a parent is in {@link
 *       #getExplicitlyIncluded()}, returns {@code defaultIgnored}.
 *   <li>If {@link #isExcludeUnlistedRootFiles()} is {@code true} (no ancestor was explicitly
 *       included), returns {@code true}.
 *   <li>Otherwise returns {@code defaultIgnored}.
 * </ol>
 */
public final class ShareSelectionFilter {

  public static final String CONFIG_FILE_NAME = ".sarosignore";

  private static final String KEY_EXCLUDE_UNLISTED_ROOT_FILES = "excludeUnlistedRootFiles=";
  private static final String PREFIX_INCLUDE = "include:";
  private static final String PREFIX_EXCLUDE = "exclude:";

  private static final Logger log = Logger.getLogger(ShareSelectionFilter.class);

  private static final ShareSelectionFilter EMPTY =
      new ShareSelectionFilter(Collections.emptySet(), Collections.emptySet(), false);

  private final Set<Path> explicitlyIncluded;
  private final Set<Path> explicitlyExcluded;
  private final boolean excludeUnlistedRootFiles;

  /**
   * Creates a new immutable filter with {@code excludeUnlistedRootFiles = false}.
   *
   * @param explicitlyIncluded relative paths forced to be included (not ignored)
   * @param explicitlyExcluded relative paths forced to be excluded (ignored)
   */
  public ShareSelectionFilter(Set<Path> explicitlyIncluded, Set<Path> explicitlyExcluded) {
    this(explicitlyIncluded, explicitlyExcluded, false);
  }

  /**
   * Creates a new immutable filter with optional root-level allowlist enforcement.
   *
   * @param explicitlyIncluded relative paths forced to be included (not ignored)
   * @param explicitlyExcluded relative paths forced to be excluded (ignored)
   * @param excludeUnlistedRootFiles when {@code true}, any root-level file/folder (and children of
   *     unlisted root folders) not present in {@code explicitlyIncluded} is excluded
   */
  public ShareSelectionFilter(
      Set<Path> explicitlyIncluded,
      Set<Path> explicitlyExcluded,
      boolean excludeUnlistedRootFiles) {
    this.explicitlyIncluded = normalizeSet(explicitlyIncluded);
    this.explicitlyExcluded = normalizeSet(explicitlyExcluded);
    this.excludeUnlistedRootFiles = excludeUnlistedRootFiles;
  }

  /** Returns an empty filter that always delegates to {@code defaultIgnored}. */
  public static ShareSelectionFilter empty() {
    return EMPTY;
  }

  /**
   * Returns {@code true} if {@code relativePath} refers to or contains a {@link #CONFIG_FILE_NAME}
   * segment.
   */
  public static boolean isConfigFile(Path relativePath) {
    if (relativePath == null) {
      return false;
    }

    Path normalized = normalizePath(relativePath);
    for (Path segment : normalized) {
      if (CONFIG_FILE_NAME.equals(segment.toString())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Loads a {@link ShareSelectionFilter} from {@code <referencePointDir>/.sarosignore}, or returns
   * {@code null} if the directory/file does not exist or cannot be read.
   */
  public static ShareSelectionFilter load(Path referencePointDir) {
    if (referencePointDir == null) {
      return null;
    }

    Path configFile = referencePointDir.resolve(CONFIG_FILE_NAME);
    if (!Files.isRegularFile(configFile)) {
      return null;
    }

    Set<Path> included = new HashSet<>();
    Set<Path> excluded = new HashSet<>();
    boolean excludeUnlistedRoot = false;

    try {
      List<String> lines = Files.readAllLines(configFile, StandardCharsets.UTF_8);
      for (String rawLine : lines) {
        String line = rawLine.trim();
        if (line.isEmpty() || line.startsWith("#")) {
          continue;
        }
        if (line.startsWith(KEY_EXCLUDE_UNLISTED_ROOT_FILES)) {
          excludeUnlistedRoot =
              Boolean.parseBoolean(line.substring(KEY_EXCLUDE_UNLISTED_ROOT_FILES.length()).trim());
        } else if (line.startsWith(PREFIX_INCLUDE)) {
          String entry = line.substring(PREFIX_INCLUDE.length()).trim();
          if (!entry.isEmpty()) {
            included.add(PathUtils.fromPortableString(entry));
          }
        } else if (line.startsWith(PREFIX_EXCLUDE)) {
          String entry = line.substring(PREFIX_EXCLUDE.length()).trim();
          if (!entry.isEmpty()) {
            excluded.add(PathUtils.fromPortableString(entry));
          }
        }
      }
      return new ShareSelectionFilter(included, excluded, excludeUnlistedRoot);
    } catch (IOException | IllegalArgumentException e) {
      log.warn("Could not read " + configFile + ": " + e.getMessage(), e);
      return null;
    }
  }

  /**
   * Saves {@code filter} to {@code <referencePointDir>/.sarosignore} in a deterministic UTF-8
   * format with portable {@code /} path separators.
   */
  public static void save(Path referencePointDir, ShareSelectionFilter filter) {
    if (referencePointDir == null || filter == null) {
      return;
    }

    if (!Files.isDirectory(referencePointDir)) {
      log.warn("Cannot save " + CONFIG_FILE_NAME + ": directory does not exist: " + referencePointDir);
      return;
    }

    List<String> lines = new ArrayList<>();
    lines.add("# Local Saros share selection (not shared with peers)");
    lines.add(KEY_EXCLUDE_UNLISTED_ROOT_FILES + filter.isExcludeUnlistedRootFiles());

    List<String[]> entries = new ArrayList<>();
    for (String entry : toSortedPortableList(filter.getExplicitlyIncluded())) {
      entries.add(new String[] {entry, PREFIX_INCLUDE});
    }
    for (String entry : toSortedPortableList(filter.getExplicitlyExcluded())) {
      entries.add(new String[] {entry, PREFIX_EXCLUDE});
    }
    entries.sort(
        (a, b) -> {
          int cmp = a[0].compareTo(b[0]);
          return cmp != 0 ? cmp : a[1].compareTo(b[1]);
        });
    for (String[] entry : entries) {
      lines.add(entry[1] + entry[0]);
    }

    Path targetFile = referencePointDir.resolve(CONFIG_FILE_NAME);
    Path tempFile = null;
    try {
      tempFile = Files.createTempFile(referencePointDir, ".sarosignore", ".tmp");
      Files.write(tempFile, lines, StandardCharsets.UTF_8);
      try {
        Files.move(
            tempFile,
            targetFile,
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicFallback) {
        Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
      }
      tempFile = null;
    } catch (IOException e) {
      log.warn("Could not write " + targetFile + ": " + e.getMessage(), e);
    } finally {
      if (tempFile != null) {
        try {
          Files.deleteIfExists(tempFile);
        } catch (IOException ignored) {
          // best effort cleanup
        }
      }
    }

    ensureListedInGitIgnore(referencePointDir);
  }

  /**
   * Ensures {@code <referencePointDir>/.gitignore} contains {@code .sarosignore}. If {@code
   * .gitignore} does not exist yet, creates it containing {@code .sarosignore\n}. If it already
   * exists and does not yet list {@code .sarosignore} or {@code /.sarosignore}, appends {@code
   * .sarosignore} preserving the existing line ending style.
   */
  private static void ensureListedInGitIgnore(Path referencePointDir) {
    Path gitignore = referencePointDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME);
    try {
      if (!Files.exists(gitignore)) {
        Files.writeString(gitignore, CONFIG_FILE_NAME + "\n", StandardCharsets.UTF_8);
        return;
      }

      if (!Files.isRegularFile(gitignore)) {
        return;
      }

      String content = Files.readString(gitignore, StandardCharsets.UTF_8);
      String[] rawLines = content.split("\\r?\\n", -1);
      for (String rawLine : rawLines) {
        String trimmed = rawLine.trim();
        if (CONFIG_FILE_NAME.equals(trimmed) || ("/" + CONFIG_FILE_NAME).equals(trimmed)) {
          return;
        }
      }

      String lineSep = content.contains("\r\n") ? "\r\n" : "\n";
      StringBuilder updated = new StringBuilder(content);
      if (!content.isEmpty() && !content.endsWith("\n")) {
        updated.append(lineSep);
      }
      updated.append(CONFIG_FILE_NAME).append(lineSep);
      Files.writeString(gitignore, updated.toString(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      log.warn("Could not update " + gitignore + ": " + e.getMessage(), e);
    }
  }

  private static List<String> toSortedPortableList(Set<Path> paths) {
    List<String> result = new ArrayList<>(paths.size());
    for (Path path : paths) {
      String portable = PathUtils.toPortableString(path);
      if (!portable.isEmpty()) {
        result.add(portable);
      }
    }
    Collections.sort(result);
    return result;
  }

  /** Returns an unmodifiable view of explicitly included normalized relative paths. */
  public Set<Path> getExplicitlyIncluded() {
    return explicitlyIncluded;
  }

  /** Returns an unmodifiable view of explicitly excluded normalized relative paths. */
  public Set<Path> getExplicitlyExcluded() {
    return explicitlyExcluded;
  }

  /** Returns whether unlisted root files/folders are automatically excluded. */
  public boolean isExcludeUnlistedRootFiles() {
    return excludeUnlistedRootFiles;
  }

  /** Returns {@code true} if no explicit includes/excludes and no root-exclusion rule are set. */
  public boolean isEmpty() {
    return explicitlyIncluded.isEmpty()
        && explicitlyExcluded.isEmpty()
        && !excludeUnlistedRootFiles;
  }

  /**
   * Determines whether {@code relativePath} should be ignored after applying explicit overrides and
   * root-level allowlist rules.
   *
   * @param relativePath the reference-point-relative path to evaluate
   * @param defaultIgnored the IDE's default ignore status for the path
   * @return {@code true} if the resource should be ignored, {@code false} if it should be shared
   */
  public boolean apply(Path relativePath, boolean defaultIgnored) {
    if (isConfigFile(relativePath)) {
      return true;
    }

    if (isEmpty() || relativePath == null) {
      return defaultIgnored;
    }

    Path normalized = normalizePath(relativePath);
    if (normalized.toString().isEmpty()) {
      return false;
    }

    // Exact match
    if (explicitlyExcluded.contains(normalized)) {
      return !hasIncludedDescendant(normalized);
    }
    if (explicitlyIncluded.contains(normalized)) {
      return false;
    }

    // New/unlisted root file or top-level folder
    if (excludeUnlistedRootFiles && normalized.getNameCount() == 1) {
      return !hasIncludedDescendant(normalized);
    }

    // Walk up parent directories from deepest parent to top-level folder
    Path parent = normalized.getParent();
    while (parent != null) {
      if (explicitlyExcluded.contains(parent)) {
        return !hasIncludedDescendant(normalized);
      }
      if (explicitlyIncluded.contains(parent)) {
        return defaultIgnored;
      }
      parent = parent.getParent();
    }

    // No ancestor was explicitly included
    if (excludeUnlistedRootFiles) {
      return !hasIncludedDescendant(normalized);
    }

    return defaultIgnored;
  }

  private boolean hasIncludedDescendant(Path dir) {
    if (explicitlyIncluded.isEmpty()) {
      return false;
    }

    int dirCount = dir.getNameCount();
    for (Path included : explicitlyIncluded) {
      if (included.getNameCount() > dirCount && included.startsWith(dir)) {
        return true;
      }
    }
    return false;
  }

  private static Set<Path> normalizeSet(Set<Path> paths) {
    if (paths == null || paths.isEmpty()) {
      return Collections.emptySet();
    }

    Set<Path> normalized = new HashSet<>(paths.size());
    for (Path path : paths) {
      if (path != null) {
        normalized.add(normalizePath(path));
      }
    }
    return Collections.unmodifiableSet(normalized);
  }

  private static Path normalizePath(Path path) {
    Path normalized = path.normalize();
    if (normalized.toString().isEmpty()) {
      return Paths.get("");
    }
    return normalized;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof ShareSelectionFilter)) return false;
    ShareSelectionFilter other = (ShareSelectionFilter) obj;
    return excludeUnlistedRootFiles == other.excludeUnlistedRootFiles
        && Objects.equals(explicitlyIncluded, other.explicitlyIncluded)
        && Objects.equals(explicitlyExcluded, other.explicitlyExcluded);
  }

  @Override
  public int hashCode() {
    return Objects.hash(explicitlyIncluded, explicitlyExcluded, excludeUnlistedRootFiles);
  }

  @Override
  public String toString() {
    return "ShareSelectionFilter[included="
        + explicitlyIncluded
        + ", excluded="
        + explicitlyExcluded
        + ", excludeUnlistedRootFiles="
        + excludeUnlistedRootFiles
        + "]";
  }
}
