package cn.edu.course.chat.client;

import cn.edu.course.chat.common.Validation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

public final class ClientPreferences {
    static final int MAX_ITEMS = 64;
    static final int MAX_DRAFT_CHARS = 10_000;
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    private final Path file;
    private final Path temporaryRoot;

    public ClientPreferences(Path directory, Path temporaryRoot) {
        file = directory.resolve("preferences.properties");
        this.temporaryRoot = temporaryRoot;
    }

    public State load() throws IOException {
        Properties properties = new Properties();
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                throw new IOException("会话设置文件超过大小限制");
            }
            try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(input);
            }
        } catch (NoSuchFileException missing) {
            return State.empty();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("会话设置格式无效", invalid);
        }
        Set<String> friends = new TreeSet<>();
        Set<String> pinned = new TreeSet<>();
        Map<String, String> drafts = new LinkedHashMap<>();
        Map<String, String> groups = new LinkedHashMap<>();
        try {
            for (String key : properties.stringPropertyNames()) {
                if (key.startsWith("friend.")) {
                    friends.add(Validation.nickname(key.substring("friend.".length())));
                } else if (key.startsWith("pin.")) {
                    pinned.add(Validation.nickname(key.substring("pin.".length())));
                } else if (key.startsWith("draft.")) {
                    String conversation = key.substring("draft.".length());
                    if (!ConversationModel.PUBLIC.equals(conversation) && !conversation.startsWith("GROUP:")) {
                        Validation.nickname(conversation);
                    }
                    drafts.put(conversation, properties.getProperty(key));
                } else if (key.startsWith("group.")) {
                    String id = key.substring("group.".length());
                    if (!id.matches("GROUP:[0-9a-fA-F-]{36}")) {
                        throw new IllegalArgumentException("群组编号无效");
                    }
                    groups.put(id, properties.getProperty(key));
                }
            }
            return new State(friends, pinned, drafts, groups);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("会话设置内容无效", invalid);
        }
    }

    public void save(State state) throws IOException {
        Properties properties = new Properties();
        state.friends().forEach(name -> properties.setProperty("friend." + name, "true"));
        state.pinned().forEach(name -> properties.setProperty("pin." + name, "true"));
        state.drafts().forEach((name, draft) -> properties.setProperty("draft." + name, draft));
        state.groups().forEach((id, name) -> properties.setProperty("group." + id, name));
        Files.createDirectories(temporaryRoot);
        Path temporary = Files.createTempFile(temporaryRoot, "qingchat-preferences-", ".tmp");
        try {
            try (var output = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                properties.store(output, "青聊会话设置");
            }
            if (Files.size(temporary) > MAX_FILE_BYTES) {
                throw new IOException("会话设置超过可保存的大小");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public record State(Set<String> friends, Set<String> pinned, Map<String, String> drafts,
                        Map<String, String> groups) {
        public State(Set<String> friends, Set<String> pinned, Map<String, String> drafts) {
            this(friends, pinned, drafts, Map.of());
        }

        public State {
            friends = Set.copyOf(friends);
            pinned = Set.copyOf(pinned);
            drafts = Map.copyOf(drafts);
            groups = Map.copyOf(groups);
            groups.forEach((id, name) -> {
                if (!id.matches("GROUP:[0-9a-fA-F-]{36}") || name == null || name.isBlank()
                        || name.codePointCount(0, name.length()) > 32) {
                    throw new IllegalArgumentException("群组设置无效");
                }
            });
            if (friends.size() > MAX_ITEMS || pinned.size() > MAX_ITEMS || drafts.size() > MAX_ITEMS
                    || groups.size() > MAX_ITEMS
                    || drafts.values().stream().anyMatch(text -> text.length() > MAX_DRAFT_CHARS)) {
                throw new IllegalArgumentException("会话设置超过容量限制");
            }
        }

        static State empty() {
            return new State(Set.of(), Set.of(), Map.of());
        }
    }
}
