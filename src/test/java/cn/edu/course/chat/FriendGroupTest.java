package cn.edu.course.chat;

import cn.edu.course.chat.common.Frame;
import cn.edu.course.chat.common.MessageType;
import cn.edu.course.chat.common.ProtocolCodec;
import cn.edu.course.chat.server.ChatServer;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

public final class FriendGroupTest {
    private FriendGroupTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        Path testRoot = Files.createTempDirectory(Files.createDirectories(Path.of("tmp")), "friend-group-test-");
        try {
            String groupId;
            try (ChatServer server = new ChatServer("127.0.0.1", 0, testRoot);
                 Probe alice = new Probe("Alice"); Probe bea = new Probe("Bea");
                 Probe cy = new Probe("Cy"); Probe dee = new Probe("Dee")) {
                server.start();
                alice.join(server.port());
                bea.join(server.port());
                cy.join(server.port());
                dee.join(server.port());

                alice.write(Frame.request(MessageType.FRIEND_REQUEST, 2, "", "OfflineUser", ""));
                check(alice.await(MessageType.ERROR).text().equals("USER_OFFLINE"),
                        "离线对象的好友请求须明确拒绝");
                alice.write(Frame.request(MessageType.FRIEND_REQUEST, 3, "", "Bea", ""));
                Frame request = bea.await(MessageType.FRIEND_REQUEST);
                check(request.from().equals("Alice"), "好友请求必须显示真实发起者");
                bea.write(Frame.request(MessageType.FRIEND_DECISION, 4, "", "Alice", "DECLINE"));
                check(bea.await(MessageType.FRIEND_DECISION).text().equals("DECLINED"), "拒绝请求需要确认回执");
                check(alice.await(MessageType.FRIEND_DECISION).text().equals("DECLINED"), "发起者需要收到拒绝结果");

                alice.write(Frame.request(MessageType.FRIEND_REQUEST, 5, "", "Bea", ""));
                bea.await(MessageType.FRIEND_REQUEST);
                bea.write(Frame.request(MessageType.FRIEND_DECISION, 6, "", "Alice", "ACCEPT"));
                check(bea.await(MessageType.FRIEND_DECISION).text().equals("ACCEPTED"), "同意请求需要确认回执");
                check(alice.await(MessageType.FRIEND_DECISION).text().equals("ACCEPTED"), "发起者需要收到同意结果");

                Frame create = new Frame(MessageType.GROUP_CREATE, 7, 0, "", "", "",
                        "开发讨论", List.of("Bea", "Cy"));
                alice.write(create);
                Frame aliceGroup = alice.await(MessageType.GROUP_LIST);
                Frame beaGroup = bea.await(MessageType.GROUP_LIST);
                Frame cyGroup = cy.await(MessageType.GROUP_LIST);
                check(aliceGroup.to().startsWith("GROUP:") && aliceGroup.to().equals(beaGroup.to())
                        && aliceGroup.to().equals(cyGroup.to()), "群成员必须收到相同群组编号");
                check(aliceGroup.from().equals("开发讨论") && aliceGroup.users().size() == 3,
                        "群信息须包含名称和全部成员");
                groupId = aliceGroup.to();

                alice.write(Frame.request(MessageType.GROUP_SEND, 8, "", aliceGroup.to(), "大家好"));
                check(alice.await(MessageType.CHAT_EVENT).to().equals(aliceGroup.to()), "群消息须回显给发送者");
                check(bea.await(MessageType.CHAT_EVENT).text().equals("大家好"), "群消息须送达成员");
                check(cy.await(MessageType.CHAT_EVENT).text().equals("大家好"), "群消息须送达全部成员");
                dee.write(Frame.request(MessageType.GROUP_SEND, 2, "", aliceGroup.to(), "越权消息"));
                check(dee.await(MessageType.ERROR).text().equals("GROUP_FORBIDDEN"), "非成员群消息须被拒绝");
            }
            try (ChatServer server = new ChatServer("127.0.0.1", 0, testRoot);
                 Probe alice = new Probe("Alice"); Probe bea = new Probe("Bea")) {
                server.start();
                alice.join(server.port());
                bea.join(server.port());
                check(alice.await(MessageType.GROUP_LIST).to().equals(groupId), "服务重启后群资料须恢复");
                check(bea.await(MessageType.GROUP_LIST).to().equals(groupId), "群成员重连后须恢复会话");
                alice.write(Frame.request(MessageType.GROUP_SEND, 2, "", groupId, "重启后仍可聊天"));
                check(alice.await(MessageType.CHAT_EVENT).text().equals("重启后仍可聊天"), "重启后的群消息须回显");
                check(bea.await(MessageType.CHAT_EVENT).text().equals("重启后仍可聊天"), "重启后的群消息须送达成员");
            }
        } finally {
            try (var paths = Files.walk(testRoot)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
        System.out.println("FriendGroupTest 通过：好友请求需确认，群聊按成员路由");
    }

    private static final class Probe implements AutoCloseable {
        private final String nickname;
        private final Socket socket = new Socket();
        private long requestId = 1;

        private Probe(String nickname) {
            this.nickname = nickname;
        }

        private void join(int port) throws Exception {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 2_000);
            socket.setSoTimeout(4_000);
            write(Frame.request(MessageType.JOIN, requestId++, nickname, "", ""));
            check(await(MessageType.WELCOME).from().equals(nickname), "昵称须完成服务端握手");
        }

        private void write(Frame frame) throws Exception {
            ProtocolCodec.write(socket.getOutputStream(), frame);
        }

        private Frame await(MessageType wanted) throws Exception {
            while (true) {
                Frame frame = ProtocolCodec.read(socket.getInputStream());
                check(frame != null, "等待 " + wanted + " 期间连接关闭");
                if (frame.type() == wanted) {
                    return frame;
                }
            }
        }

        @Override
        public void close() throws Exception {
            socket.close();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
