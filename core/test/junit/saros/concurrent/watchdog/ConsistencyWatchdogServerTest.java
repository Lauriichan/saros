package saros.concurrent.watchdog;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.activities.ChecksumActivity;
import saros.activities.EditorActivity;
import saros.activities.EditorActivity.Type;
import saros.editor.IEditorManager;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.User;

public class ConsistencyWatchdogServerTest {

  @Test
  public void testChecksumRecomputedWhenFileAppearsAfterInitialMissingState() {
    User host = new User(new JID("host@example.com/Saros"), true, true, null);
    User client = new User(new JID("client@example.com/Saros"), false, false, null);

    boolean[] exists = {false};
    String[] content = {null};

    IFile file = EasyMock.createNiceMock(IFile.class);
    EasyMock.expect(file.exists()).andAnswer(() -> exists[0]).anyTimes();
    EasyMock.replay(file);

    ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
    EasyMock.expect(session.getLocalUser()).andStubReturn(host);
    EasyMock.expect(session.isShared(file)).andStubReturn(true);
    EasyMock.replay(session);

    IEditorManager editorManager = EasyMock.createNiceMock(IEditorManager.class);
    EasyMock.expect(editorManager.getOpenEditors()).andStubReturn(Collections.emptySet());
    EasyMock.expect(editorManager.getNormalizedContent(file))
        .andAnswer(() -> content[0])
        .anyTimes();
    EasyMock.replay(editorManager);

    UserEditorStateManager userEditorStateManager = new UserEditorStateManager(session);
    userEditorStateManager.exec(new EditorActivity(client, Type.ACTIVATED, file));

    ConsistencyWatchdogServer server =
        new ConsistencyWatchdogServer(session, editorManager, null, null, userEditorStateManager);

    List<ChecksumActivity> emitted = new ArrayList<>();
    server.addActivityListener(activity -> emitted.add((ChecksumActivity) activity));

    // 1. Remote editor activated before FileActivity(CREATED) arrives -> NON_EXISTING_DOC
    server.calculateChecksums();
    assertEquals(1, emitted.size());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(0).getLength());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(0).getHash());

    // 2. File exists locally, document still unavailable -> stays NON_EXISTING_DOC but retries
    exists[0] = true;
    server.calculateChecksums();
    assertEquals(2, emitted.size());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(1).getLength());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(1).getHash());

    // 3. Document content becomes readable with no TextEditActivity -> recomputed automatically
    String text = "public class Test {}\n";
    content[0] = text;
    server.calculateChecksums();
    assertEquals(3, emitted.size());
    assertEquals(text.length(), emitted.get(2).getLength());
    assertEquals(text.hashCode(), emitted.get(2).getHash());

    // 4. File removed locally again -> reverts to NON_EXISTING_DOC
    exists[0] = false;
    content[0] = null;
    server.calculateChecksums();
    assertEquals(4, emitted.size());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(3).getLength());
    assertEquals(ChecksumActivity.NON_EXISTING_DOC, emitted.get(3).getHash());
  }
}
