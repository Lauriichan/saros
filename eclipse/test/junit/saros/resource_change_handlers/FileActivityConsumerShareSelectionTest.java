package saros.resource_change_handlers;

import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Paths;
import org.junit.Test;
import saros.filesystem.IFile;
import saros.filesystem.IReferencePoint;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.User;
import saros.ui.command_handlers.IncludeInSarosSyncHandler;

public class FileActivityConsumerShareSelectionTest {

  @Test
  public void testShouldCreateBackupMatchesOkVsBackupAndDismiss() {
    assertFalse(FileActivityConsumer.shouldCreateBackup(0));
    assertTrue(FileActivityConsumer.shouldCreateBackup(1));
    assertTrue(FileActivityConsumer.shouldCreateBackup(-1));
  }

  @Test
  public void testFormatOverwriteMessageContainsSenderProjectAndRelativePath() {
    IReferencePoint refPoint = createNiceMock(IReferencePoint.class);
    expect(refPoint.getName()).andStubReturn("demo-app");
    IFile file = createNiceMock(IFile.class);
    expect(file.getReferencePoint()).andStubReturn(refPoint);
    expect(file.getReferencePointRelativePath()).andStubReturn(Paths.get("src/App.java"));
    User sender = createNiceMock(User.class);
    expect(sender.getJID()).andStubReturn(new JID("alice@example.org/Saros"));
    replay(refPoint, file, sender);

    String msg = FileActivityConsumer.formatOverwriteMessage(sender, file);
    assertTrue(msg.contains("alice@example.org"));
    assertTrue(msg.contains("demo-app/src/App.java"));
    assertTrue(msg.contains("overwritten"));
  }

  @Test
  public void testCanModifyShareSelectionRequiresSessionAndWriteAccess() {
    ISarosSession readOnlySession = createNiceMock(ISarosSession.class);
    expect(readOnlySession.hasWriteAccess()).andStubReturn(false);
    ISarosSession writableSession = createNiceMock(ISarosSession.class);
    expect(writableSession.hasWriteAccess()).andStubReturn(true);
    replay(readOnlySession, writableSession);

    assertFalse(IncludeInSarosSyncHandler.canModifyShareSelection(null));
    assertFalse(IncludeInSarosSyncHandler.canModifyShareSelection(readOnlySession));
    assertTrue(IncludeInSarosSyncHandler.canModifyShareSelection(writableSession));
  }
}
