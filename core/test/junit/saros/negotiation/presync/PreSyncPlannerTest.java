package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;
import saros.filesystem.IContainer;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionFilter;
import saros.negotiation.FileList;
import saros.negotiation.FileListFactory;
import saros.util.PathUtils;

public class PreSyncPlannerTest {

  static final class MapReferencePoint implements IReferencePoint {
    final String name;
    final Map<String, byte[]> files = new LinkedHashMap<>();
    final List<String> deleted = new ArrayList<>();

    MapReferencePoint(String name) {
      this.name = name;
    }

    void put(String portablePath, String content) {
      files.put(portablePath, content.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean exists() {
      return true;
    }

    @Override
    public String getName() {
      return name;
    }

    @Override
    public Path getReferencePointRelativePath() {
      return Paths.get("");
    }

    @Override
    public boolean isNested(IReferencePoint other) {
      return false;
    }

    @Override
    public boolean exists(Path relativePath) {
      String p = PathUtils.toPortableString(relativePath);
      return files.containsKey(p) || hasFolderPrefix(p);
    }

    boolean hasFolderPrefix(String p) {
      String prefix = p.endsWith("/") ? p : p + "/";
      for (String key : files.keySet()) {
        if (key.startsWith(prefix)) {
          return true;
        }
      }
      return false;
    }

    @Override
    public List<IResource> members() {
      return membersUnder("");
    }

    List<IResource> membersUnder(String folderPortable) {
      String prefix = folderPortable.isEmpty() ? "" : folderPortable + "/";
      Map<String, IResource> children = new TreeMap<>();
      for (String key : files.keySet()) {
        if (!key.startsWith(prefix)) {
          continue;
        }
        String rest = key.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
          children.put(key, getFile(key));
        } else {
          String subFolder = prefix + rest.substring(0, slash);
          children.putIfAbsent(subFolder, getFolder(subFolder));
        }
      }
      return new ArrayList<>(children.values());
    }

    @Override
    public IFile getFile(String pathString) {
      return getFile(PathUtils.fromPortableString(pathString));
    }

    @Override
    public IFile getFile(Path path) {
      String p = PathUtils.toPortableString(path);
      return new MapFile(this, path.normalize(), p);
    }

    @Override
    public IFolder getFolder(String pathString) {
      return getFolder(PathUtils.fromPortableString(pathString));
    }

    @Override
    public IFolder getFolder(Path path) {
      String p = PathUtils.toPortableString(path);
      return new MapFolder(this, path.normalize(), p);
    }
  }

  private static final class MapFile implements IFile {
    final MapReferencePoint root;
    final Path rel;
    final String portable;

    MapFile(MapReferencePoint root, Path rel, String portable) {
      this.root = root;
      this.rel = rel;
      this.portable = portable;
    }

    @Override
    public String getCharset() {
      return "UTF-8";
    }

    @Override
    public void setCharset(String charset) {
      // NOP
    }

    @Override
    public InputStream getContents() throws IOException {
      byte[] data = root.files.get(portable);
      if (data == null) throw new IOException("missing: " + portable);
      return new ByteArrayInputStream(data);
    }

    @Override
    public void setContents(InputStream input) {
      // NOP
    }

    @Override
    public void create(InputStream input) {
      // NOP
    }

    @Override
    public long getSize() {
      byte[] data = root.files.get(portable);
      return data == null ? 0L : data.length;
    }

    @Override
    public boolean exists() {
      return root.files.containsKey(portable);
    }

    @Override
    public String getName() {
      return rel.getFileName().toString();
    }

    @Override
    public IContainer getParent() {
      Path parent = rel.getParent();
      return parent == null ? root : root.getFolder(parent);
    }

    @Override
    public IReferencePoint getReferencePoint() {
      return root;
    }

    @Override
    public Path getReferencePointRelativePath() {
      return rel;
    }

    @Override
    public boolean isIgnored() {
      return false;
    }

    @Override
    public void delete() {
      root.deleted.add(portable);
      root.files.remove(portable);
    }
  }

  private static final class MapFolder implements IFolder {
    final MapReferencePoint root;
    final Path rel;
    final String portable;

    MapFolder(MapReferencePoint root, Path rel, String portable) {
      this.root = root;
      this.rel = rel;
      this.portable = portable;
    }

    @Override
    public void create() {
      // NOP
    }

    @Override
    public boolean exists(Path relativePath) {
      return root.exists(rel.resolve(relativePath));
    }

    @Override
    public List<IResource> members() {
      return root.membersUnder(portable);
    }

