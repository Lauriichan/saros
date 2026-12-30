package saros.intellij.ui.chat;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.IdeBorderFactory;
import com.intellij.ui.JBColor;
import com.intellij.ui.SideBorder;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.BoxView;
import javax.swing.text.ComponentView;
import javax.swing.text.Element;
import javax.swing.text.IconView;
import javax.swing.text.LabelView;
import javax.swing.text.ParagraphView;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;
import org.apache.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jivesoftware.smackx.ChatState;
import saros.SarosPluginContext;
import saros.communication.chat.ChatElement;
import saros.communication.chat.IChat;
import saros.communication.chat.IChatListener;
import saros.communication.chat.IChatServiceListener;
import saros.communication.chat.muc.MultiUserChat;
import saros.communication.chat.muc.MultiUserChatPreferences;
import saros.communication.chat.muc.MultiUserChatService;
import saros.communication.chat.single.SingleUserChatService;
import saros.intellij.editor.colorstorage.ColorManager;
import saros.intellij.preferences.IntelliJPreferences;
import saros.intellij.ui.sounds.SoundPlayer;
import saros.intellij.ui.sounds.Sounds;
import saros.net.util.XMPPUtils;
import saros.net.xmpp.JID;
import saros.net.xmpp.contact.XMPPContact;
import saros.net.xmpp.contact.XMPPContactsService;
import saros.repackaged.picocontainer.annotations.Inject;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;
import saros.session.ISessionLifecycleListener;
import saros.session.SessionEndReason;
import saros.session.User;
import saros.util.ThreadUtils;

/**
 * Native IntelliJ chat panel supporting both Saros Session Chat (MUC via {@link
 * MultiUserChatService}) and 1-on-1 chats (via {@link SingleUserChatService}).
 */
public class SarosChatPanel extends JPanel implements Disposable {

  private static final Logger log = Logger.getLogger(SarosChatPanel.class);
  private static final String CARD_EMPTY = "EMPTY";
  private static final String CARD_TABS = "TABS";
  private static final DateTimeFormatter CLOCK_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
  private static final DateTimeFormatter DATE_CLOCK_FORMAT =
      DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

  static String formatTimestamp(@Nullable Date date) {
    LocalDateTime ldt =
        (date != null ? date : new Date())
            .toInstant()
            .atZone(ZoneId.systemDefault())
            .toLocalDateTime();
    LocalDate today = LocalDate.now();
    LocalDate msgDate = ldt.toLocalDate();
    if (msgDate.equals(today)) {
      return "Today " + ldt.format(CLOCK_FORMAT);
    } else if (msgDate.equals(today.minusDays(1))) {
      return "Yesterday " + ldt.format(CLOCK_FORMAT);
    }
    return ldt.format(DATE_CLOCK_FORMAT);
  }

  private final Project project;
  private final CardLayout cardLayout = new CardLayout();
  private final JPanel contentCards = new JPanel(cardLayout);
  private final JBTabbedPane tabbedPane = new JBTabbedPane();
  private final Map<IChat, ChatTab> tabs = new HashMap<>();

  @Inject private ISarosSessionManager sessionManager;
  @Inject private MultiUserChatService multiUserChatService;
  @Inject private SingleUserChatService singleUserChatService;
  @Inject private IntellijMUCNegotiationManager mucNegotiationManager;
  @Inject private IntelliJPreferences intellijPreferences;
  @Inject private XMPPContactsService contactsService;

  private volatile IChat activeSessionChat;

  private final ISessionLifecycleListener sessionLifecycleListener =
      new ISessionLifecycleListener() {
        @Override
        public void sessionStarted(ISarosSession newSarosSession) {
          connectSessionChatAsync(newSarosSession);
        }

        @Override
        public void sessionEnded(ISarosSession oldSarosSession, SessionEndReason reason) {
          IChat chat = activeSessionChat;
          activeSessionChat = null;
          if (chat != null) {
            ThreadUtils.runSafeAsync(
                "saros-muc-disconnect",
                log,
                () -> {
                  try {
                    multiUserChatService.destroyChat(chat);
                  } catch (RuntimeException e) {
                    log.debug("Failed to destroy session chat cleanly: " + e.getMessage());
                  }
                });
            UIUtil.invokeLaterIfNeeded(() -> closeTab(chat));
          }
        }
      };

