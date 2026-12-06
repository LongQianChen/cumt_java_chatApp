package cn.edu.course.chat;

import cn.edu.course.chat.client.LocalAccounts;

import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class LocalAccountsTest {
    private static final int ACCOUNT_REJECTED = 12;

    private LocalAccountsTest() {
    }

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        if (args.length != 0) {
            child(args);
            return;
        }
        Path temporary = Path.of("tmp").toAbsolutePath().normalize();
        Files.createDirectories(temporary);
        Path root = Files.createTempDirectory(temporary, "java-im-account-test-");
        try {
            Set<Integer> configured = configuredAddresses();
            verifyRoster(root.resolve("roster"));
            verifyMissingPreferredAddress(root.resolve("missing-preferred"), configured);
            if (configured.size() == 10) {
                verifyActiveAddressLimit(root.resolve("active-limit"), configured);
            }
            if (configured.containsAll(Set.of(11, 14, 15, 16))) {
                verifyPersistenceAndReopen(root);
                verifyConcurrentRegistration(root);
                verifyAddressFallback(root);
                verifyCapacityAndRejection(root);
                System.out.println("LocalAccountsTest 通过：账号持久化、跨进程注册与登录互斥、地址占用时自动分配、账号容量和非法输入");
            } else {
                System.out.println("常规账号检查未执行：需要本机配置并启用 .11、.14、.15、.16");
            }
        } finally {
            if (!root.toRealPath().getParent().equals(temporary.toRealPath())) {
                throw new IOException("测试清理目录超出范围");
            }
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void verifyRoster(Path root) throws IOException {
        LocalAccounts accounts = new LocalAccounts(root);
        var roster = accounts.registeredAccounts();
        require(roster.stream().map(LocalAccounts.RegisteredAccount::name).toList().equals(LocalAccounts.DEMO_NAMES),
                "空资料目录也应当显示三个演示账号");
        require(roster.get(0).preferredHost().equals("172.16.1.11"), "名册显示首选地址");
        require(!Files.exists(root.resolve("data/im/accounts/registry.properties")), "只读名册不写入注册信息");
    }

    private static Set<Integer> configuredAddresses() throws IOException {
        Set<Integer> configured = new HashSet<>();
        for (int suffix = 11; suffix <= 20; suffix++) {
            var network = NetworkInterface.getByInetAddress(InetAddress.getByName("172.16.1." + suffix));
            if (network != null && network.isUp()) {
                configured.add(suffix);
            }
        }
        return configured;
    }

    private static void verifyMissingPreferredAddress(Path root, Set<Integer> configured) throws IOException {
        LocalAccounts accounts = new LocalAccounts(root);
        if (configured.isEmpty()) {
            expectAccountRejection(() -> accounts.register("旅人"), "没有可用的客户端 IP");
            expectAccountRejection(() -> accounts.login("旅人"), "尚未注册");
            System.out.println("本机没有可用地址：注册被拒且未写入账号");
            return;
        }
        if (configured.size() == 10) {
            System.out.println("首选地址未配置的替代分配未执行：本机十个候选地址均已启用");
            return;
        }
        for (int suffix = 11; suffix <= 20; suffix++) {
            String preferred = "172.16.1." + suffix;
            String name = suffix < 14 ? LocalAccounts.DEMO_NAMES.get(suffix - 11) : "旅人" + suffix;
            if (suffix >= 14) {
                try (var registration = accounts.register(name)) {
                    require(registration.preferredHost().equals(preferred), "注册须保留唯一首选地址");
                }
            }
            if (!configured.contains(suffix)) {
                try (var session = accounts.login(name)) {
                    require(session.preferredHost().equals(preferred) && !session.localHost().equals(preferred),
                            "首选地址未配置时应用其他地址且保留首选信息");
                    require(configured.stream().anyMatch(candidate -> session.localHost().equals("172.16.1." + candidate)),
                            "替代地址须来自本机启用的接口");
                    System.out.println("首选地址未配置：" + preferred + "，实际分配：" + session.localHost());
                }
                return;
            }
        }
    }

    private static void verifyPersistenceAndReopen(Path root) throws Exception {
        LocalAccounts accounts = new LocalAccounts(root);
        try (var session = accounts.register("旅人")) {
            require(session.name().equals("旅人"), "注册名字与登录身份不同");
            require(session.preferredHost().equals("172.16.1.14"), "应保留三个演示账号的地址");
            Process duplicate = childProcess(root, "login", "旅人");
            require(await(duplicate) == ACCOUNT_REJECTED && output(duplicate).contains("另一个窗口"),
                    "已登录账号须拒绝第二个进程");
        }
        try (var session = new LocalAccounts(root).login("旅人")) {
            require(session.localHost().equals("172.16.1.14") && session.profile().equals("account-14"),
                    "关闭后须按首选地址重新登录，并保持资料目录");
        }
        Properties stored = new Properties();
        try (var reader = Files.newBufferedReader(root.resolve("data/im/accounts/registry.properties"), StandardCharsets.UTF_8)) {
            stored.load(reader);
        }
        require("172.16.1.14".equals(stored.getProperty("旅人")) && stored.size() == 4,
                "账号与演示身份须保存到账号文件");
    }

    private static void verifyConcurrentRegistration(Path root) throws Exception {
        Process first = childProcess(root, "register", "溪谷");
        Process second = childProcess(root, "register", "溪谷");
        int firstResult = await(first);
        int secondResult = await(second);
        require((firstResult == 0 && secondResult == ACCOUNT_REJECTED)
                        || (firstResult == ACCOUNT_REJECTED && secondResult == 0),
                "并行注册同名账号时应只有一个成功：" + output(first) + output(second));
        try (var session = new LocalAccounts(root).login("溪谷")) {
            require(session.preferredHost().equals("172.16.1.15"), "并行注册须保留原有账号并分配唯一地址");
        }
    }

    private static void verifyAddressFallback(Path root) throws Exception {
        LocalAccounts accounts = new LocalAccounts(root);
        Process holder = childProcess(root, "hold", "11");
        try {
            waitForHolder(root, holder);
            try (var session = accounts.login("凯尔希")) {
                require(session.preferredHost().equals("172.16.1.11") && session.profile().equals("account-11"),
                        "临时地址不得改写首选地址或资料目录");
                require(session.localHost().equals("172.16.1.16"), "首选地址被占用时须优先使用未分配的空闲地址");
                try (var server = new ServerSocket(); var client = new Socket()) {
                    server.bind(new InetSocketAddress("172.16.1.11", 0));
                    server.setSoTimeout(3_000);
                    client.bind(new InetSocketAddress(session.localHost(), 0));
                    client.connect(server.getLocalSocketAddress(), 3_000);
                    try (var accepted = server.accept()) {
                        require(accepted.getInetAddress().getHostAddress().equals(session.localHost()),
                                "服务端须观察到真实替代来源地址");
                    }
                }
            }
        } finally {
            Files.createFile(root.resolve("lease-release"));
            require(await(holder) == 0, "地址锁进程须正常结束：" + output(holder));
        }
        try (var session = accounts.login("凯尔希")) {
            require(session.localHost().equals("172.16.1.11"), "下一次登录须恢复使用已释放的首选地址");
        }
    }

    private static void verifyCapacityAndRejection(Path root) throws IOException {
        LocalAccounts accounts = new LocalAccounts(root);
        expectAccountRejection(() -> accounts.login("陌生人"), "尚未注册");
        expectAccountRejection(() -> accounts.register("凯尔希"), "已注册");
        for (String invalid : new String[]{"PUBLIC", " ", "甲/乙"}) {
            try (var ignored = accounts.register(invalid)) {
                throw new AssertionError("非法名字须拒绝注册：" + invalid);
            } catch (IllegalArgumentException expected) {
                require(!expected.getMessage().isBlank(), "应交代不能使用该名字的原因");
            }
        }
        for (int suffix = 16; suffix <= 20; suffix++) {
            try (var session = accounts.register("候鸟" + suffix)) {
                require(session.preferredHost().equals("172.16.1." + suffix), "注册须按顺序保留首选地址");
            }
        }
        expectAccountRejection(() -> accounts.register("陌生人"), "已分配完");
        expectAccountRejection(() -> accounts.login("陌生人"), "尚未注册");
    }

    private static void verifyActiveAddressLimit(Path root, Set<Integer> configured) throws Exception {
        LocalAccounts accounts = new LocalAccounts(root);
        try (var initial = accounts.login("凯尔希")) {
            require(initial.localHost().endsWith(".11"), "应先初始化地址锁目录");
        }
        String addresses = configured.stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        Process holder = childProcess(root, "hold", addresses);
        try {
            waitForHolder(root, holder);
            expectAccountRejection(() -> accounts.login("丰川祥子"), "没有可用的客户端 IP");
        } finally {
            Files.createFile(root.resolve("lease-release"));
            require(await(holder) == 0, "地址锁进程须正常结束：" + output(holder));
        }
        try (var reopened = accounts.login("丰川祥子")) {
            require(reopened.name().equals("丰川祥子"), "地址释放后借用者可以登录");
        }
        System.out.println("真实文件锁占满当前地址池时明确拒绝，释放后恢复登录");
    }

    private static void expectAccountRejection(OpenSession open, String message) throws IOException {
        try (var ignored = open.run()) {
            throw new AssertionError("无效操作应被拒绝：" + message);
        } catch (LocalAccounts.AccountException expected) {
            require(expected.getMessage().contains(message), "错误说明不符：" + expected.getMessage());
        }
    }

    @FunctionalInterface
    private interface OpenSession {
        LocalAccounts.Session run() throws IOException;
    }

    private static Process childProcess(Path root, String mode, String value) throws IOException {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-cp", System.getProperty("java.class.path"), LocalAccountsTest.class.getName(), mode,
                root.toString(), value).redirectErrorStream(true).start();
    }

    private static void child(String[] args) throws Exception {
        Path root = Path.of(args[1]);
        String value = args[2];
        if (args[0].equals("hold")) {
            var channels = new ArrayList<FileChannel>();
            try {
                for (String suffix : value.split(",")) {
                    Path path = root.resolve("data/im/accounts/leases/ip-" + suffix + ".lock");
                    var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    channels.add(channel);
                    channel.lock();
                }
                Files.createFile(root.resolve("lease-ready"));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                while (!Files.exists(root.resolve("lease-release"))) {
                    require(System.nanoTime() - deadline < 0, "等待释放地址锁超时");
                    Thread.sleep(20);
                }
            } finally {
                for (FileChannel channel : channels) {
                    channel.close();
                }
            }
            return;
        }
        LocalAccounts accounts = new LocalAccounts(root);
        try (var session = args[0].equals("register") ? accounts.register(value) : accounts.login(value)) {
            System.out.println(session.name() + " " + session.localHost());
        } catch (LocalAccounts.AccountException rejected) {
            System.out.println(rejected.getMessage());
            System.exit(ACCOUNT_REJECTED);
        }
    }

    private static void waitForHolder(Path root, Process holder) throws InterruptedException {
        Path ready = root.resolve("lease-ready");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (!Files.exists(ready) && holder.isAlive() && System.nanoTime() - deadline < 0) {
            Thread.sleep(20);
        }
        require(Files.exists(ready) && holder.isAlive(), "另一个进程须实际取得 IP 文件锁");
    }

    private static int await(Process process) throws InterruptedException {
        if (!process.waitFor(12, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            throw new AssertionError("子进程未在规定时间内结束");
        }
        return process.exitValue();
    }

    private static String output(Process process) throws IOException {
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void require(boolean result, String message) {
        if (!result) {
            throw new AssertionError(message);
        }
    }
}
