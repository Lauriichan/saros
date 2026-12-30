package saros.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.converters.SingleValueConverter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.easymock.EasyMock;
import org.junit.Test;
import saros.activities.EditorActivity;
import saros.activities.IActivity;
import saros.activities.ResourceTransportWrapper;
import saros.activities.ShareSelectionActivity;
import saros.activities.ShareSelectionActivity.Action;
import saros.communication.extensions.ActivitiesExtension;
import saros.editor.remote.UserEditorStateManager;
import saros.filesystem.IFile;
import saros.filesystem.IFolder;
import saros.filesystem.IReferencePoint;
import saros.filesystem.IResource;
import saros.filesystem.ShareSelectionFilter;
import saros.filesystem.ShareSelectionRegistry;
import saros.misc.xstream.XStreamFactory;
import saros.net.xmpp.JID;

public class ShareSelectionManagerTest {

  private static IFile mockFile(IReferencePoint refPoint, Path relPath) {
    IFile file = EasyMock.createNiceMock(IFile.class);
    EasyMock.expect(file.getReferencePoint()).andStubReturn(refPoint);
    EasyMock.expect(file.getReferencePointRelativePath()).andStubReturn(relPath);
    EasyMock.expect(file.getType()).andStubReturn(IResource.Type.FILE);
    EasyMock.replay(file);
    return file;
  }

  private static IFolder mockFolder(IReferencePoint refPoint, Path relPath) {
    IFolder folder = EasyMock.createNiceMock(IFolder.class);
    EasyMock.expect(folder.getReferencePoint()).andStubReturn(refPoint);
    EasyMock.expect(folder.getReferencePointRelativePath()).andStubReturn(relPath);
    EasyMock.expect(folder.getType()).andStubReturn(IResource.Type.FOLDER);
    EasyMock.replay(folder);
    return folder;
  }

  @Test
  public void testWriteAccessEnforcementLocalExcludeIncludeAndRemoteInclude() throws IOException {
    Path tempDir = Files.createTempDirectory("share-selection-mgr-test");
    IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.replay(refPoint);
    try {
      IFile file = mockFile(refPoint, Paths.get("src/App.java"));
      IFolder folder = mockFolder(refPoint, Paths.get("src/pkg"));
      IFile folderChild = mockFile(refPoint, Paths.get("src/pkg/Helper.java"));

      User localUser = new User(new JID("alice@example.com/Saros"), true, true, null);
      localUser.setPermission(User.Permission.READONLY_ACCESS);
      User remoteWriter = new User(new JID("bob@example.com/Saros"), false, false, null);
      remoteWriter.setPermission(User.Permission.WRITE_ACCESS);
      User remoteReader = new User(new JID("carol@example.com/Saros"), false, false, null);
      remoteReader.setPermission(User.Permission.READONLY_ACCESS);

      boolean[] hasWrite = {false};
      AtomicReference<IActivityConsumer> activeConsumer = new AtomicReference<>();
      ISarosSession session = EasyMock.createNiceMock(ISarosSession.class);
      EasyMock.expect(session.hasWriteAccess()).andAnswer(() -> hasWrite[0]).anyTimes();
      EasyMock.expect(session.getLocalUser()).andStubReturn(localUser);
      session.addActivityConsumer(
          EasyMock.anyObject(), EasyMock.eq(IActivityConsumer.Priority.ACTIVE));
      EasyMock.expectLastCall()
          .andAnswer(
              () -> {
                activeConsumer.set((IActivityConsumer) EasyMock.getCurrentArguments()[0]);
                return null;
              })
          .anyTimes();
      EasyMock.replay(session);

      UserEditorStateManager editorStateManager = new UserEditorStateManager(session);
      editorStateManager
          .getState(remoteWriter);
      editorStateManager.exec(
          new EditorActivity(remoteWriter, EditorActivity.Type.ACTIVATED, file));
      assertNotNull(editorStateManager.getState(remoteWriter).getActiveEditorState());

      ShareSelectionManager mgr = new ShareSelectionManager(session, editorStateManager, null);
      mgr.setReferencePointRootResolver(rp -> tempDir);

      List<IActivity> produced = new ArrayList<>();
      mgr.addActivityListener(produced::add);
      mgr.start();
      assertNotNull(activeConsumer.get());

      // Local calls rejected while read-only
      assertFalse(mgr.excludeResource(refPoint, tempDir, file));
      assertFalse(mgr.includeResource(refPoint, tempDir, file));
      assertTrue(produced.isEmpty());

      // Remote call from read-only peer rejected
      activeConsumer.get().exec(new ShareSelectionActivity(remoteReader, file, Action.EXCLUDE));
      assertFalse(ShareSelectionRegistry.applyFilter(refPoint, Paths.get("src/App.java"), false));

      // Local exclude with write access fires activity, updates .sarosignore, cleans editor state
      hasWrite[0] = true;
      localUser.setPermission(User.Permission.WRITE_ACCESS);
      assertTrue(mgr.excludeResource(refPoint, tempDir, file));
      assertEquals(1, produced.size());
      assertEquals(Action.EXCLUDE, ((ShareSelectionActivity) produced.get(0)).getAction());
      assertTrue(ShareSelectionRegistry.applyFilter(refPoint, Paths.get("src/App.java"), false));
      assertNull(editorStateManager.getState(remoteWriter).getActiveEditorState());
      assertTrue(ShareSelectionFilter.load(tempDir).apply(Paths.get("src/App.java"), false));

      // Remote INCLUDE from writer overwrites prior exclusion and records pending file source
      activeConsumer.get().exec(new ShareSelectionActivity(remoteWriter, file, Action.INCLUDE));
      assertFalse(ShareSelectionRegistry.applyFilter(refPoint, Paths.get("src/App.java"), false));
      assertEquals(Optional.of(remoteWriter), mgr.findPendingRemoteIncludeSource(file));
      // Exact file entry is consumed after match
      assertFalse(mgr.findPendingRemoteIncludeSource(file).isPresent());

      // Remote folder INCLUDE persists across multiple child lookups
      activeConsumer.get().exec(new ShareSelectionActivity(remoteWriter, folder, Action.INCLUDE));
      assertEquals(Optional.of(remoteWriter), mgr.findPendingRemoteIncludeSource(folderChild));
      assertEquals(Optional.of(remoteWriter), mgr.findPendingRemoteIncludeSource(folderChild));

      // Local include fires INCLUDE activity
      assertTrue(mgr.includeResource(refPoint, tempDir, file));
      assertEquals(2, produced.size());
      assertEquals(Action.INCLUDE, ((ShareSelectionActivity) produced.get(1)).getAction());

      mgr.stop();
    } finally {
      ShareSelectionRegistry.clearFilter(refPoint);
      deleteRecursive(tempDir);
    }
  }

