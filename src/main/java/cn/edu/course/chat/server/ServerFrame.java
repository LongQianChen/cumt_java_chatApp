package cn.edu.course.chat.server;

import cn.edu.course.chat.client.ChatPalette;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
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

    private static final Color BACKGROUND = new Color(0xEDF3F1);
    private static final Color SURFACE = Color.WHITE;
    private static final Color TEXT = new Color(0x22362F);
    private static final Color MUTED = new Color(0x4F665D);
    private static final Color ACCENT = new Color(0x167657);
    private static final Color SOFT_ACCENT = new Color(0xDEF2E7);
    private static final Color ERROR = new Color(0xA3333D);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final String host;
    private final int port;
    private final ScheduledExecutorService serviceWorker = Executors.newSingleThreadScheduledExecutor(task ->
            new Thread(task, "chat-server-dashboard"));
    private final Timer refreshTimer = new Timer(350, event -> refresh());
    private final JButton serviceButton = new JButton();
    private final JLabel statusLabel = label("", 13, Font.BOLD, MUTED);
    private final JLabel endpointLabel = label("", 16, Font.BOLD, TEXT);
    private final JLabel connectionsLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel messagesLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel uptimeLabel = label("", 21, Font.BOLD, TEXT);
    private final JLabel detailLabel = label("", 13, Font.PLAIN, MUTED);
    private final UserTable users = new UserTable();
    private final JTextArea log = new JTextArea();
    private List<ChatServer.ServerEvent> visibleEvents = List.of();
    private State state = State.STOPPED;
    private boolean closing;
    // 服务实例由后台线程独占；窗口只读取发布后的快照。
    private ChatServer server;
    private volatile ChatServer.Snapshot latestSnapshot;

    private ServerFrame(String host, int port) {
        super("局域网聊天 · 服务端");
        this.host = host;
        this.port = port;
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
        refreshTimer.start();
    }

    public static void open(String host, int port) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("服务端窗口需要桌面图形环境");
        }
        SwingUtilities.invokeLater(() -> {
            ServerFrame frame = new ServerFrame(host, port);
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
        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 16, 24));
        setContentPane(content);

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(label("服务端监控", 26, Font.BOLD, TEXT), BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.setOpaque(false);
        statusLabel.setOpaque(true);
        statusLabel.setBorder(BorderFactory.createEmptyBorder(8, 13, 8, 13));
        statusLabel.getAccessibleContext().setAccessibleName("服务端状态");
        actions.add(statusLabel);
        serviceButton.setUI(new BasicButtonUI());
        serviceButton.setBackground(ACCENT);
        serviceButton.setForeground(Color.WHITE);
        serviceButton.setFont(font(13, Font.BOLD));
        serviceButton.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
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

        JTable table = new JTable(users);
        table.getAccessibleContext().setAccessibleName("在线用户明细");
        table.setFillsViewportHeight(true);
        table.setRowHeight(34);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setFont(font(13, Font.PLAIN));
        table.setForeground(TEXT);
        table.setBackground(SURFACE);
        table.setSelectionForeground(TEXT);
        table.setSelectionBackground(SOFT_ACCENT);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setFont(font(12, Font.BOLD));
        table.getTableHeader().setForeground(TEXT);
        table.getTableHeader().setBackground(SOFT_ACCENT);
        table.getColumnModel().getColumn(1).setPreferredWidth(155);

        log.setEditable(false);
        log.setFont(font(13, Font.PLAIN));
        log.setForeground(TEXT);
        log.setBackground(SURFACE);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.getAccessibleContext().setAccessibleName("服务端事件日志");
        JPanel body = new JPanel(new GridLayout(1, 2, 12, 0));
        body.setOpaque(false);
        body.add(section("在线用户", table));
        body.add(section("最近事件", log));
        content.add(body, BorderLayout.CENTER);
        detailLabel.getAccessibleContext().setAccessibleName("服务端运行提示");
        content.add(detailLabel, BorderLayout.SOUTH);
        renderSnapshot(null);
        showState(State.STOPPED, "等待启动", false);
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
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(SURFACE);
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    private static JPanel surface(int vertical, int horizontal) {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(SURFACE);
        panel.setBorder(BorderFactory.createEmptyBorder(vertical, horizontal, vertical, horizontal));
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
            ChatServer candidate = new ChatServer(host, port);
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
