package monitor.client;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;

/**
 * Non-blocking AlwaysOnTop popup window used to show announcements from the teacher.
 */
public final class PopupNotifier {

    private PopupNotifier() {}

    public static void show(String title, String message) {
        if (GraphicsEnvironment.isHeadless()) {
            System.out.printf("[Popup] %s: %s%n", title, message);
            return;
        }
        String safeTitle = (title == null || title.isBlank()) ? "Thông báo từ Giáo viên" : title;
        String safeMsg = (message == null || message.isBlank()) ? "(Không có nội dung)" : message;

        SwingUtilities.invokeLater(() -> {
            JFrame dialog = new JFrame(safeTitle);
            dialog.setAlwaysOnTop(true);
            dialog.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setBackground(new Color(0x0F, 0x1A, 0x3F));
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(0x1E, 0x5B, 0xFF), 2),
                    BorderFactory.createEmptyBorder(20, 24, 20, 24)
            ));

            JLabel head = new JLabel(safeTitle);
            head.setForeground(Color.WHITE);
            head.setFont(new Font("SansSerif", Font.BOLD, 16));
            head.setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel body = new JLabel("<html><div style='width:340px;'>" + escapeHtml(safeMsg) + "</div></html>");
            body.setForeground(new Color(0xC5, 0xD3, 0xEE));
            body.setFont(new Font("SansSerif", Font.PLAIN, 14));
            body.setAlignmentX(Component.LEFT_ALIGNMENT);

            JButton ok = new JButton("Đã hiểu");
            ok.setBackground(new Color(0x1E, 0x5B, 0xFF));
            ok.setForeground(Color.WHITE);
            ok.setFocusPainted(false);
            ok.setAlignmentX(Component.LEFT_ALIGNMENT);
            ok.addActionListener(e -> dialog.dispose());

            panel.add(head);
            panel.add(Box.createRigidArea(new Dimension(0, 10)));
            panel.add(body);
            panel.add(Box.createRigidArea(new Dimension(0, 16)));
            panel.add(ok);

            dialog.setContentPane(panel);
            dialog.pack();
            dialog.setLocationRelativeTo(null);
            dialog.setVisible(true);
            dialog.toFront();
        });
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
    }
}
