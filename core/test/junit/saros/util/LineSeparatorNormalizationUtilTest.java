package saros.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class LineSeparatorNormalizationUtilTest {

  @Test
  public void testNormalizeAlreadyUnixReturnsSameInstance() {
    String text = "line1\nline2\n";
    assertSame(text, LineSeparatorNormalizationUtil.normalize(text, "\n"));
  }

  @Test
  public void testNormalizeEmptyText() {
    assertEquals("", LineSeparatorNormalizationUtil.normalize("", "\r\n"));
  }

  @Test
  public void testNormalizeMixedEndingsWhenSeparatorIsLf() {
    assertEquals("a\nb\nc\nd", LineSeparatorNormalizationUtil.normalize("a\r\nb\nc\rd", "\n"));
  }

  @Test
  public void testNormalizeMixedEndingsWhenSeparatorIsCrlf() {
    assertEquals("a\nb\nc\nd", LineSeparatorNormalizationUtil.normalize("a\r\nb\nc\rd", "\r\n"));
  }

  @Test
  public void testNormalizeMixedEndingsWhenSeparatorIsCrDoesNotDoubleNewline() {
    assertEquals("a\nb\nc\nd", LineSeparatorNormalizationUtil.normalize("a\r\nb\nc\rd", "\r"));
  }

  @Test
  public void testNormalizeCustomSeparatorAndRemainingCr() {
    assertEquals(
        "a\nb\nc\nd", LineSeparatorNormalizationUtil.normalize("a<BR>b\r\nc\rd", "<BR>"));
  }

  @Test
  public void testRevertNormalization() {
    assertEquals(
        "line1\r\nline2\r\n", LineSeparatorNormalizationUtil.revertNormalization("line1\nline2\n", "\r\n"));
  }

  @Test(expected = NullPointerException.class)
  public void testNormalizeNullTextThrows() {
    LineSeparatorNormalizationUtil.normalize(null, "\n");
  }

  @Test(expected = NullPointerException.class)
  public void testNormalizeNullSeparatorThrows() {
    LineSeparatorNormalizationUtil.normalize("a", null);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testNormalizeEmptySeparatorThrows() {
    LineSeparatorNormalizationUtil.normalize("a", "");
  }
}
