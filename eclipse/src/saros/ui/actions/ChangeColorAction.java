package saros.ui.actions;

import java.util.List;
import org.apache.log4j.Logger;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.ui.ISelectionListener;
import org.eclipse.ui.IWorkbenchPart;
import saros.SarosPluginContext;
import saros.annotations.Component;
import saros.communication.InfoManager;
import saros.communication.InfoManager.InfoListener;
import saros.editor.annotations.SarosAnnotation;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.preferences.PreferenceConstants;
import saros.preferences.Preferences;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.ISessionListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.session.internal.SarosSession;
import saros.ui.ImageManager;
import saros.ui.Messages;
import saros.ui.util.SWTUtils;
import saros.ui.util.selection.SelectionUtils;
import saros.ui.util.selection.retriever.SelectionRetrieverFactory;
import saros.ui.wizards.ColorChooserWizard;

/**
 * This action opens a color dialog and checks whether the chosen color is different enough from
 * other colors. If yes, the new color will be sent to the sessionmembers If no, you can change a
 * new color or abort the process
 */
@Component(module = "action")
public final class ChangeColorAction extends Action implements Disposable {

  public static final String ACTION_ID = ChangeColorAction.class.getName();

  private static final Logger log = Logger.getLogger(ChangeColorAction.class);

  private ISelectionListener selectionListener =
      new ISelectionListener() {
        @Override
        public void selectionChanged(IWorkbenchPart part, ISelection selection) {
          updateEnablement();
        }
      };

  private final InfoListener remoteColorListener = this::handleRemoteInfoChanged;

  private final ISessionListener sessionListener =
      new ISessionListener() {
        @Override
        public void userJoined(User user) {
          ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
          if (session != null && user != null) {
            SWTUtils.runSafeSWTAsync(log, () -> syncUserColor(session, user, true));
          }
        }

        @Override
        public void userColorChanged(User user) {
          ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
          if (session != null && user != null) {
            // Do not re-fire userColorChanged here to avoid recursion.
            SWTUtils.runSafeSWTAsync(log, () -> syncUserColor(session, user, false));
          }
        }
      };

  private final ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {
        @Override
        public void sessionStarted(ISarosSession session) {
          if (session != null) {
            session.addListener(sessionListener);
            SWTUtils.runSafeSWTAsync(
                log,
                () -> {
                  syncAllUserColors(session);
                  updateToolbarSwatch();
                });
          } else {
            SWTUtils.runSafeSWTAsync(log, ChangeColorAction.this::updateToolbarSwatch);
          }
        }

        @Override
        public void sessionEnded(ISarosSession session, SessionEndReason reason) {
          if (session != null) {
            session.removeListener(sessionListener);
          }
          SWTUtils.runSafeSWTAsync(
              log,
              () -> {
                SarosAnnotation.resetColors();
                updateToolbarSwatch();
              });
        }
      };

  @Inject private ISarosSessionManager sessionManager;

  @Inject private Preferences preferences;

  @Inject private InfoManager infoManager;

  @Inject private XMPPContactsService contactsService;

  public ChangeColorAction() {
    super(Messages.ChangeColorAction_title);
    SarosPluginContext.initComponent(this);
    SarosAnnotation.configureColorSources(preferences, infoManager, contactsService, sessionManager);

    setId(ACTION_ID);
    setToolTipText(Messages.ChangeColorAction_tooltip);

    setImageDescriptor(
        ImageManager.getImageDescriptor("icons/elcl16/changecolor.png")); // $NON-NLS-1$

    SelectionUtils.getSelectionService().addSelectionListener(selectionListener);
    if (sessionManager != null) {
      sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
      ISarosSession existingSession = sessionManager.getSession();
      if (existingSession != null) {
        existingSession.addListener(sessionListener);
        SWTUtils.runSafeSWTAsync(log, () -> syncAllUserColors(existingSession));
      }
    }
    if (preferences != null && infoManager != null) {
      String savedHex = Preferences.normalizeHexColor(preferences.getFavoriteColorHex());
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, savedHex.isEmpty() ? null : savedHex);
    }
    if (infoManager != null) {
      infoManager.addInfoListener(remoteColorListener);
    }

