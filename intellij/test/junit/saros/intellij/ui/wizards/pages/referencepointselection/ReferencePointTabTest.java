package saros.intellij.ui.wizards.pages.referencepointselection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ReferencePointTabTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testFindExistingDirectoryPathMatchesChildOrBaseDir() throws Exception {
    Path base = tempFolder.newFolder("workspace").toPath();
    Path child = Files.createDirectory(base.resolve("gameaccesswidener"));

    assertEquals(
        child.toString(),
        ReferencePointTab.findExistingDirectoryPath(base.toString(), "gameaccesswidener"));
    assertEquals(
        base.toString(),
        ReferencePointTab.findExistingDirectoryPath(base.toString(), "workspace"));
    assertNull(ReferencePointTab.findExistingDirectoryPath(base.toString(), "nonexistent"));
    assertNull(ReferencePointTab.findExistingDirectoryPath(null, "gameaccesswidener"));
  }

  @Test
  public void testIsValidDirectoryAcceptsExternalExistingDirectory() throws Exception {
    Path externalDir = tempFolder.newFolder("IdeaProjects").toPath();
    Path missing = externalDir.resolve("does-not-exist");

    assertTrue(ReferencePointTab.isValidDirectory(externalDir.toFile()));
    assertFalse(ReferencePointTab.isValidDirectory(missing.toFile()));
    assertFalse(ReferencePointTab.isValidDirectory(null));
  }
}
