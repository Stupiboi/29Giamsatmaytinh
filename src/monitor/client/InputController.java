package monitor.client;

import monitor.protocol.JsonMini;

import java.awt.AWTException;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Map;

/**
 * Translates normalized browser mouse/keyboard events into local java.awt.Robot actions.
 */
public final class InputController {

    private final Robot robot;

    public InputController() throws AWTException {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AWTException("Headless environment does not support Robot input");
        }
        this.robot = new Robot();
    }

    public void apply(Map<String, Object> msg) {
        String action = JsonMini.str(msg, "action", "");
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();

        switch (action) {
            case "MOUSE_MOVE" -> move(msg, screen);
            case "MOUSE_DOWN" -> {
                move(msg, screen);
                robot.mousePress(mouseMask((int) JsonMini.lng(msg, "button", 0L)));
            }
            case "MOUSE_UP" -> {
                move(msg, screen);
                robot.mouseRelease(mouseMask((int) JsonMini.lng(msg, "button", 0L)));
            }
            case "MOUSE_WHEEL" -> {
                int notches = (int) Math.max(-5, Math.min(5, JsonMini.lng(msg, "wheel", 0L)));
                if (notches != 0) robot.mouseWheel(notches);
            }
            case "KEY_DOWN" -> {
                int vk = mapKeyCode((int) JsonMini.lng(msg, "keyCode", 0L));
                if (vk != 0) pressSafe(vk);
            }
            case "KEY_UP" -> {
                int vk = mapKeyCode((int) JsonMini.lng(msg, "keyCode", 0L));
                if (vk != 0) releaseSafe(vk);
            }
            default -> {}
        }
    }

    private void move(Map<String, Object> msg, Dimension screen) {
        double nx = clamp01(JsonMini.num(msg, "x", 0.5));
        double ny = clamp01(JsonMini.num(msg, "y", 0.5));
        int px = (int) Math.round(nx * Math.max(1, screen.width - 1));
        int py = (int) Math.round(ny * Math.max(1, screen.height - 1));
        robot.mouseMove(px, py);
    }

    private void pressSafe(int vk) {
        try { robot.keyPress(vk); } catch (IllegalArgumentException ignored) {}
    }

    private void releaseSafe(int vk) {
        try { robot.keyRelease(vk); } catch (IllegalArgumentException ignored) {}
    }

    private static int mouseMask(int button) {
        return switch (button) {
            case 1 -> InputEvent.BUTTON2_DOWN_MASK;
            case 2 -> InputEvent.BUTTON3_DOWN_MASK;
            default -> InputEvent.BUTTON1_DOWN_MASK;
        };
    }

    private static int mapKeyCode(int browserCode) {
        if ((browserCode >= 'A' && browserCode <= 'Z')
                || (browserCode >= '0' && browserCode <= '9')) {
            return browserCode;
        }
        return switch (browserCode) {
            case 8 -> KeyEvent.VK_BACK_SPACE;
            case 9 -> KeyEvent.VK_TAB;
            case 13 -> KeyEvent.VK_ENTER;
            case 16 -> KeyEvent.VK_SHIFT;
            case 17 -> KeyEvent.VK_CONTROL;
            case 18 -> KeyEvent.VK_ALT;
            case 20 -> KeyEvent.VK_CAPS_LOCK;
            case 27 -> KeyEvent.VK_ESCAPE;
            case 32 -> KeyEvent.VK_SPACE;
            case 33 -> KeyEvent.VK_PAGE_UP;
            case 34 -> KeyEvent.VK_PAGE_DOWN;
            case 35 -> KeyEvent.VK_END;
            case 36 -> KeyEvent.VK_HOME;
            case 37 -> KeyEvent.VK_LEFT;
            case 38 -> KeyEvent.VK_UP;
            case 39 -> KeyEvent.VK_RIGHT;
            case 40 -> KeyEvent.VK_DOWN;
            case 46 -> KeyEvent.VK_DELETE;
            case 186 -> KeyEvent.VK_SEMICOLON;
            case 187 -> KeyEvent.VK_EQUALS;
            case 188 -> KeyEvent.VK_COMMA;
            case 189 -> KeyEvent.VK_MINUS;
            case 190 -> KeyEvent.VK_PERIOD;
            case 191 -> KeyEvent.VK_SLASH;
            default -> (browserCode >= 112 && browserCode <= 123)
                    ? KeyEvent.VK_F1 + (browserCode - 112)
                    : 0;
        };
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
