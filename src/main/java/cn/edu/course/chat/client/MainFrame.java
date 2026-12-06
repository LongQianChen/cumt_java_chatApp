package cn.edu.course.chat.client;

import cn.edu.course.chat.common.Frame;
import cn.edu.course.chat.common.MessageType;
import cn.edu.course.chat.common.Validation;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.DocumentFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.InputMethodListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static cn.edu.course.chat.client.ChatPalette.ACCENT;
import static cn.edu.course.chat.client.ChatPalette.CANVAS;
import static cn.edu.course.chat.client.ChatPalette.LINE;
import static cn.edu.course.chat.client.ChatPalette.MUTED;
import static cn.edu.course.chat.client.ChatPalette.PANEL;
import static cn.edu.course.chat.client.ChatPalette.SELECTED;
import static cn.edu.course.chat.client.ChatPalette.TEXT;
import static cn.edu.course.chat.client.ChatPalette.WHITE;

public final class MainFrame extends JFrame {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static final int MAX_PENDING = 128;
    private static final int MAX_SEARCH_MATCHES = 500;
    private static final DefaultHighlighter.DefaultHighlightPainter MATCH_PAINT =
            new DefaultHighlighter.DefaultHighlightPainter(new Color(0xFFD882));
    private final HistoryStore store;
    private final LocalAccounts accounts;
    private final ClientPreferences preferences;
    private final Set<String> friends = new TreeSet<>();
    private final Map<String, String> groups = new LinkedHashMap<>();
    private final Set<String> pinned = new HashSet<>();
    private final Map<String, String> drafts = new LinkedHashMap<>();
    private final Timer draftTimer = new Timer(500, event -> savePreferences());
    private final ConversationModel model = new ConversationModel();
    private final ExecutorService cleanup = Executors.newSingleThreadExecutor(runnable ->
            new Thread(runnable, "chat-window-cleanup"));
    private final JTextField localHostField;
    private final JTextField hostField;
    private final JTextField portField;
    private final JTextField nicknameField;
    private final JButton connectButton = ChatPalette.button("连接", false);
    private final JButton sendButton = ChatPalette.button("发送", true);
    private final JButton emojiButton = ChatPalette.button("表情", false);
    private final JLabel userLabel = new JLabel();
    private final JLabel onlineTitle = new JLabel("在线用户 · 0");
    private final JLabel stateLabel = new JLabel("未连接");
    private final JLabel endpointLabel = new JLabel("尚未建立连接");
    private final JLabel conversationLabel = new JLabel("公共聊天室");
    private final JLabel historyLabel = new JLabel("正在加载历史记录");
    private final JLabel feedbackLabel = new JLabel("Enter 发送，Shift+Enter 换行；双击在线用户打开私聊");
    private final DefaultListModel<String> conversationItems = new DefaultListModel<>();
    private final DefaultListModel<String> onlineItems = new DefaultListModel<>();
    private final JList<String> conversationList = new JList<>(conversationItems);
    private final JList<String> onlineList = new JList<>(onlineItems);
    private final DefaultListModel<String> friendItems = new DefaultListModel<>();
    private final JList<String> friendList = new JList<>(friendItems);
    private final JButton addFriendButton = ChatPalette.button("添加好友", false);
    private final JButton createGroupButton = ChatPalette.button("创建群聊", true);
    private final JButton removeFriendButton = ChatPalette.button("删除好友", false);
    private final TranscriptArea messagesArea = new TranscriptArea();
    private final JTextArea inputArea = new JTextArea(4, 30);
    private final JTextArea pendingArea = new JTextArea(2, 30);
    private final JTextField sessionQuery = new JTextField();
    private final JTextField messageQuery = new JTextField(12);
    private final JLabel searchCount = new JLabel();
    private final JButton nextMatch = ChatPalette.button("下一处", false);
    private final JPanel manualFields = ChatPalette.panel(new FlowLayout(FlowLayout.LEFT, 9, 7), PANEL);
    private final JScrollPane pendingScroll = ChatPalette.scroll(pendingArea, PANEL);
    private final List<Match> matches = new ArrayList<>();
    private Object matchHighlight;
    private int matchIndex;
    private final Set<String> online = new HashSet<>();
    private final List<Frame> notices = new ArrayList<>();
    private final Map<Long, Pending> pending = new LinkedHashMap<>();
    private final List<Pending> unconfirmed = new ArrayList<>();
    private final ArrayBlockingQueue<Runnable> uiEvents = new ArrayBlockingQueue<>(256);
    private final AtomicBoolean drainScheduled = new AtomicBoolean();
    private final AtomicBoolean deliveryOverloaded = new AtomicBoolean();
    private final AtomicReference<String> latestHistoryStatus = new AtomicReference<>();
    private final AtomicBoolean historyStatusScheduled = new AtomicBoolean();
    private volatile ChatConnection connection;
    private ChatConnection.State state = ChatConnection.State.DISCONNECTED;
    private String ownNickname = "";
    private String joinedHost = "";
    private int joinedPort;
    private volatile long generation;
    private boolean loading = true;
    private boolean preparing;
    private boolean fixedConnectionParameters;
    private volatile boolean closing;
    private boolean composing;
    private long lastCompositionCommit;
    private boolean rebuildingConversations;
    private boolean changingDraft;
    private boolean readingAccounts;
    private boolean preferencesDirty;
    private boolean preferencesSaving;

    public MainFrame(String localHost, String host, int port, String nickname, HistoryStore store) {
        this(localHost, host, port, nickname, store, null, null, ClientPreferences.State.empty());
    }

    public MainFrame(String localHost, String host, int port, String nickname, HistoryStore store,
                     LocalAccounts accounts, ClientPreferences preferences, ClientPreferences.State saved) {
        super(nickname.isEmpty() ? "青聊" : "青聊 · " + nickname);
        requireEdt();
        this.store = store;
        this.accounts = accounts;
        this.preferences = preferences;
        friends.addAll(saved.friends());
        pinned.addAll(saved.pinned());
        drafts.putAll(saved.drafts());
        groups.putAll(saved.groups());
        pinned.forEach(model::ensureConversation);
        drafts.keySet().forEach(model::ensureConversation);
        groups.keySet().forEach(model::ensureConversation);
        draftTimer.setRepeats(false);
        localHostField = new JTextField(localHost, 13);
        hostField = new JTextField(host, 13);
        portField = new JTextField(Integer.toString(port), 5);
        nicknameField = new JTextField(nickname, 10);
        ownNickname = nickname;
        localHostField.getAccessibleContext().setAccessibleName("客户端本地 IP");
        localHostField.setToolTipText("连接前绑定的本地 IPv4 地址，本地端口由系统分配");
        hostField.getAccessibleContext().setAccessibleName("服务端 IP");
        portField.getAccessibleContext().setAccessibleName("服务端端口");
        nicknameField.getAccessibleContext().setAccessibleName("昵称");
        conversationList.getAccessibleContext().setAccessibleName("会话列表");
        onlineList.getAccessibleContext().setAccessibleName("在线用户列表");
        friendList.getAccessibleContext().setAccessibleName("好友列表");
        messagesArea.getAccessibleContext().setAccessibleName("聊天记录");
        inputArea.getAccessibleContext().setAccessibleName("消息输入");
        pendingArea.getAccessibleContext().setAccessibleName("未确认消息");
        buildWindow();
        inputArea.setText(drafts.getOrDefault(model.active(), ""));
        wireActions();
        rebuildFriends();
        refreshControls();
    }

