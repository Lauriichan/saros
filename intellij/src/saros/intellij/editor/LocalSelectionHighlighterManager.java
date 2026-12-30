package saros.intellij.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.colors.EditorColors;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import saros.filesystem.IResource;
import saros.intellij.IntellijApplicationLifecycle;
import saros.intellij.SarosComponent;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.filesystem.VirtualFileConverter;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/**
 * Applies the local user's Saros selection colors directly onto each managed {@link EditorEx}'s
 * per-editor bound {@code EditorColorSchemeDelegate} (`myOwnColors`).
 *
 * <p>Verified via {@code javap} against IntelliJ 2026.3 ({@code IU-263.7307.200}):
 *
 * <ul>
 *   <li>{@code EditorPainter$Session.paintBackground()} reads {@code
 *       editor.getSelectionModel().getTextAttributes().getBackgroundColor()}, which is painted in
 *       its own pass after {@code RangeHighlighter} backgrounds.
 *   <li>{@code SelectionModelImpl.createSelectionAttributes(boolean)} reads {@link
 *       EditorColors#SELECTION_BACKGROUND_COLOR} (focused) and {@link
 *       EditorColors#SELECTION_BACKGROUND_COLOR_INACTIVE} (unfocused); {@link
 *       EditorColors#SELECTION_FOREGROUND_COLOR} is intentionally left untouched so IntelliJ always
 *       preserves native syntax highlighting inside selections.
 *   <li>{@code EditorColorSchemeDelegate.setColor(ColorKey, Color)} writes into {@code myOwnColors}
 *       and calls {@code SelectionModelImpl.reinitSettings()}; passing {@link
 *       AbstractColorsScheme#INHERITED_COLOR_MARKER} removes the override and restores the active
 *       theme cleanly without mutating the global color scheme.
 * </ul>
 */
public final class LocalSelectionHighlighterManager {

  private static final LocalSelectionHighlighterManager INSTANCE =
      new LocalSelectionHighlighterManager();

  private final Set<Editor> sharedEditors = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<Editor> coloredEditors = Collections.newSetFromMap(new IdentityHashMap<>());

  private Disposable listenerDisposable;

  private LocalSelectionHighlighterManager() {}

  @NotNull
  public static LocalSelectionHighlighterManager getInstance() {
    return INSTANCE;
  }

  /** Starts global editor and theme listeners (idempotent; safe for dynamic reloads). */
  public synchronized void start() {
    if (listenerDisposable != null) {
      return;
    }

    Application app = ApplicationManager.getApplication();
    if (app == null) {
      return;
    }

    EditorFactory editorFactory = EditorFactory.getInstance();
    if (editorFactory == null) {
      return;
    }

    Disposable disposable = Disposer.newDisposable("SarosLocalSelectionHighlighterManager");
    listenerDisposable = disposable;

    editorFactory.addEditorFactoryListener(
        new EditorFactoryListener() {
          @Override
          public void editorCreated(@NotNull EditorFactoryEvent event) {
            if (ColorManager.isAlwaysUseSarosColorForSelections()) {
              updateEditor(event.getEditor(), null);
            } else if (isSharedSessionEditor(event.getEditor())) {
              registerSharedEditor(event.getEditor());
            }
          }

          @Override
          public void editorReleased(@NotNull EditorFactoryEvent event) {
            Editor editor = event.getEditor();
            synchronized (LocalSelectionHighlighterManager.this) {
              sharedEditors.remove(editor);
              coloredEditors.remove(editor);
            }
          }
        },
        disposable);

    app.getMessageBus()
        .connect(disposable)
        .subscribe(EditorColorsManager.TOPIC, this::refreshAll);

    if (ColorManager.isAlwaysUseSarosColorForSelections()) {
      refreshAll(null);
    }
  }

  /** Stops all listeners and restores theme selection colors on every editor Saros modified. */
  public synchronized void stop() {
    Disposable disposable = listenerDisposable;
    listenerDisposable = null;
    if (disposable != null) {
      Disposer.dispose(disposable);
    }

    sharedEditors.clear();
    List<Editor> snapshot = new ArrayList<>(coloredEditors);
    coloredEditors.clear();
    for (Editor editor : snapshot) {
      runOnEdt(() -> restoreColorsInternal(editor));
    }
  }

  void registerSharedEditor(@NotNull Editor editor) {
    synchronized (this) {
      sharedEditors.add(editor);
    }
    updateEditor(editor, null);
  }

  void unregisterSharedEditor(@NotNull Editor editor) {
    synchronized (this) {
      sharedEditors.remove(editor);
    }
    if (ColorManager.isAlwaysUseSarosColorForSelections()) {
      updateEditor(editor, null);
    } else {
      runOnEdt(() -> restoreColorsInternal(editor));
    }
  }

  void clearSharedEditors() {
    List<Editor> previousShared;
    synchronized (this) {
      previousShared = new ArrayList<>(sharedEditors);
      sharedEditors.clear();
    }
    if (ColorManager.isAlwaysUseSarosColorForSelections()) {
      refreshAll(null);
    } else {
      for (Editor editor : previousShared) {
        runOnEdt(() -> restoreColorsInternal(editor));
      }
    }
  }

  /** Refreshes own-selection colors across all open and tracked editors immediately. */
  public void refreshAll() {
    refreshAll(null);
  }

