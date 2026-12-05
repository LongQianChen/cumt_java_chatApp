package cn.edu.course.chat;

import cn.edu.course.chat.client.HistoryStore;
import cn.edu.course.chat.client.MainFrame;
import cn.edu.course.chat.common.AppConfig;
import cn.edu.course.chat.common.Frame;
import cn.edu.course.chat.server.ChatServer;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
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
            if (config.mode() == AppConfig.Mode.SERVER) {
                runServer(config);
            } else {
                runClient(config);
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
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("客户端需要桌面图形环境");
        }
        AtomicReference<MainFrame> frameReference = new AtomicReference<>();
        AtomicReference<String> latestStatus = new AtomicReference<>("记录尚未写入");
        Consumer<String> statusListener = status -> {
            latestStatus.set(status);
            MainFrame frame = frameReference.get();
            if (frame != null) {
                frame.publishHistoryStatus(status);
            }
        };
        ClientSession session = config.autoLocal()
                ? allocateClient(config, statusListener)
                : new ClientSession(config.localHost(), "", new HistoryStore(config.dataRoot(), config.profile(), statusListener));
        HistoryStore store = session.store();
        boolean opened = false;
        try {
            System.out.println("客户端本地所选地址：" + session.localHost() + ":0（连接时由系统分配端口）");
            System.out.println("服务端目标：" + config.host() + ":" + config.port());
            System.out.println("客户端资料目录：" + store.directory());
            List<Frame> history = store.load().get();
            if (config.autoLocal()) {
                store.checkIdentity(config.host(), config.port(), session.nickname()).get();
            }
            SwingUtilities.invokeAndWait(() -> {
                MainFrame frame = new MainFrame(session.localHost(), config.host(), config.port(), session.nickname(), store);
                frameReference.set(frame);
                frame.showHistory(history);
                frame.setHistoryStatus(latestStatus.get());
                frame.setVisible(true);
                if (config.autoLocal()) {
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

    private static ClientSession allocateClient(AppConfig config, Consumer<String> status) throws Exception {
        boolean hasConfiguredAddress = false;
        for (int suffix = 11; suffix <= 20; suffix++) {
            String localHost = "172.16.1." + suffix;
            NetworkInterface network = NetworkInterface.getByInetAddress(InetAddress.getByName(localHost));
            if (network == null || !network.isUp()) {
                continue;
            }
            hasConfiguredAddress = true;
            try {
                // 同一个地址使用同一个资料锁，多个进程同时启动时只能有一个获得该地址。
                HistoryStore store = new HistoryStore(config.dataRoot(), "auto-" + suffix, status);
                return new ClientSession(localHost, "客户端" + suffix, store);
            } catch (HistoryStore.ProfileInUseException occupied) {
                // 当前窗口持有该地址的资料锁，继续检查下一个地址。
            }
        }
        throw new IllegalStateException(hasConfiguredAddress
                ? "已配置的客户端地址均在使用，请关闭一个客户端窗口后重试"
                : "未找到已配置且启用的客户端 IPv4 地址（172.16.1.11～172.16.1.20）");
    }

    private record ClientSession(String localHost, String nickname, HistoryStore store) {
    }
}
