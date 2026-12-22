package monitor.client;

import monitor.protocol.ScreenFrameCodec.ScreenFrame;
import monitor.protocol.ScreenFrameCodec.Tile;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Student-side viewer window that displays the teacher's live screen broadcast.
 * Supports Windowed (resizable/minimizable) and Fullscreen AlwaysOnTop modes,
 * plus an emergency local hotkey (Ctrl+Shift+Alt+F12) for safe single-PC testing.
 */
public final class TeacherScreenViewer {

    private final AtomicBoolean active = new AtomicBoolean(false);
    private JFrame frame;
    private ScreenPanel canvasPanel;
    private JLabel statusLabel;
    private BufferedImage composite;
    private String currentMode = "windowed";

    public boolean isActive() {
        return active.get();
    }

    public void open(String mode) {
        this.currentMode = "fullscreen".equalsIgnoreCase(mode) ? "fullscreen" : "windowed";
        active.set(true);
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (frame != null) {
                frame.dispose();
            }
            frame = buildFrame();
            frame.setVisible(true);
            frame.toFront();
        });
    }

    public void applyFrame(ScreenFrame sf) {
        if (!active.get() || sf == null || sf.screenW() <= 0 || sf.screenH() <= 0) {
            return;
        }
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        // Decode tiles off the Swing EDT so UI stays responsive
        BufferedImage[] decoded = new BufferedImage[sf.tiles().size()];
        for (int i = 0; i < sf.tiles().size(); i++) {
            Tile t = sf.tiles().get(i);
            try {
                decoded[i] = ImageIO.read(new ByteArrayInputStream(t.jpegBytes()));
            } catch (IOException ignored) {}
        }

        SwingUtilities.invokeLater(() -> {
            if (!active.get() || frame == null || canvasPanel == null) return;
            if (composite == null || composite.getWidth() != sf.screenW() || composite.getHeight() != sf.screenH()) {
                composite = new BufferedImage(sf.screenW(), sf.screenH(), BufferedImage.TYPE_INT_RGB);
            }
            Graphics2D g = composite.createGraphics();
            for (int i = 0; i < sf.tiles().size(); i++) {
                if (decoded[i] != null) {
                    Tile t = sf.tiles().get(i);
                    g.drawImage(decoded[i], t.x(), t.y(), t.w(), t.h(), null);
                }
            }
            g.dispose();
            canvasPanel.setImage(composite);
            if (statusLabel != null) {
                statusLabel.setText(String.format("Đang xem màn hình Giáo viên · %dx%d · %d/%d ô",
                        sf.screenW(), sf.screenH(), sf.tiles().size(), 24));
            }
        });
    }

    public void close() {
        active.set(false);
        composite = null;
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (frame != null) {
                frame.setVisible(false);
                frame.dispose();
                frame = null;
            }
        });
    }

    private JFrame buildFrame() {
        boolean full = "fullscreen".equals(currentMode);
        JFrame f = new JFrame("Màn hình Giáo viên — Lab 29");
        f.setUndecorated(full);
        f.setAlwaysOnTop(full);
        f.setDefaultCloseOperation(full ? JFrame.DO_NOTHING_ON_CLOSE : JFrame.HIDE_ON_CLOSE);

        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        if (full) {
            f.setBounds(0, 0, screen.width, screen.height);
        } else {
            int w = Math.min(1120, Math.max(720, (int) (screen.width * 0.78)));
            int h = Math.min(680, Math.max(460, (int) (screen.height * 0.78)));
            f.setSize(w, h);
            f.setLocationRelativeTo(null);
        }

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(new Color(0x0B, 0x12, 0x30));

        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(new Color(0x0F, 0x1A, 0x3F));
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0x22, 0x36, 0x6B)),
                BorderFactory.createEmptyBorder(8, 14, 8, 14)));

        statusLabel = new JLabel("Đang kết nối luồng màn hình Giáo viên...");
        statusLabel.setForeground(Color.WHITE);
        statusLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        bar.add(statusLabel, BorderLayout.WEST);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        if (!full) {
            JButton pinBtn = new JButton("Ghim trên cùng");
            pinBtn.setBackground(new Color(0x14, 0x23, 0x52));
            pinBtn.setForeground(Color.WHITE);
            pinBtn.setFocusPainted(false);
            pinBtn.addActionListener(e -> {
                boolean next = !f.isAlwaysOnTop();
                f.setAlwaysOnTop(next);
                pinBtn.setText(next ? "Bỏ ghim" : "Ghim trên cùng");
            });
            actions.add(pinBtn);
        }

        bar.add(actions, BorderLayout.EAST);
        root.add(bar, BorderLayout.NORTH);

        canvasPanel = new ScreenPanel();
        root.add(canvasPanel, BorderLayout.CENTER);

        // Safety hotkey for single-PC local testing
        root.getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_F12,
                        Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()
                                | KeyEvent.SHIFT_DOWN_MASK | KeyEvent.ALT_DOWN_MASK),
                "emergencyCloseViewer");
        root.getActionMap().put("emergencyCloseViewer", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                close();
            }
        });

        f.setContentPane(root);
        return f;
    }

    private static final class ScreenPanel extends JPanel {
        private BufferedImage image;

        ScreenPanel() {
            setBackground(new Color(0x05, 0x09, 0x19));
        }

        void setImage(BufferedImage img) {
            this.image = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (image == null) return;
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            int pw = getWidth();
            int ph = getHeight();
            double scale = Math.min((double) pw / image.getWidth(), (double) ph / image.getHeight());
            int dw = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int dh = Math.max(1, (int) Math.round(image.getHeight() * scale));
            int dx = (pw - dw) / 2;
            int dy = (ph - dh) / 2;
            g2.drawImage(image, dx, dy, dw, dh, null);
        }
    }
}
