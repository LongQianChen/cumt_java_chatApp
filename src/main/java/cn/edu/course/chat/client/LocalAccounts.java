package cn.edu.course.chat.client;

import cn.edu.course.chat.common.Validation;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.IntStream;

public final class LocalAccounts {
    public static final List<String> DEMO_NAMES = List.of("凯尔希", "丰川祥子", "莫菲斯");

    private static final String ADDRESS_PREFIX = "172.16.1.";
    private static final List<Integer> ADDRESS_SUFFIXES = IntStream.rangeClosed(11, 20).boxed().toList();
    private static final Object REGISTRY_MUTEX = new Object();
    private static final Set<Path> HELD_LEASES = new HashSet<>();

    private final Path accountDirectory;
    private final Path temporaryDirectory;
    private final Path applicationRoot;

    public LocalAccounts(Path applicationRoot) {
        Path root = applicationRoot.toAbsolutePath().normalize();
        this.applicationRoot = root;
        accountDirectory = root.resolve("data/im/accounts");
        temporaryDirectory = root.resolve("tmp");
    }

    public Path applicationRoot() {
        return applicationRoot;
    }

    public Session register(String name) throws IOException {
        return open(Validation.nickname(name), true);
    }

    public Session login(String name) throws IOException {
        return open(Validation.nickname(name), false);
    }

    public List<RegisteredAccount> registeredAccounts() throws IOException {
        synchronized (REGISTRY_MUTEX) {
            Files.createDirectories(accountDirectory);
            try (var channel = openRegistryLock(); var ignored = channel.lock()) {
                return loadRegistry().entrySet().stream()
                        .sorted(Map.Entry.comparingByValue())
                        .map(entry -> new RegisteredAccount(entry.getKey(), host(entry.getValue())))
                        .toList();
            }
        }
    }

    public record RegisteredAccount(String name, String preferredHost) {
    }

    private Session open(String name, boolean register) throws IOException {
        synchronized (REGISTRY_MUTEX) {
            Files.createDirectories(accountDirectory);
            try (var channel = openRegistryLock(); var registryLock = channel.lock()) {
                Map<String, Integer> accounts = loadRegistry();
                if (Files.notExists(accountDirectory.resolve("registry.properties"))) {
                    saveRegistry(accounts);
                }
                Integer preferred = accounts.get(name);
                if (register) {
                    if (preferred != null) {
                        throw new AccountException("该名字已注册，请登录");
                    }
                    preferred = ADDRESS_SUFFIXES.stream().filter(suffix -> !accounts.containsValue(suffix))
                            .findFirst().orElseThrow(() -> new AccountException("账号地址已分配完，请使用已有名字登录"));
                    accounts.put(name, preferred);
                } else if (preferred == null) {
                    throw new AccountException("该名字尚未注册，请先注册");
                }

                Session session = reserve(name, preferred, accounts);
                try {
                    if (register) {
                        saveRegistry(accounts);
                    }
                    return session;
                } catch (IOException | RuntimeException failure) {
                    closeOnFailure(session, failure);
                    throw failure;
                }
            }
        }
    }

