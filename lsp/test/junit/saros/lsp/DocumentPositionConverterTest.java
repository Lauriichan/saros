package saros.lsp;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import saros.lsp.editor.DocumentPositionConverter;
import saros.lsp.protocol.SarosProtocol.Position;

public class DocumentPositionConverterTest {

  @Test
  public void testLfConversionAndReplacement() {
    String text = "hello\nworld\n!";
    assertEquals(0, DocumentPositionConverter.toOffset(text, new Position(0, 0)));
    assertEquals(6, DocumentPositionConverter.toOffset(text, new Position(1, 0)));
    assertEquals(11, DocumentPositionConverter.toOffset(text, new Position(1, 5)));
    assertEquals(12, DocumentPositionConverter.toOffset(text, new Position(2, 0)));

    Position pos = DocumentPositionConverter.toPosition(text, 8);
    assertEquals(1, pos.line);
    assertEquals(2, pos.character);

    String updated = DocumentPositionConverter.applyReplacement(text, 6, 5, "saros");
    assertEquals("hello\nsaros\n!", updated);
  }

  @Test
  public void testCrlfConversionAndNormalization() {
    String crlf = "line1\r\nline2\r\nend";
    assertEquals(7, DocumentPositionConverter.toOffset(crlf, new Position(1, 0)));
    assertEquals(14, DocumentPositionConverter.toOffset(crlf, new Position(2, 0)));

    Position pos = DocumentPositionConverter.toPosition(crlf, 10);
    assertEquals(1, pos.line);
    assertEquals(3, pos.character);

    assertEquals("line1\nline2\nend", DocumentPositionConverter.normalizeToLf(crlf));
  }
}
