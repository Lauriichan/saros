package saros.net.xmpp.filetransfer;

import java.io.IOException;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.log4j.Logger;
import org.jivesoftware.smack.XMPPException;
import org.jivesoftware.smackx.filetransfer.FileTransfer;

/** This class provides information about a XMPP file transfer. */
public class XMPPFileTransfer {

  private static final Logger log = Logger.getLogger(XMPPFileTransfer.class);

  private static final int CHECK_SLEEP_MILLIS = 200;

  /** Status of a file transfer. */
  public enum Status {
    NEGOTIATING,
    IN_PROGRESS,
    COMPLETED,
    CANCELED,
    ERROR
  }

  private final FileTransfer transfer;

  XMPPFileTransfer(FileTransfer transfer) {
    this.transfer = transfer;
  }

  /**
   * Get {@link Status} of current transfer.
   *
   * @return {@link Status} of current transfer
   */
  public Status getStatus() {
    switch (transfer.getStatus()) {
      case initial:
      case negotiating_stream:
      case negotiating_transfer:
      case negotiated:
        return Status.NEGOTIATING;
      case in_progress:
        return Status.IN_PROGRESS;
      case complete:
        return Status.COMPLETED;
      case cancelled:
      case refused:
        return Status.CANCELED;
      case error:
      default:
        return Status.ERROR;
    }
  }

  /**
   * This method provides an exception if the transfer failed.
   *
   * @return Optional with IOException if available
   */
  public Optional<IOException> getException() {
    Exception transferException = transfer.getException();
    FileTransfer.Error error = transfer.getError();
    if (transferException == null && error == null) return Optional.empty();

    StringBuilder message =
        new StringBuilder("File transfer failed. Maybe the remote side canceled the transfer.");
    if (error != null) {
      message.append(" Error: ").append(error.getMessage());
    }
    if (transferException != null) {
      appendCauseChain(message, transferException);
      log.error(message.toString(), transferException);
    } else {
      log.error(message.toString());
    }

    return Optional.of(new IOException(message.toString(), transferException));
  }

  private static void appendCauseChain(StringBuilder message, Throwable throwable) {
    Throwable current = throwable;
    int depth = 0;
    while (current != null && depth < 6) {
      String detail = current.getMessage();
      message.append(depth == 0 ? " Cause: " : " -> Caused by: ");
      message.append(current.getClass().getSimpleName());
      if (detail != null && !detail.isEmpty()) {
        message.append(": ").append(detail);
      }

      Throwable next = null;
      if (current instanceof XMPPException) {
        next = ((XMPPException) current).getWrappedThrowable();
      }
      if (next == null) {
        next = current.getCause();
      }
      if (next == current) {
        break;
      }
      current = next;
      depth++;
    }
  }

  /**
   * Wait till the transfer is in progress or is canceled.
   *
   * <p>Only useful for outgoing file transfers.
   *
   * @param additionalCancelCheck nullable an additional abort condition checked while waiting
   */
  public void waitForTransferStart(BooleanSupplier additionalCancelCheck) {
    try {
      while (getStatus() == Status.NEGOTIATING) {
        if (additionalCancelCheck != null && additionalCancelCheck.getAsBoolean()) {
          transfer.cancel();
          return;
        }

        Thread.sleep(CHECK_SLEEP_MILLIS);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      transfer.cancel();
      return;
    }
  }

  public boolean isDone() {
    return transfer.isDone();
  }

  public long getAmountWritten() {
    return transfer.getAmountWritten();
  }

  public long getFileSize() {
    return transfer.getFileSize();
  }

  public void cancel() {
    transfer.cancel();
  }

  @Override
  public String toString() {
    return String.format(
        "XMPPFileTransfer [Peer=%s, FileName=%s, Status=%s]",
        transfer.getPeer(), transfer.getFileName(), getStatus());
  }
}
