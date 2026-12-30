package saros.ui.command_handlers;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IResource;
import saros.session.ISarosSession;
import saros.ui.util.CollaborationUtils;
import saros.ui.util.WizardUtils;
import saros.ui.util.selection.retriever.SelectionRetrieverFactory;

/**
 * Handles the addition of selected {@link IResource}s to the running {@link ISarosSession}.
 *
 * <p>When target containers are already selected, opens {@link saros.ui.dialogs.ShareResourcesDialog}
 * directly via {@link CollaborationUtils#addReferencePointsToSession(Set)} instead of showing a
 * redundant project-selection wizard page first.
 */
public class SessionAddSelectedResourcesHandler extends AbstractHandler {

  static Set<IContainer> extractTargetContainers(Collection<IResource> selectedResources) {
    Set<IContainer> targets = new LinkedHashSet<>();
    if (selectedResources == null) {
      return targets;
    }
    for (IResource resource : selectedResources) {
      if (resource == null) {
        continue;
      }
      IContainer target =
          resource instanceof IContainer ? (IContainer) resource : resource.getProject();
      if (target != null) {
        targets.add(target);
      }
    }
    return targets;
  }

  @Override
  public Object execute(ExecutionEvent event) throws ExecutionException {

    List<IResource> selectedResources =
        SelectionRetrieverFactory.getSelectionRetriever(IResource.class).getSelection();

    Set<IContainer> targetContainers = extractTargetContainers(selectedResources);
    if (!targetContainers.isEmpty()) {
      CollaborationUtils.addReferencePointsToSession(targetContainers);
      return null;
    }

    WizardUtils.openAddResourcesToSessionWizard(new HashSet<>(selectedResources));

    return null;
  }
}