    private void buildWindow() {
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(850, 620));
        setSize(1180, 790);
        setLocationByPlatform(true);
        getContentPane().setBackground(PANEL);
        add(buildHeader(), BorderLayout.NORTH);

        conversationList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        onlineList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        conversationList.setBackground(PANEL);
        onlineList.setBackground(WHITE);
        conversationList.setCellRenderer(new ChatCell(true));
        onlineList.setCellRenderer(new ChatCell(false));
        conversationList.setFixedCellHeight(54);
        onlineList.setFixedCellHeight(42);

        sessionQuery.getAccessibleContext().setAccessibleName("会话搜索");
        messageQuery.getAccessibleContext().setAccessibleName("聊天记录搜索");
        ChatPalette.field(sessionQuery);
        ChatPalette.field(messageQuery);
        JLabel sessionsTitle = label("会话", 16, true, TEXT);
        JLabel queryLabel = label("搜索会话名称", 12, false, MUTED);
        queryLabel.setLabelFor(sessionQuery);
        JPanel sessionHeader = ChatPalette.panel(new BorderLayout(0, 7), PANEL);
        sessionHeader.setBorder(BorderFactory.createEmptyBorder(17, 15, 11, 16));
        JPanel sessionLabels = ChatPalette.panel(new GridLayout(0, 1, 0, 5), PANEL);
        sessionLabels.add(sessionsTitle);
        sessionLabels.add(queryLabel);
        sessionHeader.add(sessionLabels, BorderLayout.NORTH);
        sessionHeader.add(sessionQuery, BorderLayout.CENTER);
        JPanel sessionsPanel = ChatPalette.panel(new BorderLayout(), PANEL);
        sessionsPanel.setMinimumSize(new Dimension(155, 0));
        sessionsPanel.add(sessionHeader, BorderLayout.NORTH);
        sessionsPanel.add(ChatPalette.scroll(conversationList, PANEL), BorderLayout.CENTER);

