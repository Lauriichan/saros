package saros.intellij;

import com.intellij.ide.plugins.DynamicPluginListener;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import org.jetbrains.annotations.NotNull;

/**
 * Handles dynamic plugin unload/update events so IntelliJ can install, disable, or update Saros
 * without requiring an IDE restart.
 */
public class SarosDynamicPluginListener implements DynamicPluginListener {

  @Override
  public void beforePluginUnload(
      @NotNull IdeaPluginDescriptor pluginDescriptor, boolean isUpdate) {
    if (!SarosComponent.PLUGIN_ID.equals(pluginDescriptor.getPluginId().getIdString())) {
      return;
    }

    onUnload();
  }

  void onUnload() {
    SarosComponent.shutdownForUnload();
  }
}
