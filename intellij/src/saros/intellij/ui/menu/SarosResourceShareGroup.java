package saros.intellij.ui.menu;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.SarosPluginContext;
import saros.filesystem.IReferencePoint;
import saros.intellij.SarosComponent;
import saros.intellij.filesystem.IntellijReferencePoint;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/** Saros action group for the pop-up menu when right-clicking on a resource. */
public class SarosResourceShareGroup extends ActionGroup {
  @Inject private ISarosSessionManager sessionManager;

  @Inject private XMPPContactsService contactsService;

  @Override
  public @NotNull ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Override
  public void actionPerformed(@NotNull AnActionEvent e) {
    // do nothing when menu pops-up
  }

  @NotNull
  @Override
  public AnAction[] getChildren(@Nullable AnActionEvent e) {
    // This has to be initialized here, because doing it in the
    // constructor would be too early. The lifecycle is not
    // running yet when this class is instantiated.
    // To make the dependency injection work,
    // SarosPluginContext.initComponent has to be called here.
    if (sessionManager == null && contactsService == null) {
      SarosComponent.ensureInitialized();
      SarosPluginContext.initComponent(this);
    }

    if (e == null || !isSharableResource(e)) {
      return new AnAction[0];
    }

    ISarosSession activeSession = sessionManager.getSession();
    if (activeSession != null) {
      VirtualFile virtualFile = e.getData(CommonDataKeys.VIRTUAL_FILE);
      if (virtualFile != null && !isAlreadyShared(activeSession, virtualFile)) {
        return new AnAction[] {new AddReferencePointToSessionAction()};
      }
      return new AnAction[0];
    }

    List<XMPPContact> contacts = new ArrayList<>(contactsService.getAllContacts());
    contacts.sort(Comparator.comparing(contact -> contact.getBareJid().toString()));

    int userCount = 1;
    List<AnAction> list = new ArrayList<>();
    for (XMPPContact contact : contacts) {
      if (contact.getStatus().isOnline()) {
        list.add(new ShareWithUserAction(contact.getBareJid(), userCount));
        userCount++;
      }
    }

    return list.toArray(new AnAction[0]);
  }

  static boolean isAlreadyShared(
      @NotNull ISarosSession session, @NotNull VirtualFile candidateDir) {
    Path candidatePath = Paths.get(candidateDir.getPath()).normalize();
    for (IReferencePoint refPoint : session.getReferencePoints()) {
      if (refPoint instanceof IntellijReferencePoint) {
        VirtualFile sharedRoot = ((IntellijReferencePoint) refPoint).getVirtualFile();
        Path sharedPath = Paths.get(sharedRoot.getPath()).normalize();
        if (candidatePath.equals(sharedPath)
            || candidatePath.startsWith(sharedPath)
            || sharedPath.startsWith(candidatePath)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Returns whether the selected element is a sharable resource.
   *
   * <p>Any directory is sharable.
   *
   * @param e the action event
   * @return whether the selected element is a sharable resource
   */
  // TODO exclude excluded resources
  private boolean isSharableResource(AnActionEvent e) {
    VirtualFile virtualFile = e.getData(CommonDataKeys.VIRTUAL_FILE);

    return virtualFile != null && virtualFile.isDirectory();
  }
}
