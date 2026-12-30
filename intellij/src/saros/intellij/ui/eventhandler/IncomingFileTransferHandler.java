package saros.intellij.ui.eventhandler;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import java.io.File;
import java.io.IOException;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import saros.intellij.ui.util.NotificationPanel;
import saros.intellij.ui.util.UIProjectUtils;
import saros.net.xmpp.filetransfer.XMPPFileTransfer;
import saros.net.xmpp.filetransfer.XMPPFileTransferManager;
import saros.net.xmpp.filetransfer.XMPPFileTransferRequest;
import saros.repackaged.picocontainer.Disposable;
import saros.util.CoreUtils;

/** Handles incoming XMPP file transfers in IntelliJ both inside and outside of sessions. */
public class IncomingFileTransferHandler implements Disposable {
  private static final Logger log = Logger.getLogger(IncomingFileTransferHandler.class);

  private final XMPPFileTransferManager transferManager;
  private final UIProjectUtils projectUtils;

  public IncomingFileTransferHandler(
      XMPPFileTransferManager transferManager, UIProjectUtils projectUtils) {
    this.transferManager = transferManager;
    this.projectUtils = projectUtils;
    transferManager.setDefaultHandler(
        request -> ApplicationManager.getApplication().invokeLater(() -> handleRequest(request)));
  }

  @Override
  public void dispose() {
    transferManager.setDefaultHandler(null);
  }

  private void handleRequest(@NotNull XMPPFileTransferRequest request) {
    projectUtils.runWithProject(project -> promptAndReceive(project, request));
  }

  private void promptAndReceive(Project project, @NotNull XMPPFileTransferRequest request) {
    String filename = request.getFileName();
    long fileSize = request.getFileSize();
    String senderName = request.getContact().getDisplayableName();

    int choice =
        Messages.showYesNoDialog(
            project,
            senderName
                + " wants to send a file."
                + "\nName: "
                + filename
                + "\nSize: "
                + CoreUtils.formatByte(fileSize)
                + (fileSize < 1000 ? "yte" : "")
                + "\n\nAccept the file?",
            "File Transfer Request",
            Messages.getQuestionIcon());
    if (choice != Messages.YES) {
      request.reject();
      return;
    }

    FileSaverDescriptor descriptor =
        new FileSaverDescriptor("Save Received File", "Choose destination for " + filename);
    VirtualFileWrapper wrapper =
        FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(filename);
    if (wrapper == null) {
      request.reject();
      return;
    }

    File destination = wrapper.getFile();
    if (destination.isDirectory()) {
      request.reject();
      return;
    }

    ProgressManager.getInstance()
        .run(
            new Task.Backgroundable(project, "Receiving " + filename, true) {
              @Override
              public void run(@NotNull ProgressIndicator indicator) {
                try {
                  XMPPFileTransfer transfer = request.acceptFile(destination);
                  monitorTransfer(transfer, filename, indicator);
                } catch (IOException | RuntimeException e) {
                  log.error("Incoming file transfer failed for " + filename, e);
                  NotificationPanel.showError(
                      "Failed to receive '" + filename + "': " + e.getMessage(),
                      "File Transfer Failed");
                }
              }
            });
  }

  /** Shared progress/cancellation polling loop for outgoing and incoming XMPP file transfers. */
  public static void monitorTransfer(
      @NotNull XMPPFileTransfer transfer,
      @NotNull String filename,
      @NotNull ProgressIndicator indicator) {
    long totalSize = transfer.getFileSize();
    indicator.setIndeterminate(totalSize <= 0);
    while (!transfer.isDone()) {
      if (indicator.isCanceled()) {
        transfer.cancel();
        return;
      }
      if (totalSize > 0) {
        double fraction = Math.min(1.0, (double) transfer.getAmountWritten() / totalSize);
        indicator.setFraction(fraction);
        indicator.setText2(Math.round(fraction * 100) + "%");
      }
      try {
        Thread.sleep(150);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        transfer.cancel();
        return;
      }
    }

    XMPPFileTransfer.Status status = transfer.getStatus();
    if (status == XMPPFileTransfer.Status.ERROR) {
      String msg =
          transfer.getException().map(IOException::getMessage).orElse("Unknown transfer error.");
      NotificationPanel.showError("Transfer of '" + filename + "' failed: " + msg, "File Transfer");
    } else if (status == XMPPFileTransfer.Status.CANCELED) {
      NotificationPanel.showWarning(
          "Transfer of '" + filename + "' was canceled.", "File Transfer");
    } else if (status == XMPPFileTransfer.Status.COMPLETED) {
      indicator.setFraction(1.0);
      NotificationPanel.showInformation(
          "Transfer of '" + filename + "' completed.", "File Transfer");
    }
  }
}
