package saros.filesystem;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.easymock.EasyMock;
import org.junit.After;
import org.junit.Test;

public class ShareSelectionFilterTest {

  private IReferencePoint mockRefPoint;

  @After
  public void tearDown() {
    if (mockRefPoint != null) {
      ShareSelectionRegistry.clearFilter(mockRefPoint);
    }
  }

  @Test
  public void testDefaultPassthroughWhenNoOverrides() {
    ShareSelectionFilter filter = ShareSelectionFilter.empty();
    assertTrue(filter.isEmpty());
    assertTrue(filter.apply(Paths.get("build/out.class"), true));
    assertFalse(filter.apply(Paths.get("src/Main.java"), false));
  }

  @Test
  public void testParentExcludedChildIncludedDeepestWins() {
    Set<Path> included = new HashSet<>(Collections.singletonList(Paths.get("build/keep.txt")));
    Set<Path> excluded = new HashSet<>(Collections.singletonList(Paths.get("build")));
    ShareSelectionFilter filter = new ShareSelectionFilter(included, excluded);

    // build has explicitly included descendant build/keep.txt, so traversal must descend into it
    assertFalse(filter.apply(Paths.get("build"), false));
    assertTrue(filter.apply(Paths.get("build/other.class"), false));
    assertFalse(filter.apply(Paths.get("build/keep.txt"), true));
    assertFalse(filter.apply(Paths.get("src/Main.java"), false));
  }

  @Test
  public void testExcludedFolderWithIncludedDescendantsDescendsCleanly() {
    Set<Path> included =
        new HashSet<>(
            Arrays.asList(
                Paths.get("gradle/libs.versions.toml"),
                Paths.get("gradle/wrapper")));
    Set<Path> excluded = new HashSet<>(Collections.singletonList(Paths.get("gradle")));
    ShareSelectionFilter filter = new ShareSelectionFilter(included, excluded, true);

    assertFalse(filter.apply(Paths.get("gradle"), false));
    assertFalse(filter.apply(Paths.get("gradle/libs.versions.toml"), false));
    assertFalse(filter.apply(Paths.get("gradle/wrapper"), false));
    assertFalse(filter.apply(Paths.get("gradle/wrapper/gradle-wrapper.properties"), false));
    assertTrue(filter.apply(Paths.get("gradle/other.txt"), false));
  }

  @Test
  public void testParentIncludedChildExcludedDeepestWins() {
    Set<Path> included = new HashSet<>(Collections.singletonList(Paths.get(".gradle")));
    Set<Path> excluded =
        new HashSet<>(Arrays.asList(Paths.get(".gradle/caches"), Paths.get("src/secret.txt")));
    ShareSelectionFilter filter = new ShareSelectionFilter(included, excluded);

    assertFalse(filter.apply(Paths.get(".gradle"), true));
    // Child of explicitly included folder inherits defaultIgnored (shared unless IDE default-ignored)
    assertFalse(filter.apply(Paths.get(".gradle/wrapper/info.txt"), false));
    assertTrue(filter.apply(Paths.get(".gradle/wrapper/info.txt"), true));
    assertTrue(filter.apply(Paths.get(".gradle/caches"), true));
    assertTrue(filter.apply(Paths.get(".gradle/caches/foo.jar"), true));
    assertTrue(filter.apply(Paths.get("src/secret.txt"), false));
    assertFalse(filter.apply(Paths.get("src/Main.java"), false));
  }