  @Test
  public void testShareSelectionActivityXStreamRoundTrip() {
    IReferencePoint refPoint = EasyMock.createNiceMock(IReferencePoint.class);
    EasyMock.replay(refPoint);
    IFile file = mockFile(refPoint, Paths.get("README.md"));
    User alice = new User(new JID("alice@example.com/Saros"), true, true, null);

    XStream xstream = XStreamFactory.getSecureXStream();
    xstream.processAnnotations(
        new Class<?>[] {
          ActivitiesExtension.class,
          ShareSelectionActivity.class,
          ResourceTransportWrapper.class,
          JID.class,
          User.class
        });
    xstream.allowTypes(
        new Class<?>[] {
          ActivitiesExtension.class,
          ShareSelectionActivity.class,
          ShareSelectionActivity.Action.class,
          ResourceTransportWrapper.class,
          JID.class,
          User.class
        });
    xstream.registerConverter(
        new SingleValueConverter() {
          @Override
          public boolean canConvert(Class type) {
            return type == User.class;
          }

          @Override
          public String toString(Object obj) {
            return ((User) obj).getJID().getRAW();
          }

          @Override
          public Object fromString(String str) {
            return alice;
          }
        });
    xstream.registerConverter(
        new SingleValueConverter() {
          @Override
          public boolean canConvert(Class type) {
            return type == ResourceTransportWrapper.class;
          }

          @Override
          public String toString(Object obj) {
            return ((ResourceTransportWrapper<?>) obj)
                .getResource()
                .getReferencePointRelativePath()
                .toString();
          }

          @Override
          public Object fromString(String str) {
            return new ResourceTransportWrapper<>(file);
          }
        });

    assertNotNull(ActivitiesExtension.PROVIDER);
    ShareSelectionActivity activity = new ShareSelectionActivity(alice, file, Action.EXCLUDE);

    ActivitiesExtension ext =
        new ActivitiesExtension("sess-1", Collections.singletonList(activity), 7);
    String xml = xstream.toXML(ext);
    assertTrue(xml.contains("shareSelection"));
    assertTrue(xml.contains("action=\"EXCLUDE\""));

    ActivitiesExtension decoded = (ActivitiesExtension) xstream.fromXML(xml);
    assertEquals(1, decoded.getActivities().size());
    ShareSelectionActivity roundTripped = (ShareSelectionActivity) decoded.getActivities().get(0);
    assertEquals(Action.EXCLUDE, roundTripped.getAction());
    assertEquals(alice, roundTripped.getSource());
    assertEquals(file, roundTripped.getResource());
  }

  private static void deleteRecursive(Path root) throws IOException {
    if (!Files.exists(root)) {
      return;
    }
    try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
      walk.sorted(java.util.Comparator.reverseOrder())
          .forEach(
              p -> {
                try {
                  Files.deleteIfExists(p);
                } catch (IOException ignored) {
                  // best effort cleanup
                }
              });
    }
  }
}
