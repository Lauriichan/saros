package saros.lsp.filesystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import saros.filesystem.GitIgnoreMatcher;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.lsp.protocol.SarosProtocol.ShareTreeNode;
import saros.util.PathUtils;

/** Builds and persists resource share trees honoring {@code .gitignore} and {@code .sarosignore}. */
public final class ShareTreeBuilder {

  private static final int MAX_DEPTH = 10;

  private ShareTreeBuilder() {}

  public static ShareTreeNode buildTree(Path rootDir) throws IOException {
    Path normalizedRoot = rootDir.toAbsolutePath().normalize();
    ShareSelectionFilter filter = ShareSelectionFilter.load(normalizedRoot);
    if (filter == null) {
      filter = ShareSelectionFilter.empty();
    }
    return buildNode(normalizedRoot, normalizedRoot, filter, 0);
  }

  private static ShareTreeNode buildNode(
      Path rootDir, Path current, ShareSelectionFilter filter, int depth) throws IOException {
    boolean isDir = Files.isDirectory(current);
    Path relative = rootDir.relativize(current);
    String portable = PathUtils.toPortableString(relative);

    ShareTreeNode node = new ShareTreeNode();
    node.path = current.toString();
    node.relativePath = portable;
    node.name =
        portable.isEmpty() ? normalizedName(rootDir) : current.getFileName().toString();
    node.isDirectory = isDir;

    if (portable.isEmpty()) {
      node.gitIgnored = false;
      node.sarosIgnored = false;
      node.excluded = false;
    } else {
      boolean isConfig = ShareSelectionFilter.isConfigFile(relative);
      boolean gitIgnored = GitIgnoreMatcher.isIgnored(rootDir, relative, isDir);
      node.gitIgnored = gitIgnored;
      node.sarosIgnored = isConfig;
      node.excluded = filter.apply(relative, gitIgnored);
    }

    if (isDir && depth < MAX_DEPTH) {
      List<Path> entries = new ArrayList<>();
      try (Stream<Path> stream = Files.list(current)) {
        stream.forEach(entries::add);
      }
      entries.sort(
          Comparator.<Path, Boolean>comparing(p -> !Files.isDirectory(p))
              .thenComparing(p -> p.getFileName().toString(), String.CASE_INSENSITIVE_ORDER));

      List<ShareTreeNode> children = new ArrayList<>();
      for (Path child : entries) {
        if (Files.isSymbolicLink(child)) {
          continue;
        }
        String childName = child.getFileName().toString();
        if (".git".equals(childName)) {
          continue;
        }
        children.add(buildNode(rootDir, child, filter, depth + 1));
      }
      node.children = children;
    }
    return node;
  }

  public static ShareSelectionFilter saveExcludedPaths(
      LspReferencePoint refPoint, Path rootDir, List<String> excludedPaths) {
    Set<Path> excluded = parseRelativePaths(excludedPaths);
    List<String> included = new ArrayList<>();
    if (rootDir != null && Files.isDirectory(rootDir)) {
      try (Stream<Path> stream = Files.list(rootDir)) {
        stream.forEach(
            entry -> {
              if (Files.isSymbolicLink(entry)) {
                return;
              }
              Path fileName = entry.getFileName();
              if (fileName == null) {
                return;
              }
              String name = fileName.toString();
              if (".git".equals(name)) {
                return;
              }
              Path rel = PathUtils.normalize(fileName);
              if (ShareSelectionFilter.isConfigFile(rel) || excluded.contains(rel)) {
                return;
              }
              boolean isDir = Files.isDirectory(entry);
              if (!GitIgnoreMatcher.isIgnored(rootDir, rel, isDir)) {
                included.add(PathUtils.toPortableString(rel));
              }
            });
      } catch (IOException ignored) {
        // Proceed with empty include list while still persisting excludeUnlistedRootFiles=true
      }
    }
    return saveSelection(refPoint, rootDir, included, excludedPaths, true);
  }

  public static ShareSelectionFilter saveSelection(
      LspReferencePoint refPoint,
      Path rootDir,
      List<String> includedPaths,
      List<String> excludedPaths,
      boolean excludeUnlistedRootFiles) {
    Set<Path> included = parseRelativePaths(includedPaths);
    Set<Path> excluded = parseRelativePaths(excludedPaths);
    ShareSelectionFilter filter =
        new ShareSelectionFilter(included, excluded, excludeUnlistedRootFiles);
    ShareSelectionFilter.save(rootDir, filter);
    if (refPoint != null) {
      ShareSelectionRegistry.setFilter(refPoint, filter);
    }
    return filter;
  }

  private static Set<Path> parseRelativePaths(List<String> paths) {
    Set<Path> result = new HashSet<>();
    if (paths != null) {
      for (String raw : paths) {
        if (raw != null && !raw.isBlank()) {
          Path parsed = PathUtils.normalize(PathUtils.fromPortableString(raw.trim().replace('\\', '/')));
          if (!parsed.toString().isEmpty()) {
            result.add(parsed);
          }
        }
      }
    }
    return result;
  }

  private static String normalizedName(Path dir) {
    Path fileName = dir.getFileName();
    return fileName != null ? fileName.toString() : dir.toString();
  }
}
