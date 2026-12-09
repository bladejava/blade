package photo;

import dev.bladejava.Pure;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Photos as pixels. The page turns and shrinks them before it sends them, so 16 megapixels is plenty. */
final class Picture {
    private static final long MAX_PIXELS = 16_000_000;

    private Picture() {}

    @Pure static boolean isReadable(byte[] file) {
        try {
            read(file);
            return true;
        } catch (IOException | RuntimeException e) { // ImageIO throws both for a broken file
            return false;
        }
    }

    /** Looks at the size first: a small file can unfold to gigabytes. */
    static BufferedImage read(byte[] file) throws IOException {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IOException("Not a picture");
            var reader = readers.next();
            try {
                reader.setInput(in);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) throw new IOException("Too large");
                return scale(reader.read(0), reader.getWidth(0), reader.getHeight(0), BufferedImage.TYPE_INT_RGB);
            } finally {
                reader.dispose();
            }
        }
    }

    static BufferedImage scale(BufferedImage from, int width, int height, int type) {
        var to = new BufferedImage(width, height, type);
        var pen = to.createGraphics();
        pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        pen.drawImage(from, 0, 0, width, height, null);
        pen.dispose();
        return to;
    }

    static byte[] png(BufferedImage picture) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(picture, "png", out);
        return out.toByteArray();
    }
}