  /** Refreshes own-selection colors using an optional updated base {@link EditorColorsScheme}. */
  public void refreshAll(@Nullable EditorColorsScheme newBaseScheme) {
    runOnEdt(
        () -> {
          boolean alwaysUse = ColorManager.isAlwaysUseSarosColorForSelections();
          Set<Editor> targets = Collections.newSetFromMap(new IdentityHashMap<>());
          synchronized (LocalSelectionHighlighterManager.this) {
            targets.addAll(sharedEditors);
            targets.addAll(coloredEditors);
          }

          if (alwaysUse) {
            EditorFactory editorFactory = EditorFactory.getInstance();
            if (editorFactory != null) {
              Collections.addAll(targets, editorFactory.getAllEditors());
            }
          }

          for (Editor editor : targets) {
            if (isManaged(editor)) {
              applyColorsInternal(editor, newBaseScheme);
            } else {
              restoreColorsInternal(editor);
            }
          }
        });
  }

  private boolean isManaged(@NotNull Editor editor) {
    if (ColorManager.isAlwaysUseSarosColorForSelections()) {
      return true;
    }
    synchronized (this) {
      return sharedEditors.contains(editor);
    }
  }

  private void updateEditor(@NotNull Editor editor, @Nullable EditorColorsScheme newBaseScheme) {
    runOnEdt(() -> applyColorsInternal(editor, newBaseScheme));
  }

  private void applyColorsInternal(
      @NotNull Editor editor, @Nullable EditorColorsScheme newBaseScheme) {
    if (editor.isDisposed() || !(editor instanceof EditorEx)) {
      synchronized (this) {
        coloredEditors.remove(editor);
      }
      return;
    }

    boolean alwaysUse = ColorManager.isAlwaysUseSarosColorForSelections();
    boolean isShared;
    synchronized (this) {
      isShared = sharedEditors.contains(editor);
    }
    if (!isShared && !alwaysUse) {
      restoreColorsInternal(editor);
      return;
    }

    EditorEx editorEx = (EditorEx) editor;
    EditorColorsScheme scheme = ensurePerEditorScheme(editorEx);
    if (scheme == null) {
      return;
    }

    EditorColorsScheme backgroundSource = newBaseScheme != null ? newBaseScheme : scheme;
    Color tintedSelectionBg =
        ColorManager.getLocalUserSelectionBackground(backgroundSource, alwaysUse);
    if (tintedSelectionBg == null) {
      restoreColorsInternal(editor);
      return;
    }

    scheme.setColor(EditorColors.SELECTION_BACKGROUND_COLOR, tintedSelectionBg);
    scheme.setColor(EditorColors.SELECTION_BACKGROUND_COLOR_INACTIVE, tintedSelectionBg);

    synchronized (this) {
      coloredEditors.add(editor);
    }
    editorEx.getContentComponent().repaint();
  }

  private void restoreColorsInternal(@NotNull Editor editor) {
    boolean wasColored;
    synchronized (this) {
      wasColored = coloredEditors.remove(editor);
    }
    if (!wasColored || editor.isDisposed() || !(editor instanceof EditorEx)) {
      return;
    }

    EditorEx editorEx = (EditorEx) editor;
    EditorColorsScheme scheme = editorEx.getColorsScheme();
    EditorColorsManager manager = EditorColorsManager.getInstance();
    if (scheme == null || (manager != null && scheme == manager.getGlobalScheme())) {
      return;
    }

    scheme.setColor(
        EditorColors.SELECTION_BACKGROUND_COLOR, AbstractColorsScheme.INHERITED_COLOR_MARKER);
    scheme.setColor(
        EditorColors.SELECTION_BACKGROUND_COLOR_INACTIVE,
        AbstractColorsScheme.INHERITED_COLOR_MARKER);
    editorEx.getContentComponent().repaint();
  }

  @Nullable
  private static EditorColorsScheme ensurePerEditorScheme(@NotNull EditorEx editorEx) {
    EditorColorsScheme scheme = editorEx.getColorsScheme();
    EditorColorsManager manager = EditorColorsManager.getInstance();
    if (manager != null && scheme == manager.getGlobalScheme()) {
      EditorColorsScheme bound = editorEx.createBoundColorSchemeDelegate(null);
      editorEx.setColorsScheme(bound);
      return bound;
    }
    return scheme;
  }

  private static boolean isSharedSessionEditor(@NotNull Editor editor) {
    if (!SarosComponent.isInitialized() || editor.isDisposed()) {
      return false;
    }
    try {
      ISarosSessionManager sessionManager =
          IntellijApplicationLifecycle.getInstance()
              .getSarosContext()
              .getComponent(ISarosSessionManager.class);
      ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
      if (session == null || session.getReferencePoints().isEmpty()) {
        return false;
      }
      VirtualFile vf = FileDocumentManager.getInstance().getFile(editor.getDocument());
      if (vf == null) {
        return false;
      }
      IResource res = VirtualFileConverter.convertToResource(session.getReferencePoints(), vf);
      return res != null && session.isShared(res);
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  private static void runOnEdt(@NotNull Runnable action) {
    Application app = ApplicationManager.getApplication();
    if (app == null || app.isDispatchThread()) {
      action.run();
    } else {
      app.invokeLater(action);
    }
  }
}
