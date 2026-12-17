package monitor.protocol;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Binary JPEG tile-diff encoder/decoder for the dedicated screen stream (TCP :9878).
 * Splits frames into a 6x4 grid and only encodes changed tiles to minimize bandwidth.
 */
public final class ScreenFrameCodec {

    public static final int GRID_COLS = 6;
    public static final int GRID_ROWS = 4;
    private static final int MAX_TILE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_TILES_PER_FRAME = 64;

    private ScreenFrameCodec() {}

    public record Tile(int x, int y, int w, int h, byte[] jpegBytes) {}

    public record ScreenFrame(int screenW, int screenH, boolean keyframe, List<Tile> tiles) {}

    public static ScreenFrame encodeDiff(
            BufferedImage prev,
            BufferedImage curr,
            float quality,
            boolean forceKeyframe
    ) throws IOException {
        int w = curr.getWidth();
        int h = curr.getHeight();
        boolean isKeyframe = forceKeyframe || prev == null || prev.getWidth() != w || prev.getHeight() != h;
        List<Tile> tiles = new ArrayList<>();

        for (int row = 0; row < GRID_ROWS; row++) {
            int y0 = (row * h) / GRID_ROWS;
            int y1 = ((row + 1) * h) / GRID_ROWS;
            int th = y1 - y0;
            if (th <= 0) continue;

            for (int col = 0; col < GRID_COLS; col++) {
                int x0 = (col * w) / GRID_COLS;
                int x1 = ((col + 1) * w) / GRID_COLS;
                int tw = x1 - x0;
                if (tw <= 0) continue;

                if (isKeyframe || tileChanged(prev, curr, x0, y0, tw, th)) {
                    BufferedImage sub = curr.getSubimage(x0, y0, tw, th);
                    byte[] jpeg = encodeJpeg(sub, quality);
                    tiles.add(new Tile(x0, y0, tw, th, jpeg));
                }
            }
        }
        return new ScreenFrame(w, h, isKeyframe, List.copyOf(tiles));
    }

    private static boolean tileChanged(BufferedImage prev, BufferedImage curr, int x0, int y0, int tw, int th) {
        int stepX = Math.max(2, tw / 32);
        int stepY = Math.max(2, th / 32);
        for (int y = y0; y < y0 + th; y += stepY) {
            for (int x = x0; x < x0 + tw; x += stepX) {
                if (prev.getRGB(x, y) != curr.getRGB(x, y)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static byte[] encodeJpeg(BufferedImage img, float quality) throws IOException {
        BufferedImage rgb = img;
        if (img.getType() != BufferedImage.TYPE_INT_RGB) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = rgb.createGraphics();
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            ImageIO.write(rgb, "jpg", baos);
            return baos.toByteArray();
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(Math.max(0.2f, Math.min(0.95f, quality)));
            }
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    public static void writeFrame(DataOutputStream out, ScreenFrame frame) throws IOException {
        out.writeInt(frame.screenW());
        out.writeInt(frame.screenH());
        out.writeBoolean(frame.keyframe());
        out.writeInt(frame.tiles().size());
        for (Tile t : frame.tiles()) {
            out.writeShort(t.x());
            out.writeShort(t.y());
            out.writeShort(t.w());
            out.writeShort(t.h());
            out.writeInt(t.jpegBytes().length);
            out.write(t.jpegBytes());
        }
        out.flush();
    }

    public static ScreenFrame readFrame(DataInputStream in) throws IOException {
        int sw = in.readInt();
        int sh = in.readInt();
        boolean keyframe = in.readBoolean();
        int count = in.readInt();
        if (count < 0 || count > MAX_TILES_PER_FRAME) {
            throw new IOException("Invalid tile count: " + count);
        }
        List<Tile> tiles = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int x = in.readShort() & 0xFFFF;
            int y = in.readShort() & 0xFFFF;
            int w = in.readShort() & 0xFFFF;
            int h = in.readShort() & 0xFFFF;
            int len = in.readInt();
            if (len < 0 || len > MAX_TILE_BYTES) {
                throw new IOException("Invalid tile byte length: " + len);
            }
            byte[] bytes = in.readNBytes(len);
            if (bytes.length != len) {
                throw new IOException("Unexpected EOF while reading screen tile");
            }
            tiles.add(new Tile(x, y, w, h, bytes));
        }
        return new ScreenFrame(sw, sh, keyframe, List.copyOf(tiles));
    }

    public static String toBrowserEventJson(ScreenFrame frame) {
        List<Map<String, Object>> tileList = new ArrayList<>(frame.tiles().size());
        Base64.Encoder b64 = Base64.getEncoder();
        for (Tile t : frame.tiles()) {
            Map<String, Object> tm = new LinkedHashMap<>();
            tm.put("x", t.x());
            tm.put("y", t.y());
            tm.put("w", t.w());
            tm.put("h", t.h());
            tm.put("data", "data:image/jpeg;base64," + b64.encodeToString(t.jpegBytes()));
            tileList.add(tm);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("screenW", frame.screenW());
        root.put("screenH", frame.screenH());
        root.put("keyframe", frame.keyframe());
        root.put("tiles", tileList);
        return JsonMini.stringify(root);
    }
}
