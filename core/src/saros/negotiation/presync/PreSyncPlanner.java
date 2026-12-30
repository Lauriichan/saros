package saros.negotiation.presync;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.log4j.Logger;
import saros.editor.remote.UserEditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.GitIgnoreMatcher;
import saros.filesystem.IContainer;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionFilter;
import saros.negotiation.FileList;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.User;
import saros.util.PathUtils;

/**
 * Computes 3-way (when {@link LocalSyncStateStore.SyncStateSnapshot} has baseline entries) or 2-way
 * Pre-Sync divergence analyses across {@code localCurrent}, {@code localBase}, and {@code
 * remoteCurrent}.
 */
public final class PreSyncPlanner {

  private static final Logger log = Logger.getLogger(PreSyncPlanner.class);

  private PreSyncPlanner() {
    // utility class
  }

  public static PreSyncAnalysis analyze(
      String referencePointId,
      String referencePointName,
      IReferencePoint refPoint,
      Path localRootDir,
      FileList remoteFileList,
      ShareSelectionFilter filter,
      LocalSyncStateStore.SyncStateSnapshot localBase,
      SyncBaseline baseline,
      boolean hasWriteAccess,
      Map<Path, List<String>> activeRemoteEditors) {

    SyncBaseline effectiveBaseline = baseline == null ? SyncBaseline.none() : baseline;
    boolean hasBaseline =
        localBase != null && localBase.getChecksums() != null && !localBase.getChecksums().isEmpty();

    Map<String, Path> localPaths = new HashMap<>();
    Map<String, IFile> localIFiles = new HashMap<>();
    collectLocalFiles(refPoint, localRootDir, filter, localPaths, localIFiles);

    Map<String, Long> remoteFiles = new HashMap<>();
    if (remoteFileList != null) {
      for (String rawPath : remoteFileList.getPaths()) {
        if (rawPath == null || rawPath.isEmpty() || rawPath.endsWith(FileList.DIR_SEPARATOR)) {
          continue;
        }
        Path relPath = PathUtils.fromPortableString(rawPath);
        if (isIgnored(relPath, localRootDir, filter)) {
          continue;
        }
        String portable = PathUtils.toPortableString(relPath);
        if (!portable.isEmpty()) {
          remoteFiles.put(portable, remoteFileList.getChecksum(rawPath));
        }
      }
    }

    Map<String, LocalSyncStateStore.StoredChecksum> baseFiles = new HashMap<>();
    if (hasBaseline) {
      for (Map.Entry<String, LocalSyncStateStore.StoredChecksum> entry :
          localBase.getChecksums().entrySet()) {
        String rawPath = entry.getKey();
        if (rawPath == null || rawPath.isEmpty()) {
          continue;
        }
        Path relPath = PathUtils.fromPortableString(rawPath);
        if (isIgnored(relPath, localRootDir, filter)) {
          continue;
        }
        String portable = PathUtils.toPortableString(relPath);
        if (!portable.isEmpty()) {
          baseFiles.put(portable, entry.getValue());
        }
      }
    }

    Map<String, List<String>> remoteEditorsByPortable = normalizeEditorMap(activeRemoteEditors);

    Set<String> allPaths = new TreeSet<>();
    allPaths.addAll(localPaths.keySet());
    allPaths.addAll(localIFiles.keySet());
    allPaths.addAll(remoteFiles.keySet());
    allPaths.addAll(baseFiles.keySet());

    List<PreSyncFileEntry> entries = new ArrayList<>();
    for (String portable : allPaths) {
      SyncChecksumUtil.FileChecksums localCurrent =
          computeLocalChecksum(portable, localPaths, localIFiles);
      boolean remoteExists = remoteFiles.containsKey(portable);
      Long remoteCurrent = remoteFiles.get(portable);
      LocalSyncStateStore.StoredChecksum base = baseFiles.get(portable);

      FileSyncStatus status;
      if (hasBaseline) {
        status = classifyThreeWay(localCurrent, base, remoteExists, remoteCurrent);
      } else {
        status = classifyTwoWay(localCurrent, remoteExists, remoteCurrent);
      }

      if (status == FileSyncStatus.IDENTICAL) {
        continue;
      }

      FileSyncResolution defaultResolution = defaultResolutionFor(status, hasWriteAccess);
      long localSize = localCurrent != null ? localCurrent.getSize() : -1L;
      boolean binary = localCurrent != null && localCurrent.isBinary();
      List<String> openBy =
          remoteEditorsByPortable.getOrDefault(portable, Collections.emptyList());

      entries.add(
          new PreSyncFileEntry(
              portable,
              status,
              localSize,
              -1L,
              openBy,
              binary,
              defaultResolution,
              localCurrent != null,
              remoteExists));
    }

    return new PreSyncAnalysis(
        referencePointId, referencePointName, hasBaseline, effectiveBaseline, entries);
  }

