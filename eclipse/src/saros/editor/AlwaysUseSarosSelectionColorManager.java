package saros.editor;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntFunction;
import org.apache.log4j.Logger;
import org.eclipse.core.resources.IFile;
import org.eclipse.jface.dialogs.IPageChangedListener;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.util.IPropertyChangeListener;
import org.eclipse.jface.util.PropertyChangeEvent;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.events.PaintEvent;
import org.eclipse.swt.events.PaintListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.TextLayout;
import org.eclipse.swt.graphics.TextStyle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IWindowListener;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.MultiPageEditorPart;
import org.eclipse.ui.texteditor.ITextEditor;
import saros.annotations.Component;
import saros.editor.annotations.SarosAnnotation;
import saros.editor.internal.EditorAPI;
import saros.filesystem.IReferencePoint;
import saros.filesystem.ResourceConverter;
import saros.preferences.EclipsePreferenceConstants;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.Startable;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.ui.util.SWTUtils;

/**
 * Optionally applies the user's configured Saros color (blended at the active selection tint
 * ratio) as the native selection background on open Eclipse {@link ITextEditor}s, even outside an
 * active Saros session. Disabled by default.
 */
@Component(module = "eclipse")
public final class AlwaysUseSarosSelectionColorManager implements Startable {

  private static final Logger log = Logger.getLogger(AlwaysUseSarosSelectionColorManager.class);
  public static final RGB DEFAULT_USER_RGB = new RGB(141, 206, 231);

  private final IPreferenceStore preferenceStore;
  private final Preferences preferences;
  private final ISarosSessionManager sessionManager;

  private final Set<IWorkbenchWindow> hookedWindows =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final WeakHashMap<StyledText, Color> appliedColors = new WeakHashMap<>();
  private final WeakHashMap<StyledText, Color> appliedFgColors = new WeakHashMap<>();
  private final WeakHashMap<StyledText, Color> originalBgColors = new WeakHashMap<>();
  private final WeakHashMap<StyledText, Color> originalFgColors = new WeakHashMap<>();
  private final WeakHashMap<StyledText, WeakReference<IEditorPart>> trackedWidgets =
      new WeakHashMap<>();
  private final WeakHashMap<StyledText, Listener> widgetListeners = new WeakHashMap<>();
  private final WeakHashMap<StyledText, PaintListener> syntaxPaintListeners = new WeakHashMap<>();
  private final Set<StyledText> pendingSkinReapply =
      Collections.newSetFromMap(new WeakHashMap<>());
  private final WeakHashMap<MultiPageEditorPart, IPageChangedListener> pageListeners =
      new WeakHashMap<>();

  private volatile boolean workbenchListenerRegistered;
  private boolean isApplying;

  /** Computed selection background and optional high-contrast foreground colors. */
  public static final class SelectionColorPair {
    public final RGB background;
    public final RGB foreground;

    public SelectionColorPair(RGB background, RGB foreground) {
      this.background = background;
      this.foreground = foreground;
    }
  }

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userColorChanged(User user) {
          if (user != null && user.isLocal()) {
            SWTUtils.runSafeSWTAsync(
                log, AlwaysUseSarosSelectionColorManager.this::refreshAllEditors);
          }
        }

