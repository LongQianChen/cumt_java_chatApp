package cn.edu.course.chat.client;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;

public final class ChatPalette {
    public static final Color WHITE = new Color(0xFFFFFF);
    public static final Color CANVAS = new Color(0xF0F3F2);
    public static final Color PANEL = new Color(0xF8FAF9);
    public static final Color LINE = new Color(0xE0E6E3);
    public static final Color TEXT = new Color(0x23332E);
    public static final Color MUTED = new Color(0x586A62);
    public static final Color ACCENT = new Color(0x087A54);
    public static final Color SELECTED = new Color(0xDBF1E7);
    public static final Color SELF = new Color(0xD4F2DB);
    public static final Color ERROR = new Color(0xA23938);

    private ChatPalette() {
    }

    public static Font font(int size, boolean bold) {
        int weight = bold ? Font.BOLD : Font.PLAIN;
        Font font = new Font("Microsoft YaHei UI", weight, size);
        return font.canDisplay('聊') && !font.getFamily().equals(Font.DIALOG)
                ? font : new Font(Font.DIALOG, weight, size);
    }

    public static JPanel panel(LayoutManager layout, Color color) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(color);
        return panel;
    }

    public static JButton button(String text, boolean primary) {
        JButton button = new JButton(text) {
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D background = (Graphics2D) graphics.create();
                background.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color fill = primary ? ACCENT : SELECTED;
                if (!isEnabled()) {
                    fill = CANVAS;
                } else if (getModel().isPressed()) {
                    fill = fill.darker();
                } else if (getModel().isRollover()) {
                    fill = primary ? new Color(0x096644) : new Color(0xCAE9DA);
                }
                background.setColor(fill);
                background.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                if (hasFocus()) {
                    background.setColor(primary ? WHITE : ACCENT);
                    background.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 5, 10, 10);
                }
                background.dispose();
                super.paintComponent(graphics);
            }
        };
        button.setFont(font(13, true));
        button.setForeground(primary ? WHITE : ACCENT);
        button.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    public static void field(JTextField field) {
        field.setFont(font(13, false));
        field.setForeground(TEXT);
        field.setBackground(WHITE);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
    }

    static JScrollPane scroll(Component content, Color color) {
        JScrollPane pane = new JScrollPane(content);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.getViewport().setBackground(color);
        JScrollBar bar = pane.getVerticalScrollBar();
        bar.setBackground(color);
        bar.setUnitIncrement(22);
        bar.setUI(new BasicScrollBarUI() {
            @Override
            protected JButton createDecreaseButton(int orientation) {
                return emptyButton();
            }

            @Override
            protected JButton createIncreaseButton(int orientation) {
                return emptyButton();
            }

            @Override
            protected void paintTrack(Graphics graphics, javax.swing.JComponent component, Rectangle bounds) {
                graphics.setColor(color);
                graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
            }

            @Override
            protected void paintThumb(Graphics graphics, javax.swing.JComponent component, Rectangle bounds) {
                if (bounds.height <= 0 || !bar.isEnabled()) {
                    return;
                }
                Graphics2D thumb = (Graphics2D) graphics.create();
                thumb.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                thumb.setColor(isDragging || isThumbRollover() ? new Color(0x849A90) : new Color(0xB1C0B9));
                thumb.fillRoundRect(bounds.x + 3, bounds.y + 2, bounds.width - 6, bounds.height - 4, 8, 8);
                thumb.dispose();
            }

            private JButton emptyButton() {
                JButton button = new JButton();
                button.setPreferredSize(new Dimension(0, 0));
                return button;
            }
        });
        bar.setPreferredSize(new Dimension(12, 0));
        return pane;
    }
}
