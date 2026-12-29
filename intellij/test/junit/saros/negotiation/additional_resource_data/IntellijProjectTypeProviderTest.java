package saros.negotiation.additional_resource_data;

import static org.junit.Assert.assertEquals;

import com.intellij.openapi.vfs.VirtualFile;
import org.easymock.EasyMock;
import org.junit.Test;

public class IntellijProjectTypeProviderTest {

  @Test
  public void testDetectFromGradleKtsBuildFile() {
    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(rootDir.findChild("build.gradle.kts"))
        .andStubReturn(EasyMock.createNiceMock(VirtualFile.class));
    EasyMock.replay(rootDir);

    assertEquals(ProjectType.GRADLE, IntellijProjectTypeProvider.detectFromBuildFiles(rootDir));
  }

  @Test
  public void testDetectFromMavenPomXml() {
    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.expect(rootDir.findChild("pom.xml"))
        .andStubReturn(EasyMock.createNiceMock(VirtualFile.class));
    EasyMock.replay(rootDir);

    assertEquals(ProjectType.MAVEN, IntellijProjectTypeProvider.detectFromBuildFiles(rootDir));
  }

  @Test
  public void testDetectGenericWhenNoBuildFile() {
    VirtualFile rootDir = EasyMock.createNiceMock(VirtualFile.class);
    EasyMock.replay(rootDir);

    assertEquals(ProjectType.GENERIC, IntellijProjectTypeProvider.detectFromBuildFiles(rootDir));
  }
}
