package dev.hbrauveres.xove.comment;

import java.time.Instant;
import java.util.List;

/**
 * A comment as a member reads it: its code, who wrote it (their code, name and picture), its text, when, whether
 * the reader may delete it, and the replies under it, oldest first (replies have none).
 */
public record CommentView(String code, String author, String name, String picture, String text, Instant at,
                          boolean canDelete, List<CommentView> replies) {
}
