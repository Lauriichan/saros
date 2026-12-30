package saros.intellij.ui.util;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import org.apache.log4j.Logger;

/** Dialog message helper using native IntelliJ {@link Messages} dialogs. */
public class DialogUtils {
  private static final Logger log = Logger.getLogger(DialogUtils.class);

  private DialogUtils() {}

  /**
   * Displays a confirmation dialog.
   *
   * @param project the project used as a reference to generate and position the dialog
   * @param title the text displayed as the title of the dialog
   * @param msg the text displayed as the message of the dialog
   * @return <code>true</code>, if OK was chosen, <code>false</code> otherwise
   */
  public static boolean showConfirm(Project project, String title, String msg) {
    log.info("Showing confirmation dialog: " + title + " - " + msg);
    int resp =
        Messages.showOkCancelDialog(
            project,
            msg,
            title,
            Messages.getOkButton(),
            Messages.getCancelButton(),
            Messages.getQuestionIcon());
    return resp == Messages.OK;
  }

  /**
   * Shows a Yes/No question dialog.
   *
   * @param project the project used as a reference to generate and position the dialog
   * @param title the text displayed as the title of the dialog
   * @param msg the text displayed as the message of the dialog
   * @return <code>true</code> if Yes was chosen, <code>false</code> otherwise
   */
  public static boolean showQuestion(Project project, String title, String msg) {
    log.info("Showing question dialog: " + title + " - " + msg);
    int answer =
        Messages.showYesNoDialog(
            project, msg, title, Messages.getQuestionIcon());
    return answer == Messages.YES;
  }
}
