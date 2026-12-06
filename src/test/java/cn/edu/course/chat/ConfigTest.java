package cn.edu.course.chat;

import cn.edu.course.chat.common.AppConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class ConfigTest {
    private ConfigTest() {
    }

    public static void run() throws Exception {
        Path temporaryRoot = Path.of("tmp").toAbsolutePath().normalize();
        Files.createDirectories(temporaryRoot);
        Path root = Files.createTempDirectory(temporaryRoot, "java-im-config-");
        try {
            Files.createDirectories(root.resolve("config"));
            Path client = root.resolve("config/client.properties");
            Path server = root.resolve("config/server.properties");
            Files.writeString(client, "# 客户端设置\nhost=172.16.1.10\nport=5000\n", StandardCharsets.UTF_8);
            Files.writeString(server, "# 服务端设置\nhost=172.16.1.10\nport=5000\n", StandardCharsets.UTF_8);

            AppConfig desktop = AppConfig.parse(new String[]{"server-ui"}, root);
            require(desktop.mode() == AppConfig.Mode.SERVER_UI && desktop.configFile().equals(server)
                    && desktop.host().equals("172.16.1.10") && desktop.port() == 5000,
                    "服务端窗口读取服务端配置");
            AppConfig account = AppConfig.parse(new String[]{"client-account"}, root);
            require(account.mode() == AppConfig.Mode.CLIENT_ACCOUNT && account.configFile().equals(client)
                    && account.host().equals("172.16.1.10") && account.port() == 5000
                    && account.applicationRoot().equals(root), "账号入口读取客户端配置");
            for (var demo : java.util.Map.of("client-demo-a", AppConfig.Mode.DEMO_A,
                    "client-demo-b", AppConfig.Mode.DEMO_B, "client-demo-c", AppConfig.Mode.DEMO_C).entrySet()) {
                AppConfig config = AppConfig.parse(new String[]{demo.getKey()}, root);
                require(config.mode() == demo.getValue() && config.configFile().equals(client), "演示入口读取客户端配置");
            }
            AppConfig override = AppConfig.parse(new String[]{"server", "--host", "127.0.0.1", "--port", "54321"}, root);
            require(override.developmentLoopback() && override.port() == 54321, "显式回环与参数优先级");
            Files.writeString(client, "host=172.16.1.10\nport=5010\n", StandardCharsets.UTF_8);
            require(AppConfig.parse(new String[]{"client-account"}, root).port() == 5010, "账号入口读取客户端目标端口");
            expectInvalid(root, "server", "--host", "localhost");
            expectInvalid(root, "server", "--host", "0.0.0.0");
            expectInvalid(root, "server", "--host", "172.16.1.256");
            expectInvalid(root, "server", "--local-host", "172.16.1.11");
            expectInvalid(root, "server", "--localHost", "172.16.1.11");
            expectInvalid(root, "server", "--local-host");
            expectInvalid(root, "server", "--port", "0");
            expectInvalid(root, "server", "--port", "65536");
            expectInvalid(root, "server", "--port", "1.5");
            expectInvalid(root, "server", "--profile", "../outside");
            expectInvalid(root, "server", "--host", "127.0.0.1", "--host", "127.0.0.2");
            expectInvalid(root, "server", "--unknown", "value");
            expectInvalid(root, "server", "--port");
            expectInvalid(root, "server", "--host", "--port", "5000");
            expectInvalid(root, "client-account", "--profile", "demo");
            expectInvalid(root, "client-demo-a", "--local-host", "172.16.1.12");
            expectInvalid(root, "client");
            expectInvalid(root, "client-auto");
            expectInvalid(root, "other");
            expectInvalid(root);
            Files.writeString(server, "localHost=172.16.1.11\nhost=172.16.1.10\nport=5000\n", StandardCharsets.UTF_8);
            expectInvalid(root, "server");
            Files.writeString(client, "localHost=localhost\nhost=172.16.1.10\nport=5000\n", StandardCharsets.UTF_8);
            expectInvalid(root, "client-account");
            Files.writeString(client, "host=127.0.0.1\nport=5000\nunknown=true\n", StandardCharsets.UTF_8);
            expectInvalid(root, "client-account");
            Files.writeString(client, "host=127.0.0.1\nport=5000\nport=5001\n", StandardCharsets.UTF_8);
            expectInvalid(root, "client-account");
            Files.writeString(client, "host=127.0.0.1\nport=bad\n", StandardCharsets.UTF_8);
            expectInvalid(root, "client-account");
            boolean missingRejected = false;
            try {
                AppConfig.parse(new String[]{"server", "--config", "missing.properties"}, root);
            } catch (IOException expected) {
                missingRejected = true;
            }
            require(missingRejected, "缺少指定配置文件必须失败");
            require(AppConfig.locateApplicationRoot().resolve("config/server.properties").toFile().isFile(),
                    "从 build/main 确定应用目录");
            System.out.println("ConfigTest 通过：桌面入口、UTF-8 配置、参数优先级和错误配置拒绝");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void expectInvalid(Path root, String... arguments) throws IOException {
        try {
            AppConfig.parse(arguments, root);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("错误配置未被拒绝：" + String.join(" ", arguments));
    }

    private static void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
