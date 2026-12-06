package cn.edu.course.chat;

import cn.edu.course.chat.client.HistoryStore;
import cn.edu.course.chat.client.AccountFrame;
import cn.edu.course.chat.client.LocalAccounts;
import cn.edu.course.chat.client.MainFrame;
import cn.edu.course.chat.common.AppConfig;
import cn.edu.course.chat.common.Frame;
import cn.edu.course.chat.server.ChatServer;
import cn.edu.course.chat.server.ServerFrame;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class Main {
    private Main() {
    }

    public static void main(String[] arguments) {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));
        try {
            AppConfig config = AppConfig.parse(arguments);
            System.out.println("应用目录：" + config.applicationRoot());
            System.out.println("配置文件：" + config.configFile());
            if (config.developmentLoopback()) {
                System.out.println("开发回环自测模式：已明确选择回环地址，指定 IP 验收仍需单独执行");
            }
            switch (config.mode()) {
                case SERVER -> runServer(config);
                case SERVER_UI -> ServerFrame.open(config.host(), config.port());
                case CLIENT -> runClient(config);
                case CLIENT_ACCOUNT -> openAccounts(config);
                case DEMO_A -> launchDemo(config, 0);
                case DEMO_B -> launchDemo(config, 1);
                case DEMO_C -> launchDemo(config, 2);
            }
        } catch (Exception failure) {
            Throwable cause = failure;
            while ((cause instanceof ExecutionException || cause instanceof InvocationTargetException)
                    && cause.getCause() != null) {
                cause = cause.getCause();
            }
            System.err.println("启动失败：" + cause.getClass().getSimpleName() + "：" + cause.getMessage());
            System.exit(1);
        }
    }

    private static void runServer(AppConfig config) throws Exception {
        try (ChatServer server = new ChatServer(config.host(), config.port())) {
            Thread hook = new Thread(server::close, "chat-server-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);
            try {
                server.start();
                System.out.println("实际监听端点：" + server.endpoint());
                server.awaitTermination();
            } finally {
                try {
                    Runtime.getRuntime().removeShutdownHook(hook);
                } catch (IllegalStateException shuttingDown) {
                    // JVM 关闭期间由已注册的关闭线程释放资源。
                }
            }
        }
    }

    private static void runClient(AppConfig config) throws Exception {
        requireDesktop();
        openClient(config, null);
    }

    private static void openAccounts(AppConfig config) {
        requireDesktop();
        LocalAccounts accounts = new LocalAccounts(config.applicationRoot());
        SwingUtilities.invokeLater(() -> new AccountFrame(accounts, session -> openAccountSession(config, session))
                .setVisible(true));
    }

    private static void launchDemo(AppConfig config, int index) throws Exception {
        requireDesktop();
        String name = LocalAccounts.DEMO_NAMES.get(index);
        LocalAccounts accounts = new LocalAccounts(config.applicationRoot());
        try {
            openAccountSession(config, accounts.login(name));
        } catch (Exception failure) {
            SwingUtilities.invokeAndWait(() -> AccountFrame.showLaunchError(name, failure));
            throw failure;
        }
    }

    private static void requireDesktop() {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("客户端需要桌面图形环境");
        }
    }

    private static void openAccountSession(AppConfig config, LocalAccounts.Session account) throws Exception {
        try {
            openClient(config, account);
        } catch (Exception | Error failure) {
            try {
                account.close();
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static void openClient(AppConfig config, LocalAccounts.Session account) throws Exception {
        AtomicReference<MainFrame> frameReference = new AtomicReference<>();
        AtomicReference<String> latestStatus = new AtomicReference<>("记录尚未写入");
        Consumer<String> statusListener = status -> {
            latestStatus.set(status);
            MainFrame frame = frameReference.get();
            if (frame != null) {
                frame.publishHistoryStatus(status);
            }
        };
        ClientSession session;
        if (account != null) {
            Path historyRoot = config.applicationRoot().resolve("data/im/client");
            session = new ClientSession(account.localHost(), account.name(),
                    new HistoryStore(historyRoot, account.profile(), statusListener));
        } else {
            session = new ClientSession(config.localHost(), "",
                    new HistoryStore(config.dataRoot(), config.profile(), statusListener));
        }
        boolean automatic = account != null;
        HistoryStore store = session.store();
        boolean opened = false;
        try {
            System.out.println("客户端本地所选地址：" + session.localHost() + ":0（连接时由系统分配端口）");
            System.out.println("服务端目标：" + config.host() + ":" + config.port());
            System.out.println("客户端资料目录：" + store.directory());
            List<Frame> history = store.load().get();
            if (automatic) {
                store.checkIdentity(config.host(), config.port(), session.nickname()).get();
            }
            SwingUtilities.invokeAndWait(() -> {
                MainFrame frame = new MainFrame(session.localHost(), config.host(), config.port(), session.nickname(), store);
                frameReference.set(frame);
                frame.showHistory(history);
                frame.setHistoryStatus(latestStatus.get());
                if (account != null) {
                    frame.addWindowListener(new WindowAdapter() {
                        @Override
                        public void windowClosed(WindowEvent event) {
                            new Thread(() -> releaseAccount(account), "chat-account-release").start();
                        }
                    });
                }
                frame.setVisible(true);
                if (automatic) {
                    frame.connectWithAssignedParameters();
                }
            });
            opened = true;
        } finally {
            if (!opened) {
                store.close();
            }
        }
    }

    private static void releaseAccount(LocalAccounts.Session account) {
        try {
            account.close();
        } catch (IOException failure) {
            System.err.println("释放账号失败：" + failure.getMessage());
        }
    }

    private record ClientSession(String localHost, String nickname, HistoryStore store) {
    }
}
