package cn.edu.course.chat;

import cn.edu.course.chat.client.ClientPreferences;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;

final class ClientPreferencesTest {
    static void run() throws Exception {
        Path tmp = Files.createDirectories(Path.of("tmp"));
        Path root = Files.createTempDirectory(tmp, "qingchat-preferences-test-");
        try {
            Path first = Files.createDirectory(root.resolve("account-11"));
            Path second = Files.createDirectory(root.resolve("account-12"));
            var settings = new ClientPreferences(first, root);
            var saved = new ClientPreferences.State(Set.of("丰川祥子"), Set.of("莫菲斯"),
                    Map.of("PUBLIC", "公共聊天草稿", "莫菲斯", "私聊草稿\n第二行😀"),
                    Map.of("GROUP:550e8400-e29b-41d4-a716-446655440000", "开发讨论"));
            settings.save(saved);
            if (!saved.equals(new ClientPreferences(first, root).load())) {
                throw new AssertionError("好友、置顶、群组和 Unicode 草稿应能从文件完整读取");
            }
            if (!new ClientPreferences(second, root).load().friends().isEmpty()) {
                throw new AssertionError("另一账号应独立读取设置");
            }
            var updated = new ClientPreferences.State(Set.of(), saved.pinned(), saved.drafts());
            settings.save(updated);
            if (!updated.equals(settings.load())) {
                throw new AssertionError("删除好友不影响该会话的草稿和置顶");
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
        System.out.println("ClientPreferencesTest 通过：好友、置顶、草稿恢复及账号隔离");
    }
}
