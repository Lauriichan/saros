package saros.intellij.ui.tree;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.intellij.icons.AllIcons;
import java.nio.file.Paths;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.activities.EditorActivity;
import saros.editor.remote.UserEditorState;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.User;

public class SessionTreeRootNodeTest {

  private static IFile mockFile(String relativePath) {
    IFile file = EasyMock.createNiceMock(IFile.class);
    EasyMock.expect(file.getReferencePointRelativePath()).andStubReturn(Paths.get(relativePath));
    EasyMock.replay(file);
    return file;
  }

  @Test
  public void testActiveEditorInfoSharedAndNonShared() {
    User remote = new User(new JID("bob@example.org/Saros"), false, false, null);
    IFile file = mockFile("src/Main.java");

    SessionTreeRootNode.ActiveEditorInfo sharedInfo =
        new SessionTreeRootNode.ActiveEditorInfo(remote, file);
    assertTrue(sharedInfo.isSharedFile());
    assertEquals(Paths.get("src/Main.java").toString(), sharedInfo.toString());

    SessionTreeRootNode.ActiveEditorInfo nonSharedInfo =
        new SessionTreeRootNode.ActiveEditorInfo(remote, null);
    assertFalse(nonSharedInfo.isSharedFile());
    assertEquals("non-shared file open", nonSharedInfo.toString());
  }

  @Test
  public void testApplyActiveEditorUpdateForRemoteAndLocalUsers() {
    User remote = new User(new JID("bob@example.org/Saros"), false, false, null);
    User local = new User(new JID("alice@example.org/Saros"), true, true, null);
    IFile file = mockFile("src/App.java");

    DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
    DefaultTreeModel model = new DefaultTreeModel(root);

    DefaultMutableTreeNode remoteNode = new DefaultMutableTreeNode("remote");
    DefaultMutableTreeNode localNode = new DefaultMutableTreeNode("local");
    root.add(remoteNode);
    root.add(localNode);

    // Remote user gets "non-shared file open" when active file is null.
    SessionTreeRootNode.applyActiveEditorUpdate(model, remoteNode, remote, null);
    assertEquals(1, remoteNode.getChildCount());
    SessionTreeRootNode.ActiveEditorInfo remoteInfo =
        (SessionTreeRootNode.ActiveEditorInfo)
            ((DefaultMutableTreeNode) remoteNode.getChildAt(0)).getUserObject();
    assertFalse(remoteInfo.isSharedFile());
    assertEquals("non-shared file open", remoteInfo.toString());

    // Remote user switches to a shared file, then back to non-shared.
    SessionTreeRootNode.applyActiveEditorUpdate(model, remoteNode, remote, file);
    remoteInfo =
        (SessionTreeRootNode.ActiveEditorInfo)
            ((DefaultMutableTreeNode) remoteNode.getChildAt(0)).getUserObject();
    assertTrue(remoteInfo.isSharedFile());
    assertEquals(Paths.get("src/App.java").toString(), remoteInfo.toString());

    SessionTreeRootNode.applyActiveEditorUpdate(model, remoteNode, remote, null);
    remoteInfo =
        (SessionTreeRootNode.ActiveEditorInfo)
            ((DefaultMutableTreeNode) remoteNode.getChildAt(0)).getUserObject();
    assertFalse(remoteInfo.isSharedFile());

    // Local user never displays an ActiveEditorInfo child (matches Eclipse UserElement).
    SessionTreeRootNode.applyActiveEditorUpdate(model, localNode, local, null);
    assertEquals(0, localNode.getChildCount());

    SessionTreeRootNode.applyActiveEditorUpdate(model, localNode, local, file);
    assertEquals(0, localNode.getChildCount());

    // Any pre-existing ActiveEditorInfo child on the local user is removed.
    localNode.add(new DefaultMutableTreeNode(new SessionTreeRootNode.ActiveEditorInfo(local, file)));
    assertEquals(1, localNode.getChildCount());
    SessionTreeRootNode.applyActiveEditorUpdate(model, localNode, local, file);
    assertEquals(0, localNode.getChildCount());
  }

  @Test
  public void testResolveInitialActiveFileFromUserEditorStateManager() {
    User remote = new User(new JID("bob@example.org/Saros"), false, false, null);
    IFile file = mockFile("README.md");

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    UserEditorStateManager stateManager = new UserEditorStateManager(session);
    UserEditorState state = stateManager.getState(remote);
    assertNull(SessionTreeRootNode.resolveInitialActiveFile(null, remote));

    EasyMock.expect(session.getComponent(UserEditorStateManager.class))
        .andStubReturn(stateManager);
    EasyMock.replay(session);

    assertNull(SessionTreeRootNode.resolveInitialActiveFile(session, remote));
    assertEquals(state, stateManager.getState(remote));

    stateManager.exec(new EditorActivity(remote, EditorActivity.Type.ACTIVATED, file));
    assertEquals(file, SessionTreeRootNode.resolveInitialActiveFile(session, remote));

    stateManager.exec(new EditorActivity(remote, EditorActivity.Type.ACTIVATED, null));
    assertNull(SessionTreeRootNode.resolveInitialActiveFile(session, remote));
  }

  @Test
  public void testResolveFileIconPrefersResolvedIcon() {
    User remote = new User(new JID("bob@example.org/Saros"), false, false, null);
    IFile file = mockFile("pom.xml");

    SessionTreeRootNode.ActiveEditorInfo sharedInfo =
        new SessionTreeRootNode.ActiveEditorInfo(remote, file);
    assertNull(sharedInfo.getResolvedIcon());

    Icon custom = new ImageIcon();
    sharedInfo.setResolvedIcon(custom);
    assertSame(custom, sharedInfo.getResolvedIcon());
    assertSame(custom, SessionAndContactsTreeView.resolveFileIcon(sharedInfo));

    SessionTreeRootNode.ActiveEditorInfo nonSharedInfo =
        new SessionTreeRootNode.ActiveEditorInfo(remote, null);
    nonSharedInfo.setResolvedIcon(custom);
    assertSame(
        AllIcons.General.Information, SessionAndContactsTreeView.resolveFileIcon(nonSharedInfo));
  }
}
