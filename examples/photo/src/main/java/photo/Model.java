package photo;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import dev.bladejava.Upload;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * Finds what stands in front, with ormbg on the processor of this computer: about a second for a photo, and no bill.
 * The model is by Maximilian Schirrmacher, Apache-2.0: https://huggingface.co/schirrmacher/ormbg
 */
class Model {
    private static final int SIDE = 1024; // what the model was trained on
    private static final URI SOURCE = URI.create(
            "https://huggingface.co/onnx-community/ormbg-ONNX/resolve/034e2d884afbab897e10e78fc5bb566b29533fd6/onnx/model.onnx");
    private static final String SHA_256 = "2830b6f461809cdc7e2f15d19fc1a898b14ad53504640d4147b525d53ebb09c9";
    private static final Path FILE = Path.of("data", "ormbg.onnx");

    /** The same photo without its background, as a PNG. */
    Upload removeBackground(Upload photo) throws IOException, InterruptedException, OrtException {
        var picture = Picture.read(photo.bytes());
        var front = Picture.scale(mask(Picture.scale(picture, SIDE, SIDE, BufferedImage.TYPE_INT_RGB)),
                picture.getWidth(), picture.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        var cutout = new BufferedImage(picture.getWidth(), picture.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                int alpha = front.getRaster().getSample(x, y, 0);
                cutout.setRGB(x, y, alpha << 24 | picture.getRGB(x, y) & 0xFFFFFF);
            }
        }
        return Upload.of("cutout.png", "image/png", Picture.png(cutout));
    }

    /** One photo at a time: the model takes about 900 MB while it works. */
    private static synchronized BufferedImage mask(BufferedImage square) throws IOException, InterruptedException, OrtException {
        if (!Files.exists(FILE)) download();
        var pixels = square.getRGB(0, 0, SIDE, SIDE, null, 0, SIDE);
        var input = FloatBuffer.allocate(3 * SIDE * SIDE); // all red, then all green, then all blue, from 0 to 1
        for (int shift = 16; shift >= 0; shift -= 8) {
            for (int pixel : pixels) input.put((pixel >> shift & 0xFF) / 255f);
        }
        var runtime = OrtEnvironment.getEnvironment();
        try (var options = new OrtSession.SessionOptions();
             var session = runtime.createSession(FILE.toString(), options); // a third of a second, and the memory is free again afterwards
             var tensor = OnnxTensor.createTensor(runtime, input.flip(), new long[] {1, 3, SIDE, SIDE});
             var result = session.run(Map.of("pixel_values", tensor))) {
            var alphas = ((OnnxTensor) result.get(0)).getFloatBuffer();
            var mask = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_BYTE_GRAY);
            for (int i = 0; i < pixels.length; i++) {
                mask.getRaster().setSample(i % SIDE, i / SIDE, 0, Math.round(Math.clamp(alphas.get(i), 0f, 1f) * 255));
            }
            return mask;
        }
    }

    /** 176 MB, once. A file that was cut off or changed never gets its name. */
    private static void download() throws IOException, InterruptedException {
        Files.createDirectories(FILE.getParent());
        var part = Files.createTempFile(FILE.getParent(), "ormbg", ".part");
        try (var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).proxy(ProxySelector.getDefault()).build()) {
            var response = http.send(HttpRequest.newBuilder(SOURCE).build(), BodyHandlers.ofFile(part));
            if (response.statusCode() != 200) throw new IOException(SOURCE + " answered " + response.statusCode());
            if (!sha256(part).equals(SHA_256)) throw new IOException("The model from " + SOURCE + " is not the one we know");
            Files.move(part, FILE, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static String sha256(Path file) throws IOException {
        try (var in = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every Java has SHA-256", e);
        }
    }
}
