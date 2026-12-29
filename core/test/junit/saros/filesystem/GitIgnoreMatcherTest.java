package saros.filesystem;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import org.junit.Test;

public class GitIgnoreMatcherTest {

  @Test
  public void testReturnsFalseWhenNoGitIgnoreExists() throws IOException {
    Path tempDir = Files.createTempDirectory("gitignore-missing");
    try {
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build"), true));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build/out.class"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(null, Paths.get("a"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, null, false));
    } finally {
      Files.deleteIfExists(tempDir);
    }
  }

  @Test
  public void testStandardGitIgnoreRules() throws IOException {
    Path tempDir = Files.createTempDirectory("gitignore-rules");
    Path gitignore = tempDir.resolve(".gitignore");
    try {
      Files.write(
          gitignore,
          Arrays.asList(
              "# comment",
              "",
              "build/",
              "*.log",
              "!important.log",
              "/root-only.txt",
              "sub/only.tmp",
              "**/generated/"),
          StandardCharsets.UTF_8);

      // Directory-only rule + parent directory propagation
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build"), true));
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build/out.class"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("build.gradle.kts"), false));

      // Wildcard + negation
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("app.log"), false));
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("logs/app.log"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("important.log"), false));

      // Leading slash (anchored to root)
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("root-only.txt"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("nested/root-only.txt"), false));

      // Embedded slash (anchored to root)
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("sub/only.tmp"), false));
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("other/sub/only.tmp"), false));

      // Double-star directory pattern
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("generated"), true));
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("a/b/generated"), true));
      assertTrue(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("a/b/generated/Foo.java"), false));

      // Normal source files not ignored
      assertFalse(GitIgnoreMatcher.isIgnored(tempDir, Paths.get("src/Main.java"), false));
      assertFalse(
          GitIgnoreMatcher.isIgnored(
              tempDir, Paths.get("gradle/wrapper/gradle-wrapper.properties"), false));
    } finally {
      Files.deleteIfExists(gitignore);
      Files.deleteIfExists(tempDir);
    }
  }
}
