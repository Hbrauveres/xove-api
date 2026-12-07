package dev.hbrauveres.xove.profile;

/**
 * One of my recent pictures or banners (workspace spec 0312): its photo's size, its last crop,
 * whether today's image was cut from it, and the addresses of the photo and its last cut, which
 * only I can open.
 */
public record RecentImage(String code, int width, int height, ImageCrop crop, boolean inUse,
                          String original, String cut) {
}
