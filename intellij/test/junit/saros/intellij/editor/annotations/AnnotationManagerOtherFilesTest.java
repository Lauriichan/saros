package saros.intellij.editor.annotations;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Field;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.filesystem.IFile;
import saros.session.User;

public class AnnotationManagerOtherFilesTest {

  @SuppressWarnings("unchecked")
  @Test
  public void testRemoveSelectionAnnotationsForOtherFilesKeepsActiveFileAndContributions()
      throws Exception {
    AnnotationManager manager = new AnnotationManager();
    User alice = EasyMock.createNiceMock(User.class);
    User bob = EasyMock.createNiceMock(User.class);
    IFile fileA = EasyMock.createNiceMock(IFile.class);
    IFile fileB = EasyMock.createNiceMock(IFile.class);
    EasyMock.replay(alice, bob, fileA, fileB);

    manager.addSelectionAnnotation(alice, fileA, 0, 5, null, false);
    manager.addSelectionAnnotation(bob, fileA, 2, 4, null, false);
    manager.addContributionAnnotation(alice, fileA, 0, 3, null);

    Field selField = AnnotationManager.class.getDeclaredField("selectionAnnotationStore");
    selField.setAccessible(true);
    AnnotationStore<SelectionAnnotation> selStore =
        (AnnotationStore<SelectionAnnotation>) selField.get(manager);

    Field contribField = AnnotationManager.class.getDeclaredField("contributionAnnotationQueue");
    contribField.setAccessible(true);
    AnnotationQueue<ContributionAnnotation> contribQueue =
        (AnnotationQueue<ContributionAnnotation>) contribField.get(manager);

    // Alice switches to fileB -> Alice's selection removed from fileA, Bob's & contribution kept
    manager.removeSelectionAnnotationsForOtherFiles(alice, fileB);
    assertEquals(1, selStore.getAnnotations(fileA).size());
    assertEquals(bob, selStore.getAnnotations(fileA).get(0).getUser());
    assertEquals(1, contribQueue.getAnnotations(fileA).size());

    // Removing with null clears Alice's selection everywhere
    manager.addSelectionAnnotation(alice, fileB, 1, 2, null, false);
    assertEquals(1, selStore.getAnnotations(fileB).size());
    manager.removeSelectionAnnotationsForOtherFiles(alice, null);
    assertEquals(0, selStore.getAnnotations(fileB).size());
    assertEquals(1, selStore.getAnnotations(fileA).size());
  }
}