    updateToolbarSwatch();
    updateEnablement();
  }

  public void updateEnablement() {
    setEnabled(true);
  }

  private void updateToolbarSwatch() {
    RGB rgb = null;
    if (preferences != null) {
      rgb = SarosAnnotation.parseHexRgb(preferences.getFavoriteColorHex());
    }
    if (rgb == null && sessionManager != null) {
      ISarosSession session = sessionManager.getSession();
      if (session != null && session.getLocalUser() != null) {
        rgb = SarosAnnotation.resolveCustomHexRgb(session.getLocalUser());
        if (rgb == null) {
          org.eclipse.swt.graphics.Color c = null;
          try {
            c = SarosAnnotation.getUserColor(session.getLocalUser().getColorID());
            rgb = c.getRGB();
          } catch (RuntimeException ignored) {
            // Fall back to default swatch icon
          } finally {
            if (c != null && !c.isDisposed()) {
              c.dispose();
            }
          }
        }
      }
    }
    if (rgb == null) {
      rgb = new RGB(141, 206, 231);
    }
    setImageDescriptor(createSwatchDescriptor(rgb));
  }

  private static ImageDescriptor createSwatchDescriptor(RGB rgb) {
    final RGB fill = rgb;
    final RGB border = new RGB(60, 64, 72);
    return new ImageDescriptor() {
      @Override
      public ImageData getImageData(int zoom) {
        return createSwatchData(fill, border);
      }
    };
  }

  private static ImageData createSwatchData(RGB fill, RGB border) {
    int size = 16;
    PaletteData palette = new PaletteData(0xFF0000, 0x00FF00, 0x0000FF);
    ImageData data = new ImageData(size, size, 24, palette);
    data.transparentPixel = palette.getPixel(new RGB(0, 0, 0));
    int fillPixel = palette.getPixel(fill.red == 0 && fill.green == 0 && fill.blue == 0 ? new RGB(1, 1, 1) : fill);
    int borderPixel = palette.getPixel(border);
    int min = 2;
    int max = size - 3;
    for (int y = min; y <= max; y++) {
      for (int x = min; x <= max; x++) {
        boolean corner =
            (x == min || x == max) && (y == min || y == max);
        if (corner) {
          continue;
        }
        boolean onEdge =
            x == min || x == max || y == min || y == max;
        data.setPixel(x, y, onEdge ? borderPixel : fillPixel);
      }
    }
    return data;
  }

  @Override
  public void run() {

    String initialHex = preferences != null ? preferences.getFavoriteColorHex() : "";
    ColorChooserWizard wizard = new ColorChooserWizard(initialHex);

    WizardDialog dialog = new WizardDialog(SWTUtils.getShell(), wizard);
    dialog.setHelpAvailable(false);

    dialog.setBlockOnOpen(true);
    dialog.create();

    if (dialog.open() != Window.OK) return;

    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;

    String hexColor = wizard.getChosenHexColor();
    int colorID = wizard.getChosenColor();

    if (preferences != null) {
      preferences.setFavoriteColorHex(hexColor);
    }
    if (infoManager != null) {
      infoManager.setLocalInfo(
          PreferenceConstants.USER_COLOR_HEX_KEY, hexColor.isEmpty() ? null : hexColor);
    }

    if (session != null) {
      int targetColorId = session.getLocalUser().getColorID();
      if (colorID >= 0 && colorID < SarosAnnotation.SIZE) {
        if (!session.getUnavailableColors().contains(colorID)) {
          session.changeColor(colorID);
          targetColorId = colorID;
        } else if (hexColor.isEmpty()) {
          MessageDialog.openInformation(
              SWTUtils.getShell(),
              Messages.ChangeColorAction_message_title,
              Messages.ChangeColorAction_message_text);
        }
      }

      if (!hexColor.isEmpty()) {
        SarosAnnotation.applyCustomColorToEditorsUi(hexColor, targetColorId);
      } else {
        SarosAnnotation.resetUserColorToDefault(targetColorId);
      }
      if (session instanceof SarosSession) {
        ((SarosSession) session).userColorChanged(session.getLocalUser());
      }
    }

    updateToolbarSwatch();
  }

  private void syncAllUserColors(ISarosSession session) {
    if (session == null) {
      return;
    }
    for (User user : session.getUsers()) {
      syncUserColor(session, user, true);
    }
  }

  private void syncUserColor(ISarosSession session, User user, boolean notifySession) {
    if (session == null || user == null) {
      return;
    }
    int colorId = user.getColorID();
    RGB customRgb = SarosAnnotation.resolveCustomHexRgb(user);
    if (customRgb != null) {
      String hex = String.format("#%02X%02X%02X", customRgb.red, customRgb.green, customRgb.blue);
      SarosAnnotation.applyCustomColorToEditorsUi(hex, colorId);
    } else {
      SarosAnnotation.resetUserColorToDefault(colorId);
    }
    if (notifySession && session instanceof SarosSession) {
      ((SarosSession) session).userColorChanged(user);
    }
  }

  private void handleRemoteInfoChanged(XMPPContact contact, String key, String value) {
    if (!PreferenceConstants.USER_COLOR_HEX_KEY.equals(key) || contact == null) {
      return;
    }

    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    if (session == null) {
      return;
    }

    String baseJid = contact.getBareJid().getBase();
    for (User user : session.getUsers()) {
      if (!user.isLocal() && baseJid.equalsIgnoreCase(user.getJID().getBase())) {
        int colorId = user.getColorID();
        SWTUtils.runSafeSWTAsync(
            log,
            () -> {
              if (value != null && !value.isEmpty()) {
                SarosAnnotation.applyCustomColorToEditorsUi(value, colorId);
              } else {
                SarosAnnotation.resetUserColorToDefault(colorId);
              }
              if (session instanceof SarosSession) {
                ((SarosSession) session).userColorChanged(user);
              }
            });
        break;
      }
    }
  }

  @Override
  public void dispose() {
    SelectionUtils.getSelectionService().removeSelectionListener(selectionListener);
    if (sessionManager != null) {
      ISarosSession existingSession = sessionManager.getSession();
      if (existingSession != null) {
        existingSession.removeListener(sessionListener);
      }
      sessionManager.removeSessionLifecycleListener(sessionLifecycleListener);
    }
    if (infoManager != null) {
      infoManager.removeInfoListener(remoteColorListener);
    }
  }
}