  @Test
  public void testExcludeUnlistedRootFilesAllSevenCases() {
    Set<Path> included =
        new HashSet<>(
            Arrays.asList(
                Paths.get("build.gradle.kts"),
                Paths.get("src"),
                Paths.get("out/keep.txt")));
    Set<Path> excluded =
        new HashSet<>(
            Arrays.asList(
                Paths.get("README.md"),
                Paths.get("out")));
    ShareSelectionFilter filter = new ShareSelectionFilter(included, excluded, true);

    assertTrue(filter.isExcludeUnlistedRootFiles());
    // 1. Checked root file -> shared
    assertFalse(filter.apply(Paths.get("build.gradle.kts"), false));
    // 2. Unchecked root file -> excluded
    assertTrue(filter.apply(Paths.get("README.md"), false));
    // 3. New unlisted root file -> excluded
    assertTrue(filter.apply(Paths.get("new-notes.txt"), false));
    // 4. New unlisted root folder + child -> excluded
    assertTrue(filter.apply(Paths.get("new-folder"), false));
    assertTrue(filter.apply(Paths.get("new-folder/child.txt"), false));
    // 5. File in excluded folder -> excluded
    assertTrue(filter.apply(Paths.get("out/generated.class"), false));
    // 6. New file in included folder -> shared (unless defaultIgnored)
    assertFalse(filter.apply(Paths.get("src/NewClass.java"), false));
    assertTrue(filter.apply(Paths.get("src/NewClass.tmp"), true));
    // 7. Explicitly included file inside excluded folder -> shared
    assertFalse(filter.apply(Paths.get("out/keep.txt"), true));
    // Root path itself -> never ignored
    assertFalse(filter.apply(Paths.get(""), false));
  }

  @Test
  public void testNormalizationMatchesEquivalentPaths() {
    Set<Path> excluded = new HashSet<>(Collections.singletonList(Paths.get("a/./b/../c")));
    ShareSelectionFilter filter = new ShareSelectionFilter(Collections.emptySet(), excluded);

    assertTrue(filter.apply(Paths.get("a/c"), false));
    assertTrue(filter.apply(Paths.get("a/c/nested.txt"), false));
  }