  private final IChatServiceListener singleChatServiceListener =
      new IChatServiceListener() {
        @Override
        public void chatCreated(IChat chat, boolean createdLocally) {
          UIUtil.invokeLaterIfNeeded(() -> openChatTab(chat, createdLocally));
        }

        @Override
        public void chatDestroyed(IChat chat) {
          UIUtil.invokeLaterIfNeeded(() -> closeTab(chat));
        }

        @Override
        public void chatAborted(IChat chat, Optional<String> errorMessage) {
          log.warn("Chat aborted: " + errorMessage.orElse("unknown error"));
        }
      };

  private final IChatServiceListener multiChatServiceListener =
      new IChatServiceListener() {
        @Override
        public void chatCreated(IChat chat, boolean createdLocally) {
          UIUtil.invokeLaterIfNeeded(() -> openChatTab(chat, true));
        }

        @Override
        public void chatDestroyed(IChat chat) {
          UIUtil.invokeLaterIfNeeded(() -> closeTab(chat));
        }

        @Override
        public void chatAborted(IChat chat, Optional<String> errorMessage) {
          log.warn("Session chat aborted: " + errorMessage.orElse("MUC service unavailable"));
        }
      };

  public SarosChatPanel(@NotNull Project project) {
    super(new BorderLayout());
    this.project = project;

    Disposer.register(project, this);
    SarosPluginContext.initComponent(this);

    setBorder(IdeBorderFactory.createBorder(SideBorder.TOP));
    setBackground(UIUtil.getPanelBackground());

    JBLabel emptyLabel =
        new JBLabel(
            "<html><center>No active chats.<br/>Start a session or right-click an online contact → <b>Open Chat</b>.</center></html>",
            SwingConstants.CENTER);
    emptyLabel.setForeground(JBColor.GRAY);
    emptyLabel.setBorder(JBUI.Borders.empty(16));

    JPanel emptyPanel = new JPanel(new BorderLayout());
    emptyPanel.add(emptyLabel, BorderLayout.CENTER);

    contentCards.add(emptyPanel, CARD_EMPTY);
    contentCards.add(tabbedPane, CARD_TABS);
    add(contentCards, BorderLayout.CENTER);

    cardLayout.show(contentCards, CARD_EMPTY);

    sessionManager.addSessionLifecycleListener(sessionLifecycleListener);
    singleUserChatService.addChatServiceListener(singleChatServiceListener);
    multiUserChatService.addChatServiceListener(multiChatServiceListener);

    for (IChat existing : singleUserChatService.getChats()) {
      openChatTab(existing, false);
    }
    ISarosSession currentSession = sessionManager.getSession();
    if (currentSession != null) {
      connectSessionChatAsync(currentSession);
    }
  }

  private void connectSessionChatAsync(@NotNull ISarosSession session) {
    ThreadUtils.runSafeAsync(
        "saros-muc-connect",
        log,
        () -> {
          MultiUserChatPreferences prefs =
              session.isHost()
                  ? mucNegotiationManager.getOwnPreferences()
                  : mucNegotiationManager.getSessionPreferences();
          if (prefs == null || prefs.getService() == null) {
            log.info("Session chat unavailable: no MUC service configured on XMPP server.");
            return;
          }
          IChat chat = multiUserChatService.createChat(prefs);
          if (chat != null) {
            activeSessionChat = chat;
            UIUtil.invokeLaterIfNeeded(() -> openChatTab(chat, true));
          }
        });
  }

