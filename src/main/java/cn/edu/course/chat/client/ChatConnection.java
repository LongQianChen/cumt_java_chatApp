package cn.edu.course.chat.client;

import cn.edu.course.chat.common.Frame;
import cn.edu.course.chat.common.MessageType;
import cn.edu.course.chat.common.ProtocolCodec;
import cn.edu.course.chat.common.Validation;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class ChatConnection implements AutoCloseable {
    public enum State { DISCONNECTED, CONNECTING, CONNECTED, CLOSING }

    public interface Listener {
        void onState(State state, String detail);
        void onFrame(Frame frame);
    }

    public record Options(int connectMillis, long handshakeMillis, long idleMillis,
                          long pingMillis, int queueCapacity, long checkMillis) {
        public Options {
            if (connectMillis < 1 || handshakeMillis < 1 || idleMillis < 1
                    || pingMillis < 1 || queueCapacity < 1 || queueCapacity > 128 || checkMillis < 1) {
                throw new IllegalArgumentException("连接容量与期限必须为正数");
            }
        }

        public static Options defaults() {
            return new Options(5000, 10000, 45000, 15000, 128, 1000);
        }
    }

    private final Object lifecycle = new Object();
    private final Listener listener;
    private final Options options;
    private final AtomicLong requestIds = new AtomicLong();
    private final Set<Thread> workers = ConcurrentHashMap.newKeySet();
    private final String threadPrefix = "chat-client-" + Integer.toHexString(System.identityHashCode(this)) + "-";
    private final ThreadPoolExecutor callbacks;
    private volatile State state = State.DISCONNECTED;
    private volatile String endpoint = "";
    private long generation;
    private boolean closed;
    private Session current;

    public ChatConnection(Listener listener) {
        this(listener, Options.defaults());
    }

    public ChatConnection(Listener listener, Options options) {
        this.listener = Objects.requireNonNull(listener, "listener");
        this.options = Objects.requireNonNull(options, "options");
        callbacks = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(128), task -> worker("callbacks", task));
    }

    public void connect(String localHost, String host, int port, String nickname) {
        Validation.host(localHost);
        Validation.host(host);
        Validation.port(port);
        String acceptedNickname = Validation.nickname(nickname);
        synchronized (lifecycle) {
            if (closed) {
                throw new IllegalStateException("客户端连接组件已经关闭");
            }
            if (state != State.DISCONNECTED) {
                throw new IllegalStateException("当前连接尚未结束");
            }
            Session session = new Session(++generation, localHost, host, port, acceptedNickname);
            current = session;
            endpoint = "";
            state = State.CONNECTING;
            session.timer.scheduleWithFixedDelay(() -> check(session), options.checkMillis(),
                    options.checkMillis(), TimeUnit.MILLISECONDS);
            startWorker("reader-" + session.generation, () -> read(session));
            dispatchState(session, State.CONNECTING,
                    "正在通过本地地址 " + localHost + " 连接 " + host + ":" + port);
        }
    }

    public long send(String recipient, String text) {
        if (recipient == null) {
            throw new IllegalArgumentException("接收对象不能为空");
        }
        String target = "PUBLIC".equals(recipient) || recipient.startsWith("GROUP:")
                ? recipient : Validation.nickname(recipient);
        Validation.text(text);
        synchronized (lifecycle) {
            Session session = current;
            if (closed || state != State.CONNECTED || session == null || session.stopped.get()) {
                throw new IllegalStateException("当前未连接，无法发送消息");
            }
            if (target.equals(session.nickname)) {
                throw new IllegalArgumentException("不能向自己发送私聊消息");
            }
            long id = nextRequestId();
            MessageType type = "PUBLIC".equals(target) ? MessageType.PUBLIC_SEND
                    : target.startsWith("GROUP:") ? MessageType.GROUP_SEND : MessageType.PRIVATE_SEND;
            if (!session.outgoing.offer(Frame.request(type, id, "", target, text))) {
                throw new IllegalStateException("发送队列已满，请稍后重试");
            }
            return id;
        }
    }

    public long requestFriend(String nickname) {
        return sendAction(MessageType.FRIEND_REQUEST, Validation.nickname(nickname), "", java.util.List.of());
    }

    public long decideFriendRequest(String nickname, boolean accepted) {
        return sendAction(MessageType.FRIEND_DECISION, Validation.nickname(nickname),
                accepted ? "ACCEPT" : "DECLINE", java.util.List.of());
    }

    public long createGroup(String name, java.util.List<String> members) {
        String groupName = name == null ? "" : name.strip();
        if (groupName.isEmpty() || groupName.codePointCount(0, groupName.length()) > 32) {
            throw new IllegalArgumentException("群名称须为 1～32 个字符");
        }
        if (groupName.getBytes(StandardCharsets.UTF_8).length > 128) {
            throw new IllegalArgumentException("群名称的 UTF-8 长度不能超过 128 字节");
        }
        java.util.List<String> acceptedMembers = members.stream().map(Validation::nickname).distinct().toList();
        if (acceptedMembers.isEmpty() || acceptedMembers.size() > 9) {
            throw new IllegalArgumentException("请选择 1～9 位在线成员");
        }
        return sendAction(MessageType.GROUP_CREATE, "", groupName, acceptedMembers);
    }

    private long sendAction(MessageType type, String target, String text, java.util.List<String> users) {
        synchronized (lifecycle) {
            Session session = current;
            if (closed || state != State.CONNECTED || session == null || session.stopped.get()) {
                throw new IllegalStateException("当前未连接，无法操作");
            }
            long id = nextRequestId();
            if (!session.outgoing.offer(new Frame(type, id, 0, "", "", target, text, users))) {
                throw new IllegalStateException("发送队列已满，请稍后重试");
            }
            return id;
        }
    }

    public void disconnect() {
        synchronized (lifecycle) {
            Session session = current;
            if (session == null || state == State.DISCONNECTED || state == State.CLOSING) {
                return;
            }
            boolean joined = state == State.CONNECTED;
            session.requestedStop = "已主动断开连接";
            state = State.CLOSING;
            dispatchState(session, State.CLOSING, "正在断开连接");
            try {
                if (joined) {
                    session.outgoing.clear();
                    session.outgoing.add(Frame.request(MessageType.LEAVE, nextRequestId(), "", "", ""));
                    session.timer.schedule(() -> finish(session, session.requestedStop),
                            options.connectMillis(), TimeUnit.MILLISECONDS);
                } else {
                    session.timer.execute(() -> finish(session, session.requestedStop));
                }
            } catch (RejectedExecutionException exception) {
                if (!session.stopped.get()) {
                    throw exception;
                }
            }
        }
    }

    public State state() {
        return state;
    }

    public String endpoint() {
        return endpoint;
    }

    @Override
    public void close() {
        Session session;
        synchronized (lifecycle) {
            if (closed) {
                return;
            }
            closed = true;
            session = current;
            if (session != null) {
                session.requestedStop = "客户端已经关闭";
            }
        }
        if (session != null) {
            finish(session, session.requestedStop);
        }
        callbacks.shutdown();
        try {
            for (Thread thread : Set.copyOf(workers)) {
                if (thread != Thread.currentThread()) {
                    thread.join(5000);
                    if (thread.isAlive()) {
                        throw new IllegalStateException("客户端后台线程未能结束：" + thread.getName());
                    }
                }
            }
            if (!Thread.currentThread().getName().equals(threadPrefix + "callbacks")
                    && !callbacks.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("客户端回调线程未能结束");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待客户端关闭时被中断", exception);
        }
    }

    private void read(Session session) {
        String failureContext = "本地绑定失败（地址 " + session.localHost + "）";
        try {
            Socket socket = new Socket();
            session.socket = socket;
            if (session.stopped.get()) {
                socket.close();
                return;
            }
            socket.bind(new InetSocketAddress(session.localHost, 0));
            session.phase = "远端连接";
            failureContext = "远端连接失败（" + session.host + ":" + session.port + "）";
            socket.connect(new InetSocketAddress(session.host, session.port), options.connectMillis());
            socket.setTcpNoDelay(true);
            String actualEndpoint = socket.getLocalAddress().getHostAddress() + ":" + socket.getLocalPort()
                    + " → " + socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
            synchronized (lifecycle) {
                if (!active(session)) {
                    return;
                }
                session.connectedAt = System.nanoTime();
                session.lastReceived = session.connectedAt;
                endpoint = actualEndpoint;
                session.outgoing.add(Frame.request(MessageType.JOIN, session.joinId, session.nickname, "", ""));
                startWorker("writer-" + session.generation, () -> write(session));
            }
            new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true)
                    .println("[客户端] Socket 已连接：" + actualEndpoint);
            failureContext = "接收失败，连接已断开";
            while (!session.stopped.get()) {
                Frame frame = ProtocolCodec.read(socket.getInputStream());
                if (frame == null) {
                    throw new EOFException("服务端已经关闭连接");
                }
                receive(session, frame);
            }
        } catch (IOException | IllegalArgumentException exception) {
            finish(session, failureContext + "：" + exception.getMessage());
        } finally {
            finish(session, "连接已结束");
        }
    }

    private void write(Session session) {
        try {
            while (!session.stopped.get()) {
                Frame frame = session.outgoing.take();
                ProtocolCodec.write(session.socket.getOutputStream(), frame);
                if (frame.type() == MessageType.LEAVE) {
                    finish(session, session.requestedStop);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            finish(session, "发送失败：" + exception.getMessage());
        } finally {
            finish(session, "发送线程已经结束");
        }
    }

    private void receive(Session session, Frame frame) throws IOException {
        boolean rejected = false;
        synchronized (lifecycle) {
            if (!active(session)) {
                return;
            }
            if (state == State.CONNECTING) {
                if (frame.type() == MessageType.ERROR && frame.requestId() == session.joinId) {
                    dispatchFrame(session, frame);
                    session.requestedStop = "加入被拒绝：" + frame.text();
                    rejected = true;
                } else if (frame.type() == MessageType.WELCOME && frame.requestId() == session.joinId
                        && frame.from().equals(session.nickname)) {
                    state = State.CONNECTED;
                    session.lastPing = System.nanoTime();
                    dispatchState(session, State.CONNECTED, "已连接 " + endpoint);
                    dispatchFrame(session, frame);
                } else {
                    throw new IOException("服务端握手消息无效");
                }
            } else if (state == State.CONNECTED) {
                switch (frame.type()) {
                    case USER_LIST, CHAT_EVENT, NOTICE, ERROR, PONG, FRIEND_REQUEST,
                            FRIEND_DECISION, GROUP_LIST -> dispatchFrame(session, frame);
                    default -> throw new IOException("服务端消息方向或连接状态无效");
                }
            }
            session.lastReceived = System.nanoTime();
        }
        if (rejected) {
            finish(session, session.requestedStop);
        }
    }

    private void check(Session session) {
        String reason = null;
        long now = System.nanoTime();
        synchronized (lifecycle) {
            if (!active(session)) {
                return;
            }
            if (state == State.CONNECTING) {
                if (session.connectedAt == 0 && elapsed(now, session.startedAt) >= options.connectMillis()) {
                    reason = session.phase + "超时";
                } else if (session.connectedAt != 0
                        && elapsed(now, session.connectedAt) >= options.handshakeMillis()) {
                    reason = "等待服务端 WELCOME 超时";
                }
            } else if (state == State.CONNECTED) {
                if (elapsed(now, session.lastReceived) >= options.idleMillis()) {
                    reason = "服务端心跳超时，连接已断开";
                } else if (elapsed(now, session.lastPing) >= options.pingMillis()) {
                    if (!session.outgoing.offer(Frame.request(MessageType.PING, nextRequestId(), "", "", ""))) {
                        reason = "发送队列已满，连接已断开";
                    }
                    session.lastPing = now;
                }
            }
        }
        if (reason != null) {
            finish(session, reason);
        }
    }

    private void finish(Session session, String detail) {
        if (!session.stopped.compareAndSet(false, true)) {
            return;
        }
        session.timer.shutdownNow();
        try {
            Socket socket = session.socket;
            if (socket != null) {
                socket.close();
            }
        } catch (IOException exception) {
            detail += "；关闭 Socket 失败：" + exception.getMessage();
        }
        session.outgoing.clear();
        Thread writer = session.writer;
        if (writer != null) {
            writer.interrupt();
        }
        synchronized (lifecycle) {
            if (current == session) {
                current = null;
                state = State.DISCONNECTED;
                endpoint = "";
                dispatchState(session, State.DISCONNECTED,
                        session.requestedStop == null ? detail : session.requestedStop);
            }
        }
    }

    private boolean active(Session session) {
        return !closed && current == session && !session.stopped.get();
    }

    private void dispatchState(Session session, State next, String detail) {
        dispatch(session, () -> listener.onState(next, detail), next == State.DISCONNECTED);
    }

    private void dispatchFrame(Session session, Frame frame) {
        dispatch(session, () -> listener.onFrame(frame), false);
    }

    private void dispatch(Session session, Runnable action, boolean terminal) {
        if (closed || (!terminal && session.callbackOverflow.get())) {
            return;
        }
        Runnable delivery = () -> {
            synchronized (lifecycle) {
                if (closed || generation != session.generation) {
                    return;
                }
            }
            action.run();
        };
        try {
            callbacks.execute(delivery);
        } catch (RejectedExecutionException exception) {
            if (closed || callbacks.isShutdown()) {
                return;
            }
            callbacks.getQueue().clear();
            if (terminal) {
                callbacks.execute(delivery);
            } else if (session.callbackOverflow.compareAndSet(false, true)) {
                startWorker("callback-overflow-" + session.generation, () -> {
                    session.requestedStop = "界面事件队列已满，连接已断开";
                    finish(session, session.requestedStop);
                });
            }
        }
    }

    private Thread worker(String label, Runnable action) {
        Thread thread = new Thread(() -> {
            try {
                action.run();
            } finally {
                workers.remove(Thread.currentThread());
            }
        }, threadPrefix + label);
        workers.add(thread);
        return thread;
    }

    private void startWorker(String label, Runnable action) {
        Thread thread = worker(label, action);
        if (label.startsWith("writer-") && current != null) {
            current.writer = thread;
        }
        thread.start();
    }

    private long nextRequestId() {
        return requestIds.updateAndGet(value -> value == Long.MAX_VALUE ? 1 : value + 1);
    }

    private static long elapsed(long now, long then) {
        return TimeUnit.NANOSECONDS.toMillis(now - then);
    }

    private final class Session {
        final long generation;
        final String localHost;
        final String host;
        final int port;
        final String nickname;
        final long joinId = nextRequestId();
        final ArrayBlockingQueue<Frame> outgoing = new ArrayBlockingQueue<>(options.queueCapacity());
        final AtomicBoolean stopped = new AtomicBoolean();
        final AtomicBoolean callbackOverflow = new AtomicBoolean();
        final long startedAt = System.nanoTime();
        final ScheduledExecutorService timer;
        volatile long connectedAt;
        volatile long lastReceived;
        volatile long lastPing;
        volatile Thread writer;
        volatile Socket socket;
        volatile String phase = "本地绑定";
        volatile String requestedStop;

        Session(long generation, String localHost, String host, int port, String nickname) {
            this.generation = generation;
            this.localHost = localHost;
            this.host = host;
            this.port = port;
            this.nickname = nickname;
            timer = Executors.newSingleThreadScheduledExecutor(task -> worker("timer-" + generation, task));
        }
    }
}