        JPanel contactsPanel = ChatPalette.panel(new BorderLayout(), WHITE);
        contactsPanel.setPreferredSize(new Dimension(accounts == null ? 174 : 220, 0));
        contactsPanel.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, LINE));
        onlineTitle.setFont(ChatPalette.font(13, true));
        onlineTitle.setForeground(TEXT);
        onlineTitle.setBorder(BorderFactory.createEmptyBorder(20, 14, 10, 12));
        JPanel onlinePanel = ChatPalette.panel(new BorderLayout(), WHITE);
        onlinePanel.add(onlineTitle, BorderLayout.NORTH);
        onlinePanel.add(ChatPalette.scroll(onlineList, WHITE), BorderLayout.CENTER);
        JLabel contactTip = label("双击用户发起私聊", 11, false, MUTED);
        contactTip.setBorder(BorderFactory.createEmptyBorder(6, 12, 12, 8));
        onlinePanel.add(contactTip, BorderLayout.SOUTH);
        if (accounts == null) {
            contactsPanel.add(onlinePanel, BorderLayout.CENTER);
        } else {
            friendList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            friendList.setCellRenderer(new ChatCell(false));
            friendList.setFixedCellHeight(42);
            JPanel friendPanel = ChatPalette.panel(new BorderLayout(), WHITE);
            friendPanel.add(ChatPalette.scroll(friendList, WHITE), BorderLayout.CENTER);
            JPanel actions = ChatPalette.panel(new GridLayout(0, 1, 0, 4), WHITE);
            actions.setBorder(BorderFactory.createEmptyBorder(5, 8, 8, 8));
            actions.add(removeFriendButton);
            friendPanel.add(actions, BorderLayout.SOUTH);
            JTabbedPane tabs = new JTabbedPane();
            tabs.setFont(ChatPalette.font(13, true));
            tabs.addTab("好友", friendPanel);
            tabs.addTab("在线用户", onlinePanel);
            JPanel contactActions = ChatPalette.panel(new GridLayout(1, 2, 6, 0), WHITE);
            contactActions.setBorder(BorderFactory.createEmptyBorder(8, 8, 6, 8));
            contactActions.add(addFriendButton);
            contactActions.add(createGroupButton);
            contactsPanel.add(contactActions, BorderLayout.NORTH);
            contactsPanel.add(tabs, BorderLayout.CENTER);
        }

        inputArea.setLineWrap(true);
        inputArea.setWrapStyleWord(true);
        inputArea.setFont(new Font(Font.DIALOG, Font.PLAIN, 15));
        inputArea.setForeground(TEXT);
        inputArea.setBackground(WHITE);
        inputArea.setMargin(new Insets(8, 10, 6, 10));
        inputArea.setRows(3);
        pendingArea.setEditable(false);
        pendingArea.setLineWrap(true);
        pendingArea.setWrapStyleWord(true);
        pendingArea.setFont(ChatPalette.font(12, false));
        pendingArea.setBackground(PANEL);
        pendingArea.setForeground(new Color(0x805118));
        pendingArea.setMargin(new Insets(4, 10, 4, 10));
        pendingScroll.setPreferredSize(new Dimension(0, 52));
        pendingScroll.setVisible(false);

        JPanel composerActions = ChatPalette.panel(new BorderLayout(7, 0), WHITE);
        composerActions.add(emojiButton, BorderLayout.WEST);
        feedbackLabel.setFont(ChatPalette.font(11, false));
        feedbackLabel.setForeground(MUTED);
        feedbackLabel.setMinimumSize(new Dimension(0, 0));
        composerActions.add(feedbackLabel, BorderLayout.CENTER);
        composerActions.add(sendButton, BorderLayout.EAST);
        JPanel compose = ChatPalette.panel(new BorderLayout(0, 5), WHITE);
        compose.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LINE),
                BorderFactory.createEmptyBorder(7, 12, 9, 12)));
        compose.add(pendingScroll, BorderLayout.NORTH);
        compose.add(ChatPalette.scroll(inputArea, WHITE), BorderLayout.CENTER);
        compose.add(composerActions, BorderLayout.SOUTH);

        JPanel chat = ChatPalette.panel(new BorderLayout(), CANVAS);
        chat.setMinimumSize(new Dimension(375, 0));
        chat.add(buildConversationBar(), BorderLayout.NORTH);
        chat.add(ChatPalette.scroll(messagesArea, CANVAS), BorderLayout.CENTER);
        chat.add(compose, BorderLayout.SOUTH);
        JSplitPane work = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sessionsPanel, chat);
        work.setDividerLocation(208);
        work.setDividerSize(3);
        work.setContinuousLayout(true);
        work.setBorder(BorderFactory.createEmptyBorder());
        work.setBackground(LINE);
        JPanel workspace = ChatPalette.panel(new BorderLayout(), CANVAS);
        workspace.add(work, BorderLayout.CENTER);
        workspace.add(contactsPanel, BorderLayout.EAST);
        add(workspace, BorderLayout.CENTER);

        JPanel status = ChatPalette.panel(new BorderLayout(10, 0), PANEL);
        status.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, LINE),
                BorderFactory.createEmptyBorder(7, 14, 7, 14)));
        endpointLabel.setFont(ChatPalette.font(11, false));
        endpointLabel.setForeground(MUTED);
        historyLabel.setFont(ChatPalette.font(11, false));
        historyLabel.setForeground(MUTED);
        status.add(endpointLabel);
        status.add(historyLabel, BorderLayout.EAST);
        status.setToolTipText("本地资料：" + store.directory());
        add(status, BorderLayout.SOUTH);
        rebuildConversationList();
    }

    private JPanel buildHeader() {
        JPanel header = ChatPalette.panel(new BorderLayout(), WHITE);
        header.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE));
        JPanel brand = ChatPalette.panel(new FlowLayout(FlowLayout.LEFT, 10, 9), WHITE);
        brand.add(new JLabel(new Avatar("聊", ACCENT, 30)));
        brand.add(label("青聊", 17, true, TEXT));
        JPanel identity = ChatPalette.panel(new FlowLayout(FlowLayout.RIGHT, 10, 8), WHITE);
        userLabel.setFont(ChatPalette.font(13, true));
        userLabel.setForeground(TEXT);
        stateLabel.setFont(ChatPalette.font(12, true));
        stateLabel.setForeground(MUTED);
        identity.add(userLabel);
        identity.add(stateLabel);
        identity.add(connectButton);
        JPanel top = ChatPalette.panel(new BorderLayout(), WHITE);
        top.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 8));
        top.add(brand, BorderLayout.WEST);
        top.add(identity, BorderLayout.EAST);
        header.add(top, BorderLayout.CENTER);

        addField("客户端本地 IP", localHostField);
        addField("服务端 IP", hostField);
        addField("服务端端口", portField);
        addField("昵称", nicknameField);
        manualFields.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        header.add(manualFields, BorderLayout.SOUTH);
        return header;
    }

    private void addField(String caption, JTextField field) {
        JLabel fieldLabel = label(caption, 12, false, MUTED);
        fieldLabel.setLabelFor(field);
        ChatPalette.field(field);
        manualFields.add(fieldLabel);
        manualFields.add(field);
    }

    private JPanel buildConversationBar() {
        JPanel panel = ChatPalette.panel(new BorderLayout(4, 0), WHITE);
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE),
                BorderFactory.createEmptyBorder(8, 15, 8, 10)));
        conversationLabel.setFont(ChatPalette.font(16, true));
        conversationLabel.setForeground(TEXT);
        panel.add(conversationLabel, BorderLayout.CENTER);
        JPanel search = ChatPalette.panel(new FlowLayout(FlowLayout.RIGHT, 5, 0), WHITE);
        messageQuery.setToolTipText("搜索当前会话的消息，按 Enter 查看下一处");
        JLabel searchLabel = label("搜索消息", 12, false, MUTED);
        searchLabel.setLabelFor(messageQuery);
        searchCount.setFont(ChatPalette.font(11, false));
        searchCount.setForeground(MUTED);
        nextMatch.setVisible(false);
        search.add(searchLabel);
        search.add(messageQuery);
        search.add(searchCount);
        search.add(nextMatch);
        panel.add(search, BorderLayout.EAST);
        return panel;
    }

    private static JLabel label(String value, int size, boolean bold, Color color) {
        JLabel label = new JLabel(value);
        label.setFont(ChatPalette.font(size, bold));
        label.setForeground(color);
        return label;
    }

    private void wireActions() {
        connectButton.addActionListener(event -> {
            if (state == ChatConnection.State.CONNECTED || state == ChatConnection.State.CONNECTING) {
                connection.disconnect();
            } else if (!preparing) {
                connect();
            }
        });
        sendButton.addActionListener(event -> send());
        emojiButton.addActionListener(event -> showEmojiPicker());
        onTextChange(sessionQuery, this::rebuildConversationList);
        onTextChange(messageQuery, () -> updateMatches(true));
        if (preferences != null) {
            installDraftLimit();
            onDocumentChange(inputArea.getDocument(), this::draftChanged);
            installConversationMenu();
            addFriendButton.addActionListener(event -> showFriendPicker());
            createGroupButton.addActionListener(event -> showGroupCreator());
            removeFriendButton.addActionListener(event -> removeSelectedFriend());
            friendList.addListSelectionListener(event -> refreshControls());
            friendList.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent event) {
                    String friend = clickedItem(friendList, event);
                    if (event.getClickCount() == 2 && friend != null) {
                        selectConversation(friend);
                    }
                }
            });
        }
        nextMatch.addActionListener(event -> stepMatch());
        messageQuery.addActionListener(event -> stepMatch());
        installTranscriptMenu();
        inputArea.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send-message");
        inputArea.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                KeyEvent.SHIFT_DOWN_MASK), "insert-break");
        inputArea.getActionMap().put("send-message", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (!composing && System.nanoTime() - lastCompositionCommit > 150_000_000L) {
                    send();
                }
            }
        });
        inputArea.addInputMethodListener(new InputMethodListener() {
            @Override
            public void inputMethodTextChanged(InputMethodEvent event) {
                int count = event.getText() == null ? 0 : event.getText().getEndIndex()
                        - event.getText().getBeginIndex();
                composing = count > event.getCommittedCharacterCount();
                if (event.getCommittedCharacterCount() > 0) {
                    lastCompositionCommit = System.nanoTime();
                }
            }

            @Override
            public void caretPositionChanged(InputMethodEvent event) {
            }
        });
        conversationList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !rebuildingConversations
                    && conversationList.getSelectedValue() != null) {
                selectConversation(conversationList.getSelectedValue());
            }
        });
        onlineList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2) {
                    String nickname = onlineList.getSelectedValue();
                    if (nickname != null && !nickname.equals(ownNickname)) {
                        selectConversation(nickname);
                        refreshControls();
                        inputArea.requestFocusInWindow();
                    }
                }
            }
        });
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeWindow();
            }
        });
    }

    private static void onTextChange(JTextField field, Runnable update) {
        onDocumentChange(field.getDocument(), update);
    }

    private static void onDocumentChange(javax.swing.text.Document document, Runnable update) {
        document.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                update.run();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                update.run();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                update.run();
            }
        });
    }

    private static String clickedItem(JList<String> list, MouseEvent event) {
        Point point = event.getPoint();
        int row = list.locationToIndex(point);
        Rectangle bounds = row < 0 ? null : list.getCellBounds(row, row);
        return bounds != null && bounds.contains(point) ? list.getModel().getElementAt(row) : null;
    }

    private void rebuildFriends() {
        String selected = friendList.getSelectedValue();
        friendItems.clear();
        friends.forEach(friendItems::addElement);
        if (selected != null) {
            friendList.setSelectedValue(selected, true);
        }
    }

    private void showFriendPicker() {
        readingAccounts = true;
        refreshControls();
        new SwingWorker<List<LocalAccounts.RegisteredAccount>, Void>() {
            @Override
            protected List<LocalAccounts.RegisteredAccount> doInBackground() throws IOException {
                return accounts.registeredAccounts();
            }

            @Override
            protected void done() {
                readingAccounts = false;
                if (closing) {
                    return;
                }
                refreshControls();
                try {
                    List<String> candidates = get().stream().map(LocalAccounts.RegisteredAccount::name)
                            .filter(name -> online.contains(name) && !name.equals(ownNickname)
                                    && !friends.contains(name)).toList();
                    if (candidates.isEmpty()) {
                        feedback("当前没有可添加的账号", false);
                        return;
                    }
                    JList<String> choices = new JList<>(candidates.toArray(String[]::new));
                    choices.getAccessibleContext().setAccessibleName("可添加账号");
                    choices.setCellRenderer(new ChatCell(false));
                    choices.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
                    choices.setSelectedIndex(0);
                    var scroll = ChatPalette.scroll(choices, WHITE);
                    scroll.setPreferredSize(new Dimension(270, 190));
                    int answer = JOptionPane.showConfirmDialog(MainFrame.this, scroll, "添加好友",
                            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
                    if (answer == JOptionPane.OK_OPTION && !closing && choices.getSelectedValue() != null) {
                        if (friends.size() >= ClientPreferences.MAX_ITEMS) {
                            feedback("好友列表已满", true);
                            return;
                        }
                        String name = choices.getSelectedValue();
                        connection.requestFriend(name);
                        feedback("已向「" + name + "」发送好友请求，等待对方同意", false);
                    }
                } catch (ExecutionException failure) {
                    feedback("读取账号失败：" + errorMessage(failure), true);
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    feedback("读取账号已取消", true);
                }
            }
        }.execute();
    }

    private void showGroupCreator() {
        if (state != ChatConnection.State.CONNECTED) {
            feedback("连接后才能创建群聊", true);
            return;
        }
        List<String> candidates = online.stream().filter(name -> !name.equals(ownNickname)).sorted().toList();
        if (candidates.isEmpty()) {
            feedback("需要至少一位在线成员才能创建群聊", true);
            return;
        }
        JTextField groupName = new JTextField();
        groupName.setFont(ChatPalette.font(14, false));
        JList<String> members = new JList<>(candidates.toArray(String[]::new));
        members.setCellRenderer(new ChatCell(false));
        members.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        members.setVisibleRowCount(Math.min(7, candidates.size()));
        JPanel fields = ChatPalette.panel(new BorderLayout(0, 8), WHITE);
        fields.add(new JLabel("群名称"), BorderLayout.NORTH);
        fields.add(groupName, BorderLayout.CENTER);
        fields.add(ChatPalette.scroll(members, WHITE), BorderLayout.SOUTH);
        int answer = JOptionPane.showConfirmDialog(this, fields, "创建群聊",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION || closing) {
            return;
        }
        try {
            long requestId = connection.createGroup(groupName.getText(), members.getSelectedValuesList());
            pending.put(requestId, new Pending("GROUP_CREATE", groupName.getText(), false));
            refreshPending();
            feedback("正在创建群聊", false);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            feedback(exception.getMessage(), true);
        }
    }

    private void removeSelectedFriend() {
        String name = friendList.getSelectedValue();
        if (name != null && JOptionPane.showConfirmDialog(this, "删除好友「" + name + "」？",
                "删除好友", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION && !closing) {
            friends.remove(name);
            rebuildFriends();
            preferencesChanged();
            feedback("已删除好友：" + name, false);
        }
    }

    private void installConversationMenu() {
        conversationList.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { showMenu(event); }
            @Override public void mouseReleased(MouseEvent event) { showMenu(event); }

            private void showMenu(MouseEvent event) {
                if (!event.isPopupTrigger() || closing) {
                    return;
                }
                String key = clickedItem(conversationList, event);
                if (key == null || key.equals(ConversationModel.PUBLIC)) {
                    return;
                }
                JPopupMenu menu = new JPopupMenu();
                JMenuItem toggle = new JMenuItem(pinned.contains(key) ? "取消置顶" : "置顶会话");
                toggle.addActionListener(action -> {
                    if (!pinned.remove(key)) {
                        if (pinned.size() >= ClientPreferences.MAX_ITEMS) {
                            feedback("已达到可置顶会话数量", true);
                            return;
                        }
                        pinned.add(key);
                    }
                    rebuildConversationList();
                    preferencesChanged();
                });
                menu.add(toggle);
                menu.show(conversationList, event.getX(), event.getY());
            }
        });
    }

    private void selectConversation(String key) {
        if (!model.active().equals(key)) {
            model.select(key);
            changingDraft = true;
            try {
                inputArea.setText(drafts.getOrDefault(key, ""));
                inputArea.setCaretPosition(inputArea.getDocument().getLength());
            } finally {
                changingDraft = false;
            }
        }
        renderConversation();
        rebuildConversationList();
    }

    private void installDraftLimit() {
        ((AbstractDocument) inputArea.getDocument()).setDocumentFilter(new DocumentFilter() {
            @Override
            public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes)
                    throws BadLocationException {
                replace(bypass, offset, 0, text, attributes);
            }

            @Override
            public void replace(FilterBypass bypass, int offset, int length, String text, AttributeSet attributes)
                    throws BadLocationException {
                int added = text == null ? 0 : text.length();
                if (bypass.getDocument().getLength() - length + added <= ClientPreferences.MAX_DRAFT_CHARS) {
                    bypass.replace(offset, length, text, attributes);
                } else {
                    feedback("草稿已达到长度限制", true);
                }
            }
        });
    }

    private void draftChanged() {
        if (changingDraft || closing) {
            return;
        }
        String key = model.active();
        String text = inputArea.getText();
        if (text.isEmpty()) {
            drafts.remove(key);
        } else {
            if (!drafts.containsKey(key) && drafts.size() >= ClientPreferences.MAX_ITEMS) {
                drafts.remove(drafts.keySet().iterator().next());
            }
            drafts.put(key, text);
        }
        conversationList.repaint();
        preferencesChanged();
    }

    private void preferencesChanged() {
        preferencesDirty = true;
        draftTimer.restart();
    }

    private ClientPreferences.State preferencesState() {
        return new ClientPreferences.State(friends, pinned, drafts, groups);
    }

    private void savePreferences() {
        if (!preferencesDirty || preferencesSaving || closing) {
            return;
        }
        ClientPreferences.State snapshot = preferencesState();
        preferencesDirty = false;
        preferencesSaving = true;
        cleanup.execute(() -> {
            String error = null;
            try {
                preferences.save(snapshot);
            } catch (IOException failure) {
                error = failure.getMessage();
            }
            String failure = error;
            SwingUtilities.invokeLater(() -> {
                preferencesSaving = false;
                if (!closing && failure != null) {
                    preferencesDirty = true;
                    feedback("保存会话设置失败：" + failure, true);
                } else if (!closing && preferencesDirty) {
                    draftTimer.restart();
                }
            });
        });
    }

    private void showEmojiPicker() {
        JPopupMenu menu = new JPopupMenu();
        menu.setBorder(BorderFactory.createLineBorder(LINE));
        JPanel grid = ChatPalette.panel(new GridLayout(2, 5, 4, 4), WHITE);
        grid.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        for (String emoji : List.of("😀", "😂", "😊", "👍", "🎉", "❤️", "✨", "🤝", "👀", "💡")) {
            JButton cell = ChatPalette.button(emoji, false);
            cell.setFont(new Font(Font.DIALOG, Font.PLAIN, 18));
            cell.addActionListener(event -> {
                inputArea.replaceSelection(emoji);
                menu.setVisible(false);
                inputArea.requestFocusInWindow();
            });
            grid.add(cell);
        }
        menu.add(grid);
        menu.show(emojiButton, 0, -menu.getPreferredSize().height);
    }

    private void installTranscriptMenu() {
        messagesArea.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                showMenu(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                showMenu(event);
            }

            private void showMenu(MouseEvent event) {
                if (!event.isPopupTrigger()) {
                    return;
                }
                String selected = messagesArea.getSelectedText();
                if (selected == null || selected.isBlank()) {
                    return;
                }
                JPopupMenu menu = new JPopupMenu();
                JMenuItem copy = new JMenuItem("复制选中文字");
                copy.addActionListener(action -> {
                    try {
                        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected), null);
                    } catch (IllegalStateException unavailable) {
                        feedback("剪贴板暂时无法使用，请重试", true);
                    }
                });
                JMenuItem quote = new JMenuItem("引用选中文字");
                quote.setEnabled(inputArea.isEnabled());
                quote.addActionListener(action -> quoteSelection(selected));
                menu.add(copy);
                menu.add(quote);
                menu.show(messagesArea, event.getX(), event.getY());
            }
        });
    }

    private void quoteSelection(String selected) {
        String excerpt = selected.strip();
        int length = excerpt.codePointCount(0, excerpt.length());
        if (length > 240) {
            excerpt = excerpt.substring(0, excerpt.offsetByCodePoints(0, 240)) + "…";
        }
        inputArea.replaceSelection("引用：" + excerpt + "\n");
        inputArea.requestFocusInWindow();
    }

    public void showHistory(List<Frame> frames) {
        requireEdt();
        if (!store.nickname().isEmpty()) {
            ownNickname = store.nickname();
            nicknameField.setText(ownNickname);
            hostField.setText(store.host());
            portField.setText(Integer.toString(store.port()));
        }
        for (Frame frame : frames) {
            model.receive(frame, ownNickname, true);
        }
        store.olderConversations().forEach(model::markOlder);
        loading = false;
        rebuildConversationList();
        renderConversation();
        refreshControls();
    }

    public void setHistoryStatus(String text) {
        requireEdt();
        historyLabel.setText("记录状态：" + text);
        historyLabel.setToolTipText(text);
        boolean warning = text.contains("失败") || text.contains("暂停") || text.contains("损坏")
                || text.contains("异常") || text.contains("上限") || text.contains("截断");
        historyLabel.setForeground(warning ? new Color(170, 35, 35) : new Color(35, 90, 45));
    }

    public void publishHistoryStatus(String text) {
        latestHistoryStatus.set(text);
        if (historyStatusScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(() -> {
                historyStatusScheduled.set(false);
                if (!closing) {
                    setHistoryStatus(latestHistoryStatus.get());
                }
            });
        }
    }

    public void connectWithAssignedParameters() {
        requireEdt();
        fixedConnectionParameters = true;
        manualFields.setVisible(false);
        connect();
        refreshControls();
    }

    private void connect() {
        String localHost;
        String host;
        String nickname;
        int port;
        try {
            localHost = localHostField.getText().strip();
            host = hostField.getText().strip();
            port = Integer.parseInt(portField.getText().strip());
            nickname = Validation.nickname(nicknameField.getText());
            Validation.host(localHost);
            Validation.host(host);
            Validation.port(port);
        } catch (IllegalArgumentException exception) {
            feedback(exception.getMessage(), true);
            return;
        }
        nicknameField.setText(nickname);
        preparing = true;
        long attempt;
        synchronized (uiEvents) {
            attempt = ++generation;
            uiEvents.clear();
            deliveryOverloaded.set(false);
        }
        refreshControls();
        store.checkIdentity(host, port, nickname).whenComplete((ignored, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (closing || attempt != generation) {
                        return;
                    }
                    preparing = false;
                    if (error != null) {
                        feedback(errorMessage(error), true);
                        refreshControls();
                        return;
                    }
                    if (connection != null) {
                        ChatConnection previous = connection;
                        cleanup.execute(previous::close);
                    }
                    ownNickname = nickname;
                    joinedHost = host;
                    joinedPort = port;
                    connection = new ChatConnection(new ChatConnection.Listener() {
                        @Override
                        public void onState(ChatConnection.State next, String detail) {
                            deliver(attempt, () -> updateState(next, detail), true);
                        }

                        @Override
                        public void onFrame(Frame frame) {
                            deliver(attempt, () -> receive(frame), false);
                        }
                    });
                    state = ChatConnection.State.CONNECTING;
                    refreshControls();
                    connection.connect(localHost, host, port, nickname);
                }));
    }

    private void deliver(long attempt, Runnable action, boolean stateEvent) {
        synchronized (uiEvents) {
            if (closing || attempt != generation) {
                return;
            }
            if (!stateEvent && deliveryOverloaded.get()) {
                return;
            }
            Runnable delivery = () -> {
                if (!closing && attempt == generation) {
                    action.run();
                }
            };
            if (stateEvent && deliveryOverloaded.get()) {
                uiEvents.clear();
            }
            if (!uiEvents.offer(delivery)) {
                if (deliveryOverloaded.compareAndSet(false, true)) {
                    uiEvents.clear();
                    SwingUtilities.invokeLater(() -> {
                        if (!closing && attempt == generation) {
                            feedback("界面消息队列已满，连接正在关闭；部分消息未显示或保存", true);
                            connection.disconnect();
                        }
                    });
                }
                if (stateEvent) {
                    uiEvents.clear();
                    uiEvents.add(delivery);
                }
            }
        }
        scheduleDrain();
    }

    private void scheduleDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainEvents);
        }
    }

    private void drainEvents() {
        try {
            for (int count = 0; count < 16; count++) {
                Runnable action = uiEvents.poll();
                if (action == null) {
                    break;
                }
                action.run();
            }
        } finally {
            drainScheduled.set(false);
            if (!uiEvents.isEmpty()) {
                scheduleDrain();
            }
        }
    }

    private void updateState(ChatConnection.State next, String detail) {
        if (detail.contains("NICK_IN_USE")) {
            detail = fixedConnectionParameters ? "此昵称已在线，请退出另一个会话后重连" : "昵称已经被使用，请修改后连接";
        } else if (detail.contains("NICK_INVALID")) {
            detail = "昵称格式无效，请修改后连接";
        }
        if (next == ChatConnection.State.DISCONNECTED && deliveryOverloaded.get()) {
            detail = "界面消息队列已满，连接已断开；部分消息未显示或保存";
        }
        state = next;
        stateLabel.setText(switch (next) {
            case DISCONNECTED -> connection == null ? "未连接" : "已断开";
            case CONNECTING -> "连接中";
            case CONNECTED -> "已连接";
            case CLOSING -> "正在断开";
        });
        if (next == ChatConnection.State.CONNECTED) {
            String mode = joinedHost.startsWith("127.") ? "开发回环自测 · " : "";
            endpointLabel.setText(mode + "实际连接：" + connection.endpoint());
            store.bind(joinedHost, joinedPort, ownNickname).whenComplete((ignored, error) -> {
                if (error != null) {
                    publishHistoryStatus(errorMessage(error));
                }
            });
        }
        if (next == ChatConnection.State.DISCONNECTED) {
            online.clear();
            onlineItems.clear();
            pending.values().forEach(item -> unconfirmed.add(
                    new Pending(item.recipient(), item.text(), true)));
            pending.clear();
            while (unconfirmed.size() > MAX_PENDING) {
                unconfirmed.remove(0);
            }
            refreshPending();
            conversationList.repaint();
            endpointLabel.setText("已断开；在线列表已失效。" + detail);
        }
        feedback(detail, next == ChatConnection.State.DISCONNECTED);
        refreshControls();
    }

    private void receive(Frame frame) {
        switch (frame.type()) {
            case USER_LIST -> {
                online.clear();
                online.addAll(frame.users());
                onlineItems.clear();
                frame.users().forEach(onlineItems::addElement);
                conversationList.repaint();
                refreshControls();
            }
            case CHAT_EVENT -> {
                if (frame.requestId() > 0 && frame.from().equals(ownNickname)) {
                    pending.remove(frame.requestId());
                    refreshPending();
                    feedback("服务端已接受消息", false);
                }
                model.receive(frame, ownNickname, false);
                store.append(frame);
                rebuildConversationList();
                renderConversation();
            }
            case FRIEND_REQUEST -> receiveFriendRequest(frame);
            case FRIEND_DECISION -> receiveFriendDecision(frame);
            case GROUP_LIST -> receiveGroup(frame);
            case NOTICE -> {
                notices.add(frame);
                if (notices.size() > 500) {
                    notices.remove(0);
                }
                if (model.active().equals("PUBLIC")) {
                    renderConversation();
                }
            }
            case ERROR -> {
                Pending rejected = pending.remove(frame.requestId());
                if (rejected != null) {
                    if (rejected.recipient().equals(model.active()) && inputArea.getText().isEmpty()) {
                        inputArea.setText(rejected.text());
                    } else if (preferences != null && !rejected.recipient().equals(model.active())
                            && !drafts.containsKey(rejected.recipient()) && drafts.size() < ClientPreferences.MAX_ITEMS) {
                        drafts.put(rejected.recipient(), rejected.text());
                        preferencesChanged();
                        conversationList.repaint();
                    }
                }
                refreshPending();
                feedback(errorCode(frame.text()), true);
            }
            default -> {
            }
        }
    }

    private void receiveFriendRequest(Frame frame) {
        if (accounts == null || !frame.to().equals(ownNickname) || frame.from().isBlank()
                || friends.contains(frame.from())) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                "「" + frame.from() + "」请求添加你为好友，是否同意？", "好友请求",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        try {
            connection.decideFriendRequest(frame.from(), answer == JOptionPane.YES_OPTION);
            feedback(answer == JOptionPane.YES_OPTION ? "正在确认好友关系" : "已拒绝好友请求", false);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            feedback(exception.getMessage(), true);
        }
    }

    private void receiveFriendDecision(Frame frame) {
        if (frame.text().equals("ACCEPTED")) {
            String friend = frame.requestId() > 0 ? frame.to() : frame.from();
            if (!friend.equals(ownNickname) && friends.add(friend)) {
                rebuildFriends();
                preferencesChanged();
            }
            feedback("你和「" + friend + "」已成为好友", false);
        } else if (frame.text().equals("DECLINED")) {
            feedback(frame.requestId() > 0 ? "已拒绝「" + frame.to() + "」的好友请求"
                    : "「" + frame.from() + "」拒绝了好友请求", false);
        }
    }

    private void receiveGroup(Frame frame) {
        if (!frame.to().startsWith("GROUP:") || frame.from().isBlank()) {
            return;
        }
        String previous = groups.put(frame.to(), frame.from());
        model.ensureConversation(frame.to());
        if (!frame.to().equals(previous)) {
            preferencesChanged();
            rebuildConversationList();
            feedback("已加入群聊「" + frame.from() + "」", false);
        }
        if (frame.requestId() > 0) {
            Pending creating = pending.remove(frame.requestId());
            if (creating != null && creating.recipient().equals("GROUP_CREATE")) {
                selectConversation(frame.to());
                feedback("群聊「" + frame.from() + "」创建成功", false);
            }
        }
    }

    private void send() {
        if (!canSend()) {
            feedback(state == ChatConnection.State.CONNECTED ? "当前私聊对象已经离线" : "请连接服务端后发送", true);
            return;
        }
        if (pending.size() >= MAX_PENDING) {
            feedback("等待确认的消息达到 128 条，请等待服务端响应", true);
            return;
        }
        String text = inputArea.getText();
        try {
            Validation.text(text);
            long id = connection.send(model.active(), text);
            pending.put(id, new Pending(model.active(), text, false));
            inputArea.setText("");
            refreshPending();
            feedback("等待服务端确认", false);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            feedback(exception.getMessage(), true);
        }
    }

    private boolean canSend() {
        return !loading && !closing && state == ChatConnection.State.CONNECTED
                && (model.active().equals("PUBLIC") || model.active().startsWith("GROUP:")
                || online.contains(model.active()));
    }

    private void refreshControls() {
        boolean editable = !fixedConnectionParameters && !closing && !loading && !preparing
                && state == ChatConnection.State.DISCONNECTED;
        localHostField.setEnabled(editable);
        hostField.setEnabled(editable);
        portField.setEnabled(editable);
        nicknameField.setEnabled(editable);
        connectButton.setEnabled(!closing && !loading && !preparing && state != ChatConnection.State.CLOSING);
        connectButton.setText(preparing ? "检查资料中" : switch (state) {
            case DISCONNECTED -> "连接";
            case CONNECTING -> "取消连接";
            case CONNECTED -> "断开";
            case CLOSING -> "正在断开";
        });
        sendButton.setEnabled(canSend());
        emojiButton.setEnabled(!closing);
        inputArea.setEnabled(!closing);
        userLabel.setText(ownNickname);
        setTitle(ownNickname.isEmpty() ? "青聊" : "青聊 · " + ownNickname);
        stateLabel.setForeground(state == ChatConnection.State.CONNECTED ? ACCENT : MUTED);
        onlineTitle.setText("在线用户 · " + online.size());
        if (accounts != null) {
            addFriendButton.setEnabled(!closing && !readingAccounts);
            createGroupButton.setEnabled(!closing && state == ChatConnection.State.CONNECTED);
            removeFriendButton.setEnabled(!closing && friendList.getSelectedValue() != null);
            friendList.repaint();
        }
        String active = model.active();
        conversationLabel.setText(active.equals("PUBLIC") ? "公共聊天室"
                : active.startsWith("GROUP:") ? "群聊 · " + groups.getOrDefault(active, "群聊")
                : "私聊 · " + active + (online.contains(active) ? "" : "（对方离线）"));
    }

    private void rebuildConversationList() {
        rebuildingConversations = true;
        conversationItems.clear();
        String query = sessionQuery.getText().strip().toLowerCase(Locale.ROOT);
        model.conversations().stream()
                .filter(key -> conversationName(key).toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparingInt(key -> key.equals(ConversationModel.PUBLIC) ? 0 : pinned.contains(key) ? 1 : 2))
                .forEach(conversationItems::addElement);
        conversationList.setSelectedValue(model.active(), true);
        rebuildingConversations = false;
    }

    private String conversationName(String key) {
        if (key.equals(ConversationModel.PUBLIC)) {
            return "公共聊天室";
        }
        return key.startsWith("GROUP:") ? groups.getOrDefault(key, "群聊") : key;
    }

    private void renderConversation() {
        List<Frame> frames = new ArrayList<>(model.messages(model.active()));
        if (model.active().equals("PUBLIC")) {
            frames.addAll(notices);
        }
        frames.sort(Comparator.comparingLong(Frame::serverTime));
        StringBuilder text = new StringBuilder();
        List<TranscriptArea.Card> cards = new ArrayList<>();
        int begin = Math.max(0, frames.size() - 500);
        if (model.hasOlder(model.active()) || begin > 0) {
            text.append("当前会话仅显示最近 500 条记录。\n\n");
        }
        for (int index = begin; index < frames.size(); index++) {
            Frame frame = frames.get(index);
            int start = text.length();
            boolean notice = frame.type() == MessageType.NOTICE;
            boolean self = frame.from().equals(ownNickname);
            StringBuilder heading = new StringBuilder();
            if (model.isHistorical(frame.messageId())) {
                heading.append("[历史记录] ");
            }
            heading.append(TIME.format(Instant.ofEpochMilli(frame.serverTime()))).append("  ");
            if (notice) {
                heading.append("[系统]");
            } else {
                heading.append(self ? "[自己] " : "[对方] ").append(frame.from());
            }
            text.append(heading).append('\n').append(frame.text());
            if (!notice) {
                cards.add(new TranscriptArea.Card(start, text.length(), heading.toString(), frame.text(),
                        self ? ChatPalette.SELF : WHITE));
            }
            text.append("\n\n");
        }
        if (text.isEmpty()) {
            text.append("暂无消息");
        }
        messagesArea.display(text.toString(), cards);
        if (messageQuery.getText().isBlank()) {
            messagesArea.setCaretPosition(messagesArea.getDocument().getLength());
        }
        updateMatches(false);
        refreshControls();
    }

    private void updateMatches(boolean jump) {
        clearMatchHighlight();
        matches.clear();
        String query = messageQuery.getText().strip();
        if (query.isEmpty()) {
            searchCount.setText("");
            nextMatch.setVisible(false);
            return;
        }
        Matcher matcher = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(messagesArea.getText());
        while (matches.size() < MAX_SEARCH_MATCHES && matcher.find()) {
            matches.add(new Match(matcher.start(), matcher.end()));
        }
        matchIndex = jump ? 0 : Math.min(matchIndex, Math.max(0, matches.size() - 1));
        nextMatch.setVisible(!matches.isEmpty());
        if (matches.isEmpty()) {
            searchCount.setText("无结果");
        } else {
            showMatch(jump);
        }
    }

    private void stepMatch() {
        if (!matches.isEmpty()) {
            matchIndex = (matchIndex + 1) % matches.size();
            showMatch(true);
        }
    }

    private void showMatch(boolean jump) {
        clearMatchHighlight();
        Match match = matches.get(matchIndex);
        searchCount.setText((matchIndex + 1) + "/" + matches.size() + (matches.size() == MAX_SEARCH_MATCHES ? "+" : ""));
        try {
            matchHighlight = messagesArea.getHighlighter().addHighlight(match.start(), match.end(), MATCH_PAINT);
            if (jump) {
                Rectangle2D visible = messagesArea.modelToView2D(match.start());
                if (visible != null) {
                    messagesArea.scrollRectToVisible(visible.getBounds());
                }
            }
        } catch (BadLocationException failure) {
            throw new IllegalStateException("搜索结果的位置无效", failure);
        }
    }

    private void clearMatchHighlight() {
        if (matchHighlight != null) {
            messagesArea.getHighlighter().removeHighlight(matchHighlight);
            matchHighlight = null;
        }
    }

    private void refreshPending() {
        StringBuilder text = new StringBuilder();
        if (!unconfirmed.isEmpty()) {
            text.append("未确认消息保留最近 128 条，重连后不会自动重发。\n");
        }
        List<Pending> items = new ArrayList<>(unconfirmed);
        items.addAll(pending.values());
        for (Pending item : items) {
            text.append(item.unconfirmed() ? "[未确认，可能未送达] " : "[等待服务端确认] ")
                    .append(item.recipient().equals("PUBLIC") ? "公共聊天室" : item.recipient())
                    .append("：").append(item.text()).append('\n');
        }
        pendingArea.setText(text.toString());
        pendingScroll.setVisible(!text.isEmpty());
    }

    private final class ChatCell extends DefaultListCellRenderer {
        private final boolean conversation;
        private boolean selected;

        private ChatCell(boolean conversation) {
            this.conversation = conversation;
            setIconTextGap(10);
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean selected, boolean focused) {
            super.getListCellRendererComponent(list, value, index, selected, focused);
            this.selected = selected;
            String key = (String) value;
            boolean lobby = key.equals("PUBLIC");
            boolean group = key.startsWith("GROUP:");
            boolean here = online.contains(key);
            setIcon(new Avatar(lobby || group ? "群" : firstSymbol(key),
                    lobby || group || here ? ACCENT : new Color(0x75877F), conversation ? 32 : 26));
            String name = conversation ? conversationName(key) : key;
            String state = conversation ? (lobby || group || here ? "" : "（离线）")
                    : (key.equals(ownNickname) ? "（自己）" : here ? "" : "（离线）");
            int unread = conversation ? model.unread(key) : 0;
            String marker = conversation && pinned.contains(key) ? " · 置顶" : "";
            if (conversation && drafts.containsKey(key)) {
                marker += " · 草稿";
            }
            setText(name + state + (unread == 0 ? "" : "  [" + unread + "]") + marker);
            setToolTipText(getText());
            setFont(ChatPalette.font(conversation ? 14 : 13, selected || unread > 0));
            setForeground(selected ? ACCENT : TEXT);
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(3, 15, 3, 10));
            return this;
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            if (selected) {
                Graphics2D surface = (Graphics2D) graphics.create();
                surface.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                surface.setColor(SELECTED);
                surface.fillRoundRect(6, 2, getWidth() - 12, getHeight() - 4, 12, 12);
                surface.dispose();
            }
            super.paintComponent(graphics);
        }
    }

    private static String firstSymbol(String name) {
        return new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT);
    }

    private record Avatar(String symbol, Color background, int size) implements Icon {
        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D avatar = (Graphics2D) graphics.create();
            avatar.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            avatar.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            avatar.setColor(background);
            avatar.fillRoundRect(x, y, size, size, 12, 12);
            avatar.setFont(ChatPalette.font(size / 2, true));
            avatar.setColor(WHITE);
            int left = x + (size - avatar.getFontMetrics().stringWidth(symbol)) / 2;
            int baseline = y + (size + avatar.getFontMetrics().getAscent() - avatar.getFontMetrics().getDescent()) / 2;
            avatar.drawString(symbol, left, baseline);
            avatar.dispose();
        }
    }

    private void feedback(String text, boolean error) {
        feedbackLabel.setText(text);
        feedbackLabel.setToolTipText(text);
        feedbackLabel.setForeground(error ? ChatPalette.ERROR : MUTED);
    }

    private void closeWindow() {
        if (closing) {
            return;
        }
        closing = true;
        draftTimer.stop();
        ClientPreferences.State finalPreferences = preferences == null ? null : preferencesState();
        synchronized (uiEvents) {
            ++generation;
            uiEvents.clear();
        }
        feedback("正在关闭连接并保存已收到的记录", false);
        refreshControls();
        cleanup.execute(() -> {
            try {
                try {
                    if (connection != null) {
                        connection.close();
                    }
                } finally {
                    try {
                        if (finalPreferences != null) {
                            preferences.save(finalPreferences);
                        }
                    } finally {
                        store.close();
                    }
                }
            } catch (IOException | RuntimeException exception) {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                        exception.getMessage(), "关闭资料失败", JOptionPane.ERROR_MESSAGE));
            } finally {
                SwingUtilities.invokeLater(this::dispose);
            }
        });
        cleanup.shutdown();
    }

    private static String errorMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private static String errorCode(String code) {
        return switch (code) {
            case "NICK_INVALID" -> "昵称格式无效";
            case "NICK_IN_USE" -> "昵称已经被使用，请修改后连接";
            case "NOT_JOINED" -> "尚未加入聊天室";
            case "ALREADY_JOINED" -> "当前连接已经加入聊天室";
            case "TEXT_INVALID" -> "正文须为 1～2000 个字符，且不能只有空白";
            case "USER_OFFLINE" -> "对方当前不在线，无法完成此操作";
            case "SELF_PRIVATE" -> "不能私聊自己";
            case "FRIEND_REQUEST_PENDING" -> "好友请求已经发送，请等待对方处理";
            case "FRIEND_REQUEST_MISSING" -> "好友请求已失效，请重新发送";
            case "GROUP_INVALID" -> "群名称或成员选择无效，群成员须为在线账号";
            case "GROUP_FORBIDDEN" -> "当前账号不属于此群聊";
            case "GROUP_STORAGE_FAILED" -> "群资料保存失败，请检查项目目录权限";
            case "BAD_REQUEST" -> "请求格式无效";
            default -> "服务端返回错误：" + code;
        };
    }

    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Swing 操作须在 EDT 执行");
        }
    }

    private record Pending(String recipient, String text, boolean unconfirmed) {
    }

    private record Match(int start, int end) {
    }
}