    @Override
    public IFile getFile(String pathString) {
      return root.getFile(rel.resolve(pathString));
    }

    @Override
    public IFile getFile(Path path) {
      return root.getFile(rel.resolve(path));
    }

    @Override
    public IFolder getFolder(String pathString) {
      return root.getFolder(rel.resolve(pathString));
    }

    @Override
    public IFolder getFolder(Path path) {
      return root.getFolder(rel.resolve(path));
    }

    @Override
    public boolean exists() {
      return root.hasFolderPrefix(portable);
    }

    @Override
    public String getName() {
      return rel.getFileName().toString();
    }

    @Override
    public IContainer getParent() {
      Path parent = rel.getParent();
      return parent == null ? root : root.getFolder(parent);
    }

    @Override
    public IReferencePoint getReferencePoint() {
      return root;
    }

    @Override
    public Path getReferencePointRelativePath() {
      return rel;
    }

    @Override
    public boolean isIgnored() {
      return false;
    }

    @Override
    public void delete() {
      root.deleted.add(portable + "/");
      root.files.keySet().removeIf(k -> k.startsWith(portable + "/"));
    }
  }

  @Test
  public void testThreeWayMatrixAndIgnoreRulesAndReadOnly() throws IOException {
    Path localDir = Files.createTempDirectory("presync-planner-3way");
    try {
      Files.createDirectories(localDir.resolve("src"));
      Files.createDirectories(localDir.resolve(".git"));
      Files.writeString(localDir.resolve(".git/HEAD"), "ref: main\n", StandardCharsets.UTF_8);
      Files.writeString(localDir.resolve(".sarosignore"), "exclude:ignored.txt\n", StandardCharsets.UTF_8);
      Files.writeString(localDir.resolve(".gitignore"), "*.log\n", StandardCharsets.UTF_8);
      Files.writeString(localDir.resolve("app.log"), "debug\n", StandardCharsets.UTF_8);
      Files.writeString(localDir.resolve("ignored.txt"), "local-only\n", StandardCharsets.UTF_8);

      // same.txt: local CRLF == remote LF -> IDENTICAL (omitted)
      Files.writeString(localDir.resolve("same.txt"), "hello\r\nworld\r\n", StandardCharsets.UTF_8);
      // remote-only.txt: local == base != remote -> REMOTE_ONLY_CHANGED
      Files.writeString(localDir.resolve("remote-only.txt"), "base\n", StandardCharsets.UTF_8);
      // local-only.txt: local != base == remote -> LOCAL_ONLY_CHANGED
      Files.writeString(localDir.resolve("local-only.txt"), "local-edit\n", StandardCharsets.UTF_8);
      // conflict.txt: local != base != remote -> CONFLICT
      Files.writeString(localDir.resolve("conflict.txt"), "local-ver\n", StandardCharsets.UTF_8);
      // created-locally.txt: local only, not in base/remote -> LOCAL_ONLY_CHANGED
      Files.writeString(localDir.resolve("created-locally.txt"), "new-local\n", StandardCharsets.UTF_8);

      // Build remote FileList
      MapReferencePoint remoteRp = new MapReferencePoint("proj");
      remoteRp.put(".gitignore", "*.log\n");
      remoteRp.put("same.txt", "hello\nworld\n");
      remoteRp.put("remote-only.txt", "remote-edit\n");
      remoteRp.put("local-only.txt", "base\n");
      remoteRp.put("conflict.txt", "remote-ver\n");
      remoteRp.put("created-remotely.txt", "new-remote\n");
      FileList remoteFileList = FileListFactory.createFileList(remoteRp, null, null);

      Map<String, LocalSyncStateStore.StoredChecksum> base = new TreeMap<>();
      base.put(
          ".gitignore",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("*.log\n".getBytes(StandardCharsets.UTF_8))));
      base.put(
          "same.txt",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("hello\nworld\n".getBytes(StandardCharsets.UTF_8))));
      base.put(
          "remote-only.txt",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("base\n".getBytes(StandardCharsets.UTF_8))));
      base.put(
          "local-only.txt",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("base\n".getBytes(StandardCharsets.UTF_8))));
      base.put(
          "conflict.txt",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("base\n".getBytes(StandardCharsets.UTF_8))));

      ShareSelectionFilter filter = ShareSelectionFilter.load(localDir);
      PreSyncAnalysis analysis =
          PreSyncPlanner.analyze(
              "rp-1",
              "proj",
              null,
              localDir,
              remoteFileList,
              filter,
              new LocalSyncStateStore.SyncStateSnapshot(base, "10", "1"),
              SyncBaseline.none(),
              true,
              Collections.singletonMap(Paths.get("conflict.txt"), Collections.singletonList("Alice")));

      assertTrue(analysis.hasBaseline());
      assertTrue(analysis.requiresUserDecision());
      assertEquals(0, analysis.getCount(FileSyncStatus.IDENTICAL));
      assertEquals(2, analysis.getCount(FileSyncStatus.REMOTE_ONLY_CHANGED));
      assertEquals(2, analysis.getCount(FileSyncStatus.LOCAL_ONLY_CHANGED));
      assertEquals(1, analysis.getCount(FileSyncStatus.CONFLICT));
      assertEquals(5, analysis.getEntries().size());

      PreSyncFileEntry conflict =
          analysis.getEntries().stream()
              .filter(e -> "conflict.txt".equals(e.getRelativePath()))
              .findFirst()
              .get();
      assertEquals(Collections.singletonList("Alice"), conflict.getOpenByRemoteUsers());
      assertEquals(FileSyncResolution.PULL, conflict.getDefaultResolution());

      PreSyncPlan writePlan = analysis.buildDefaultPlan(true);
      assertEquals(FileSyncResolution.PUSH, writePlan.getResolution(Paths.get("local-only.txt")));
      assertEquals(FileSyncResolution.PUSH, writePlan.getResolution(Paths.get("created-locally.txt")));
      assertEquals(FileSyncResolution.PULL, writePlan.getResolution(Paths.get("conflict.txt")));

      PreSyncPlan readOnlyPlan = analysis.buildDefaultPlan(false);
      assertTrue(readOnlyPlan.getPushPaths().isEmpty());
      assertEquals(FileSyncResolution.PULL, readOnlyPlan.getResolution(Paths.get("local-only.txt")));
    } finally {
      deleteRecursive(localDir);
    }
  }

  @Test
  public void testRemoteOnlyChangesDoNotRequireUserDecisionAndTwoWayFallback() throws IOException {
    Path localDir = Files.createTempDirectory("presync-planner-2way");
    try {
      Files.writeString(localDir.resolve("a.txt"), "old\n", StandardCharsets.UTF_8);

      MapReferencePoint remoteRp = new MapReferencePoint("proj");
      remoteRp.put("a.txt", "new\n");
      remoteRp.put("b.txt", "added\n");
      FileList remoteFileList = FileListFactory.createFileList(remoteRp, null, null);

      // 3-way with only remote changes -> no user decision needed
      Map<String, LocalSyncStateStore.StoredChecksum> base = new TreeMap<>();
      base.put(
          "a.txt",
          LocalSyncStateStore.StoredChecksum.from(
              SyncChecksumUtil.compute("old\n".getBytes(StandardCharsets.UTF_8))));
      PreSyncAnalysis remoteOnly =
          PreSyncPlanner.analyze(
              "rp-1",
              "proj",
              null,
              localDir,
              remoteFileList,
              null,
              new LocalSyncStateStore.SyncStateSnapshot(base, null, null),
              SyncBaseline.none(),
              true,
              Collections.emptyMap());
      assertFalse(remoteOnly.requiresUserDecision());
      assertEquals(2, remoteOnly.getCount(FileSyncStatus.REMOTE_ONLY_CHANGED));

      // 2-way fallback (no base) -> MODIFIED + REMOTE_ONLY -> requires user decision
      Files.writeString(localDir.resolve("local.txt"), "mine\n", StandardCharsets.UTF_8);
      PreSyncAnalysis twoWay =
          PreSyncPlanner.analyze(
              "rp-1",
              "proj",
              null,
              localDir,
              remoteFileList,
              null,
              LocalSyncStateStore.SyncStateSnapshot.empty(),
              SyncBaseline.none(),
              true,
              Collections.emptyMap());
      assertFalse(twoWay.hasBaseline());
      assertTrue(twoWay.requiresUserDecision());
      assertEquals(1, twoWay.getCount(FileSyncStatus.MODIFIED));
      assertEquals(1, twoWay.getCount(FileSyncStatus.LOCAL_ONLY));
      assertEquals(1, twoWay.getCount(FileSyncStatus.REMOTE_ONLY));
    } finally {
      deleteRecursive(localDir);
    }
  }

  private static void deleteRecursive(Path root) throws IOException {
    if (!Files.exists(root)) {
      return;
    }
    try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
      walk.sorted(java.util.Comparator.reverseOrder())
          .forEach(
              p -> {
                try {
                  Files.deleteIfExists(p);
                } catch (IOException ignored) {
                  // best effort cleanup
                }
              });
    }
  }
}
