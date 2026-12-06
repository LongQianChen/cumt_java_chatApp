package cn.edu.course.chat.common;

import java.io.IOException;
import java.io.Reader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public record AppConfig(Mode mode, String localHost, String host, int port, String profile,
                        Path applicationRoot, Path configFile) {
    public enum Mode {
        SERVER, SERVER_UI, CLIENT, CLIENT_ACCOUNT, DEMO_A, DEMO_B, DEMO_C;

        public boolean server() {
            return this == SERVER || this == SERVER_UI;
        }
    }

    private static final Set<String> SERVER_PROPERTY_KEYS = Set.of("host", "port");
    private static final Set<String> CLIENT_PROPERTY_KEYS = Set.of("localHost", "host", "port");
    private static final Set<String> ARGUMENT_KEYS =
            Set.of("--config", "--local-host", "--host", "--port", "--profile");

    public static AppConfig parse(String[] arguments) throws IOException {
        return parse(arguments, locateApplicationRoot());
    }

    public static AppConfig parse(String[] arguments, Path root) throws IOException {
        if (arguments.length == 0) {
            throw new IllegalArgumentException(usage());
        }
        Mode mode = switch (arguments[0]) {
            case "server" -> Mode.SERVER;
            case "server-ui" -> Mode.SERVER_UI;
            case "client" -> Mode.CLIENT;
            case "client-account", "client-auto" -> Mode.CLIENT_ACCOUNT;
            case "client-demo-a" -> Mode.DEMO_A;
            case "client-demo-b" -> Mode.DEMO_B;
            case "client-demo-c" -> Mode.DEMO_C;
            default -> throw new IllegalArgumentException("未知启动模式。" + usage());
        };
        if (!mode.server() && mode != Mode.CLIENT && arguments.length != 1) {
            throw new IllegalArgumentException("该客户端入口使用项目配置，无需提供参数");
        }
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 1; index < arguments.length; index += 2) {
            String key = arguments[index];
            if (!ARGUMENT_KEYS.contains(key)) {
                throw new IllegalArgumentException("未知参数：" + key);
            }
            if (mode.server() && (key.equals("--profile") || key.equals("--local-host"))) {
                throw new IllegalArgumentException(arguments[0] + " 不接受 " + key);
            }
            if (index + 1 >= arguments.length || arguments[index + 1].startsWith("--")
                    || arguments[index + 1].isBlank()) {
                throw new IllegalArgumentException("参数缺少有效值：" + key);
            }
            if (options.putIfAbsent(key, arguments[index + 1]) != null) {
                throw new IllegalArgumentException("参数重复：" + key);
            }
        }
        Path applicationRoot = root.toAbsolutePath().normalize();
        String defaultFile = mode.server() ? "server.properties" : "client.properties";
        Path suppliedPath = Path.of(options.getOrDefault("--config", "config/" + defaultFile));
        Path configFile = (suppliedPath.isAbsolute() ? suppliedPath : applicationRoot.resolve(suppliedPath))
                .toAbsolutePath().normalize();
        if (Files.size(configFile) > 65_536) {
            throw new IllegalArgumentException("配置文件超过 64 KiB：" + configFile);
        }
        Properties properties = new Properties() {
            @Override
            public synchronized Object put(Object key, Object value) {
                if (containsKey(key)) {
                    throw new IllegalArgumentException("配置键重复：" + key);
                }
                return super.put(key, value);
            }
        };
        try (Reader reader = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        Set<String> propertyKeys = mode.server() ? SERVER_PROPERTY_KEYS : CLIENT_PROPERTY_KEYS;
        for (String key : properties.stringPropertyNames()) {
            if (!propertyKeys.contains(key)) {
                throw new IllegalArgumentException("未知配置键：" + key);
            }
        }
        String localHost = "";
        if (mode == Mode.CLIENT) {
            localHost = options.getOrDefault("--local-host", properties.getProperty("localHost", "172.16.1.11"));
            Validation.host(localHost);
        }
        String host = options.getOrDefault("--host", properties.getProperty("host", "172.16.1.10"));
        Validation.host(host);
        String portValue = options.getOrDefault("--port", properties.getProperty("port", "5000"));
        if (!portValue.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("端口须为 1～65535：" + portValue);
        }
        int port = Integer.parseInt(portValue);
        Validation.port(port);
        String profile = mode == Mode.CLIENT
                ? Validation.profile(options.getOrDefault("--profile", "default")) : "";
        return new AppConfig(mode, localHost, host, port, profile, applicationRoot, configFile);
    }

    public Path dataRoot() {
        return applicationRoot.resolve("data").resolve("client");
    }

    public boolean developmentLoopback() {
        return host.startsWith("127.") || localHost.startsWith("127.");
    }

    public static Path locateApplicationRoot() {
        final Path location;
        try {
            location = Path.of(AppConfig.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException failure) {
            throw new IllegalStateException("无法确定应用目录", failure);
        }
        Path parent = location.getParent();
        if (parent != null && parent.getFileName().toString().equals("dist")
                && location.getFileName().toString().endsWith(".jar")) {
            return parent.getParent();
        }
        if (parent != null && parent.getFileName().toString().equals("build")
                && location.getFileName().toString().equals("main")) {
            return parent.getParent();
        }
        throw new IllegalStateException("应用须从 dist/qingchat.jar 或 build/main 启动：" + location);
    }

    public static String usage() {
        return "用法：java -jar dist/qingchat.jar server|client [--config 路径] [--host IPv4]"
                + " [--port 端口] [client 模式：--local-host 本地IPv4 --profile 资料名称]"
                + "；桌面入口：server-ui、client-account、client-demo-a、client-demo-b、client-demo-c";
    }
}
