package dev.hbrauveres.xove.comment;

/** A comment to leave; {@code replyTo} is the code of the comment it answers, or null. */
public record NewComment(String text, String replyTo) {
}
