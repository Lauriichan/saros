package saros.intellij;

import static org.junit.Assert.assertEquals;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.openapi.extensions.PluginId;
import java.util.concurrent.atomic.AtomicInteger;
import org.easymock.EasyMock;
import org.junit.Test;

public class SarosDynamicPluginListenerTest {

  @Test
  public void testBeforePluginUnloadTriggersOnlyForSarosPlugin() {
    AtomicInteger unloadCount = new AtomicInteger();
    SarosDynamicPluginListener listener =
        new SarosDynamicPluginListener() {
          @Override
          void onUnload() {
            unloadCount.incrementAndGet();
          }
        };

    IdeaPluginDescriptor otherPlugin = EasyMock.createMock(IdeaPluginDescriptor.class);
    EasyMock.expect(otherPlugin.getPluginId()).andReturn(PluginId.getId("other.plugin"));
    IdeaPluginDescriptor sarosPlugin = EasyMock.createMock(IdeaPluginDescriptor.class);
    EasyMock.expect(sarosPlugin.getPluginId()).andReturn(PluginId.getId(SarosComponent.PLUGIN_ID));
    EasyMock.replay(otherPlugin, sarosPlugin);

    listener.beforePluginUnload(otherPlugin, true);
    assertEquals("Should ignore unrelated plugins", 0, unloadCount.get());

    listener.beforePluginUnload(sarosPlugin, true);
    assertEquals("Should trigger unload teardown for Saros plugin", 1, unloadCount.get());

    EasyMock.verify(otherPlugin, sarosPlugin);
  }
}
