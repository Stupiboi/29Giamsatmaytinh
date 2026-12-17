package monitor.client;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagLayout;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Veyon-style fullscreen AlwaysOnTop overlay used when the teacher locks a workstation.
 * Includes an emergency local hotkey (Ctrl+Shift+Alt+F12) for safe local testing.
 */
public final class ScreenLockOverlay {

    private final AtomicBoolean locked = new AtomicBoolean(false);
    private final List<JFrame> frames = new ArrayList<>();
    private final Runnable onUnlockCallback;

    public ScreenLockOverlay(Runnable onUnlockCallback) {
        this.onUnlockCallback = onUnlockCallback;
    }

    public boolean isLocked() {
        return locked.get();
    }

    public void lock(String message) {
        if (GraphicsEnvironment.isHeadless()) {
            locked.set(true);
            return;
        }
        locked.set(true);
        String displayMsg = (message == null || message.isBlank())
                ? "Vui lòng tập trung theo dõi hướng dẫn của giáo viên."
                : message;

        SwingUtilities.invokeLater(() -> {
            disposeFrames();
            GraphicsDevice[] screens = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            for (GraphicsDevice gd : screens) {
                Rectangle bounds = gd.getDefaultConfiguration().getBounds();
                JFrame frame = buildLockFrame(bounds, displayMsg);
                frames.add(frame);
                frame.setVisible(true);
                frame.toFront();
                frame.requestFocus();
            }
        });
    }

    public void unlock() {
        locked.set(false);
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        SwingUtilities.invokeLater(this::disposeFrames);
    }

    private JFrame buildLockFrame(Rectangle bounds, String message) {
        JFrame frame = new JFrame("Classroom Lock");
        frame.setUndecorated(true);
        frame.setAlwaysOnTop(true);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setBounds(bounds);

        JPanel root = new JPanel(new GridBagLayout());
        root.setBackground(new Color(0x0B, 0x12, 0x30));

        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(new Color(0x0F, 0x1A, 0x3F));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xE2, 0x1D, 0x2D), 2),
                BorderFactory.createEmptyBorder(32, 44, 32, 44)
        ));

        JLabel title = new JLabel("MÀN HÌNH ĐANG BỊ KHÓA BỞI GIÁO VIÊN", SwingConstants.CENTER);
        title.setForeground(Color.WHITE);
        title.setFont(new Font("SansSerif", Font.BOLD, 24));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel body = new JLabel("<html><div style='text-align:center;width:460px;'>" + escapeHtml(message) + "</div></html>");
        body.setForeground(new Color(0xC5, 0xD3, 0xEE));
        body.setFont(new Font("SansSerif", Font.PLAIN, 16));
        body.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel hint = new JLabel("Thiết bị sẽ tự mở khóa khi giáo viên cho phép.", SwingConstants.CENTER);
        hint.setForeground(new Color(0x93, 0xA7, 0xD1));
        hint.setFont(new Font("SansSerif", Font.PLAIN, 13));
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);

        card.add(title);
        card.add(Box.createRigidArea(new Dimension(0, 14)));
        card.add(body);
        card.add(Box.createRigidArea(new Dimension(0, 18)));
        card.add(hint);

        root.add(card);
        frame.setContentPane(root);

        // Emergency admin shortcut for local single-PC demo safety
        root.getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_F12,
                        Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()
                                | KeyEvent.SHIFT_DOWN_MASK | KeyEvent.ALT_DOWN_MASK),
                "emergencyUnlock");
        root.getActionMap().put("emergencyUnlock", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                unlock();
                if (onUnlockCallback != null) onUnlockCallback.run();
            }
        });
        return frame;
    }

    private void disposeFrames() {
        for (JFrame f : frames) {
            f.setVisible(false);
            f.dispose();
        }
        frames.clear();
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