  private static FileSyncStatus classifyThreeWay(
      SyncChecksumUtil.FileChecksums localCurrent,
      LocalSyncStateStore.StoredChecksum base,
      boolean remoteExists,
      Long remoteCurrent) {
    boolean localEqualsRemote =
        (localCurrent == null && !remoteExists)
            || (localCurrent != null
                && remoteExists
                && SyncChecksumUtil.localMatchesRemote(localCurrent, remoteCurrent));
    if (localEqualsRemote) {
      return FileSyncStatus.IDENTICAL;
    }

    boolean localEqualsBase = SyncChecksumUtil.localMatchesBase(localCurrent, base);
    boolean remoteEqualsBase =
        (!remoteExists && base == null)
            || (remoteExists && SyncChecksumUtil.remoteMatchesBase(remoteCurrent, base));

    if (localEqualsBase && !remoteEqualsBase) {
      return FileSyncStatus.REMOTE_ONLY_CHANGED;
    }
    if (!localEqualsBase && remoteEqualsBase) {
      return FileSyncStatus.LOCAL_ONLY_CHANGED;
    }
    return FileSyncStatus.CONFLICT;
  }

  private static FileSyncStatus classifyTwoWay(
      SyncChecksumUtil.FileChecksums localCurrent, boolean remoteExists, Long remoteCurrent) {
    if (localCurrent == null && !remoteExists) {
      return FileSyncStatus.IDENTICAL;
    }
    if (localCurrent != null && remoteExists) {
      return SyncChecksumUtil.localMatchesRemote(localCurrent, remoteCurrent)
          ? FileSyncStatus.IDENTICAL
          : FileSyncStatus.MODIFIED;
    }
    return localCurrent != null ? FileSyncStatus.LOCAL_ONLY : FileSyncStatus.REMOTE_ONLY;
  }

  private static FileSyncResolution defaultResolutionFor(
      FileSyncStatus status, boolean hasWriteAccess) {
    switch (status) {
      case LOCAL_ONLY_CHANGED:
      case LOCAL_ONLY:
        return hasWriteAccess ? FileSyncResolution.PUSH : FileSyncResolution.PULL;
      case CONFLICT:
      case MODIFIED:
      case REMOTE_ONLY_CHANGED:
      case REMOTE_ONLY:
      case IDENTICAL:
      default:
        return FileSyncResolution.PULL;
    }
  }

  static boolean isHardExcluded(Path relativePath) {
    if (relativePath == null) {
      return false;
    }
    if (ShareSelectionFilter.isConfigFile(relativePath)) {
      return true;
    }
    for (Path segment : relativePath.normalize()) {
      if (".git".equals(segment.toString())) {
        return true;
      }
    }
    return false;
  }

  static boolean isIgnored(Path relativePath, Path localRootDir, ShareSelectionFilter filter) {
    if (relativePath == null) {
      return true;
    }
    if (isHardExcluded(relativePath)) {
      return true;
    }
    boolean gitIgnored =
        localRootDir != null && GitIgnoreMatcher.isIgnored(localRootDir, relativePath, false);
    return filter != null ? filter.apply(relativePath, gitIgnored) : gitIgnored;
  }

  public static Map<String, LocalSyncStateStore.StoredChecksum> computeSnapshotChecksums(
      IReferencePoint refPoint,
      Path localRootDir,
      ShareSelectionFilter filter,
      Set<Path> skipPortablePaths) {
    Map<String, Path> localPaths = new HashMap<>();
    Map<String, IFile> localIFiles = new HashMap<>();
    collectLocalFiles(refPoint, localRootDir, filter, localPaths, localIFiles);

    Set<String> skipped = new java.util.HashSet<>();
    if (skipPortablePaths != null) {
      for (Path p : skipPortablePaths) {
        if (p != null) {
          skipped.add(PathUtils.toPortableString(p));
        }
      }
    }

    Map<String, LocalSyncStateStore.StoredChecksum> result = new TreeMap<>();
    Set<String> all = new TreeSet<>();
    all.addAll(localPaths.keySet());
    all.addAll(localIFiles.keySet());

    for (String portable : all) {
      if (skipped.contains(portable)) {
        continue;
      }
      SyncChecksumUtil.FileChecksums computed =
          computeLocalChecksum(portable, localPaths, localIFiles);
      if (computed != null) {
        result.put(portable, LocalSyncStateStore.StoredChecksum.from(computed));
      }
    }
    return result;
  }

  private static SyncChecksumUtil.FileChecksums computeLocalChecksum(
      String portable, Map<String, Path> localPaths, Map<String, IFile> localIFiles) {
    Path filePath = localPaths.get(portable);
    if (filePath != null) {
      try {
        return SyncChecksumUtil.compute(filePath);
      } catch (IOException e) {
        log.warn("Could not read local file " + filePath + ": " + e.getMessage());
        return null;
      }
    }
    IFile iFile = localIFiles.get(portable);
    if (iFile != null) {
      try {
        return SyncChecksumUtil.compute(iFile);
      } catch (IOException e) {
        log.warn("Could not read local IFile " + iFile + ": " + e.getMessage());
        return null;
      }
    }
    return null;
  }

