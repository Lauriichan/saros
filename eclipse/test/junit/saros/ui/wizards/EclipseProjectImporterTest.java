package saros.ui.wizards;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EclipseProjectImporterTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testFindMavenSubmoduleDirsFromPomAndChildDirs() throws Exception {
    File root = tempFolder.newFolder("parent-app");
    File modA = new File(root, "mod-a");
    File modB = new File(root, "mod-b");
    File notAModule = new File(root, "docs");
    assertTrue(modA.mkdirs());
    assertTrue(modB.mkdirs());
    assertTrue(notAModule.mkdirs());

    Files.write(
        new File(root, "pom.xml").toPath(),
        "<project><modules><module>mod-a</module></modules></project>"
            .getBytes(StandardCharsets.UTF_8));
    Files.write(
        new File(modA, "pom.xml").toPath(), "<project/>".getBytes(StandardCharsets.UTF_8));
    Files.write(
        new File(modB, "pom.xml").toPath(), "<project/>".getBytes(StandardCharsets.UTF_8));

    List<File> modules = EclipseProjectImporter.findMavenSubmoduleDirs(root);
    assertEquals(2, modules.size());
    assertEquals(modA.getCanonicalFile(), modules.get(0));
    assertEquals(modB.getCanonicalFile(), modules.get(1));
  }
}
