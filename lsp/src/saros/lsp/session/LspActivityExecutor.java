package saros.lsp.session;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import org.apache.log4j.Logger;
import saros.activities.EditorActivity;
import saros.activities.FileActivity;
import saros.activities.FolderCreatedActivity;
import saros.activities.FolderDeletedActivity;
import saros.activities.TextEditActivity;
import saros.activities.TextSelectionActivity;
import saros.activities.ViewportActivity;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.lsp.editor.LspEditorManager;
import saros.lsp.filesystem.LspFile;
import saros.lsp.filesystem.LspFolder;
import saros.repackaged.picocontainer.Startable;
import saros.session.AbstractActivityConsumer;
import saros.session.ISarosSession;

/**
 * Consumes incoming Saros session activities and dispatches them to {@link LspEditorManager} and
 * the local filesystem.
 */
public class LspActivityExecutor extends AbstractActivityConsumer implements Startable {

  private static final Logger log = Logger.getLogger(LspActivityExecutor.class);

  private final ISarosSession session;
  private final LspEditorManager editorManager;

  public LspActivityExecutor(ISarosSession session, LspEditorManager editorManager) {
    this.session = session;
    this.editorManager = editorManager;
  }

  @Override
  public void start() {
    editorManager.start();
    session.addActivityConsumer(this, Priority.ACTIVE);
  }

  @Override
  public void stop() {
    session.removeActivityConsumer(this);
    editorManager.stop();
  }

  @Override
  public void receive(TextEditActivity activity) {
    editorManager.applyRemoteTextEdit(activity);
  }

  @Override
  public void receive(TextSelectionActivity activity) {
    editorManager.applyRemoteSelection(activity);
  }

  @Override
  public void receive(ViewportActivity activity) {
    editorManager.applyRemoteViewport(activity);
  }

  @Override
  public void receive(EditorActivity activity) {
    editorManager.applyRemoteEditorActivity(activity);
  }

  @Override
  public void receive(FileActivity activity) {
    try {
      switch (activity.getType()) {
        case CREATED:
          IFile created = activity.getResource();
          if (created instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) created).getLocation());
          }
          if (!created.exists()) {
            created.create(new ByteArrayInputStream(activity.getContent()));
          } else {
            created.setContents(new ByteArrayInputStream(activity.getContent()));
          }
          if (activity.getEncoding() != null) {
            created.setCharset(activity.getEncoding());
          }
          break;
        case MOVED:
          IFile oldFile = activity.getOldResource();
          IFile newFile = activity.getResource();
          if (!oldFile.exists()) {
            return;
          }
          if (oldFile instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) oldFile).getLocation());
          }
          if (newFile instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) newFile).getLocation());
          }
          InputStream contents =
              activity.getContent() != null
                  ? new ByteArrayInputStream(activity.getContent())
                  : oldFile.getContents();
          String charset =
              activity.getEncoding() != null ? activity.getEncoding() : oldFile.getCharset();
          newFile.create(contents);
          newFile.setCharset(charset);
          oldFile.delete();
          editorManager.updateMapping(oldFile, newFile);
          break;
        case REMOVED:
          IFile removed = activity.getResource();
          if (removed instanceof LspFile) {
            editorManager.markRemoteFsEcho(((LspFile) removed).getLocation());
          }
          editorManager.closeEditor(removed);
          removed.delete();
          break;
        default:
          log.warn("Unknown file activity type: " + activity.getType());
          break;
      }
    } catch (IOException | IllegalCharsetNameException | UnsupportedCharsetException e) {
      log.error("Could not execute " + activity, e);
    }
  }

  @Override
  public void receive(FolderCreatedActivity activity) {
    try {
      IFolder folder = activity.getResource();
      if (folder instanceof LspFolder) {
        editorManager.markRemoteFsEcho(((LspFolder) folder).getLocation());
      }
      if (!folder.exists()) {
        folder.create();
      }
    } catch (IOException e) {
      log.error("Could not create folder for " + activity, e);
    }
  }

  @Override
  public void receive(FolderDeletedActivity activity) {
    try {
      IFolder folder = activity.getResource();
      if (folder instanceof LspFolder) {
        editorManager.markRemoteFsEcho(((LspFolder) folder).getLocation());
      }
      folder.delete();
      editorManager.closeEditorsInFolder(folder);
    } catch (IOException e) {
      log.error("Could not delete folder for " + activity, e);
    }
  }
}
