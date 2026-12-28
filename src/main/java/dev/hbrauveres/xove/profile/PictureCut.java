package dev.hbrauveres.xove.profile;

/** A square picture cut from a photo and encoded again, by a profile picture's own rules. */
public record PictureCut(byte[] bytes, String contentType) {

    /** Refuses what isn't a PNG or JPEG of up to 5 MB, or a crop that doesn't fit it. */
    public static PictureCut from(byte[] upload, ImageCrop crop) {
        return ImageCheck.oneAtATime(() -> {
            ImageCheck.Encoded cut = ImageCheck.cutOnce(upload, crop, ImageKind.PICTURE);
            return new PictureCut(cut.bytes(), cut.contentType());
        });
    }
}
