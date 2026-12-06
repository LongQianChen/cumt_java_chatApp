package cn.edu.course.chat.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

final class GroupStore {
    private static final long MAX_FILE_BYTES = 1024 * 1024;
    private final Path file;
    private final Path temporaryRoot;

    GroupStore(Path applicationRoot) {
        file = applicationRoot.resolve("data/im/groups.properties");
        temporaryRoot = applicationRoot.resolve("tmp");
    }

    Map<String, ChatGroup> load() throws IOException {
        Properties properties = new Properties();
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                throw new IOException("群组资料超过容量限制");
            }
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
        } catch (NoSuchFileException missing) {
            return Map.of();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("群组资料格式无效", invalid);
        }
        Map<String, ChatGroup> groups = new LinkedHashMap<>();
        for (String key : properties.stringPropertyNames()) {
            if (!key.startsWith("group.") || !key.endsWith(".name")) {
                continue;
            }
            String id = "GROUP:" + key.substring("group.".length(), key.length() - ".name".length());
            try {
                UUID.fromString(id.substring("GROUP:".length()));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("群组编号无效", invalid);
            }
            String name = properties.getProperty(key);
            String rawMembers = properties.getProperty("group." + id.substring("GROUP:".length()) + ".members");
            if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > 32
                    || rawMembers == null) {
                throw new IOException("群组资料字段无效");
            }
            Set<String> members = new LinkedHashSet<>();
            for (String member : rawMembers.split(",", -1)) {
                if (!member.matches("[\\p{L}\\p{N}_-]{1,16}") || !members.add(member)) {
                    throw new IOException("群组成员资料无效");
                }
            }
            if (members.size() < 2 || members.size() > 10 || groups.size() >= 64) {
                throw new IOException("群组成员数量或群组总数超出范围");
            }
            groups.put(id, new ChatGroup(id, name, members));
        }
        return Map.copyOf(groups);
    }

    void save(Map<String, ChatGroup> groups) throws IOException {
        Properties properties = new Properties();
        groups.values().forEach(group -> {
            String uuid = group.id().substring("GROUP:".length());
            properties.setProperty("group." + uuid + ".name", group.name());
            properties.setProperty("group." + uuid + ".members", String.join(",", group.members()));
        });
        Files.createDirectories(temporaryRoot);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(temporaryRoot, "qingchat-groups-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                properties.store(writer, "青聊群组");
            }
            if (Files.size(temporary) > MAX_FILE_BYTES) {
                throw new IOException("群组资料超过容量限制");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    record ChatGroup(String id, String name, Set<String> members) {
        ChatGroup {
            members = Set.copyOf(members);
        }
    }
}
