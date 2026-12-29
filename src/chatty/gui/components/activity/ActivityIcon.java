
package chatty.gui.components.activity;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Three lines of a list, with an optional dot for unread entries.
 */
public class ActivityIcon implements Icon {

    private static final Color UNREAD_COLOR = new Color(230, 80, 50);

    private final int size;
    private final Color color;
    private final boolean hasUnread;

    /**
     * @param size width and height of the icon in pixels
     * @param color the color of the lines
     * @param hasUnread whether to draw the dot
     */
    public ActivityIcon(int size, Color color, boolean hasUnread) {
        this.size = size;
        this.color = color;
        this.hasUnread = hasUnread;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.translate(x, y);
            g2.scale(size, size);
            g2.setColor(color);
            // The dot covers the top right, so the first line is shorter with it
            g2.fill(new RoundRectangle2D.Double(0.10, 0.20, hasUnread ? 0.42 : 0.80, 0.11, 0.08, 0.08));
            g2.fill(new RoundRectangle2D.Double(0.10, 0.46, 0.80, 0.11, 0.08, 0.08));
            g2.fill(new RoundRectangle2D.Double(0.10, 0.72, 0.80, 0.11, 0.08, 0.08));
            if (hasUnread) {
                g2.setColor(UNREAD_COLOR);
                g2.fill(new Ellipse2D.Double(0.62, 0.04, 0.36, 0.36));
            }
        }
        finally {
            g2.dispose();
        }
    }

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }

}
