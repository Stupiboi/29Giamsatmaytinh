package monitor.client;

import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;

import java.awt.AWTException;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Captures the local desktop via java.awt.Robot, scales wide displays down to max 1280px,
 * and encodes only changed tiles as JPEG diffs.
 */
public final class ScreenCapturer {

    private static final int MAX_STREAM_WIDTH = 1280;

    private final Robot robot;
    private BufferedImage previousFrame;
    private int frameCounter;

    public ScreenCapturer() throws AWTException {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AWTException("Headless environment does not support screen capture");
        }
        this.robot = new Robot();
    }

    public void resetBaseline() {
        this.previousFrame = null;
        this.frameCounter = 0;
    }

    public ScreenFrame captureNext(float quality) throws IOException {
        Dimension size = Toolkit.getDefaultToolkit().getScreenSize();
        Rectangle bounds = new Rectangle(0, 0, size.width, size.height);
        BufferedImage raw = robot.createScreenCapture(bounds);
        BufferedImage scaled = scaleDownIfNeeded(raw);

        boolean forceKeyframe = (previousFrame == null) || (frameCounter % 30 == 0);
        ScreenFrame frame = ScreenFrameCodec.encodeDiff(previousFrame, scaled, quality, forceKeyframe);
        previousFrame = scaled;
        frameCounter++;
        return frame;
    }

    private static BufferedImage scaleDownIfNeeded(BufferedImage src) {
        if (src.getWidth() <= MAX_STREAM_WIDTH) {
            return src;
        }
        double ratio = (double) MAX_STREAM_WIDTH / src.getWidth();
        int targetW = MAX_STREAM_WIDTH;
        int targetH = Math.max(1, (int) Math.round(src.getHeight() * ratio));
        BufferedImage out = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, targetW, targetH, null);
        g.dispose();
        return out;
    }
}
