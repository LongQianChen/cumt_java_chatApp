package cn.edu.course.chat.client;

import javax.swing.JTextArea;
import javax.swing.text.BadLocationException;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.List;

final class TranscriptArea extends JTextArea {
    record Card(int start, int end, String heading, String body, Color color) {
    }

    private List<Card> cards = List.of();

    TranscriptArea() {
        setEditable(false);
        setOpaque(false);
        setForeground(ChatPalette.TEXT);
        setBackground(ChatPalette.CANVAS);
        setSelectionColor(new Color(0xB8DDC9));
        setSelectedTextColor(ChatPalette.TEXT);
        setLineWrap(true);
        setWrapStyleWord(true);
        setFont(new Font(Font.DIALOG, Font.PLAIN, 15));
        setMargin(new Insets(16, 24, 14, 24));
    }

    void display(String text, List<Card> cards) {
        this.cards = List.copyOf(cards);
        setText(text);
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D surface = (Graphics2D) graphics.create();
        Rectangle clip = surface.getClipBounds();
        if (clip == null) {
            clip = new Rectangle(0, 0, getWidth(), getHeight());
        }
        surface.setColor(getBackground());
        surface.fill(clip);
        surface.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int left = getInsets().left;
        int start = viewToModel2D(new Point2D.Double(left, clip.getMinY() - 4));
        int end = viewToModel2D(new Point2D.Double(left, clip.getMaxY() + 4));
        for (Card card : cards) {
            if (card.end() >= start && card.start() <= end) {
                drawCard(surface, card, left);
            }
        }
        surface.dispose();
        super.paintComponent(graphics);
    }

    private void drawCard(Graphics2D graphics, Card card, int left) {
        try {
            Rectangle2D top = modelToView2D(card.start());
            Rectangle2D bottom = modelToView2D(card.end());
            if (top == null || bottom == null) {
                return;
            }
            int minimum = graphics.getFontMetrics().stringWidth(card.heading());
            int body = card.body().lines().mapToInt(line -> graphics.getFontMetrics().stringWidth(line.replace("\t", "        ")))
                    .max().orElse(0);
            int width = Math.min(getWidth() - getInsets().right - left + 20, Math.max(minimum, body) + 22);
            graphics.setColor(card.color());
            graphics.fillRoundRect(left - 10, (int) top.getY() - 4, width,
                    (int) Math.ceil(bottom.getMaxY() - top.getY()) + 8, 13, 13);
        } catch (BadLocationException failure) {
            throw new IllegalStateException("聊天记录的显示位置无效", failure);
        }
    }
}