  /** Opens (or focuses) a 1-on-1 chat tab with the given contact JID. */
  public void openSingleUserChat(@NotNull JID contactJid) {
    try {
      IChat chat = singleUserChatService.createChat(contactJid);
      if (chat != null) {
        UIUtil.invokeLaterIfNeeded(() -> openChatTab(chat, true));
      }
    } catch (RuntimeException e) {
      log.warn("Could not open chat with " + contactJid + ": " + e.getMessage());
    }
  }

  private void openChatTab(@NotNull IChat chat, boolean focus) {
    if (project.isDisposed()) {
      return;
    }
    ChatTab existing = tabs.get(chat);
    if (existing != null) {
      if (focus) {
        tabbedPane.setSelectedComponent(existing);
      }
      return;
    }

    ChatTab tab = new ChatTab(chat);
    tabs.put(chat, tab);
    String title = getChatTitle(chat);
    int idx = tabbedPane.getTabCount();
    tabbedPane.addTab(title, tab);
    tabbedPane.setTabComponentAt(idx, createTabHeader(chat, title));

    cardLayout.show(contentCards, CARD_TABS);
    if (focus || tabbedPane.getTabCount() == 1) {
      tabbedPane.setSelectedComponent(tab);
    }
  }

  private Component createTabHeader(@NotNull IChat chat, @NotNull String title) {
    JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0));
    header.setOpaque(false);
    JBLabel label =
        new JBLabel(title, chat instanceof MultiUserChat ? AllIcons.Nodes.PpLib : AllIcons.General.User, SwingConstants.LEFT);
    header.add(label);

    if (!(chat instanceof MultiUserChat)) {
      JButton close = new JButton(AllIcons.Actions.Close);
      close.setBorder(JBUI.Borders.empty());
      close.setContentAreaFilled(false);
      close.setFocusable(false);
      close.setToolTipText("Close chat");
      close.addActionListener(e -> closeTab(chat));
      header.add(close);
    }
    return header;
  }

  private void closeTab(@NotNull IChat chat) {
    ChatTab tab = tabs.remove(chat);
    if (tab != null) {
      tab.dispose();
      tabbedPane.remove(tab);
    }
    if (tabs.isEmpty()) {
      cardLayout.show(contentCards, CARD_EMPTY);
    }
  }

  @NotNull
  private String getChatTitle(@NotNull IChat chat) {
    if (chat instanceof MultiUserChat) {
      return "Session Chat";
    }
    JID jid = chat.getParticipants().iterator().next();
    return saros.intellij.ui.util.IntellijDisplayNames.formatFullRemoteName(
        jid,
        intellijPreferences,
        contactsService,
        sessionManager != null ? sessionManager.getSession() : null);
  }

  private boolean isLocalSender(@Nullable JID jid, @Nullable IChat chat) {
    if (jid == null) {
      return false;
    }
    if (chat != null
        && chat.getJID() != null
        && chat.getJID().getBareJID().equals(jid.getBareJID())) {
      return true;
    }
    ISarosSession session = sessionManager != null ? sessionManager.getSession() : null;
    return session != null && session.getLocalUser().getJID().getBareJID().equals(jid.getBareJID());
  }

  @NotNull
  private String resolveDisplayName(@Nullable JID jid, @Nullable IChat chat) {
    if (jid == null) {
      return "Unknown";
    }
    if (isLocalSender(jid, chat)) {
      return intellijPreferences != null ? intellijPreferences.getLocalDisplayName() : "Me";
    }
    if (intellijPreferences != null) {
      String display = intellijPreferences.getDisplayName(jid, contactsService);
      if (display != null && !display.trim().isEmpty()) {
        return display;
      }
    }
    if (contactsService != null) {
      Optional<XMPPContact> contact = contactsService.getContact(jid.getBase());
      if (contact.isPresent()) {
        String display = contact.get().getDisplayableName();
        if (display != null && !display.trim().isEmpty()) {
          return display;
        }
      }
    }
    return XMPPUtils.getNickname(null, jid, jid.getBareJID().toString());
  }

  @NotNull
  private Color resolveSenderColor(@NotNull JID sender) {
    ISarosSession session = sessionManager.getSession();
    if (session != null) {
      for (User user : session.getUsers()) {
        if (user.getJID().equals(sender)
            || user.getJID().getBareJID().equals(sender.getBareJID())) {
          return ColorManager.getUserColor(user);
        }
      }
    }
    int idx = Math.abs(sender.getBase().hashCode()) % 5;
    return ColorManager.getDefaultPaletteColor(idx);
  }

  /** Re-renders all open chat tabs so updated colors and nicknames apply to existing messages. */
  public void refreshAllTabs() {
    UIUtil.invokeLaterIfNeeded(
        () -> {
          if (project.isDisposed()) {
            return;
          }
          for (ChatTab tab : tabs.values()) {
            tab.rerender();
            int idx = tabbedPane.indexOfComponent(tab);
            if (idx >= 0) {
              String title = getChatTitle(tab.chat);
              tabbedPane.setTitleAt(idx, title);
              tabbedPane.setTabComponentAt(idx, createTabHeader(tab.chat, title));
            }
          }
        });
  }

  @Override
  public void dispose() {
    sessionManager.removeSessionLifecycleListener(sessionLifecycleListener);
    singleUserChatService.removeChatServiceListener(singleChatServiceListener);
    multiUserChatService.removeChatServiceListener(multiChatServiceListener);
    for (ChatTab tab : tabs.values()) {
      tab.dispose();
    }
    tabs.clear();
  }

  private static final class RenderedEntry {
    final @Nullable JID sender;
    final @Nullable Date date;
    final @NotNull String text;
    final boolean isEvent;

    RenderedEntry(@Nullable JID sender, @Nullable Date date, @NotNull String text, boolean isEvent) {
      this.sender = sender;
      this.date = date;
      this.text = text;
      this.isEvent = isEvent;
    }
  }

  private final class ChatTab extends JPanel implements Disposable {
    private final IChat chat;
    private final JTextPane transcript =
        new JTextPane() {
          @Override
          public boolean getScrollableTracksViewportWidth() {
            return true;
          }
        };
    private final JBTextArea input = new JBTextArea(2, 20);
    private final List<RenderedEntry> entries = new ArrayList<>();
    private final IChatListener chatListener =
        new IChatListener() {
          @Override
          public void messageReceived(JID sender, String message) {
            if (!isLocalSender(sender, chat)) {
              SoundPlayer.playSound(Sounds.MESSAGE_RECEIVED);
            }
            UIUtil.invokeLaterIfNeeded(() -> appendMessage(sender, new Date(), message));
          }

          @Override
          public void stateChanged(JID jid, ChatState state) {
            // Ignored for compact UI
          }

          @Override
          public void connected(JID jid) {
            UIUtil.invokeLaterIfNeeded(
                () -> appendEvent(jid, new Date(), "joined."));
          }

          @Override
          public void disconnected(JID jid) {
            UIUtil.invokeLaterIfNeeded(
                () -> appendEvent(jid, new Date(), "left."));
          }
        };

    private ChatTab(@NotNull IChat chat) {
      super(new BorderLayout(0, JBUI.scale(4)));
      this.chat = chat;
      setBorder(JBUI.Borders.empty(4));

      transcript.setEditorKit(new WrapEditorKit());
      transcript.setEditable(false);
      transcript.setBackground(UIUtil.getTextFieldBackground());
      transcript.setBorder(JBUI.Borders.empty(4, 6));

      JBScrollPane scroll = new JBScrollPane(transcript);
      scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
      scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
      scroll.setBorder(IdeBorderFactory.createBorder(SideBorder.ALL));
      add(scroll, BorderLayout.CENTER);

      input.setLineWrap(true);
      input.setWrapStyleWord(true);
      input.getEmptyText().setText("Type a message… (Enter to send, Shift+Enter for newline)");
      input.addKeyListener(
          new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
              if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                if (e.isShiftDown()) {
                  e.consume();
                  input.insert("\n", input.getCaretPosition());
                } else {
                  e.consume();
                  sendCurrentMessage();
                }
              }
            }
          });

      JButton sendButton = new JButton("Send");
      sendButton.addActionListener(e -> sendCurrentMessage());

      JPanel inputPanel = new JPanel(new BorderLayout(JBUI.scale(6), 0));
      JBScrollPane inputScroll = new JBScrollPane(input);
      inputScroll.setBorder(IdeBorderFactory.createBorder(SideBorder.ALL));
      inputPanel.add(inputScroll, BorderLayout.CENTER);
      inputPanel.add(sendButton, BorderLayout.EAST);
      add(inputPanel, BorderLayout.SOUTH);

      for (ChatElement entry : chat.getHistory()) {
        switch (entry.getChatElementType()) {
          case MESSAGE:
            if (entry.getMessage() != null) {
              appendMessage(entry.getSender(), entry.getDate(), entry.getMessage());
            }
            break;
          case JOIN:
            appendEvent(entry.getSender(), entry.getDate(), "joined.");
            break;
          case LEAVE:
            appendEvent(entry.getSender(), entry.getDate(), "left.");
            break;
          case MESSAGERECEPTION:
            appendEvent(entry.getSender(), entry.getDate(), "received message.");
            break;
          case STATECHANGE:
          default:
            break;
        }
      }

      chat.addChatListener(chatListener);
    }

    private void sendCurrentMessage() {
      String text = input.getText();
      if (text == null || text.trim().isEmpty()) {
        return;
      }
      input.setText("");
      ThreadUtils.runSafeAsync(
          "saros-chat-send",
          log,
          () -> {
            try {
              chat.sendMessage(text);
              SoundPlayer.playSound(Sounds.MESSAGE_SENT);
            } catch (Exception e) {
              log.warn("Failed to send chat message: " + e.getMessage());
              UIUtil.invokeLaterIfNeeded(
                  () -> appendSystemNote("Failed to send message: " + e.getMessage()));
            }
          });
    }

    private void rerender() {
      transcript.setText("");
      for (RenderedEntry entry : entries) {
        if (entry.isEvent) {
          renderEvent(entry.sender, entry.date, entry.text);
        } else {
          renderMessage(entry.sender, entry.date, entry.text);
        }
      }
    }

    private void appendMessage(@Nullable JID sender, @Nullable Date date, @NotNull String text) {
      entries.add(new RenderedEntry(sender, date, text, false));
      renderMessage(sender, date, text);
    }

    private void renderMessage(@Nullable JID sender, @Nullable Date date, @NotNull String text) {
      StyledDocument doc = transcript.getStyledDocument();
      String time = formatTimestamp(date);
      String name = resolveDisplayName(sender, chat);
      Color senderColor = sender != null ? resolveSenderColor(sender) : JBColor.foreground();

      SimpleAttributeSet timeAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(timeAttr, JBColor.GRAY);
      StyleConstants.setFontSize(timeAttr, Math.max(10, transcript.getFont().getSize() - 1));

      SimpleAttributeSet nameAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(nameAttr, senderColor);
      StyleConstants.setBold(nameAttr, true);

      SimpleAttributeSet suffixAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(suffixAttr, JBColor.GRAY);

      SimpleAttributeSet msgAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(msgAttr, UIUtil.getLabelForeground());

      String suffix =
          sender != null && !isLocalSender(sender, chat)
              ? saros.intellij.ui.util.IntellijDisplayNames.getSuffix(
                  sender,
                  intellijPreferences,
                  contactsService,
                  sessionManager != null ? sessionManager.getSession() : null)
              : "";

      try {
        doc.insertString(doc.getLength(), "[" + time + "] ", timeAttr);
        doc.insertString(doc.getLength(), name, nameAttr);
        if (!suffix.isEmpty()) {
          doc.insertString(doc.getLength(), " " + suffix, suffixAttr);
        }
        doc.insertString(doc.getLength(), ": ", nameAttr);
        doc.insertString(doc.getLength(), text + "\n", msgAttr);
        transcript.setCaretPosition(doc.getLength());
      } catch (BadLocationException ignored) {
        // Safe to ignore
      }
    }

    private void appendEvent(@Nullable JID sender, @Nullable Date date, @NotNull String eventText) {
      entries.add(new RenderedEntry(sender, date, eventText, true));
      renderEvent(sender, date, eventText);
    }

    private void renderEvent(@Nullable JID sender, @Nullable Date date, @NotNull String eventText) {
      StyledDocument doc = transcript.getStyledDocument();
      String time = formatTimestamp(date);
      String name = resolveDisplayName(sender, chat);
      if (sender != null && !isLocalSender(sender, chat)) {
        String suffix =
            saros.intellij.ui.util.IntellijDisplayNames.getSuffix(
                sender,
                intellijPreferences,
                contactsService,
                sessionManager != null ? sessionManager.getSession() : null);
        if (!suffix.isEmpty()) {
          name = name + " " + suffix;
        }
      }

      SimpleAttributeSet timeAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(timeAttr, JBColor.GRAY);
      StyleConstants.setFontSize(timeAttr, Math.max(10, transcript.getFont().getSize() - 1));

      SimpleAttributeSet eventAttr = new SimpleAttributeSet();
      StyleConstants.setForeground(eventAttr, JBColor.GRAY);
      StyleConstants.setItalic(eventAttr, true);

      try {
        doc.insertString(doc.getLength(), "[" + time + "] ", timeAttr);
        doc.insertString(doc.getLength(), name + " " + eventText + "\n", eventAttr);
        transcript.setCaretPosition(doc.getLength());
      } catch (BadLocationException ignored) {
        // Safe to ignore
      }
    }

    private void appendSystemNote(@NotNull String text) {
      StyledDocument doc = transcript.getStyledDocument();
      SimpleAttributeSet attr = new SimpleAttributeSet();
      StyleConstants.setForeground(attr, JBColor.GRAY);
      StyleConstants.setItalic(attr, true);
      try {
        doc.insertString(doc.getLength(), text + "\n", attr);
        transcript.setCaretPosition(doc.getLength());
      } catch (BadLocationException ignored) {
        // Safe to ignore
      }
    }

    @Override
    public void dispose() {
      chat.removeChatListener(chatListener);
    }
  }

  /** Enables wrapping of long unbroken words/URLs at the viewport width in {@link JTextPane}. */
  private static final class WrapEditorKit extends StyledEditorKit {
    private static final ViewFactory FACTORY = new WrapViewFactory();

    @Override
    public ViewFactory getViewFactory() {
      return FACTORY;
    }
  }

  private static final class WrapViewFactory implements ViewFactory {
    @Override
    public View create(Element elem) {
      String kind = elem.getName();
      if (kind != null) {
        switch (kind) {
          case AbstractDocument.ContentElementName:
            return new WrapLabelView(elem);
          case AbstractDocument.ParagraphElementName:
            return new ParagraphView(elem);
          case AbstractDocument.SectionElementName:
            return new BoxView(elem, View.Y_AXIS);
          case StyleConstants.ComponentElementName:
            return new ComponentView(elem);
          case StyleConstants.IconElementName:
            return new IconView(elem);
          default:
            break;
        }
      }
      return new LabelView(elem);
    }
  }

  private static final class WrapLabelView extends LabelView {
    WrapLabelView(Element elem) {
      super(elem);
    }

    @Override
    public float getMinimumSpan(int axis) {
      if (axis == View.X_AXIS) {
        return 0;
      }
      return super.getMinimumSpan(axis);
    }
  }
}