  @Test
  public void testRegistrySetApplyAndClear() {
    mockRefPoint = EasyMock.createMock(IReferencePoint.class);
    EasyMock.replay(mockRefPoint);

    assertNull(ShareSelectionRegistry.getFilter(mockRefPoint));
    assertFalse(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("src/Main.java"), false));
    assertTrue(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("out/a.class"), true));

    ShareSelectionFilter filter =
        new ShareSelectionFilter(
            Collections.singleton(Paths.get("out/keep.class")),
            Collections.singleton(Paths.get("src/skip.java")));
    ShareSelectionRegistry.setFilter(mockRefPoint, filter);

    assertEquals(filter, ShareSelectionRegistry.getFilter(mockRefPoint));
    assertFalse(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("out/keep.class"), true));
    assertTrue(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("out/drop.class"), true));
    assertTrue(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("src/skip.java"), false));
    assertFalse(ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("src/Main.java"), false));

    // Setting an empty filter clears the entry
    ShareSelectionRegistry.setFilter(mockRefPoint, ShareSelectionFilter.empty());
    assertNull(ShareSelectionRegistry.getFilter(mockRefPoint));
    assertFalse(
        ShareSelectionRegistry.applyFilter(mockRefPoint, Paths.get("src/skip.java"), false));
  }

  @Test
  public void testConfigFileIsAlwaysIgnored() {
    Set<Path> included =
        new HashSet<>(
            Arrays.asList(
                Paths.get(ShareSelectionFilter.CONFIG_FILE_NAME),
                Paths.get("src/" + ShareSelectionFilter.CONFIG_FILE_NAME)));
    ShareSelectionFilter filter = new ShareSelectionFilter(included, Collections.emptySet(), false);

    assertTrue(ShareSelectionFilter.isConfigFile(Paths.get(".sarosignore")));
    assertTrue(ShareSelectionFilter.isConfigFile(Paths.get("sub/.sarosignore")));
    assertFalse(ShareSelectionFilter.isConfigFile(Paths.get(".sarosignore.bak")));

    assertTrue(filter.apply(Paths.get(".sarosignore"), false));
    assertTrue(filter.apply(Paths.get("src/.sarosignore"), false));
    assertTrue(ShareSelectionRegistry.applyFilter(null, Paths.get(".sarosignore"), false));
  }

  @Test
  public void testSaveAndLoadRoundTrip() throws IOException {
    Path tempDir = Files.createTempDirectory("sarosignore-test");
    try {
      assertNull(ShareSelectionFilter.load(tempDir));

      ShareSelectionFilter original =
          new ShareSelectionFilter(
              new HashSet<>(
                  Arrays.asList(Paths.get("build.gradle.kts"), Paths.get("src"), Paths.get("out/keep.txt"))),
              new HashSet<>(Arrays.asList(Paths.get("README.md"), Paths.get("out"))),
              true);

      ShareSelectionFilter.save(tempDir, original);
      assertTrue(Files.isRegularFile(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME)));

      java.util.List<String> savedLines =
          Files.readAllLines(
              tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
              java.nio.charset.StandardCharsets.UTF_8);
      assertEquals(
          Arrays.asList(
              "# Local Saros share selection (not shared with peers)",
              "excludeUnlistedRootFiles=true",
              "exclude:README.md",
              "include:build.gradle.kts",
              "exclude:out",
              "include:out/keep.txt",
              "include:src"),
          savedLines);

      ShareSelectionFilter loaded = ShareSelectionFilter.load(tempDir);
      assertEquals(original, loaded);
      // Creates .gitignore containing .sarosignore if missing
      Path gitignore = tempDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME);
      assertTrue(Files.isRegularFile(gitignore));
      assertEquals(
          ".sarosignore\n", Files.readString(gitignore, java.nio.charset.StandardCharsets.UTF_8));
    } finally {
      Files.deleteIfExists(tempDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME));
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testSaveAppendsSarosIgnoreToExistingGitIgnoreIdempotently() throws IOException {
    Path tempDir = Files.createTempDirectory("sarosignore-gitignore");
    Path gitignore = tempDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME);
    try {
      Files.writeString(gitignore, "build/", java.nio.charset.StandardCharsets.UTF_8);

      ShareSelectionFilter filter =
          new ShareSelectionFilter(
              Collections.singleton(Paths.get("src")),
              Collections.singleton(Paths.get("README.md")),
              true);

      ShareSelectionFilter.save(tempDir, filter);
      String afterFirst = Files.readString(gitignore, java.nio.charset.StandardCharsets.UTF_8);
      assertEquals("build/\n.sarosignore\n", afterFirst);

      // Saving again must NOT duplicate .sarosignore
      ShareSelectionFilter.save(tempDir, filter);
      String afterSecond = Files.readString(gitignore, java.nio.charset.StandardCharsets.UTF_8);
      assertEquals("build/\n.sarosignore\n", afterSecond);
    } finally {
      Files.deleteIfExists(gitignore);
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testWithIncludedAndWithExcludedDynamicUpdates() throws IOException {
    // 1. Include a root file when excludeUnlistedRootFiles == true
    ShareSelectionFilter rootFiltered =
        new ShareSelectionFilter(
            Collections.singleton(Paths.get("src")),
            Collections.singleton(Paths.get("README.md")),
            true);
    assertTrue(rootFiltered.apply(Paths.get("notes.txt"), false));
    ShareSelectionFilter withNotes = rootFiltered.withIncluded(Paths.get("notes.txt"));
    assertFalse(withNotes.apply(Paths.get("notes.txt"), false));
    assertTrue(withNotes.apply(Paths.get("other-root.txt"), false));

    // 2. Include a file inside an excluded subfolder -> parent becomes traversable, sibling stays excluded
    ShareSelectionFilter withSubExcluded =
        new ShareSelectionFilter(
            Collections.emptySet(),
            new HashSet<>(Arrays.asList(Paths.get("gradle"), Paths.get("gradle/old.txt"))),
            true);
    ShareSelectionFilter withKeep = withSubExcluded.withIncluded(Paths.get("gradle/keep.txt"));
    assertFalse(withKeep.apply(Paths.get("gradle"), false));
    assertFalse(withKeep.apply(Paths.get("gradle/keep.txt"), false));
    assertTrue(withKeep.apply(Paths.get("gradle/other.txt"), false));
    assertTrue(withKeep.apply(Paths.get("gradle/old.txt"), false));

    // 3. Include an excluded folder -> un-excludes folder and its descendants (not similarly prefixed dirs)
    ShareSelectionFilter withGradleExt =
        new ShareSelectionFilter(
            Collections.emptySet(),
            new HashSet<>(
                Arrays.asList(
                    Paths.get("gradle"),
                    Paths.get("gradle/old.txt"),
                    Paths.get("gradle-ext/skip.txt"))),
            false);
    ShareSelectionFilter withGradle = withGradleExt.withIncluded(Paths.get("gradle"));
    assertFalse(withGradle.apply(Paths.get("gradle"), false));
    assertFalse(withGradle.apply(Paths.get("gradle/old.txt"), false));
    assertTrue(withGradle.apply(Paths.get("gradle-ext/skip.txt"), false));

    // 4. Exclude an included folder -> removes folder and descendant inclusions
    ShareSelectionFilter withNestedIncluded =
        new ShareSelectionFilter(
            new HashSet<>(
                Arrays.asList(
                    Paths.get("src"),
                    Paths.get("src/main/App.java"),
                    Paths.get("src-gen/Gen.java"))),
            Collections.emptySet(),
            true);
    ShareSelectionFilter withSrcExcluded = withNestedIncluded.withExcluded(Paths.get("src"));
    assertTrue(withSrcExcluded.apply(Paths.get("src"), false));
    assertTrue(withSrcExcluded.apply(Paths.get("src/main/App.java"), false));
    assertFalse(withSrcExcluded.apply(Paths.get("src-gen/Gen.java"), false));

    // 5. Registry includeResource / excludeResource loads from and saves to .sarosignore
    Path tempDir = Files.createTempDirectory("sarosignore-dynamic");
    mockRefPoint = EasyMock.createMock(IReferencePoint.class);
    EasyMock.replay(mockRefPoint);
    try {
      ShareSelectionFilter.save(tempDir, rootFiltered);
      ShareSelectionFilter updated =
          ShareSelectionRegistry.includeResource(mockRefPoint, tempDir, Paths.get("README.md"));
      assertFalse(updated.apply(Paths.get("README.md"), false));
      assertEquals(updated, ShareSelectionFilter.load(tempDir));

      ShareSelectionFilter excludedAgain =
          ShareSelectionRegistry.excludeResource(mockRefPoint, tempDir, Paths.get("src"));
      assertTrue(excludedAgain.apply(Paths.get("src"), false));
      assertEquals(excludedAgain, ShareSelectionRegistry.getFilter(mockRefPoint));
      assertEquals(excludedAgain, ShareSelectionFilter.load(tempDir));
    } finally {
      Files.deleteIfExists(tempDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME));
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testNestedSarosIgnoreWithoutAndWithRoot() throws IOException {
    Path tempDir = Files.createTempDirectory("sarosignore-nested");
    Path sub = tempDir.resolve("sub");
    Path deep = sub.resolve("deep");
    Path ignoredBuild = tempDir.resolve("build");
    try {
      Files.createDirectories(deep);
      Files.createDirectories(ignoredBuild);
      // Ignored scan dirs like build/ must be skipped
      Files.writeString(
          ignoredBuild.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
          "exclude:should-skip.txt\n",
          java.nio.charset.StandardCharsets.UTF_8);

      // 1. Nested .sarosignore alone (no root .sarosignore)
      Files.writeString(
          sub.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
          "excludeUnlistedRootFiles=true\ninclude:keep.txt\ninclude:deep\nexclude:secret.txt\n",
          java.nio.charset.StandardCharsets.UTF_8);

      ShareSelectionFilter nestedOnly = ShareSelectionFilter.load(tempDir);
      assertEquals(Collections.singleton(Paths.get("sub")), nestedOnly.getExcludeUnlistedDirs());
      assertFalse(nestedOnly.isEmpty());
      assertTrue(nestedOnly.apply(Paths.get("sub/.sarosignore"), false));
      assertFalse(nestedOnly.apply(Paths.get("sub"), false));
      assertFalse(nestedOnly.apply(Paths.get("sub/keep.txt"), false));
      assertFalse(nestedOnly.apply(Paths.get("sub/deep/App.java"), false));
      assertTrue(nestedOnly.apply(Paths.get("sub/secret.txt"), false));
      assertTrue(nestedOnly.apply(Paths.get("sub/unlisted.txt"), false));
      assertFalse(nestedOnly.apply(Paths.get("other/file.txt"), false));
      assertFalse(nestedOnly.apply(Paths.get("build/should-skip.txt"), false));

      // 2. Root + deeper nested override (deeper wins over shallower)
      Files.writeString(
          tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
          "excludeUnlistedRootFiles=false\nexclude:sub/keep.txt\ninclude:sub/deep/blocked.txt\n",
          java.nio.charset.StandardCharsets.UTF_8);
      Files.writeString(
          deep.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
          "exclude:blocked.txt\ninclude:override.txt\n",
          java.nio.charset.StandardCharsets.UTF_8);

      ShareSelectionFilter merged = ShareSelectionFilter.load(tempDir);
      assertTrue(merged.apply(Paths.get("sub/deep/.sarosignore"), false));
      assertFalse(merged.apply(Paths.get("sub/keep.txt"), false));
      assertTrue(merged.apply(Paths.get("sub/deep/blocked.txt"), false));
      assertFalse(merged.apply(Paths.get("sub/deep/override.txt"), false));
      assertTrue(merged.apply(Paths.get("sub/unlisted.txt"), false));
    } finally {
      Files.deleteIfExists(deep.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(sub.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(ignoredBuild.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(deep);
      Files.deleteIfExists(sub);
      Files.deleteIfExists(ignoredBuild);
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testSaveAddsUnanchoredSarosIgnoreEvenIfRootAnchoredPresent() throws IOException {
    Path tempDir = Files.createTempDirectory("sarosignore-anchored");
    Path gitignore = tempDir.resolve(GitIgnoreMatcher.GITIGNORE_FILE_NAME);
    try {
      Files.writeString(gitignore, "/.sarosignore\n", java.nio.charset.StandardCharsets.UTF_8);
      ShareSelectionFilter.save(tempDir, ShareSelectionFilter.empty());
      assertEquals(
          "/.sarosignore\n.sarosignore\n",
          Files.readString(gitignore, java.nio.charset.StandardCharsets.UTF_8));
    } finally {
      Files.deleteIfExists(gitignore);
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testLoadSkipsMalformedLineAndHandlesSymlinkedRoot() throws IOException {
    Path tempDir = Files.createTempDirectory("sarosignore-malformed");
    Path linkDir = tempDir.resolveSibling(tempDir.getFileName() + "-link");
    boolean linkCreated = false;
    try {
      Files.writeString(
          tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME),
          "exclude:../escape.txt\nexclude:secret.txt\n",
          java.nio.charset.StandardCharsets.UTF_8);

      ShareSelectionFilter loaded = ShareSelectionFilter.load(tempDir);
      assertTrue(loaded.apply(Paths.get("secret.txt"), false));
      assertFalse(loaded.apply(Paths.get("keep.txt"), false));

      try {
        Files.createSymbolicLink(linkDir, tempDir);
        linkCreated = true;
      } catch (UnsupportedOperationException | IOException ignored) {
        // Symlinks may be unavailable on some filesystems
      }

      if (linkCreated) {
        ShareSelectionFilter viaLink = ShareSelectionFilter.load(linkDir);
        assertEquals(loaded, viaLink);
        assertTrue(viaLink.apply(Paths.get("secret.txt"), false));
      }
    } finally {
      if (linkCreated) {
        Files.deleteIfExists(linkDir);
      }
      Files.deleteIfExists(tempDir.resolve(ShareSelectionFilter.CONFIG_FILE_NAME));
      Files.deleteIfExists(tempDir);
    }
  }
}
