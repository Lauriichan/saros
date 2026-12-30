package saros.negotiation.presync;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import saros.filesystem.IReferencePoint;
import saros.util.PathUtils;

/**
 * Immutable snapshot captured around an incoming resource transfer for a file marked {@link
 * FileSyncResolution#MERGE}, containing both pre-transfer local bytes and post-transfer remote
 * bytes for post-negotiation manual merging.
 */
public final class PreSyncMergeItem {

  private final String referencePointId;
  private final IReferencePoint referencePoint;
  private final Path localRootPath;
  private final Path relativePath;
  private final byte[] localBytes;
  private final byte[] remoteBytes;

  public PreSyncMergeItem(
      String referencePointId,
      IReferencePoint referencePoint,
      Path localRootPath,
      Path relativePath,
      byte[] localBytes,
      byte[] remoteBytes) {
    this.referencePointId = Objects.requireNonNull(referencePointId, "referencePointId is null");
    this.referencePoint = referencePoint;
    this.localRootPath = localRootPath;
    this.relativePath = PathUtils.normalize(Objects.requireNonNull(relativePath, "relativePath is null"));
    this.localBytes = localBytes == null ? new byte[0] : localBytes.clone();
    this.remoteBytes = remoteBytes == null ? new byte[0] : remoteBytes.clone();
  }

  public String getReferencePointId() {
    return referencePointId;
  }

  public IReferencePoint getReferencePoint() {
    return referencePoint;
  }

  public Path getLocalRootPath() {
    return localRootPath;
  }

  public Path getRelativePath() {
    return relativePath;
  }

  public String getPortablePath() {
    return PathUtils.toPortableString(relativePath);
  }

  public byte[] getLocalBytes() {
    return localBytes.clone();
  }

  public byte[] getRemoteBytes() {
    return remoteBytes.clone();
  }

  public String getLocalText(Charset charset) {
    return new String(localBytes, charset == null ? StandardCharsets.UTF_8 : charset);
  }

  public String getRemoteText(Charset charset) {
    return new String(remoteBytes, charset == null ? StandardCharsets.UTF_8 : charset);
  }
}
