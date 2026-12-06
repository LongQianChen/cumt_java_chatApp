package cn.edu.course.chat.server;

import cn.edu.course.chat.client.ChatPalette;
import cn.edu.course.chat.client.LocalAccounts;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class ServerFrame extends JFrame {
    private enum State { STARTING, RUNNING, STOPPING, STOPPED }

    private static final Color BACKGROUND = ChatPalette.CANVAS;
    private static final Color SURFACE = ChatPalette.WHITE;
    private static final Color TEXT = ChatPalette.TEXT;
    private static final Color MUTED = ChatPalette.MUTED;
    private static final Color ACCENT = ChatPalette.ACCENT;
    private static final Color SOFT_ACCENT = ChatPalette.SELECTED;
    private static final Color ERROR = ChatPalette.ERROR;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final String host;
    private final int port;
    private final LocalAccounts accounts;
    private final ScheduledExecutorService serviceWorker = Executors.newSingleThreadScheduledExecutor(task ->
            new Thread(task, "chat-server-dashboard"));
    private final Timer refreshTimer = new Timer(350, event -> refresh());
    private final JButton serviceButton = ChatPalette.button("启动监听", true);
    private final JLabel statusLabel = label("", 13, Font.BOLD, MUTED);
    private final JLabel endpointLabel = label("", 16, Font.BOLD, TEXT);
    private final JLabel connectionsLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel messagesLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel uptimeLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel detailLabel = label("", 13, Font.PLAIN, MUTED);
    private final UserTable users = new UserTable();
    private final AccountTable registered = new AccountTable();
    private final JLabel accountStatus = label("正在读取账号", 12, Font.PLAIN, MUTED);
    private final JTextArea log = new JTextArea();
    private List<ChatServer.ServerEvent> visibleEvents = List.of();
    private State state = State.STOPPED;
    private boolean closing;
    // 服务实例由后台线程独占；窗口只读取发布后的快照。
    private ChatServer server;
    private volatile ChatServer.Snapshot latestSnapshot;
    private volatile AccountSnapshot accountSnapshot = new AccountSnapshot(List.of(), null);

    private ServerFrame(String host, int port, LocalAccounts accounts) {
        super("青聊 · 服务端");
        this.host = host;
        this.port = port;
        this.accounts = accounts;
        buildWindow();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeWindow();
            }
        });
        serviceButton.addActionListener(event -> {
            if (state == State.RUNNING) {
                stopServer();
            } else if (state == State.STOPPED) {
                startServer();
            }
        });
        serviceWorker.scheduleWithFixedDelay(this::takeSnapshot, 350, 350, TimeUnit.MILLISECONDS);
        serviceWorker.scheduleWithFixedDelay(this::readAccounts, 0, 1, TimeUnit.SECONDS);
        refreshTimer.start();
    }

    public static void open(String host, int port, LocalAccounts accounts) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("服务端窗口需要桌面图形环境");
        }
        SwingUtilities.invokeLater(() -> {
            ServerFrame frame = new ServerFrame(host, port, accounts);
            frame.setVisible(true);
            frame.startServer();
        });
    }

    private void buildWindow() {
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(810, 480));
        setSize(930, 610);
        setLocationByPlatform(true);

        JPanel content = new JPanel(new BorderLayout(0, 18));
        content.setBackground(BACKGROUND);
        content.setBorder(BorderFactory.createEmptyBorder(22, 24, 18, 24));
        setContentPane(content);

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(label("青聊服务端", 26, Font.BOLD, TEXT), BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        actions.setOpaque(false);
        statusLabel.setOpaque(true);
        statusLabel.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));
        statusLabel.getAccessibleContext().setAccessibleName("服务端状态");
        actions.add(statusLabel);
        serviceButton.setPreferredSize(new Dimension(108, 36));
        actions.add(serviceButton);
        header.add(actions, BorderLayout.EAST);

        JPanel metrics = new JPanel(new GridLayout(1, 4, 10, 0));
        metrics.setOpaque(false);
        metrics.add(metric("监听端点", endpointLabel));
        metrics.add(metric("活动连接 / 上限", connectionsLabel));
        metrics.add(metric("群聊 / 私聊消息", messagesLabel));
        metrics.add(metric("本次运行时长", uptimeLabel));
        JPanel overview = new JPanel(new BorderLayout(0, 16));
        overview.setOpaque(false);
        overview.add(header, BorderLayout.NORTH);
        overview.add(metrics, BorderLayout.SOUTH);
        content.add(overview, BorderLayout.NORTH);

        JTable table = buildTable(users, "在线用户明细");
        JTable accountTable = buildTable(registered, "已注册账号明细");
        JPanel accountPanel = section("本机账号", accountTable);
        accountPanel.add(accountStatus, BorderLayout.SOUTH);
        JTabbedPane people = new JTabbedPane();
        people.setFont(font(13, Font.PLAIN));
        people.setBackground(BACKGROUND);
        people.setForeground(MUTED);
        people.setUI(new BasicTabbedPaneUI() {
            @Override
            protected void installDefaults() {
                super.installDefaults();
                tabInsets = new Insets(9, 15, 9, 15);
                selectedTabPadInsets = new Insets(0, 0, 0, 0);
                tabAreaInsets = new Insets(0, 0, 8, 0);
            }

            @Override
            protected void paintTabBackground(Graphics graphics, int placement, int index,
                                              int x, int y, int width, int height, boolean selected) {
                graphics.setColor(selected ? SURFACE : BACKGROUND);
                graphics.fillRoundRect(x + 2, y + 2, width - 4, height - 3, 12, 12);
            }

            @Override
            protected void paintTabBorder(Graphics graphics, int placement, int index,
                                          int x, int y, int width, int height, boolean selected) {
                if (selected) {
                    graphics.setColor(ACCENT);
                    graphics.fillRoundRect(x + 13, y + height - 4, width - 26, 3, 3, 3);
                }
            }

            @Override
            protected void paintContentBorder(Graphics graphics, int placement, int selectedIndex) {
                graphics.setColor(ChatPalette.LINE);
                int contentTop = calculateTabAreaHeight(placement, runCount, maxTabHeight);
                graphics.drawRect(0, contentTop, tabPane.getWidth() - 1,
                        tabPane.getHeight() - contentTop - 1);
            }
        });
        people.addTab("已注册账号", accountPanel);
        people.addTab("在线连接", section("在线用户", table));

        log.setEditable(false);
        log.setFont(font(13, Font.PLAIN));
        log.setForeground(TEXT);
        log.setBackground(SURFACE);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.getAccessibleContext().setAccessibleName("服务端事件日志");
        JPanel body = new JPanel(new GridLayout(1, 2, 12, 0));
        body.setOpaque(false);
        body.add(people);
        body.add(section("最近事件", log));
        content.add(body, BorderLayout.CENTER);
        detailLabel.getAccessibleContext().setAccessibleName("服务端运行提示");
        content.add(detailLabel, BorderLayout.SOUTH);
        renderSnapshot(null);
        showState(State.STOPPED, "等待启动", false);
    }

    private static JTable buildTable(AbstractTableModel model, String name) {
        JTable table = new JTable(model);
        table.getAccessibleContext().setAccessibleName(name);
        table.setFillsViewportHeight(true);
        table.setRowHeight(34);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setFont(font(13, Font.PLAIN));
        table.setForeground(TEXT);
        table.setBackground(SURFACE);
        table.setSelectionForeground(TEXT);
        table.setSelectionBackground(SOFT_ACCENT);
        table.setGridColor(ChatPalette.LINE);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setFont(font(12, Font.BOLD));
        table.getTableHeader().setForeground(TEXT);
        table.getTableHeader().setBackground(SOFT_ACCENT);
        table.getTableHeader().setPreferredSize(new Dimension(0, 36));
        table.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, ChatPalette.LINE));
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable source, Object value, boolean selected,
                                                           boolean focused, int row, int column) {
                super.getTableCellRendererComponent(source, value, selected, focused, row, column);
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                if (!selected) {
                    setBackground(row % 2 == 0 ? SURFACE : ChatPalette.PANEL);
                }
                setForeground(TEXT);
                return this;
            }
        };
        renderer.setFont(font(13, Font.PLAIN));
        table.setDefaultRenderer(Object.class, renderer);
        table.getColumnModel().getColumn(1).setPreferredWidth(155);

        return table;
    }

    private static JPanel metric(String title, JLabel value) {
        JPanel panel = surface(12, 14);
        panel.add(label(title, 12, Font.PLAIN, MUTED), BorderLayout.NORTH);
        value.getAccessibleContext().setAccessibleName(title);
        panel.add(value, BorderLayout.CENTER);
        return panel;
    }

    private static JPanel section(String title, java.awt.Component component) {
        JPanel panel = surface(14, 14);
        panel.add(label(title, 16, Font.BOLD, TEXT), BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(component);
        scroll.setBorder(BorderFactory.createLineBorder(ChatPalette.LINE));
        scroll.getViewport().setBackground(SURFACE);
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    private static JPanel surface(int vertical, int horizontal) {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(SURFACE);
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ChatPalette.LINE),
                BorderFactory.createEmptyBorder(vertical, horizontal, vertical, horizontal)));
        return panel;
    }

    private static JLabel label(String text, int size, int weight, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font(size, weight));
        label.setForeground(color);
        return label;
    }

    private static Font font(int size, int weight) {
        return ChatPalette.font(size, weight == Font.BOLD);
    }

    private void startServer() {
        showState(State.STARTING, "正在绑定 " + host + ":" + port, false);
        serviceWorker.execute(() -> {
            ChatServer candidate = new ChatServer(host, port, accounts.applicationRoot());
            try {
                candidate.start();
                server = candidate;
                latestSnapshot = candidate.snapshot();
                complete(State.RUNNING, "服务端可接收连接", false);
            } catch (IOException | RuntimeException failure) {
                try {
                    candidate.close();
                } catch (RuntimeException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                server = null;
                latestSnapshot = null;
                complete(State.STOPPED, "启动失败：" + failure.getMessage(), true);
            }
        });
    }

    private void stopServer() {
        showState(State.STOPPING, "正在关闭客户端连接并释放监听端口", false);
        serviceWorker.execute(() -> {
            String failure = releaseServer();
            complete(State.STOPPED, failure == null ? "服务端已停止" : failure, failure != null);
        });
    }

    private String releaseServer() {
        ChatServer active = server;
        if (active == null) {
            return null;
        }
        try {
            active.close();
            active.awaitTermination();
            return null;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return "服务端关闭等待被中断";
        } catch (RuntimeException failure) {
            return "服务端关闭失败：" + failure.getMessage();
        } finally {
            latestSnapshot = active.snapshot();
            server = null;
        }
    }

    private void closeWindow() {
        if (closing) {
            return;
        }
        closing = true;
        refreshTimer.stop();
        showState(State.STOPPING, "正在关闭服务端窗口", false);
        serviceWorker.execute(() -> {
            String failure = releaseServer();
            if (failure != null) {
                System.err.println(failure);
            }
            serviceWorker.shutdown();
            SwingUtilities.invokeLater(this::dispose);
        });
    }

    private void takeSnapshot() {
        if (server == null) {
            return;
        }
        ChatServer.Snapshot snapshot = server.snapshot();
        if (snapshot.running()) {
            latestSnapshot = snapshot;
        } else {
            String failure = releaseServer();
            complete(State.STOPPED, failure == null ? "监听已中止，请查看最近事件" : failure, true);
        }
    }

    private void readAccounts() {
        try {
            accountSnapshot = new AccountSnapshot(accounts.registeredAccounts(), null);
        } catch (IOException failure) {
            accountSnapshot = new AccountSnapshot(accountSnapshot.accounts(), failure.getMessage());
        }
    }

    private void complete(State next, String detail, boolean error) {
        SwingUtilities.invokeLater(() -> {
            if (!closing) {
                showState(next, detail, error);
                refresh();
            }
        });
    }

    private void showState(State next, String detail, boolean error) {
        state = next;
        statusLabel.setText(switch (next) {
            case STARTING -> "启动中";
            case RUNNING -> "运行中";
            case STOPPING -> "停止中";
            case STOPPED -> error ? "发生错误" : "已停止";
        });
        statusLabel.setBackground(next == State.RUNNING ? SOFT_ACCENT : SURFACE);
        statusLabel.setForeground(error ? ERROR : next == State.RUNNING ? ACCENT : MUTED);
        serviceButton.setText(next == State.RUNNING || next == State.STOPPING ? "停止监听" : "启动监听");
        serviceButton.setEnabled(next == State.RUNNING || next == State.STOPPED);
        serviceButton.setForeground(serviceButton.isEnabled() ? Color.WHITE : MUTED);
        detailLabel.setText(detail);
        detailLabel.setToolTipText(detail);
        detailLabel.setForeground(error ? ERROR : MUTED);
    }

    private void refresh() {
        renderSnapshot(latestSnapshot);
    }

    private void renderSnapshot(ChatServer.Snapshot snapshot) {
        String address = snapshot == null || snapshot.endpoint().isEmpty() ? host + ":" + port : snapshot.endpoint();
        endpointLabel.setText(address);
        endpointLabel.setToolTipText(address);
        int active = snapshot == null ? 0 : snapshot.activeConnections();
        int maximum = snapshot == null ? ChatServer.Options.defaults().maxConnections() : snapshot.maxConnections();
        connectionsLabel.setText(active + " / " + maximum);
        messagesLabel.setText(snapshot == null ? "0 / 0" : snapshot.groupMessages() + " / " + snapshot.privateMessages());
        long seconds = snapshot == null ? 0 : snapshot.uptimeSeconds();
        uptimeLabel.setText(String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60));
        users.update(snapshot == null ? List.of() : snapshot.onlineUsers());
        AccountSnapshot roster = accountSnapshot;
        List<ChatServer.OnlineUser> onlineUsers = snapshot != null && snapshot.running() ? snapshot.onlineUsers() : List.of();
        registered.update(roster.accounts(), onlineUsers);
        accountStatus.setText(roster.error() == null ? "共 " + roster.accounts().size() + " 个注册账号" : "账号读取失败");
        accountStatus.setForeground(roster.error() == null ? MUTED : ERROR);
        accountStatus.setToolTipText(roster.error());
        List<ChatServer.ServerEvent> events = snapshot == null ? List.of() : snapshot.recentEvents();
        if (!events.equals(visibleEvents)) {
            visibleEvents = events;
            StringBuilder output = new StringBuilder();
            for (ChatServer.ServerEvent event : events) {
                output.append(TIME.format(event.time())).append("  ").append(event.text()).append('\n');
            }
            int cursor = log.getCaretPosition();
            boolean following = cursor == log.getDocument().getLength();
            log.setText(output.toString());
            log.setCaretPosition(following ? output.length() : Math.min(cursor, output.length()));
        }
    }

    private record AccountSnapshot(List<LocalAccounts.RegisteredAccount> accounts, String error) {
    }

    private static final class AccountTable extends AbstractTableModel {
        private static final String[] COLUMNS = {"账号", "首选 IP", "状态"};
        private List<LocalAccounts.RegisteredAccount> rows = List.of();
        private List<ChatServer.OnlineUser> online = List.of();

        void update(List<LocalAccounts.RegisteredAccount> accounts, List<ChatServer.OnlineUser> onlineUsers) {
            if (!rows.equals(accounts) || !online.equals(onlineUsers)) {
                rows = accounts;
                online = onlineUsers;
                fireTableDataChanged();
            }
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override
        public Object getValueAt(int row, int column) {
            LocalAccounts.RegisteredAccount account = rows.get(row);
            return switch (column) {
                case 0 -> account.name();
                case 1 -> account.preferredHost();
                case 2 -> online.stream().anyMatch(user -> user.nickname().equals(account.name())) ? "在线" : "离线";
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }

    private static final class UserTable extends AbstractTableModel {
        private static final String[] COLUMNS = {"昵称", "来源端点", "加入时间"};
        private List<ChatServer.OnlineUser> rows = List.of();

        void update(List<ChatServer.OnlineUser> users) {
            if (!rows.equals(users)) {
                rows = users;
                fireTableDataChanged();
            }
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            ChatServer.OnlineUser user = rows.get(row);
            return switch (column) {
                case 0 -> user.nickname();
                case 1 -> user.remoteEndpoint();
                case 2 -> TIME.format(user.joinedAt());
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }
}
