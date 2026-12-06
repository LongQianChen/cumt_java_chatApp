package cn.edu.course.chat.client;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.util.concurrent.ExecutionException;

public final class AccountFrame extends JFrame {
    private final JTextField name = new JTextField();
    private final JButton login = ChatPalette.button("登录", true);
    private final JButton register = ChatPalette.button("注册并进入", false);
    private final JLabel status = new JLabel("输入名字即可登录或注册");

    public AccountFrame(LocalAccounts accounts, OpenSession openSession) {
        super("青聊 · 登录或注册");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);
        JPanel content = ChatPalette.panel(new BorderLayout(0, 22), Color.WHITE);
        content.setBorder(BorderFactory.createEmptyBorder(28, 30, 26, 30));
        setContentPane(content);

        JPanel heading = ChatPalette.panel(new GridLayout(0, 1, 0, 6), Color.WHITE);
        JLabel title = new JLabel("青聊");
        title.setFont(ChatPalette.font(32, true));
        title.setForeground(new Color(24, 115, 75));
        heading.add(title);
        JLabel subtitle = new JLabel("局域网即时通信");
        subtitle.setFont(ChatPalette.font(15, false));
        subtitle.setForeground(new Color(86, 103, 95));
        heading.add(subtitle);
        content.add(heading, BorderLayout.NORTH);

        JPanel form = ChatPalette.panel(new BorderLayout(0, 8), Color.WHITE);
        JLabel label = new JLabel("账号名字");
        label.setFont(ChatPalette.font(14, true));
        label.setLabelFor(name);
        name.getAccessibleContext().setAccessibleName("账号名字");
        ChatPalette.field(name);
        name.setPreferredSize(new Dimension(318, 42));
        form.add(label, BorderLayout.NORTH);
        form.add(name, BorderLayout.CENTER);
        status.setFont(ChatPalette.font(12, false));
        status.setForeground(new Color(86, 103, 95));
        form.add(status, BorderLayout.SOUTH);
        content.add(form, BorderLayout.CENTER);

        JPanel actions = ChatPalette.panel(new GridLayout(1, 2, 10, 0), Color.WHITE);
        actions.add(register);
        actions.add(login);
        content.add(actions, BorderLayout.SOUTH);
        login.addActionListener(event -> submit(accounts, openSession, false));
        register.addActionListener(event -> submit(accounts, openSession, true));
        getRootPane().setDefaultButton(login);
        pack();
        setLocationRelativeTo(null);
    }

    private void submit(LocalAccounts accounts, OpenSession openSession, boolean newAccount) {
        String entered = name.getText();
        setInputsEnabled(false);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        status.setForeground(new Color(86, 103, 95));
        status.setText(newAccount ? "正在注册…" : "正在登录…");
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                LocalAccounts.Session session = newAccount ? accounts.register(entered) : accounts.login(entered);
                openSession.run(session);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    dispose();
                } catch (ExecutionException failure) {
                    showFailure(errorMessage(failure));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    showFailure("操作已中断，请重试");
                }
            }
        }.execute();
    }

    private void setInputsEnabled(boolean enabled) {
        name.setEnabled(enabled);
        login.setEnabled(enabled);
        register.setEnabled(enabled);
    }

    private void showFailure(String message) {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setInputsEnabled(true);
        status.setText("未能进入聊天");
        status.setForeground(new Color(166, 44, 44));
        JOptionPane.showMessageDialog(this, message, "账号提示", JOptionPane.WARNING_MESSAGE);
        name.requestFocusInWindow();
    }

    public static void showLaunchError(String name, Exception failure) {
        JOptionPane.showMessageDialog(null, errorMessage(failure), "无法打开演示账号 · " + name,
                JOptionPane.WARNING_MESSAGE);
    }

    private static String errorMessage(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof ExecutionException || cause instanceof java.lang.reflect.InvocationTargetException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    @FunctionalInterface
    public interface OpenSession {
        void run(LocalAccounts.Session session) throws Exception;
    }
}
