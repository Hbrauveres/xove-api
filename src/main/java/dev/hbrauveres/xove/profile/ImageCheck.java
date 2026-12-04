package dev.hbrauveres.xove.profile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/**
 * What the API does with an uploaded image: it must really be a PNG or a JPEG (read from its
 * bytes, not its name), at exactly the size the page crops to, checked from the header before
 * anything is decoded. Then it's drawn again into a new file, so nothing of the original (its
 * metadata, a location, anything hidden after the image) is kept (ADR-0121).
 */
final class ImageCheck {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final float JPEG_QUALITY = 0.88f;

    /** The image as it's kept and served. */
    record Encoded(byte[] bytes, String contentType) {
    }

    /** Why an image is refused: {@code tooBig}, {@code notAnImage} or {@code wrongSize}. */
    static final class Refused extends RuntimeException {
        final String reason;

        Refused(String reason, String message) {
            super(message);
            this.reason = reason;
        }
    }

    private ImageCheck() {
    }

    static Encoded check(byte[] upload, ImageKind kind) {
        if (upload == null || upload.length == 0) {
            throw new Refused("notAnImage", "Choose an image.");
        }
        if (upload.length > MAX_BYTES) {
            throw new Refused("tooBig", "An image can be up to 5 MB.");
        }
        if (!startsWith(upload, PNG) && !startsWith(upload, JPEG)) {
            throw new Refused("notAnImage", "That isn't a PNG or JPEG image.");
        }
        BufferedImage image = read(upload, kind);
        return image.getColorModel().hasAlpha() ? png(image) : jpeg(image);
    }

    private static BufferedImage read(byte[] upload, ImageKind kind) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new Refused("notAnImage", "That isn't a PNG or JPEG image.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                if (reader.getWidth(0) != kind.width || reader.getHeight(0) != kind.height) {
                    throw new Refused("wrongSize",
                            "A " + kind.path() + " must be " + kind.width + " × " + kind.height + ".");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof Refused refused) {
                throw refused;
            }
            throw new Refused("notAnImage", "That isn't a PNG or JPEG image.");
        }
    }

    private static Encoded png(BufferedImage image) {
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't write a PNG", e);
        }
        return new Encoded(out.toByteArray(), "image/png");
    }

    private static Encoded jpeg(BufferedImage image) {
        BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        rgb.createGraphics().drawImage(image, 0, 0, null);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't write a JPEG", e);
        } finally {
            writer.dispose();
        }
        return new Encoded(out.toByteArray(), "image/jpeg");
    }

    private static boolean startsWith(byte[] bytes, byte[] start) {
        return bytes.length >= start.length && Arrays.equals(bytes, 0, start.length, start, 0, start.length);
    }
}
