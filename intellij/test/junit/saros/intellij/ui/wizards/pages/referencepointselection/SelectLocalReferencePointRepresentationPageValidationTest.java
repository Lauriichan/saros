package saros.intellij.ui.wizards.pages.referencepointselection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import saros.intellij.ui.wizards.pages.referencepointselection.SelectLocalReferencePointRepresentationPage.RowMode;
import saros.intellij.ui.wizards.pages.referencepointselection.SelectLocalReferencePointRepresentationPage.ValidationResult;

public class SelectLocalReferencePointRepresentationPageValidationTest {

  private Path tempDir;

  @Before
  public void setUp() throws IOException {
    tempDir = Files.createTempDirectory("saros-rep-page-validation");
  }

  @After
  public void tearDown() throws IOException {
    if (tempDir != null && Files.exists(tempDir)) {
      Files.walkFileTree(
          tempDir,
          new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                throws IOException {
              Files.deleteIfExists(file);
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc)
                throws IOException {
              Files.deleteIfExists(dir);
              return FileVisitResult.CONTINUE;
            }
          });
    }
  }

  @Test
  public void testCommonInvalidInputs() {
    ValidationResult noProject =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", tempDir.toString(), false, Collections.emptySet());
    assertFalse(noProject.valid);
    assertNotNull(noProject.errorMessage);

    ValidationResult blankPath =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", "   ", true, Collections.emptySet());
    assertFalse(blankPath.valid);
    assertTrue(blankPath.errorMessage.contains("demo"));
  }

  @Test
  public void testCreateNewCases() throws IOException {
    // Existing parent without child -> valid, createFullTargetDirectly == false.
    ValidationResult existingParent =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", tempDir.toString(), true, Collections.emptySet());
    assertTrue(existingParent.valid);
    assertFalse(existingParent.createFullTargetDirectly);
    assertEquals(tempDir.resolve("demo").toAbsolutePath().normalize(), existingParent.resolvedTargetDir);

    // Non-existent full target path -> valid, createFullTargetDirectly == true.
    Path fullNewPath = tempDir.resolve("nested/new-proj");
    ValidationResult fullPathRes =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", fullNewPath.toString(), true, Collections.emptySet());
    assertTrue(fullPathRes.valid);
    assertTrue(fullPathRes.createFullTargetDirectly);
    assertEquals(fullNewPath.toAbsolutePath().normalize(), fullPathRes.resolvedTargetDir);

    // Existing <parent>/<name> -> invalid with "Use existing" hint.
    Files.createDirectories(tempDir.resolve("demo"));
    ValidationResult alreadyExists =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", tempDir.toString(), true, Collections.emptySet());
    assertFalse(alreadyExists.valid);
    assertTrue(alreadyExists.errorMessage.contains("Use existing"));

    // Existing regular file -> invalid.
    Path file = tempDir.resolve("file.txt");
    Files.writeString(file, "hello");
    ValidationResult regularFile =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", file.toString(), true, Collections.emptySet());
    assertFalse(regularFile.valid);

    // Non-existent path with regular file ancestor -> invalid.
    Path underFile = file.resolve("sub");
    ValidationResult fileAncestor =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.CREATE_NEW, "demo", underFile.toString(), true, Collections.emptySet());
    assertFalse(fileAncestor.valid);
  }

  @Test
  public void testUseExistingAndOverlapCases() throws IOException {
    Path existingDir = Files.createDirectories(tempDir.resolve("existing"));
    Path childDir = Files.createDirectories(existingDir.resolve("child"));
    Path sharedParent = tempDir.toAbsolutePath().normalize();

    // Valid existing dir with no overlap.
    ValidationResult ok =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.USE_EXISTING, "existing", existingDir.toString(), true, Collections.emptySet());
    assertTrue(ok.valid);
    assertEquals(existingDir.toAbsolutePath().normalize(), ok.resolvedTargetDir);

    // Missing dir -> invalid.
    ValidationResult missing =
        SelectLocalReferencePointRepresentationPage.validateRowInput(
            RowMode.USE_EXISTING,
            "missing",
            tempDir.resolve("does-not-exist").toString(),
            true,
            Collections.emptySet());
    assertFalse(missing.valid);

    // Equal overlap -> invalid.
    Set<Path> sharedEqual = Collections.singleton(existingDir);
    assertFalse(
        SelectLocalReferencePointRepresentationPage.validateRowInput(
                RowMode.USE_EXISTING, "existing", existingDir.toString(), true, sharedEqual)
            .valid);

    // Child overlap (existingDir is parent of shared childDir) -> invalid.
    Set<Path> sharedChild = Collections.singleton(childDir);
    assertFalse(
        SelectLocalReferencePointRepresentationPage.validateRowInput(
                RowMode.USE_EXISTING, "existing", existingDir.toString(), true, sharedChild)
            .valid);

    // Parent overlap (existingDir is inside sharedParent) -> invalid.
    Set<Path> sharedParentSet = Collections.singleton(sharedParent);
    assertFalse(
        SelectLocalReferencePointRepresentationPage.validateRowInput(
                RowMode.USE_EXISTING, "existing", existingDir.toString(), true, sharedParentSet)
            .valid);

    // CREATE_NEW overlapping an already shared project -> invalid.
    assertFalse(
        SelectLocalReferencePointRepresentationPage.validateRowInput(
                RowMode.CREATE_NEW, "existing", tempDir.toString(), true, sharedParentSet)
            .valid);
  }

  @Test
  public void testRepeatedCreateNewValidationDoesNotCreateDirectoryOnDisk() {
    Path fullNewPath = tempDir.resolve("deferred/nested-project");
    for (int i = 0; i < 3; i++) {
      ValidationResult childResult =
          SelectLocalReferencePointRepresentationPage.validateRowInput(
              RowMode.CREATE_NEW, "demo", tempDir.toString(), true, Collections.emptySet());
      assertTrue(childResult.valid);
      assertFalse(Files.exists(tempDir.resolve("demo")));

      ValidationResult fullResult =
          SelectLocalReferencePointRepresentationPage.validateRowInput(
              RowMode.CREATE_NEW, "demo", fullNewPath.toString(), true, Collections.emptySet());
      assertTrue(fullResult.valid);
      assertTrue(fullResult.createFullTargetDirectly);
      assertFalse(Files.exists(fullNewPath));
      assertFalse(Files.exists(fullNewPath.getParent()));
    }
  }
}
