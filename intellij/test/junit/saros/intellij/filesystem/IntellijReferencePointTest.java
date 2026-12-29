package saros.intellij.filesystem;

import static org.junit.Assert.assertSame;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.Paths;
import org.easymock.EasyMock;
import org.junit.Test;

public class IntellijReferencePointTest {

  @Test
  public void testFindVirtualFileUsesPortableForwardSlashPath() {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isInitialized()).andStubReturn(true);
    EasyMock.replay(project);

    VirtualFile rootDir = EasyMock.createMock(VirtualFile.class);
    VirtualFile nestedFile = EasyMock.createNiceMock(VirtualFile.class);
    VirtualFile deepFile = EasyMock.createNiceMock(VirtualFile.class);

    EasyMock.expect(rootDir.exists()).andStubReturn(true);
    EasyMock.expect(rootDir.isDirectory()).andStubReturn(true);
    EasyMock.expect(rootDir.findFileByRelativePath("src/Main.java")).andReturn(nestedFile);
    EasyMock.expect(rootDir.findFileByRelativePath("gradle/wrapper/gradle-wrapper.properties"))
        .andReturn(deepFile);
    EasyMock.replay(rootDir, nestedFile, deepFile);

    IntellijReferencePoint referencePoint = new IntellijReferencePoint(project, rootDir);

    assertSame(nestedFile, referencePoint.findVirtualFile(Paths.get("src", "Main.java")));
    assertSame(
        deepFile,
        referencePoint.findVirtualFile(
            Paths.get("gradle", "wrapper", "gradle-wrapper.properties")));

    EasyMock.verify(rootDir);
  }
}
