package saros.intellij.ui;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.content.Content;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;
import saros.intellij.SarosComponent;
import saros.intellij.ui.chat.SarosChatPanel;
import saros.net.xmpp.JID;

/**
 * Dedicated {@code Saros Chat} tool window factory hosting {@link SarosChatPanel} so users can dock
 * and resize chat independently from the main {@code Saros} Contacts &amp; Session tool window.
 */
public class SarosChatToolWindowFactory implements ToolWindowFactory, DumbAware {

  public static final String TOOL_WINDOW_ID = "Saros Chat";

  private static final Map<Project, SarosChatPanel> PANELS = new ConcurrentHashMap<>();

  @Override
  public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
    SarosComponent.ensureInitialized();

    SarosChatPanel chatPanel = new SarosChatPanel(project);
    PANELS.put(project, chatPanel);

    Content content =
        toolWindow.getContentManager().getFactory().createContent(chatPanel, "", false);
    Disposer.register(content, chatPanel);
    Disposer.register(content, () -> PANELS.remove(project, chatPanel));
    toolWindow.getContentManager().addContent(content);
  }

  /** Shows the {@code Saros Chat} tool window and opens/focuses a 1-on-1 chat tab for {@code jid}. */
  public static void openSingleUserChat(
      @NotNull Project project, @NotNull JID contactJid, boolean activate) {
    if (project.isDisposed()) {
      return;
    }
    ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID);
    if (toolWindow != null) {
      Runnable open =
          () -> {
            SarosChatPanel panel = PANELS.get(project);
            if (panel != null) {
              panel.openSingleUserChat(contactJid);
            }
          };
      if (activate) {
        toolWindow.activate(open, true);
      } else {
        toolWindow.show(open);
      }
    }
  }

  /** Re-renders all open {@code Saros Chat} panels (e.g. after color or nickname change). */
  public static void refreshAllOpenChatPanels() {
    for (SarosChatPanel panel : PANELS.values()) {
      panel.refreshAllTabs();
    }
  }

  /** Clears cached project panels during dynamic plugin unload. */
  public static void clearPanelsForUnload() {
    PANELS.clear();
  }
}
