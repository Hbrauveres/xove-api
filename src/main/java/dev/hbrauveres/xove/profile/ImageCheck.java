package dev.hbrauveres.xove.profile;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * What the API does with an uploaded image: it must really be a PNG or a JPEG (read from its
 * bytes, not its name), at exactly the size the page crops to, checked from the header before
 * anything is decoded. Then it's drawn again into a new file, so nothing of the original (its
 * metadata, a location, anything hidden after the image) is kept (ADR-0121).
 *
 * <p>An original (workspace spec 0312) is a photo of any size, up to 5 MB, kept at its own size
 * and redrawn the same way, turned upright as its EXIF orientation says; one over {@link #MAX_PIXELS}
 * is read smaller (every n-th pixel), so decoding it fits in memory. The work on originals runs one
 * at a time ({@link #oneAtATime}). A cut is a crop of it, scaled to the kind's size.
 */
final class ImageCheck {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final float JPEG_QUALITY = 0.88f;
    /** About 96 MB once decoded: the most an original is read at. */
    static final long MAX_PIXELS = 24_000_000L;
    /** A header claiming more than this is refused before anything is read. */
    private static final long MAX_CLAIMED_PIXELS = 400_000_000L;
    private static final Semaphore DECODING = new Semaphore(1, true);

    /** The image as it's kept and served. */
    record Encoded(byte[] bytes, String contentType) {
    }

    /**
     * An original as it's kept, its size, the image itself (to cut from), and the size the photo
     * had (upright): a crop comes in those pixels, and is scaled to the kept ones.
     */
    record Original(Encoded encoded, int width, int height, BufferedImage image, int sourceWidth, int sourceHeight) {

        /** To keep while something else is read: decoded, it's most of the memory. */
        Original withoutImage() {
            return new Original(encoded, width, height, null, sourceWidth, sourceHeight);
        }
    }

    /** What was read: the image, upright, and the photo's own size, upright. */
    private record Read(BufferedImage image, int sourceWidth, int sourceHeight) {
    }

    /**
     * Runs work on originals (decoding, redrawing, cutting) one at a time: a decoded photo is up to
     * about 96 MB, and stays in memory until its work is done.
     */
    static <T> T oneAtATime(Supplier<T> work) {
        DECODING.acquireUninterruptibly();
        try {
            return work.get();
        } finally {
            DECODING.release();
        }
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

    /**
     * A still of someone's screen ({@link StillPicture}): a JPEG of its own small size, drawn again. Everything
     * is read and written in memory; ImageIO's own choice would pass it through a file.
     */
    static byte[] still(byte[] upload) {
        if (upload.length > StillPicture.MAX_BYTES) {
            throw new Refused("tooBig", "A still can be up to 200 KB.");
        }
        if (!startsWith(upload, JPEG)) {
            throw new Refused("notAnImage", "A still is a JPEG image.");
        }
        ImageReader reader = ImageIO.getImageReadersByFormatName("jpeg").next();
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(upload))) {
            reader.setInput(in, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (Math.max(width, height) > StillPicture.LONGEST) {
                throw new Refused("tooBig", "A still can be up to 640 pixels on a side.");
            }
            if (Math.min(width, height) < StillPicture.SHORTEST) {
                throw new Refused("wrongSize", "A still is at least 16 pixels on a side.");
            }
            return jpeg(reader.read(0)).bytes();
        } catch (IOException | RuntimeException e) {
            if (e instanceof Refused refused) {
                throw refused;
            }
            throw new Refused("notAnImage", "A still is a JPEG image.");
        } finally {
            reader.dispose();
        }
    }

    /** A photo of any size, up to 5 MB, kept as an original. */
    static Original original(byte[] upload) {
        return original(upload, MAX_PIXELS);
    }

    static Original original(byte[] upload, long maxPixels) {
        Read read = photo(upload, maxPixels);
        BufferedImage image = read.image();
        Encoded encoded = image.getColorModel().hasAlpha() ? png(image) : jpeg(image);
        return new Original(encoded, image.getWidth(), image.getHeight(), image, read.sourceWidth(), read.sourceHeight());
    }

    /** A photo of any size, up to 5 MB, cut once: nothing of the rest is kept. */
    static Encoded cutOnce(byte[] upload, ImageCrop crop, ImageKind kind) {
        Read read = photo(upload, MAX_PIXELS);
        crop.check(read.sourceWidth(), read.sourceHeight(), kind);
        BufferedImage image = read.image();
        return cut(image, crop.scaled(read.sourceWidth(), read.sourceHeight(), image.getWidth(), image.getHeight(), kind), kind);
    }

    private static Read photo(byte[] upload, long maxPixels) {
        if (upload == null || upload.length == 0) {
            throw new Refused("notAnImage", "Choose an image.");
        }
        if (upload.length > MAX_BYTES) {
            throw new Refused("tooBig", "An image can be up to 5 MB.");
        }
        if (!startsWith(upload, PNG) && !startsWith(upload, JPEG)) {
            throw new Refused("notAnImage", "That isn't a PNG or JPEG image.");
        }
        return readAtMost(upload, maxPixels);
    }

    /** A kept original, read back to cut from. */
    static BufferedImage decode(byte[] kept) {
        return readAtMost(kept, MAX_PIXELS).image();
    }

    /** The crop, scaled to the kind's size, and encoded as an upload is. */
    static Encoded cut(BufferedImage original, ImageCrop crop, ImageKind kind) {
        boolean alpha = original.getColorModel().hasAlpha();
        BufferedImage part = original.getSubimage(crop.x(), crop.y(), crop.w(), crop.h());
        // halving first keeps a big reduction smooth; the last step lands on the exact size
        while (part.getWidth() >= kind.width * 2 && part.getHeight() >= kind.height * 2) {
            part = scaled(part, part.getWidth() / 2, part.getHeight() / 2, alpha);
        }
        BufferedImage out = scaled(part, kind.width, kind.height, alpha);
        return alpha ? png(out) : jpeg(out);
    }

    private static BufferedImage scaled(BufferedImage from, int width, int height, boolean alpha) {
        var to = new BufferedImage(width, height, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = to.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(from, 0, 0, width, height, null);
        g.dispose();
        return to;
    }

    private static Read readAtMost(byte[] bytes, long maxPixels) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new Refused("notAnImage", "That isn't a PNG or JPEG image.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long pixels = (long) width * height;
                if (pixels > MAX_CLAIMED_PIXELS) {
                    throw new Refused("tooBig", "That image is too large.");
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int every = (int) Math.ceil(Math.sqrt((double) pixels / maxPixels));
                if (every > 1) {
                    param.setSourceSubsampling(every, every, 0, 0);
                }
                int orientation = startsWith(bytes, JPEG) ? ExifOrientation.of(bytes) : 1;
                BufferedImage upright = ExifOrientation.upright(reader.read(0, param), orientation);
                boolean turned = orientation >= 5;
                return new Read(upright, turned ? height : width, turned ? width : height);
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
        try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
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