  private static void collectLocalFiles(
      IReferencePoint refPoint,
      Path localRootDir,
      ShareSelectionFilter filter,
      Map<String, Path> localPaths,
      Map<String, IFile> localIFiles) {
    if (localRootDir != null && Files.isDirectory(localRootDir)) {
      Path scanRoot = localRootDir;
      if (Files.isSymbolicLink(localRootDir)) {
        try {
          scanRoot = localRootDir.toRealPath();
        } catch (IOException e) {
          log.warn("Could not resolve symlinked root " + localRootDir + ": " + e.getMessage());
          return;
        }
      }
      final Path root = scanRoot;
      try {
        Files.walkFileTree(
            root,
            new SimpleFileVisitor<Path>() {
              @Override
              public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(root)) {
                  return FileVisitResult.CONTINUE;
                }
                if (attrs.isSymbolicLink()) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                Path rel = root.relativize(dir);
                if (isHardExcluded(rel)) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                boolean gitIgnoredDir = GitIgnoreMatcher.isIgnored(root, rel, true);
                boolean ignoredDir =
                    filter != null ? filter.apply(rel, gitIgnoredDir) : gitIgnoredDir;
                if (ignoredDir) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
              }

              @Override
              public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!attrs.isRegularFile() || attrs.isSymbolicLink()) {
                  return FileVisitResult.CONTINUE;
                }
                Path rel = root.relativize(file);
                if (!isIgnored(rel, root, filter)) {
                  String portable = PathUtils.toPortableString(rel);
                  if (!portable.isEmpty()) {
                    localPaths.put(portable, file);
                  }
                }
                return FileVisitResult.CONTINUE;
              }

              @Override
              public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
              }
            });
      } catch (IOException e) {
        log.warn("Could not scan local directory " + root + ": " + e.getMessage());
      }
      return;
    }

    if (refPoint != null && refPoint.exists()) {
      collectFromContainer(refPoint, filter, localIFiles);
    }
  }

  private static void collectFromContainer(
      IContainer container, ShareSelectionFilter filter, Map<String, IFile> out) {
    List<IResource> members;
    try {
      members = container.members();
    } catch (IOException e) {
      log.warn("Could not list container " + container + ": " + e.getMessage());
      return;
    }
    for (IResource member : members) {
      Path rel = member.getReferencePointRelativePath();
      if (isHardExcluded(rel)) {
        continue;
      }
      if (member.getType() == IResource.Type.FOLDER) {
        boolean ignored =
            filter != null ? filter.apply(rel, member.isIgnored()) : member.isIgnored();
        if (!ignored) {
          collectFromContainer((IContainer) member, filter, out);
        }
      } else if (member.getType() == IResource.Type.FILE) {
        boolean ignored =
            filter != null ? filter.apply(rel, member.isIgnored()) : member.isIgnored();
        if (!ignored) {
          String portable = PathUtils.toPortableString(rel);
          if (!portable.isEmpty()) {
            out.put(portable, (IFile) member);
          }
        }
      }
    }
  }

  private static Map<String, List<String>> normalizeEditorMap(
      Map<Path, List<String>> activeRemoteEditors) {
    if (activeRemoteEditors == null || activeRemoteEditors.isEmpty()) {
      return Collections.emptyMap();
    }
    Map<String, List<String>> result = new LinkedHashMap<>();
    for (Map.Entry<Path, List<String>> entry : activeRemoteEditors.entrySet()) {
      if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isEmpty()) {
        continue;
      }
      result.put(PathUtils.toPortableString(entry.getKey()), entry.getValue());
    }
    return result;
  }

  /**
   * Collects remote users who currently have each file of {@code refPoint} open, using {@link
   * UserEditorStateManager}.
   */
  public static Map<Path, List<String>> collectActiveRemoteEditors(
      ISarosSession session, IReferencePoint refPoint, Map<JID, String> displayNames) {
    if (session == null || refPoint == null) {
      return Collections.emptyMap();
    }
    UserEditorStateManager manager = session.getComponent(UserEditorStateManager.class);
    if (manager == null) {
      return Collections.emptyMap();
    }

    Map<Path, List<String>> byPath = new LinkedHashMap<>();
    for (User user : session.getRemoteUsers()) {
      if (user == null || user.isLocal()) {
        continue;
      }
      UserEditorState state = manager.getState(user);
      if (state == null) {
        continue;
      }
      String label = resolveDisplayName(user.getJID(), displayNames);
      for (IFile openFile : state.getOpenEditors()) {
        if (openFile == null || !refPoint.equals(openFile.getReferencePoint())) {
          continue;
        }
        Path rel = PathUtils.normalize(openFile.getReferencePointRelativePath());
        byPath.computeIfAbsent(rel, k -> new ArrayList<>()).add(label);
      }
    }

    for (List<String> users : byPath.values()) {
      Collections.sort(users);
    }
    return byPath;
  }

  private static String resolveDisplayName(JID jid, Map<JID, String> displayNames) {
    if (displayNames != null && jid != null) {
      String exact = displayNames.get(jid);
      if (exact != null && !exact.isEmpty()) {
        return exact;
      }
      String bare = displayNames.get(jid.getBareJID());
      if (bare != null && !bare.isEmpty()) {
        return bare;
      }
    }
    return jid == null ? "Unknown" : jid.getBase();
  }
}
