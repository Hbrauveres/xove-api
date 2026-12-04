package dev.hbrauveres.xove.comment;

import java.util.List;

/** A profile's comments, oldest first; none when its owner turned them off ({@code on} false). */
public record CommentsView(boolean on, int count, List<CommentView> comments) {
}