        @Override
        public void resourcesAdded(IReferencePoint referencePoint) {
          SWTUtils.runSafeSWTAsync(
              log, AlwaysUseSarosSelectionColorManager.this::refreshAllEditors);
        }
      };

  private final ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {
        @Override
        public void sessionStarted(ISarosSession session) {
          if (session != null) {
            session.addListener(sessionListener);
          }
          SWTUtils.runSafeSWTAsync(
              log, AlwaysUseSarosSelectionColorManager.this::refreshAllEditors);
        }

        @Override
        public void sessionEnded(ISarosSession session, SessionEndReason reason) {
          if (session != null) {
            session.removeListener(sessionListener);
          }
          SWTUtils.runSafeSWTAsync(
              log, AlwaysUseSarosSelectionColorManager.this::refreshAllEditors);
        }
      };

  private final IPropertyChangeListener propertyListener =
      (PropertyChangeEvent event) -> {
        String prop = event.getProperty();
        if (EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS.equals(prop)
            || EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX.equals(prop)
            || PreferenceConstants.FAVORITE_SESSION_COLOR_HEX.equals(prop)
            || PreferenceConstants.FAVORITE_SESSION_COLOR_ID.equals(prop)
            || PreferenceConstants.HIGHLIGHT_TINT_PERCENT.equals(prop)) {
          SWTUtils.runSafeSWTAsync(log, this::refreshAllEditors);
        }
      };

  private final IPartListener2 partListener =
      new IPartListener2() {
        @Override
        public void partOpened(IWorkbenchPartReference partRef) {
          applyToPartRef(partRef);
        }

        @Override
        public void partActivated(IWorkbenchPartReference partRef) {
          applyToPartRef(partRef);
        }

        @Override
        public void partBroughtToTop(IWorkbenchPartReference partRef) {
          applyToPartRef(partRef);
        }

        @Override
        public void partVisible(IWorkbenchPartReference partRef) {
          applyToPartRef(partRef);
        }
      };

  private final IWindowListener windowListener =
      new IWindowListener() {
        @Override
        public void windowActivated(IWorkbenchWindow window) {
          hookWindow(window);
        }

        @Override
        public void windowDeactivated(IWorkbenchWindow window) {
          // NOP
        }

        @Override
        public void windowClosed(IWorkbenchWindow window) {
          unhookWindow(window);
        }

        @Override
        public void windowOpened(IWorkbenchWindow window) {
          hookWindow(window);
          refreshAllEditors();
        }
      };

  public AlwaysUseSarosSelectionColorManager(
      IPreferenceStore preferenceStore,
      Preferences preferences,
      ISarosSessionManager sessionManager) {
    this.preferenceStore = preferenceStore;
    this.preferences = preferences;
    this.sessionManager = sessionManager;
  }

  @Override
  public void start() {
    if (preferenceStore != null) {
      preferenceStore.addPropertyChangeListener(propertyListener);
    }
    if (sessionManager != null) {
      sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
      ISarosSession currentSession = sessionManager.getSession();
      if (currentSession != null) {
        currentSession.addListener(sessionListener);
      }
    }
    onWorkbenchReady();
  }

  /**
   * Ensures workbench window and part listeners are attached and reapplies selection colors across
   * all open editors. Safe to call during early startup and again once the workbench is ready.
   */
  public void onWorkbenchReady() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return;
    }
    Display display = SWTUtils.getDisplay();
    if (display == null || display.isDisposed()) {
      return;
    }
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          ensureWorkbenchHooked();
          refreshAllEditors();
        });
  }

  @Override
  public void stop() {
    if (preferenceStore != null) {
      preferenceStore.removePropertyChangeListener(propertyListener);
    }
    if (sessionManager != null) {
      ISarosSession currentSession = sessionManager.getSession();
      if (currentSession != null) {
        currentSession.removeListener(sessionListener);
      }
      sessionManager.removeSessionLifecycleListener(sessionLifecycleListener);
    }
    if (!PlatformUI.isWorkbenchRunning()) {
      return;
    }
    Display display = SWTUtils.getDisplay();
    if (display == null || display.isDisposed()) {
      return;
    }
    SWTUtils.runSafeSWTAsync(
        log,
        () -> {
          if (workbenchListenerRegistered && PlatformUI.isWorkbenchRunning()) {
            IWorkbench workbench = PlatformUI.getWorkbench();
            if (workbench != null) {
              workbench.removeWindowListener(windowListener);
            }
          }
          workbenchListenerRegistered = false;
          for (IWorkbenchWindow window : new ArrayList<>(hookedWindows)) {
            unhookWindow(window);
          }
          hookedWindows.clear();
          clearAll();
        });
  }

  private void ensureWorkbenchHooked() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return;
    }
    IWorkbench workbench = PlatformUI.getWorkbench();
    if (workbench == null) {
      return;
    }
    if (!workbenchListenerRegistered) {
      workbench.addWindowListener(windowListener);
      workbenchListenerRegistered = true;
    }
    for (IWorkbenchWindow window : workbench.getWorkbenchWindows()) {
      hookWindow(window);
    }
  }

  private void hookWindow(IWorkbenchWindow window) {
    if (window == null || !hookedWindows.add(window)) {
      return;
    }
    if (window.getPartService() != null) {
      window.getPartService().addPartListener(partListener);
    }
  }

  private void unhookWindow(IWorkbenchWindow window) {
    if (window == null || !hookedWindows.remove(window)) {
      return;
    }
    if (window.getPartService() != null) {
      window.getPartService().removePartListener(partListener);
    }
  }

  private void applyToPartRef(IWorkbenchPartReference partRef) {
    if (partRef == null) {
      return;
    }
    IWorkbenchPart part = partRef.getPart(false);
    if (part instanceof IEditorPart) {
      applyToEditor((IEditorPart) part);
    }
  }

  private void refreshAllEditors() {
    if (!PlatformUI.isWorkbenchRunning()) {
      return;
    }
    ensureWorkbenchHooked();
    boolean alwaysEnabled = isEnabled();
    boolean inSession = sessionManager != null && sessionManager.getSession() != null;
    if (!alwaysEnabled && !inSession) {
      clearAll();
      return;
    }
    IWorkbench workbench = PlatformUI.getWorkbench();
    if (workbench == null) {
      return;
    }
    for (IWorkbenchWindow window : workbench.getWorkbenchWindows()) {
      for (IWorkbenchPage page : window.getPages()) {
        for (IEditorReference ref : page.getEditorReferences()) {
          IEditorPart editor = ref.getEditor(false);
          if (editor != null) {
            applyToEditor(editor);
          }
        }
      }
    }
  }

  private void applyToEditor(IEditorPart editorPart) {
    if (editorPart == null) {
      return;
    }
    if (editorPart instanceof MultiPageEditorPart) {
      MultiPageEditorPart multi = (MultiPageEditorPart) editorPart;
      if (!pageListeners.containsKey(multi)) {
        IPageChangedListener listener = e -> applyToEditor(multi);
        multi.addPageChangedListener(listener);
        pageListeners.put(multi, listener);
      }
    }

    StyledText styledText = resolveStyledText(editorPart);
    if (styledText == null || styledText.isDisposed()) {
      return;
    }
    if (!shouldColorEditor(editorPart)) {
      restoreDefault(styledText);
      return;
    }

    if (isApplying) {
      return;
    }
    isApplying = true;
    try {
      Color bgColor = styledText.getBackground();
      RGB baseBg =
          (bgColor != null && !bgColor.isDisposed()) ? bgColor.getRGB() : new RGB(43, 45, 48);
      RGB accent = resolveLocalUserRgb();
      double ratio =
          preferences != null
              ? preferences.getSelectionBlendRatio()
              : SarosAnnotation.SELECTION_BLEND_RATIO;
      boolean overrideSyntax = isOverrideSyntaxEnabled();
      SelectionColorPair pair =
          computeSelectionColors(baseBg, accent, ratio, overrideSyntax);
      // Always keep a readable native selection foreground as fallback because SWT's
      // StyledText.getSelectionForeground() and TextLayout.drawInPixels() both substitute
      // SWT.COLOR_LIST_SELECTION_TEXT (white on Windows/Dark themes) whenever null is set,
      // and TextLayout.computeRuns() omits foreground attributes from selAttrList.
      // When overrideSyntax is false, syntaxPaintListeners repaint the selected slices
      // using the original StyleRange foreground colors over the tinted selection background.
      RGB fallbackFg =
          pair.foreground != null ? pair.foreground : computeContrastForeground(pair.background);

      Display display = styledText.getDisplay();
      boolean changed = false;

      Color oldBg = appliedColors.get(styledText);
      Color widgetBg = styledText.getSelectionBackground();
      Color widgetFg = styledText.getSelectionForeground();
      if (oldBg == null && !appliedFgColors.containsKey(styledText)) {
        // Capture Eclipse's original theme/editor selection colors before overriding them.
        // Never dispose these handles because they are owned by Eclipse/Display.
        originalBgColors.putIfAbsent(styledText, widgetBg);
        originalFgColors.putIfAbsent(styledText, widgetFg);
      }
      boolean bgAlreadyApplied =
          oldBg != null
              && !oldBg.isDisposed()
              && pair.background.equals(oldBg.getRGB())
              && widgetBg != null
              && !widgetBg.isDisposed()
              && pair.background.equals(widgetBg.getRGB());

      if (!bgAlreadyApplied) {
        Color tinted = new Color(display, pair.background);
        appliedColors.put(styledText, tinted);
        styledText.setSelectionBackground(tinted);
        if (oldBg != null && !oldBg.isDisposed()) {
          oldBg.dispose();
        }
        changed = true;
      }

      Color oldFg = appliedFgColors.get(styledText);
      boolean fgAlreadyApplied =
          oldFg != null
              && !oldFg.isDisposed()
              && fallbackFg.equals(oldFg.getRGB())
              && widgetFg != null
              && !widgetFg.isDisposed()
              && fallbackFg.equals(widgetFg.getRGB());
      if (!fgAlreadyApplied) {
        Color fg = new Color(display, fallbackFg);
        appliedFgColors.put(styledText, fg);
        styledText.setSelectionForeground(fg);
        if (oldFg != null && !oldFg.isDisposed()) {
          oldFg.dispose();
        }
        changed = true;
      }

      trackedWidgets.put(styledText, new WeakReference<>(editorPart));
      ensureWidgetListeners(styledText);

      if (overrideSyntax) {
        if (removeSyntaxPaintListener(styledText)) {
          changed = true;
        }
      } else {
        if (ensureSyntaxPaintListener(styledText)) {
          changed = true;
        }
      }

      if (changed) {
        styledText.redraw();
      }
    } finally {
      isApplying = false;
    }
  }

  private void ensureWidgetListeners(StyledText styledText) {
    if (widgetListeners.containsKey(styledText) || styledText.isDisposed()) {
      return;
    }
    Listener listener =
        event -> {
          if (event.type == SWT.Dispose) {
            disposeWidgetState(styledText);
            return;
          }
          if (event.type == SWT.Skin) {
            if (styledText.isDisposed() || !pendingSkinReapply.add(styledText)) {
              return;
            }
            // Run after E4 CSS finishes applying its own SWT.Skin styling.
            Display display = styledText.getDisplay();
            if (!display.isDisposed()) {
              display.asyncExec(
                  () -> {
                    pendingSkinReapply.remove(styledText);
                    if (!styledText.isDisposed()) {
                      reapplyForWidget(styledText);
                    }
                  });
            } else {
              pendingSkinReapply.remove(styledText);
            }
            return;
          }
          if (event.type == SWT.FocusIn) {
            if (!styledText.isDisposed()) {
              reapplyForWidget(styledText);
            }
          }
        };
    styledText.addListener(SWT.Skin, listener);
    styledText.addListener(SWT.FocusIn, listener);
    styledText.addListener(SWT.Dispose, listener);
    widgetListeners.put(styledText, listener);
  }

  private void reapplyForWidget(StyledText styledText) {
    WeakReference<IEditorPart> ref = trackedWidgets.get(styledText);
    IEditorPart editorPart = ref != null ? ref.get() : null;
    if (editorPart == null) {
      restoreDefault(styledText);
      return;
    }
    applyToEditor(editorPart);
  }

  private boolean ensureSyntaxPaintListener(StyledText styledText) {
    if (syntaxPaintListeners.containsKey(styledText) || styledText.isDisposed()) {
      return false;
    }
    PaintListener paintListener = event -> paintSyntaxPreservingSelection(styledText, event);
    styledText.addPaintListener(paintListener);
    syntaxPaintListeners.put(styledText, paintListener);
    return true;
  }

  private boolean removeSyntaxPaintListener(StyledText styledText) {
    PaintListener listener = syntaxPaintListeners.remove(styledText);
    if (listener == null) {
      return false;
    }
    if (!styledText.isDisposed()) {
      styledText.removePaintListener(listener);
    }
    return true;
  }

  private void paintSyntaxPreservingSelection(StyledText styledText, PaintEvent event) {
    if (styledText.isDisposed() || isOverrideSyntaxEnabled() || styledText.getBlockSelection()) {
      return;
    }
    if (styledText.getSelectionCount() <= 0) {
      return;
    }
    Color selBg = appliedColors.get(styledText);
    if (selBg == null || selBg.isDisposed()) {
      return;
    }
    int[] selRanges = styledText.getSelectionRanges();
    if (selRanges == null || selRanges.length < 2) {
      return;
    }

    int lineCount = styledText.getLineCount();
    if (lineCount <= 0) {
      return;
    }
    int firstVisibleLine = Math.max(0, styledText.getLineIndex(event.y));
    int lastVisibleLine = Math.min(lineCount - 1, styledText.getLineIndex(event.y + event.height));

    Color oldBg = event.gc.getBackground();
    Color oldFg = event.gc.getForeground();
    Font oldFont = event.gc.getFont();
    Rectangle oldClip = event.gc.getClipping();
    Font baseFont = styledText.getFont();
    Color baseFg = styledText.getForeground();
    Display display = styledText.getDisplay();
    Map<Integer, Font> derivedFonts = new HashMap<>();

    try {
      event.gc.setFont(baseFont);
      int[] tabStops = styledText.getTabStops();
      int[] effectiveTabs = tabStops;
      if (effectiveTabs == null || effectiveTabs.length == 0) {
        int spaceWidth = Math.max(1, event.gc.stringExtent(" ").x);
        effectiveTabs = new int[] {Math.max(1, styledText.getTabs()) * spaceWidth};
      }
      int wrapWidth =
          styledText.getWordWrap()
              ? Math.max(
                  1,
                  styledText.getClientArea().width
                      - styledText.getLeftMargin()
                      - styledText.getRightMargin())
              : -1;
      int lineSpacing = styledText.getLineSpacing();

      for (int lineNo = firstVisibleLine; lineNo <= lastVisibleLine; lineNo++) {
        String lineText = styledText.getLine(lineNo);
        int lineLen = lineText.length();
        if (lineLen <= 0) {
          continue;
        }
        int lineOffset = styledText.getOffsetAtLine(lineNo);
        int lineEnd = lineOffset + lineLen;

        TextLayout layout = null;
        try {
          for (int i = 0; i + 1 < selRanges.length; i += 2) {
            int selStart = selRanges[i];
            int selEnd = selStart + selRanges[i + 1];
            int sliceStart = Math.max(lineOffset, selStart);
            int sliceEnd = Math.min(lineEnd, selEnd);
            if (sliceStart >= sliceEnd) {
              continue;
            }

            if (layout == null) {
              layout = new TextLayout(display);
              layout.setText(lineText);
              layout.setFont(baseFont);
              layout.setTabs(effectiveTabs);
              layout.setSpacing(lineSpacing);
              if (wrapWidth > 0) {
                layout.setWidth(wrapWidth);
              }
              StyleRange[] styleRanges = styledText.getStyleRanges(lineOffset, lineLen);
              if (styleRanges != null) {
                for (StyleRange range : styleRanges) {
                  int rStart = Math.max(0, range.start - lineOffset);
                  int rEnd = Math.min(lineLen, range.start - lineOffset + range.length);
                  if (rStart >= rEnd) {
                    continue;
                  }
                  Font styleFont = range.font;
                  if (styleFont == null && range.fontStyle != SWT.NORMAL) {
                    styleFont =
                        derivedFonts.computeIfAbsent(
                            range.fontStyle,
                            styleBits -> {
                              FontData[] fd = baseFont.getFontData();
                              for (FontData d : fd) {
                                d.setStyle(d.getStyle() | styleBits);
                              }
                              return new Font(display, fd);
                            });
                  }
                  // Keep original foreground/font/decorations; omit background so Saros tint shows
                  TextStyle ts = new TextStyle(styleFont, range.foreground, null);
                  ts.underline = range.underline;
                  ts.underlineColor = range.underlineColor;
                  ts.underlineStyle = range.underlineStyle;
                  ts.strikeout = range.strikeout;
                  ts.strikeoutColor = range.strikeoutColor;
                  ts.rise = range.rise;
                  ts.metrics = range.metrics;
                  layout.setStyle(ts, rStart, rEnd - 1);
                }
              }
            }

            int relStart = sliceStart - lineOffset;
            int relEnd = sliceEnd - lineOffset;
            int lineStartX = styledText.getLocationAtOffset(lineOffset).x;
            int lineY = styledText.getLinePixel(lineNo);
            Rectangle sliceBounds = layout.getBounds(relStart, relEnd - 1);
            int drawHeight = Math.max(styledText.getLineHeight(sliceStart), sliceBounds.height);
            Rectangle sliceRect =
                new Rectangle(
                    lineStartX + sliceBounds.x,
                    lineY + sliceBounds.y,
                    Math.max(0, sliceBounds.width),
                    drawHeight);
            Rectangle effective = sliceRect.intersection(oldClip);
            if (effective.isEmpty()) {
              continue;
            }

            event.gc.setClipping(effective);
            event.gc.setBackground(selBg);
            event.gc.fillRectangle(effective);
            event.gc.setForeground(baseFg);
            layout.draw(event.gc, lineStartX, lineY);
          }
        } catch (RuntimeException e) {
          log.debug("Skipped syntax-preserving selection repaint for line " + lineNo, e);
        } finally {
          if (layout != null && !layout.isDisposed()) {
            layout.dispose();
          }
        }
      }
    } finally {
      for (Font f : derivedFonts.values()) {
        if (f != null && !f.isDisposed()) {
          f.dispose();
        }
      }
      if (!event.gc.isDisposed()) {
        event.gc.setClipping(oldClip);
        event.gc.setBackground(oldBg);
        event.gc.setForeground(oldFg);
        event.gc.setFont(oldFont);
      }
    }
  }

  private void disposeWidgetState(StyledText styledText) {
    pendingSkinReapply.remove(styledText);
    trackedWidgets.remove(styledText);
    widgetListeners.remove(styledText);
    syntaxPaintListeners.remove(styledText);
    originalBgColors.remove(styledText);
    originalFgColors.remove(styledText);
    Color oldBg = appliedColors.remove(styledText);
    Color oldFg = appliedFgColors.remove(styledText);
    if (oldBg != null && !oldBg.isDisposed()) {
      oldBg.dispose();
    }
    if (oldFg != null && !oldFg.isDisposed()) {
      oldFg.dispose();
    }
  }

  private void restoreDefault(StyledText styledText) {
    pendingSkinReapply.remove(styledText);
    trackedWidgets.remove(styledText);
    Listener listener = widgetListeners.remove(styledText);
    PaintListener paintListener = syntaxPaintListeners.remove(styledText);
    Color origBg = originalBgColors.remove(styledText);
    Color origFg = originalFgColors.remove(styledText);
    Color oldBg = appliedColors.remove(styledText);
    Color oldFg = appliedFgColors.remove(styledText);
    if (!styledText.isDisposed()) {
      if (listener != null) {
        styledText.removeListener(SWT.Skin, listener);
        styledText.removeListener(SWT.FocusIn, listener);
        styledText.removeListener(SWT.Dispose, listener);
      }
      if (paintListener != null) {
        styledText.removePaintListener(paintListener);
      }
      if (oldBg != null || oldFg != null) {
        styledText.setSelectionBackground(origBg != null && !origBg.isDisposed() ? origBg : null);
        styledText.setSelectionForeground(origFg != null && !origFg.isDisposed() ? origFg : null);
        // Re-sync E4 CSS styling after our listener has already been removed.
        styledText.reskin(SWT.NONE);
        styledText.redraw();
      }
    }
    if (oldBg != null && !oldBg.isDisposed()) {
      oldBg.dispose();
    }
    if (oldFg != null && !oldFg.isDisposed()) {
      oldFg.dispose();
    }
  }

  private void clearAll() {
    Set<StyledText> targets = new LinkedHashSet<>();
    targets.addAll(appliedColors.keySet());
    targets.addAll(appliedFgColors.keySet());
    targets.addAll(originalBgColors.keySet());
    targets.addAll(originalFgColors.keySet());
    targets.addAll(widgetListeners.keySet());
    targets.addAll(syntaxPaintListeners.keySet());
    targets.addAll(trackedWidgets.keySet());
    for (StyledText st : targets) {
      restoreDefault(st);
    }
    for (Map.Entry<MultiPageEditorPart, IPageChangedListener> entry :
        new ArrayList<>(pageListeners.entrySet())) {
      MultiPageEditorPart multi = entry.getKey();
      IPageChangedListener listener = entry.getValue();
      if (multi != null && listener != null) {
        try {
          multi.removePageChangedListener(listener);
        } catch (RuntimeException e) {
          log.debug("Could not remove page changed listener from multi-page editor", e);
        }
      }
    }
    pageListeners.clear();
    appliedColors.clear();
    appliedFgColors.clear();
    originalBgColors.clear();
    originalFgColors.clear();
    widgetListeners.clear();
    syntaxPaintListeners.clear();
    trackedWidgets.clear();
    pendingSkinReapply.clear();
  }

  private StyledText resolveStyledText(IEditorPart editorPart) {
    ITextViewer viewer = EditorAPI.getViewer(editorPart);
    if (viewer != null && viewer.getTextWidget() != null) {
      return viewer.getTextWidget();
    }
    ITextEditor textEditor = EditorAPI.getTextEditor(editorPart);
    if (textEditor == null) {
      return null;
    }
    Control control = textEditor.getAdapter(Control.class);
    return control instanceof StyledText ? (StyledText) control : null;
  }

  private boolean shouldColorEditor(IEditorPart editorPart) {
    if (isEnabled()) {
      return true;
    }
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session == null) {
      return false;
    }
    org.eclipse.core.resources.IResource res = EditorAPI.getEditorResource(editorPart);
    if (!(res instanceof IFile)) {
      return false;
    }
    saros.filesystem.IResource wrapped =
        ResourceConverter.convertToResource(session.getReferencePoints(), res);
    return wrapped != null && session.isShared(wrapped);
  }

  private boolean isEnabled() {
    return preferenceStore != null
        && preferenceStore.getBoolean(
            EclipsePreferenceConstants.ALWAYS_USE_SAROS_COLOR_FOR_SELECTIONS);
  }

  private boolean isOverrideSyntaxEnabled() {
    return preferenceStore == null
        || preferenceStore.getBoolean(EclipsePreferenceConstants.LOCAL_SELECTION_OVERRIDE_SYNTAX);
  }

  private RGB resolveLocalUserRgb() {
    String customHex = preferences != null ? preferences.getFavoriteColorHex() : "";
    RGB custom = SarosAnnotation.parseHexRgb(customHex);
    if (custom != null) {
      return custom;
    }

    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session != null && session.getLocalUser() != null) {
      Color userColor = null;
      try {
        userColor = SarosAnnotation.getUserColor(session.getLocalUser());
        if (userColor != null && !userColor.isDisposed()) {
          return userColor.getRGB();
        }
      } catch (RuntimeException ignored) {
        // Fall through to preference palette / default color
      } finally {
        if (userColor != null && !userColor.isDisposed()) {
          userColor.dispose();
        }
      }
    }

    int favoriteId =
        preferenceStore != null
            ? preferenceStore.getInt(PreferenceConstants.FAVORITE_SESSION_COLOR_ID)
            : -1;
    return selectFallbackUserRgb(
        customHex,
        favoriteId,
        colorId -> {
          Color paletteColor = null;
          try {
            paletteColor = SarosAnnotation.getUserColor(colorId);
            return paletteColor != null && !paletteColor.isDisposed()
                ? paletteColor.getRGB()
                : null;
          } catch (RuntimeException ignored) {
            return null;
          } finally {
            if (paletteColor != null && !paletteColor.isDisposed()) {
              paletteColor.dispose();
            }
          }
        });
  }

  /**
   * Resolves the local user's selection color outside a session: prefers {@code favoriteColorHex},
   * then the configured palette color ID via {@code paletteLookup}, and finally {@link
   * #DEFAULT_USER_RGB}.
   */
  public static RGB selectFallbackUserRgb(
      String favoriteColorHex, int favoriteColorId, IntFunction<RGB> paletteLookup) {
    RGB custom = SarosAnnotation.parseHexRgb(favoriteColorHex);
    if (custom != null) {
      return custom;
    }
    if (favoriteColorId >= 0 && favoriteColorId < SarosAnnotation.SIZE && paletteLookup != null) {
      RGB palette = paletteLookup.apply(favoriteColorId);
      if (palette != null) {
        return palette;
      }
    }
    return DEFAULT_USER_RGB;
  }

  /** Computes the blended selection background and optional high-contrast foreground color. */
  public static SelectionColorPair computeSelectionColors(
      RGB baseBg, RGB accent, double ratio, boolean overrideSyntax) {
    RGB blended = SarosAnnotation.blendRgb(baseBg, accent, ratio);
    RGB fg = overrideSyntax ? computeContrastForeground(blended) : null;
    return new SelectionColorPair(blended, fg);
  }

  /** Returns white or near-black foreground depending on perceived luminance of {@code bg}. */
  public static RGB computeContrastForeground(RGB bg) {
    double luminance = 0.299 * bg.red + 0.587 * bg.green + 0.114 * bg.blue;
    return luminance < 140.0 ? new RGB(255, 255, 255) : new RGB(24, 24, 24);
  }
}
