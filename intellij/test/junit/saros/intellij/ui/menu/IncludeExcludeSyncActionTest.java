package saros.intellij.ui.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileListener;
import com.intellij.openapi.vfs.VirtualFileSystem;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.filesystem.IResource;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.intellij.ui.menu.IncludeInSarosSyncAction.SharedTarget;
import saros.session.ISarosSession;

public class IncludeExcludeSyncActionTest {

  private static VirtualFileSystem createStubFileSystem() {
    return new VirtualFileSystem() {
      @Override
      public String getProtocol() {
        return "file";
      }

      @Override
      public VirtualFile findFileByPath(String path) {
        return null;
      }

      @Override
      public void refresh(boolean asynchronous) {}

      @Override
      public VirtualFile refreshAndFindFileByPath(String path) {
        return null;
      }

      @Override
      public void addVirtualFileListener(VirtualFileListener listener) {}

      @Override
      public void removeVirtualFileListener(VirtualFileListener listener) {}

      @Override
      protected void deleteFile(Object requestor, VirtualFile vFile) throws IOException {}

      @Override
      protected void moveFile(Object requestor, VirtualFile vFile, VirtualFile newParent)
          throws IOException {}

      @Override
      protected void renameFile(Object requestor, VirtualFile vFile, String newName)
          throws IOException {}

      @Override
      protected VirtualFile createChildFile(Object requestor, VirtualFile vDir, String fileName)
          throws IOException {
        return null;
      }

      @Override
      protected VirtualFile createChildDirectory(
          Object requestor, VirtualFile vDir, String dirName) throws IOException {
        return null;
      }

      @Override
      protected VirtualFile copyFile(
          Object requestor, VirtualFile virtualFile, VirtualFile newParent, String copyName)
          throws IOException {
        return null;
      }

      @Override
      public boolean isReadOnly() {
        return false;
      }
    };
  }

  private static VirtualFile mockDir(String path, VirtualFile parent, VirtualFileSystem fs) {
    String name = Paths.get(path).getFileName().toString();
    VirtualFile dir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(dir.exists()).andStubReturn(true);
    EasyMock.expect(dir.isValid()).andStubReturn(true);
    EasyMock.expect(dir.isDirectory()).andStubReturn(true);
    EasyMock.expect(dir.getPath()).andStubReturn(path);
    EasyMock.expect(dir.getName()).andStubReturn(name);
    EasyMock.expect(dir.getNameSequence()).andStubReturn(name);
    EasyMock.expect(dir.getParent()).andStubReturn(parent);
    EasyMock.expect(dir.getFileSystem()).andStubReturn(fs);
    EasyMock.replay(dir);
    return dir;
  }

  private static VirtualFile mockFile(
      String path, VirtualFile parent, String name, VirtualFileSystem fs) {
    VirtualFile file = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(file.exists()).andStubReturn(true);
    EasyMock.expect(file.isValid()).andStubReturn(true);
    EasyMock.expect(file.isDirectory()).andStubReturn(false);
    EasyMock.expect(file.getPath()).andStubReturn(path);
    EasyMock.expect(file.getParent()).andStubReturn(parent);
    EasyMock.expect(file.getName()).andStubReturn(name);
    EasyMock.expect(file.getNameSequence()).andStubReturn(name);
    EasyMock.expect(file.getFileSystem()).andStubReturn(fs);
    EasyMock.replay(file);
    return file;
  }

  private static IResource mockResource(boolean ignored) {
    IResource resource = EasyMock.createNiceMock(IResource.class);
    EasyMock.expect(resource.isIgnored()).andStubReturn(ignored);
    EasyMock.replay(resource);
    return resource;
  }

  @Test
  public void testResolveSharedTargetStrictDescendantAndOutside() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFileSystem fs = createStubFileSystem();

    VirtualFile root = mockDir("/workspace/shared", null, fs);
    VirtualFile src = mockDir("/workspace/shared/src", root, fs);
    VirtualFile appFile = mockFile("/workspace/shared/src/App.java", src, "App.java", fs);
    VirtualFile otherRoot = mockDir("/workspace/other", null, fs);
    VirtualFile otherFile = mockFile("/workspace/other/Main.java", otherRoot, "Main.java", fs);

