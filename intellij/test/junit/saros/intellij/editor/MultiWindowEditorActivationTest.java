package saros.intellij.editor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.LogicalPosition;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.activities.EditorActivity;
import saros.activities.IActivity;
import saros.activities.TextSelectionActivity;
import saros.activities.ViewportActivity;
import saros.editor.text.LineRange;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.net.xmpp.JID;
import saros.observables.FileReplacementInProgressObservable;
import saros.session.ISarosSession;
import saros.session.User;

public class MultiWindowEditorActivationTest {

  private static IFile mockSharedFile(IReferencePoint refPoint, String relativePath) {
    IFile file = EasyMock.createNiceMock(IFile.class);
    EasyMock.expect(file.getType()).andStubReturn(IResource.Type.FILE);
    EasyMock.expect(file.getReferencePoint()).andStubReturn(refPoint);
    EasyMock.expect(file.getReferencePointRelativePath())
        .andStubReturn(Paths.get(relativePath));
    EasyMock.replay(file);
    return file;
  }

  private static Editor mockEditorForZeroOffset() {
    Editor editor = EasyMock.createNiceMock(Editor.class);
    EasyMock.expect(editor.offsetToLogicalPosition(0)).andStubReturn(new LogicalPosition(0, 0));
    EasyMock.expect(editor.logicalPositionToOffset(EasyMock.anyObject(LogicalPosition.class)))
        .andStubReturn(0);
    EasyMock.replay(editor);
    return editor;
  }

  @Test
  public void testEnsureLocallyActivatedDeduplicatesSwitchesClearsAndResetsOnClose() {
    User localUser = new User(new JID("alice@example.org/intellij"), true, true, null);
    IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.replay(refPoint);

    IFile fileA = mockSharedFile(refPoint, "src/A.java");
    IFile fileB = mockSharedFile(refPoint, "src/B.java");

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andStubReturn(localUser);
    EasyMock.expect(session.isShared(fileA)).andStubReturn(true);
    EasyMock.expect(session.isShared(fileB)).andStubReturn(true);
    EasyMock.replay(session);

    EditorManager editorManager =
        new EditorManager(session, new FileReplacementInProgressObservable(), true);
    List<IActivity> activities = new ArrayList<>();
    editorManager.addActivityListener(activities::add);

    // First activation of fileA emits ACTIVATED(fileA); repeat is deduplicated.
    editorManager.ensureLocallyActivated(fileA);
    editorManager.ensureLocallyActivated(fileA);
    assertEquals(1, activities.size());
    assertActivated((EditorActivity) activities.get(0), fileA);

    // Focus switch to fileB emits ACTIVATED(fileB).
    editorManager.ensureLocallyActivated(fileB);
    assertEquals(2, activities.size());
    assertActivated((EditorActivity) activities.get(1), fileB);

    // Focus on non-shared file (null) emits ACTIVATED(null); repeat is deduplicated.
    editorManager.ensureLocallyActivated(null);
    editorManager.ensureLocallyActivated(null);
    assertEquals(3, activities.size());
    assertNull(((EditorActivity) activities.get(2)).getResource());
    assertEquals(EditorActivity.Type.ACTIVATED, ((EditorActivity) activities.get(2)).getType());

    // Closing fileB after activating fileB resets tracking so re-activating fileB emits again.
    editorManager.ensureLocallyActivated(fileB);
    assertEquals(4, activities.size());
    assertActivated((EditorActivity) activities.get(3), fileB);

    editorManager.generateEditorClosed(fileB);
    assertEquals(5, activities.size());
    assertEquals(EditorActivity.Type.CLOSED, ((EditorActivity) activities.get(4)).getType());

    editorManager.ensureLocallyActivated(fileB);
    assertEquals(6, activities.size());
    assertActivated((EditorActivity) activities.get(5), fileB);
  }

  @Test
  public void testGenerateSelectionActivatesFileBeforeSelectionWithoutDuplicates() {
    User localUser = new User(new JID("alice@example.org/intellij"), true, true, null);
    IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.replay(refPoint);

    IFile fileA = mockSharedFile(refPoint, "src/A.java");
    IFile fileB = mockSharedFile(refPoint, "src/B.java");
    Editor editor = mockEditorForZeroOffset();

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andStubReturn(localUser);
    EasyMock.expect(session.isShared(fileA)).andStubReturn(true);
    EasyMock.expect(session.isShared(fileB)).andStubReturn(true);
    EasyMock.replay(session);

    EditorManager editorManager =
        new EditorManager(session, new FileReplacementInProgressObservable(), true);
    List<IActivity> activities = new ArrayList<>();
    editorManager.addActivityListener(activities::add);

    editorManager.ensureLocallyActivated(fileA);
    assertEquals(1, activities.size());
    assertActivated((EditorActivity) activities.get(0), fileA);

    // Selection in fileB while fileA was last active must emit ACTIVATED(fileB) BEFORE selection.
    editorManager.generateSelection(fileB, editor, 0, 0);
    assertEquals(3, activities.size());
    assertTrue(activities.get(1) instanceof EditorActivity);
    assertActivated((EditorActivity) activities.get(1), fileB);
    assertTrue(activities.get(2) instanceof TextSelectionActivity);
    assertEquals(fileB, ((TextSelectionActivity) activities.get(2)).getResource());

    // Subsequent selection in fileB must NOT re-emit ACTIVATED(fileB).
    editorManager.generateSelection(fileB, editor, 0, 0);
    assertEquals(4, activities.size());
    assertTrue(activities.get(3) instanceof TextSelectionActivity);
    assertEquals(fileB, ((TextSelectionActivity) activities.get(3)).getResource());
  }

  @Test
  public void testGenerateViewportDoesNotActivateBackgroundFile() {
    User localUser = new User(new JID("alice@example.org/intellij"), true, true, null);
    IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.replay(refPoint);

    IFile fileA = mockSharedFile(refPoint, "src/A.java");
    IFile fileB = mockSharedFile(refPoint, "src/B.java");

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andStubReturn(localUser);
    EasyMock.expect(session.isShared(fileA)).andStubReturn(true);
    EasyMock.expect(session.isShared(fileB)).andStubReturn(true);
    EasyMock.replay(session);

    EditorManager editorManager =
        new EditorManager(session, new FileReplacementInProgressObservable(), true);
    List<IActivity> activities = new ArrayList<>();
    editorManager.addActivityListener(activities::add);

    editorManager.ensureLocallyActivated(fileA);
    assertEquals(1, activities.size());
    assertActivated((EditorActivity) activities.get(0), fileA);

    // Background viewport scroll in fileB must NOT emit EditorActivity(ACTIVATED, fileB).
    editorManager.generateViewport(fileB, new LineRange(0, 10));
    assertEquals(2, activities.size());
    assertTrue(activities.get(1) instanceof ViewportActivity);
    assertEquals(fileB, ((ViewportActivity) activities.get(1)).getResource());
  }

  private static void assertActivated(EditorActivity activity, IFile expectedFile) {
    assertEquals(EditorActivity.Type.ACTIVATED, activity.getType());
    assertEquals(expectedFile, activity.getResource());
  }
}
