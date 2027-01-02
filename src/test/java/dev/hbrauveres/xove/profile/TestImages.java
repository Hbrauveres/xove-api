package dev.hbrauveres.xove.profile;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Images made in the test, some carrying something the API must not keep. */
public final class TestImages {

    static final String SECRET = "GPS 38.7223 -9.1393 SECRET";

    private TestImages() {
    }

    public static byte[] png(int width, int height, boolean transparent) {
        var image = new BufferedImage(width, height, transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(transparent ? new Color(200, 40, 40, 120) : new Color(200, 40, 40));
        g.fillRect(0, 0, width / 2, height);
        g.dispose();
        return write(image, "png");
    }

    /** Left half red, right half black. */
    public static byte[] jpeg(int width, int height) {
        return write(redLeftHalf(width, height), "jpeg");
    }

    /** A JPEG with an EXIF segment holding a location, as a phone's photo would. */
    public static byte[] jpegWithLocation(int width, int height) {
        byte[] plain = write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpeg");
        byte[] exif = ("Exif\0\0" + SECRET).getBytes(StandardCharsets.ISO_8859_1);
        int length = exif.length + 2;
        var out = new ByteArrayOutputStream();
        out.write(plain, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write(length >> 8);
        out.write(length & 0xFF);
        out.writeBytes(exif);
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    /**
     * A JPEG of a {@code width} × {@code height} picture (left half red, right half black) with an
     * EXIF orientation tag, as a phone stores a photo it took turned.
     */
    static byte[] jpegWithOrientation(int width, int height, int orientation) {
        byte[] plain = write(redLeftHalf(width, height), "jpeg");
        // "Exif\0\0", then a big-endian TIFF header and one IFD entry: 0x0112, SHORT, 1, the value
        byte[] exif = {'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8,
                0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        int length = exif.length + 2;
        var out = new ByteArrayOutputStream();
        out.write(plain, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write(length >> 8);
        out.write(length & 0xFF);
        out.writeBytes(exif);
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    private static BufferedImage redLeftHalf(int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new Color(220, 30, 30));
        g.fillRect(0, 0, width / 2, height);
        g.dispose();
        return image;
    }

    /** A PNG with something hidden after its end. */
    static byte[] pngWithHiddenTail(int width, int height) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(png(width, height, false));
        out.writeBytes(SECRET.getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    /**
     * A small PNG whose header claims a huge size: decoding it would take gigabytes, so the
     * size must be refused from the header, before anything is decoded.
     */
    static byte[] pngClaiming(int width, int height) {
        byte[] png = png(8, 8, false);
        // IHDR's data starts at byte 16: width, height, then 5 more bytes, then its CRC
        java.nio.ByteBuffer.wrap(png).putInt(16, width).putInt(20, height);
        var crc = new java.util.zip.CRC32();
        crc.update(png, 12, 17);
        java.nio.ByteBuffer.wrap(png).putInt(29, (int) crc.getValue());
        return png;
    }

    public static boolean holdsSecret(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(SECRET);
    }

    private static byte[] write(BufferedImage image, String format) {
        var out = new ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(image, format, out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }
}
