package dev.hbrauveres.xove.profile;

/**
 * A picture or a banner cut and ready to be saved, with no photo left decoded in memory.
 *
 * @param fresh the photo it was cut from, when it's a new one; else null
 * @param code  the one of my kept photos it was cut from; else null
 * @param crop  in the kept photo's pixels
 * @param cut   null for no image any more
 */
record NewImage(ImageCheck.Original fresh, String code, ImageCrop crop, ImageCheck.Encoded cut) {

    static final NewImage NONE = new NewImage(null, null, null, null);

    static NewImage from(byte[] upload, ImageCrop crop, ImageKind kind) {
        return ImageCheck.oneAtATime(() -> {
            ImageCheck.Original original = ImageCheck.original(upload);
            // the page's crop is on the photo as it came; it's kept, maybe read smaller
            crop.check(original.sourceWidth(), original.sourceHeight(), kind);
            ImageCrop kept = crop.scaled(original.sourceWidth(), original.sourceHeight(),
                    original.width(), original.height(), kind);
            return new NewImage(original.withoutImage(), null, kept, ImageCheck.cut(original.image(), kept, kind));
        });
    }

    static NewImage again(ProfileOriginal original, ImageCrop crop, ImageKind kind) {
        crop.check(original.getWidth(), original.getHeight(), kind);
        return new NewImage(null, original.getCode(), crop, ImageCheck.oneAtATime(
                () -> ImageCheck.cut(ImageCheck.decode(original.getBytes()), crop, kind)));
    }
}