    IntellijReferencePoint refPoint = new IntellijReferencePoint(project, root);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getReferencePoints()).andStubReturn(Collections.singleton(refPoint));
    EasyMock.replay(session);

    // Project root itself is excluded.
    assertNull(IncludeInSarosSyncAction.resolveSharedTarget(session, root));
    // Files in unshared projects are excluded.
    assertNull(IncludeInSarosSyncAction.resolveSharedTarget(session, otherFile));

    // Descendant file resolves even without pre-populated converter mappings.
    SharedTarget target = IncludeInSarosSyncAction.resolveSharedTarget(session, appFile);
    assertNotNull(target);
    assertEquals(Paths.get("src/App.java"), target.relativePath);
    assertEquals(Paths.get("/workspace/shared"), target.rootPath);
  }

  @Test
  public void testApplyPresentationVisibilityAndEnabledMatrix() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFileSystem fs = createStubFileSystem();

    VirtualFile root = mockDir("/workspace/shared", null, fs);
    VirtualFile file = mockFile("/workspace/shared/notes.txt", root, "notes.txt", fs);
    IntellijReferencePoint refPoint = new IntellijReferencePoint(project, root);
    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.hasWriteAccess()).andStubReturn(true);
    EasyMock.replay(session);

    Path rootPath = Paths.get("/workspace/shared");

    // Outside shared root (null target): both hidden & disabled.
    Presentation includeOut = new Presentation();
    Presentation excludeOut = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeOut, null, true);
    IncludeInSarosSyncAction.applyPresentation(excludeOut, null, false);
    assertFalse(includeOut.isVisible());
    assertFalse(includeOut.isEnabled());
    assertFalse(excludeOut.isVisible());
    assertFalse(excludeOut.isEnabled());

    // .sarosignore config file: both hidden & disabled.
    SharedTarget ignoreTarget =
        new SharedTarget(session, refPoint, file, mockResource(true), rootPath, Paths.get(".sarosignore"));
    Presentation includeCfg = new Presentation();
    Presentation excludeCfg = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeCfg, ignoreTarget, true);
    IncludeInSarosSyncAction.applyPresentation(excludeCfg, ignoreTarget, false);
    assertFalse(includeCfg.isVisible());
    assertFalse(excludeCfg.isVisible());

    // Non-shared / ignored file inside shared root: both visible, Add enabled, Remove disabled.
    SharedTarget ignoredTarget =
        new SharedTarget(session, refPoint, file, mockResource(true), rootPath, Paths.get("notes.txt"));
    Presentation includeIgnored = new Presentation();
    Presentation excludeIgnored = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeIgnored, ignoredTarget, true);
    IncludeInSarosSyncAction.applyPresentation(excludeIgnored, ignoredTarget, false);
    assertTrue(includeIgnored.isVisible());
    assertTrue(includeIgnored.isEnabled());
    assertTrue(excludeIgnored.isVisible());
    assertFalse(excludeIgnored.isEnabled());

    // Shared file inside shared root: both visible, Add disabled, Remove enabled.
    SharedTarget sharedTarget =
        new SharedTarget(session, refPoint, file, mockResource(false), rootPath, Paths.get("notes.txt"));
    Presentation includeShared = new Presentation();
    Presentation excludeShared = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeShared, sharedTarget, true);
    IncludeInSarosSyncAction.applyPresentation(excludeShared, sharedTarget, false);
    assertTrue(includeShared.isVisible());
    assertFalse(includeShared.isEnabled());
    assertTrue(excludeShared.isVisible());
    assertTrue(excludeShared.isEnabled());
  }

  @Test
  public void testApplyPresentationDisabledWhenReadOnly() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFileSystem fs = createStubFileSystem();

    VirtualFile root = mockDir("/workspace/shared", null, fs);
    VirtualFile file = mockFile("/workspace/shared/notes.txt", root, "notes.txt", fs);
    IntellijReferencePoint refPoint = new IntellijReferencePoint(project, root);
    ISarosSession readOnlySession = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(readOnlySession.hasWriteAccess()).andStubReturn(false);
    EasyMock.replay(readOnlySession);

    Path rootPath = Paths.get("/workspace/shared");

    SharedTarget ignoredTarget =
        new SharedTarget(
            readOnlySession, refPoint, file, mockResource(true), rootPath, Paths.get("notes.txt"));
    Presentation includeIgnored = new Presentation();
    Presentation excludeIgnored = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeIgnored, ignoredTarget, true);
    IncludeInSarosSyncAction.applyPresentation(excludeIgnored, ignoredTarget, false);
    assertTrue(includeIgnored.isVisible());
    assertFalse(includeIgnored.isEnabled());
    assertTrue(excludeIgnored.isVisible());
    assertFalse(excludeIgnored.isEnabled());

    SharedTarget sharedTarget =
        new SharedTarget(
            readOnlySession, refPoint, file, mockResource(false), rootPath, Paths.get("notes.txt"));
    Presentation includeShared = new Presentation();
    Presentation excludeShared = new Presentation();
    IncludeInSarosSyncAction.applyPresentation(includeShared, sharedTarget, true);
    IncludeInSarosSyncAction.applyPresentation(excludeShared, sharedTarget, false);
    assertTrue(includeShared.isVisible());
    assertFalse(includeShared.isEnabled());
    assertTrue(excludeShared.isVisible());
    assertFalse(excludeShared.isEnabled());
  }
}
