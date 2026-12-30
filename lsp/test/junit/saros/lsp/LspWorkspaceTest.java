package saros.lsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import saros.filesystem.FileSystem;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IResource;
import saros.lsp.filesystem.LspFile;
import saros.lsp.filesystem.LspReferencePoint;
import saros.lsp.filesystem.LspWorkspace;
import saros.lsp.filesystem.ShareTreeBuilder;
import saros.lsp.protocol.SarosProtocol.ShareTreeNode;

public class LspWorkspaceTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void testFileAndFolderOperationsAndIgnoreRules() throws Exception {
    Path root = tempFolder.newFolder("project").toPath();
    Files.writeString(root.resolve(".gitignore"), "build/\n*.log\n", StandardCharsets.UTF_8);
    Files.createDirectories(root.resolve("build"));
    Files.writeString(root.resolve("build/out.jar"), "jar", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("app.log"), "log", StandardCharsets.UTF_8);
    Files.writeString(root.resolve("main.java"), "class Main {}", StandardCharsets.UTF_8);

    LspWorkspace workspace = new LspWorkspace();
    LspReferencePoint rp = workspace.registerReferencePoint("project", root);

    assertFalse(rp.isIgnored());
    assertTrue(rp.getFolder("build").isIgnored());
    assertTrue(rp.getFile("build/out.jar").isIgnored());
    assertTrue(rp.getFile("app.log").isIgnored());
    assertFalse(rp.getFile("main.java").isIgnored());
    assertTrue(rp.getFile(".sarosignore").isIgnored());

    // Create and delete folder/file via IFolder/IFile
    IFolder src = rp.getFolder("src");
    src.create();
    assertTrue(src.exists());

    IFile hello = rp.getFile("src/Hello.java");
    hello.create(new ByteArrayInputStream("class Hello {}".getBytes(StandardCharsets.UTF_8)));
    assertTrue(hello.exists());
    assertEquals(14, hello.getSize());

    LspFile found = workspace.findFile(root.resolve("src/Hello.java"));
    assertNotNull(found);
    assertEquals(hello, found);

    // Save .sarosignore filter excluding src/Hello.java
    ShareTreeBuilder.saveExcludedPaths(rp, root, List.of("src/Hello.java"));
    assertTrue(hello.isIgnored());

    ShareTreeNode tree = ShareTreeBuilder.buildTree(root);
    assertNotNull(tree);
    assertNotNull(tree.children);

    ShareTreeNode srcNode =
        tree.children.stream().filter(n -> "src".equals(n.name)).findFirst().orElse(null);
    assertNotNull(srcNode);
    assertTrue(srcNode.isDirectory);
    assertNotNull(srcNode.children);
    assertEquals(1, srcNode.children.size());
    assertTrue(srcNode.children.get(0).excluded);

    hello.delete();
    assertFalse(hello.exists());
    src.delete();
    assertFalse(src.exists());
  }

  @Test
  public void testReferencePointAndNestedResourcesNeverThrowNpe() throws Exception {
    Path missingDir = tempFolder.getRoot().toPath().resolve("not-yet-created");
    LspWorkspace workspace = new LspWorkspace();
    LspReferencePoint missingRp = workspace.registerReferencePoint(null, missingDir);

    assertFalse(missingRp.exists());
    assertEquals("not-yet-created", missingRp.getName());
    assertNull(missingRp.getParent());
    assertSame(missingRp, missingRp.getReferencePoint());
    assertEquals("", missingRp.getReferencePointRelativePath().toString());
    assertFalse(missingRp.isIgnored());
    assertTrue(missingRp.toString().contains("not-yet-created"));
    assertEquals(missingRp, new LspReferencePoint("not-yet-created", missingDir));
    assertEquals(missingRp.hashCode(), new LspReferencePoint("not-yet-created", missingDir).hashCode());

    Path root = tempFolder.newFolder("nested-project").toPath();
    LspReferencePoint rp = workspace.registerReferencePoint("nested-project", root);
    assertTrue(rp.exists());
    assertTrue(rp.toString().contains("nested-project"));

    // Mirrors AbstractIncomingResourceNegotiation passing trailing slash to getFolder()
    IFolder deepFolder = rp.getFolder("a/b/c/");
    assertEquals("c", deepFolder.getName());
    assertSame(rp, deepFolder.getReferencePoint());
    assertTrue(deepFolder.toString().contains("nested-project"));
    assertTrue(deepFolder.toString().contains("a/b/c"));

    // Parent chain walks cleanly back to LspReferencePoint and then null
    assertEquals("b", deepFolder.getParent().getName());
    assertEquals("a", deepFolder.getParent().getParent().getName());
    assertSame(rp, deepFolder.getParent().getParent().getParent());
    assertNull(deepFolder.getParent().getParent().getParent().getParent());

    FileSystem.createFolder(deepFolder);
    assertTrue(deepFolder.exists());

    IFile deepFile = deepFolder.getFile("Test.java");
    deepFile.create(new ByteArrayInputStream("class Test {}".getBytes(StandardCharsets.UTF_8)));
    assertTrue(deepFile.exists());
    assertSame(rp, deepFile.getReferencePoint());
    assertTrue(deepFile.toString().contains("nested-project"));
    assertTrue(deepFile.toString().contains("a/b/c/Test.java"));
    assertEquals(deepFile, rp.getFile("a/b/c/Test.java"));
    assertEquals(deepFile.hashCode(), rp.getFile("a/b/c/Test.java").hashCode());

    List<IResource> rootMembers = rp.members();
    assertEquals(1, rootMembers.size());
    assertEquals("a", rootMembers.get(0).getName());

    List<IResource> leafMembers = deepFolder.members();
    assertEquals(1, leafMembers.size());
    assertEquals("Test.java", leafMembers.get(0).getName());
  }

  @Test(expected = IllegalArgumentException.class)
  public void testContainerRejectsDotRelativePath() throws Exception {
    Path root = tempFolder.newFolder("dot-test").toPath();
    LspReferencePoint rp = new LspReferencePoint("dot-test", root);
    rp.getFolder(".");
  }
}
