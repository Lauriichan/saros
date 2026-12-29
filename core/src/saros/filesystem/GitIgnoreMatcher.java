package saros.filesystem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;
import org.apache.log4j.Logger;
import saros.util.PathUtils;

/**
 * Lightweight {@code .gitignore} matcher with per-directory modification-time caching.
 *
 * <p>Supports standard {@code .gitignore} syntax: blank lines, {@code #} comments, {@code !}
 * negation, trailing {@code /} (directory-only), leading or embedded {@code /} (anchored to root)
 * vs unanchored filename/segment matches, and {@code *}, {@code ?}, {@code **} globs.
 */
public final class GitIgnoreMatcher {

  public static final String GITIGNORE_FILE_NAME = ".gitignore";

  private static final Logger log = Logger.getLogger(GitIgnoreMatcher.class);

  private static final ConcurrentMap<Path, CachedRules> CACHE = new ConcurrentHashMap<>();

  private GitIgnoreMatcher() {
    // utility class
  }

  /**
   * Returns {@code true} if {@code relativePath} is ignored by {@code
   * <referencePointDir>/.gitignore}. Also checks every parent directory of {@code relativePath} as
   * a directory so that ignoring {@code build/} ignores {@code build/foo.jar}.
   *
   * <p>Returns {@code false} if {@code .gitignore} does not exist or either path is {@code null}
   * or empty.
   */
  public static boolean isIgnored(Path referencePointDir, Path relativePath, boolean isDirectory) {
    if (referencePointDir == null || relativePath == null) {
      return false;
    }

    String portable = PathUtils.toPortableString(relativePath);
    if (portable.isEmpty()) {
      return false;
    }

    List<Rule> rules = loadRules(referencePointDir);
    if (rules.isEmpty()) {
      return false;
    }

    // First check parent directories (if any parent is ignored, everything inside is ignored).
    Path parent = relativePath.normalize().getParent();
    if (parent != null) {
      List<Path> ancestors = new ArrayList<>();
      while (parent != null && !parent.toString().isEmpty()) {
        ancestors.add(parent);
        parent = parent.getParent();
      }
      Collections.reverse(ancestors);
      for (Path ancestor : ancestors) {
        String ancestorPortable = PathUtils.toPortableString(ancestor);
        if (matchesRules(rules, ancestorPortable, true)) {
          return true;
        }
      }
    }

    return matchesRules(rules, portable, isDirectory);
  }

  private static boolean matchesRules(List<Rule> rules, String portablePath, boolean isDirectory) {
    boolean ignored = false;
    for (Rule rule : rules) {
      if (rule.matches(portablePath, isDirectory)) {
        ignored = !rule.negated;
      }
    }
    return ignored;
  }

  private static List<Rule> loadRules(Path referencePointDir) {
    Path gitignore = referencePointDir.resolve(GITIGNORE_FILE_NAME);
    if (!Files.isRegularFile(gitignore)) {
      CACHE.remove(gitignore);
      return Collections.emptyList();
    }

    try {
      FileTime lastModified = Files.getLastModifiedTime(gitignore);
      CachedRules cached = CACHE.get(gitignore);
      if (cached != null && cached.lastModified.equals(lastModified)) {
        return cached.rules;
      }

      List<String> lines = Files.readAllLines(gitignore, StandardCharsets.UTF_8);
      List<Rule> rules = parseRules(lines);
      CACHE.put(gitignore, new CachedRules(lastModified, rules));
      return rules;
    } catch (IOException e) {
      log.warn("Could not read " + gitignore + ": " + e.getMessage(), e);
      return Collections.emptyList();
    }
  }

  static List<Rule> parseRules(List<String> lines) {
    List<Rule> rules = new ArrayList<>();
    for (String rawLine : lines) {
      String line = rawLine;
      // Strip trailing unescaped spaces
      while (line.endsWith(" ") && !line.endsWith("\\ ")) {
        line = line.substring(0, line.length() - 1);
      }
      if (line.endsWith("\r")) {
        line = line.substring(0, line.length() - 1);
      }
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }

      boolean negated = false;
      if (line.startsWith("!")) {
        negated = true;
        line = line.substring(1);
      } else if (line.startsWith("\\#") || line.startsWith("\\!")) {
        line = line.substring(1);
      }

      if (line.isEmpty()) {
        continue;
      }

      boolean dirOnly = false;
      if (line.endsWith("/")) {
        dirOnly = true;
        line = line.substring(0, line.length() - 1);
      }

      if (line.isEmpty()) {
        continue;
      }

      boolean anchored = false;
      if (line.startsWith("/")) {
        anchored = true;
        line = line.substring(1);
      } else if (line.indexOf('/') >= 0) {
        anchored = true;
      }

      Pattern pattern = compileGlob(line, anchored);
      rules.add(new Rule(pattern, negated, dirOnly));
    }
    return Collections.unmodifiableList(rules);
  }

  private static Pattern compileGlob(String glob, boolean anchored) {
    StringBuilder regex = new StringBuilder();
    if (anchored) {
      regex.append("^");
    } else {
      regex.append("(^|/)");
    }

    int i = 0;
    int len = glob.length();
    while (i < len) {
      char c = glob.charAt(i);
      if (c == '*') {
        if (i + 1 < len && glob.charAt(i + 1) == '*') {
          if (i + 2 < len && glob.charAt(i + 2) == '/') {
            regex.append("(.*/)?");
            i += 3;
          } else {
            regex.append(".*");
            i += 2;
          }
        } else {
          regex.append("[^/]*");
          i++;
        }
      } else if (c == '?') {
        regex.append("[^/]");
        i++;
      } else if (c == '\\' && i + 1 < len) {
        regex.append(Pattern.quote(String.valueOf(glob.charAt(i + 1))));
        i += 2;
      } else if (".+()[]{}^$|".indexOf(c) >= 0) {
        regex.append('\\').append(c);
        i++;
      } else {
        regex.append(c);
        i++;
      }
    }

    regex.append("$");
    return Pattern.compile(regex.toString());
  }

  private static final class CachedRules {
    private final FileTime lastModified;
    private final List<Rule> rules;

    private CachedRules(FileTime lastModified, List<Rule> rules) {
      this.lastModified = lastModified;
      this.rules = rules;
    }
  }

  static final class Rule {
    private final Pattern pattern;
    private final boolean negated;
    private final boolean dirOnly;

    private Rule(Pattern pattern, boolean negated, boolean dirOnly) {
      this.pattern = pattern;
      this.negated = negated;
      this.dirOnly = dirOnly;
    }

    boolean matches(String portablePath, boolean isDirectory) {
      if (dirOnly && !isDirectory) {
        return false;
      }
      return pattern.matcher(portablePath).find();
    }
  }
}
