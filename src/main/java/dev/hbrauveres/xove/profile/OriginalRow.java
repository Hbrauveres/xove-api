package dev.hbrauveres.xove.profile;

import java.time.Instant;
import java.util.UUID;

/** One original in the list of recent images: what the page needs, not the photo. */
record OriginalRow(UUID id, String code, int width, int height, int x, int y, int w, int h, int cutVersion,
                   Instant usedAt) {
}
