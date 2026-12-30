package saros.negotiation.presync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class SyncChecksumUtilTest {

  @Test
  public void testLfAndCrlfTextMatchAcrossLineEndings() {
    byte[] lfBytes = "line1\nline2\nline3\n".getBytes(StandardCharsets.UTF_8);
    byte[] crlfBytes = "line1\r\nline2\r\nline3\r\n".getBytes(StandardCharsets.UTF_8);
    byte[] mixedBytes = "line1\r\nline2\rline3\n".getBytes(StandardCharsets.UTF_8);

    SyncChecksumUtil.FileChecksums lf = SyncChecksumUtil.compute(lfBytes);
    SyncChecksumUtil.FileChecksums crlf = SyncChecksumUtil.compute(crlfBytes);
    SyncChecksumUtil.FileChecksums mixed = SyncChecksumUtil.compute(mixedBytes);

    assertFalse(lf.isBinary());
    assertFalse(crlf.isBinary());
    assertEquals(lf.getLfChecksum(), crlf.getLfChecksum());
    assertEquals(lf.getCrlfChecksum(), crlf.getCrlfChecksum());
    assertEquals(lf.getLfChecksum(), mixed.getLfChecksum());
    assertNotEquals(lf.getRawChecksum(), crlf.getRawChecksum());

    assertTrue(SyncChecksumUtil.localMatchesRemote(crlf, lf.getRawChecksum()));
    assertTrue(SyncChecksumUtil.localMatchesRemote(lf, crlf.getRawChecksum()));

    LocalSyncStateStore.StoredChecksum base = LocalSyncStateStore.StoredChecksum.from(lf);
    assertTrue(SyncChecksumUtil.localMatchesBase(crlf, base));
    assertTrue(SyncChecksumUtil.remoteMatchesBase(crlf.getRawChecksum(), base));
    assertTrue(SyncChecksumUtil.remoteMatchesBase(lf.getRawChecksum(), base));
  }

  @Test
  public void testCrLfBoundaryAcrossSniffWindow() {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < SyncChecksumUtil.BINARY_SNIFF_BYTES - 1; i++) {
      sb.append('a');
    }
    // CR sits at index 8191 (last sniff byte) and LF sits at index 8192 (first streamed byte)
    sb.append("\r\nend");
    byte[] crlf = sb.toString().getBytes(StandardCharsets.UTF_8);
    byte[] lf = sb.toString().replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);

    SyncChecksumUtil.FileChecksums crlfCs = SyncChecksumUtil.compute(crlf);
    SyncChecksumUtil.FileChecksums lfCs = SyncChecksumUtil.compute(lf);
    assertEquals(lfCs.getLfChecksum(), crlfCs.getLfChecksum());
    assertEquals(lfCs.getCrlfChecksum(), crlfCs.getCrlfChecksum());
    assertTrue(SyncChecksumUtil.localMatchesRemote(crlfCs, lfCs.getRawChecksum()));
  }

  @Test
  public void testBinaryFileDetectedByNulByte() {
    byte[] bin = new byte[] {1, 2, 0, 3, 13, 10, 4};
    SyncChecksumUtil.FileChecksums cs = SyncChecksumUtil.compute(bin);

    assertTrue(cs.isBinary());
    assertEquals(cs.getRawChecksum(), cs.getLfChecksum());
    assertNull(cs.getCrlfChecksum());
    assertEquals(bin.length, cs.getSize());

    byte[] binModified = new byte[] {1, 2, 0, 3, 10, 4};
    SyncChecksumUtil.FileChecksums csMod = SyncChecksumUtil.compute(binModified);
    assertFalse(SyncChecksumUtil.localMatchesRemote(cs, csMod.getRawChecksum()));
  }
}