    private FileChannel openRegistryLock() throws IOException {
        return FileChannel.open(accountDirectory.resolve("registry.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private Session reserve(String name, int preferred, Map<String, Integer> accounts) throws IOException {
        Path leases = Files.createDirectories(accountDirectory.resolve("leases")).toRealPath();
        Lease accountLease = Lease.tryAcquire(leases.resolve("account-" + preferred + ".lock"));
        if (accountLease == null) {
            throw new AccountException("该账号已在另一个窗口登录");
        }
        try {
            Lease addressLease = reserveAddress(leases, preferred);
            if (addressLease != null) {
                return new Session(name, preferred, preferred, accountLease, addressLease);
            }
            for (boolean owned : new boolean[]{false, true}) {
                for (int candidate : ADDRESS_SUFFIXES) {
                    if (candidate == preferred || accounts.containsValue(candidate) != owned) {
                        continue;
                    }
                    addressLease = reserveAddress(leases, candidate);
                    if (addressLease != null) {
                        return new Session(name, preferred, candidate, accountLease, addressLease);
                    }
                }
            }
            throw new AccountException("没有可用的客户端 IP，请确认已配置 172.16.1.11～172.16.1.20 且有空闲地址");
        } catch (IOException | RuntimeException failure) {
            closeOnFailure(accountLease, failure);
            throw failure;
        }
    }

    private static Lease reserveAddress(Path leases, int suffix) throws IOException {
        InetAddress address = InetAddress.getByName(host(suffix));
        NetworkInterface network = NetworkInterface.getByInetAddress(address);
        if (network == null || !network.isUp()) {
            return null;
        }
        return Lease.tryAcquire(leases.resolve("ip-" + suffix + ".lock"));
    }

    private Map<String, Integer> loadRegistry() throws IOException {
        Map<String, Integer> demos = new LinkedHashMap<>();
        for (int index = 0; index < DEMO_NAMES.size(); index++) {
            demos.put(DEMO_NAMES.get(index), ADDRESS_SUFFIXES.get(index));
        }

        Path registry = accountDirectory.resolve("registry.properties");
        Properties properties = new Properties() {
            @Override
            public synchronized Object put(Object key, Object value) {
                if (containsKey(key)) {
                    throw new IllegalArgumentException("名字重复：" + key);
                }
                return super.put(key, value);
            }
        };
        try {
            if (Files.size(registry) > 16_384) {
                throw new IOException("账号文件超过大小限制：" + registry);
            }
            try (var reader = Files.newBufferedReader(registry, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            Map<String, Integer> accounts = new LinkedHashMap<>();
            for (String name : properties.stringPropertyNames()) {
                if (!Validation.nickname(name).equals(name)) {
                    throw new IllegalArgumentException("账号格式无效：" + name);
                }
                String address = properties.getProperty(name);
                int suffix = ADDRESS_SUFFIXES.stream().filter(candidate -> host(candidate).equals(address))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("账号地址超出范围：" + address));
                if (accounts.containsValue(suffix)) {
                    throw new IllegalArgumentException("首选地址重复：" + address);
                }
                accounts.put(name, suffix);
            }
            if (!accounts.entrySet().containsAll(demos.entrySet())) {
                throw new IllegalArgumentException("演示账号信息不完整");
            }
            return accounts;
        } catch (NoSuchFileException missing) {
            return demos;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("账号文件无效：" + invalid.getMessage(), invalid);
        }
    }

    private void saveRegistry(Map<String, Integer> accounts) throws IOException {
        Files.createDirectories(temporaryDirectory);
        Path temporary = Files.createTempFile(temporaryDirectory, "java-im-accounts-", ".properties");
        try {
            Properties properties = new Properties();
            accounts.forEach((name, suffix) -> properties.setProperty(name, host(suffix)));
            try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                properties.store(writer, "账号与首选本地 IPv4 地址");
            }
            Files.move(temporary, accountDirectory.resolve("registry.properties"),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String host(int suffix) {
        return ADDRESS_PREFIX + suffix;
    }

    private static void closeOnFailure(java.io.Closeable resource, Throwable failure) {
        try {
            resource.close();
        } catch (IOException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    public static final class AccountException extends IOException {
        private AccountException(String message) {
            super(message);
        }
    }

    public static final class Session implements java.io.Closeable {
        private final String name;
        private final int preferred;
        private final int local;
        private final Lease accountLease;
        private final Lease addressLease;

        private Session(String name, int preferred, int local, Lease accountLease, Lease addressLease) {
            this.name = name;
            this.preferred = preferred;
            this.local = local;
            this.accountLease = accountLease;
            this.addressLease = addressLease;
        }

        public String name() {
            return name;
        }

        public String preferredHost() {
            return host(preferred);
        }

        public String localHost() {
            return host(local);
        }

        public String profile() {
            return "account-" + preferred;
        }

        @Override
        public void close() throws IOException {
            try (accountLease; addressLease) {
                // 先释放地址锁，再释放账号锁。
            }
        }
    }

    private static final class Lease implements java.io.Closeable {
        private final Path path;
        private final FileChannel channel;
        private final FileLock lock;
        private boolean closed;

        private Lease(Path path, FileChannel channel, FileLock lock) {
            this.path = path;
            this.channel = channel;
            this.lock = lock;
        }

        static Lease tryAcquire(Path path) throws IOException {
            synchronized (HELD_LEASES) {
                if (HELD_LEASES.contains(path)) {
                    return null;
                }
                var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                boolean acquired = false;
                try {
                    FileLock lock = channel.tryLock();
                    if (lock == null) {
                        return null;
                    }
                    HELD_LEASES.add(path);
                    acquired = true;
                    return new Lease(path, channel, lock);
                } finally {
                    if (!acquired) {
                        channel.close();
                    }
                }
            }
        }

        @Override
        public void close() throws IOException {
            synchronized (HELD_LEASES) {
                if (!closed) {
                    closed = true;
                    try (channel; lock) {
                        // 文件锁会随通道关闭而释放。
                    } finally {
                        HELD_LEASES.remove(path);
                    }
                }
            }
        }
    }
}
