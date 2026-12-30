package saros.intellij.ui;

import com.intellij.ide.plugins.PluginDetailsService;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import org.jetbrains.annotations.NotNull;
import saros.intellij.SarosComponent;
import saros.intellij.ui.views.SarosMainPanelView;

/** This factory is the starting point of UI of the Saros plugin. */
public class SarosToolWindowFactory implements ToolWindowFactory {

  @Override
  public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
    SarosComponent.ensureInitialized();

    SarosMainPanelView sarosMainPanelView = new SarosMainPanelView(project);

    PluginDetailsService.PluginDetails sarosPluginDetails =
        PluginDetailsService.getInstance().findDetails(PluginId.getId(SarosComponent.PLUGIN_ID));

    if (sarosPluginDetails == null) {
      throw new IllegalStateException(
          "Could not find Saros plugin using ID " + SarosComponent.PLUGIN_ID);
    }

    Content content =
        toolWindow
            .getContentManager()
            .getFactory()
            .createContent(sarosMainPanelView, sarosPluginDetails.getName(), false);
    Disposer.register(content, sarosMainPanelView);
    toolWindow.getContentManager().addContent(content);
  }
}
