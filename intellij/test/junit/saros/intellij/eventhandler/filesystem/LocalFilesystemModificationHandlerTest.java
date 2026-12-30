package saros.intellij.eventhandler.filesystem;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import java.nio.charset.StandardCharsets;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.filesystem.IFile;

public class LocalFilesystemModificationHandlerTest {

  @Test
  public void testNormalizeTextFileContentConvertsCrAndCrlfToLf() {
    byte[] raw = "line1\r\nline2\rline3\nline4".getBytes(StandardCharsets.UTF_8);
    byte[] normalized =
        LocalFilesystemModificationHandler.normalizeTextFileContent(raw, StandardCharsets.UTF_8);

    assertEquals("line1\nline2\nline3\nline4", new String(normalized, StandardCharsets.UTF_8));
  }

  @Test
  public void testNormalizeTextFileContentReturnsSameArrayWhenAlreadyLf() {
    byte[] raw = "public class Test {\n}\n".getBytes(StandardCharsets.UTF_8);
    byte[] normalized =
        LocalFilesystemModificationHandler.normalizeTextFileContent(raw, StandardCharsets.UTF_8);

    assertSame(raw, normalized);
    assertArrayEquals(raw, normalized);
  }

  @Test
  public void testIsFileCreationInProgressDefaultsFalse() {
    IFile file = EasyMock.createNiceMock(IFile.class);
    EasyMock.replay(file);

    assertFalse(LocalFilesystemModificationHandler.isFileCreationInProgress(file));
  }
}
