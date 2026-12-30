package saros.intellij.context;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.project.Project;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.easymock.EasyMock;
import org.jetbrains.annotations.NotNull;
import org.junit.Test;
import saros.intellij.eventhandler.IApplicationEventHandler.ApplicationEventHandlerType;
import saros.intellij.eventhandler.IProjectEventHandler.ProjectEventHandlerType;

public class SharedIDEContextTest {

  private static Project mockProject(AtomicBoolean disposed) {
    Project project = EasyMock.createNiceMock(Project.class);
    EasyMock.expect(project.isDisposed()).andStubAnswer(disposed::get);
    EasyMock.replay(project);
    return project;
  }

  private static final class RecordingAppHandlers implements SharedIDEContext.AppHandlersHandle {
    int startCalls;
    int stopCalls;
    final List<Project> updatedProjects = new ArrayList<>();

    @Override
    public void start() {
      startCalls++;
    }

    @Override
    public void stop() {
      stopCalls++;
    }

    @Override
    public void setHandlersEnabled(@NotNull ApplicationEventHandlerType type, boolean enabled) {}

    @Override
    public void updateProject(@NotNull Project newProject) {
      updatedProjects.add(newProject);
    }
  }

  private static final class RecordingProjectHandlers
      implements SharedIDEContext.ProjectHandlersHandle {
    int startCalls;
    int stopCalls;
    final Map<ProjectEventHandlerType, Boolean> lastEnabled = new HashMap<>();

    @Override
    public void start() {
      startCalls++;
    }

    @Override
    public void stop() {
      stopCalls++;
    }

    @Override
    public void setHandlersEnabled(@NotNull ProjectEventHandlerType type, boolean enabled) {
      lastEnabled.put(type, enabled);
    }
  }

  @Test
  public void testRebindProjectPrunesDisposedOldProjectAndUpdatesAppHandlers() {
    AtomicBoolean p1Disposed = new AtomicBoolean(false);
    AtomicBoolean p2Disposed = new AtomicBoolean(false);
    Project p1 = mockProject(p1Disposed);
    Project p2 = mockProject(p2Disposed);

    RecordingAppHandlers appHandlers = new RecordingAppHandlers();
    Map<Project, RecordingProjectHandlers> projHandlers = new HashMap<>();

    SharedIDEContext ctx =
        new SharedIDEContext(
            p -> appHandlers,
            p -> projHandlers.computeIfAbsent(p, k -> new RecordingProjectHandlers()));

    ctx.setProject(p1);
    assertSame(p1, ctx.getProject());
    assertEquals(1, appHandlers.startCalls);
    assertEquals(1, projHandlers.get(p1).startCalls);

    // Simulate p1 being closed/disposed as part of "This window" reopening into p2.
    p1Disposed.set(true);
    ctx.rebindProject(p2);

    assertSame(p2, ctx.getProject());
    assertEquals(1, projHandlers.get(p1).stopCalls);
    assertEquals(1, projHandlers.get(p2).startCalls);
    assertTrue(appHandlers.updatedProjects.contains(p2));

    ctx.setProjectEventHandlersEnabled(ProjectEventHandlerType.DOCUMENT_MODIFICATION_HANDLER, false);
    assertFalse(
        ctx.areProjectEventHandlersEnabled(ProjectEventHandlerType.DOCUMENT_MODIFICATION_HANDLER));
    assertEquals(
        Boolean.FALSE,
        projHandlers
            .get(p2)
            .lastEnabled
            .get(ProjectEventHandlerType.DOCUMENT_MODIFICATION_HANDLER));
    // Disposed p1 was pruned and must not receive further enable/disable calls.
    assertFalse(
        projHandlers
            .get(p1)
            .lastEnabled
            .containsKey(ProjectEventHandlerType.DOCUMENT_MODIFICATION_HANDLER));

    ctx.dispose();
    assertEquals(1, appHandlers.stopCalls);
    assertEquals(1, projHandlers.get(p2).stopCalls);
  }

  @Test
  public void testMultiWindowAttachPropagateAndDetachPromotesRemainingProject() {
    AtomicBoolean p1Disposed = new AtomicBoolean(false);
    AtomicBoolean p2Disposed = new AtomicBoolean(false);
    Project p1 = mockProject(p1Disposed);
    Project p2 = mockProject(p2Disposed);

    RecordingAppHandlers appHandlers = new RecordingAppHandlers();
    Map<Project, RecordingProjectHandlers> projHandlers = new HashMap<>();

    SharedIDEContext ctx =
        new SharedIDEContext(
            p -> appHandlers,
            p -> projHandlers.computeIfAbsent(p, k -> new RecordingProjectHandlers()));

    ctx.setProject(p1);
    ctx.setProjectEventHandlersEnabled(ProjectEventHandlerType.VIEWPORT_CHANGE_HANDLER, false);
    ctx.attachProject(p2);

    assertSame(p1, ctx.getProject());
    assertEquals(1, projHandlers.get(p1).startCalls);
    assertEquals(1, projHandlers.get(p2).startCalls);
    // Newly attached p2 inherits desired false state immediately.
    assertEquals(
        Boolean.FALSE,
        projHandlers.get(p2).lastEnabled.get(ProjectEventHandlerType.VIEWPORT_CHANGE_HANDLER));

    ctx.setProjectEventHandlersEnabled(ProjectEventHandlerType.VIEWPORT_CHANGE_HANDLER, true);
    assertEquals(
        Boolean.TRUE,
        projHandlers.get(p1).lastEnabled.get(ProjectEventHandlerType.VIEWPORT_CHANGE_HANDLER));
    assertEquals(
        Boolean.TRUE,
        projHandlers.get(p2).lastEnabled.get(ProjectEventHandlerType.VIEWPORT_CHANGE_HANDLER));

    ctx.detachProject(p1);
    assertEquals(1, projHandlers.get(p1).stopCalls);
    assertEquals(0, projHandlers.get(p2).stopCalls);
    assertSame(p2, ctx.getProject());
    assertEquals(p2, appHandlers.updatedProjects.get(appHandlers.updatedProjects.size() - 1));

    ctx.dispose();
    assertEquals(1, projHandlers.get(p2).stopCalls);
  }
}
