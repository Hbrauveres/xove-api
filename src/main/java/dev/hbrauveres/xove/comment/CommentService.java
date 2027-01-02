package dev.hbrauveres.xove.comment;

import dev.hbrauveres.xove.counting.Earned;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Comments on members' profiles (workspace spec 0283): any member writes one, or a reply under one (one
 * level deep); nobody edits one; its author, the profile's owner and an admin delete it, its replies with
 * it. The owner turns them off and on: off, they're hidden from everyone and none can be added.
 */
@Service
@Transactional
public class CommentService {

    private final ProfileCommentRepository comments;
    private final UserRepository users;
    private final EventPublisher events;
    private final Clock clock;
    private final Codes codes;
    private final Earned earned;

    public CommentService(ProfileCommentRepository comments, UserRepository users, EventPublisher events,
                          Clock clock, Codes codes, Earned earned) {
        this.earned = earned;
        this.codes = codes;
        this.comments = comments;
        this.users = users;
        this.events = events;
        this.clock = clock;
    }

    /** The comments on a member's profile, as {@code reader} sees them. */
    @Transactional(readOnly = true)
    public CommentsView commentsOn(String typedCode, User reader, boolean readerIsAdmin) {
        User owner = memberByCode(typedCode);
        if (!owner.isCommentsOn()) {
            return new CommentsView(false, 0, List.of());
        }
        List<ProfileComment> all = comments.findByProfileUserIdOrderByCreatedAtAsc(owner.getId());
        Map<UUID, User> authors = users.findAllById(all.stream().map(ProfileComment::getAuthorUserId).distinct().toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));
        Map<UUID, List<CommentView>> replies = new LinkedHashMap<>();
        for (ProfileComment c : all) {
            if (c.getReplyTo() != null) {
                replies.computeIfAbsent(c.getReplyTo(), id -> new ArrayList<>())
                        .add(view(c, authors, reader, owner, readerIsAdmin, List.of()));
            }
        }
        List<CommentView> top = all.stream().filter(c -> c.getReplyTo() == null)
                .map(c -> view(c, authors, reader, owner, readerIsAdmin, replies.getOrDefault(c.getId(), List.of())))
                .toList();
        return new CommentsView(true, all.size(), top);
    }

    /** Leaves a comment, or a reply (under the first comment of its thread), on a member's profile. */
    public CommentsView add(String typedCode, User author, boolean authorIsAdmin, NewComment typed) {
        User owner = memberByCode(typedCode);
        if (!owner.isCommentsOn()) {
            throw new CommentsOff();
        }
        String text = NameRules.comment(typed == null ? null : typed.text());
        UUID replyTo = null;
        if (typed.replyTo() != null) {
            ProfileComment answered = Codes.read(typed.replyTo()).flatMap(comments::findByCode)
                    .filter(c -> c.getProfileUserId().equals(owner.getId()))
                    .orElseThrow(() -> new NameRules.RuleBroken("That comment isn't on this profile."));
            replyTo = answered.getReplyTo() != null ? answered.getReplyTo() : answered.getId();
        }
        ProfileComment saved = comments.saveAndFlush(new ProfileComment(newCode(), owner.getId(), author.getId(), replyTo, text,
                clock.instant()));
        events.publish(new XoveEvent.CommentsChanged(owner.getCode()));
        if (!owner.getId().equals(author.getId())) {
            earned.commented(author.getId());
            events.publish(new XoveEvent.CommentAdded(owner.getCode(), author.getCode(), author.getName(),
                    picture(author), saved.getCreatedAt(), replyTo != null));
        }
        return commentsOn(owner.getCode(), author, authorIsAdmin);
    }

    /** Deletes a comment and its replies: its author, the profile's owner or an admin only. */
    public void delete(String typedCode, User me, boolean meIsAdmin) {
        ProfileComment comment = Codes.read(typedCode).flatMap(comments::findByCode).orElseThrow(NoSuchComment::new);
        boolean allowed = meIsAdmin || comment.getAuthorUserId().equals(me.getId())
                || comment.getProfileUserId().equals(me.getId());
        if (!allowed) {
            throw new NotYours();
        }
        comments.delete(comment);
        users.findById(comment.getProfileUserId())
                .ifPresent(owner -> events.publish(new XoveEvent.CommentsChanged(owner.getCode())));
    }

    /** Turns my profile's comments off (hidden, kept) or on (back as they were). */
    public CommentsView turn(User me, boolean on) {
        me.turnComments(on);
        users.save(me);
        events.publish(new XoveEvent.CommentsChanged(me.getCode()));
        return commentsOn(me.getCode(), me, false);
    }

    private User memberByCode(String typedCode) {
        return Codes.read(typedCode).flatMap(users::findByCode)
                .filter(u -> u.getStatus() == UserStatus.MEMBER)
                .orElseThrow(NoSuchProfile::new);
    }

    private static CommentView view(ProfileComment c, Map<UUID, User> authors, User reader, User owner,
                                    boolean readerIsAdmin, List<CommentView> replies) {
        User author = authors.get(c.getAuthorUserId());
        boolean canDelete = readerIsAdmin || reader.getId().equals(c.getAuthorUserId())
                || reader.getId().equals(owner.getId());
        return new CommentView(c.getCode(), author.getCode(), author.getName(), picture(author),
                c.getBody(), c.getCreatedAt(), canDelete, replies);
    }

    private static String picture(User person) {
        return ImageAddress.of(person.getCode(), "picture", person.getPictureVersion());
    }

    /** A fresh code, drawn again in the rare case it's taken. */
    private String newCode() {
        String code = codes.draw();
        while (comments.existsByCode(code)) {
            code = codes.draw();
        }
        return code;
    }

    /** No member has that code. */
    public static final class NoSuchProfile extends RuntimeException {
        NoSuchProfile() { super("No one has this code."); }
    }

    /** No comment has that code. */
    public static final class NoSuchComment extends RuntimeException {
        NoSuchComment() { super("No such comment."); }
    }

    /** The profile's owner turned comments off. */
    public static final class CommentsOff extends RuntimeException {
        CommentsOff() { super("Comments are off on this profile."); }
    }

    /** Only the author, the profile's owner or an admin may delete a comment. */
    public static final class NotYours extends RuntimeException {
        NotYours() { super("Only its author, the profile's owner or an admin can delete a comment."); }
    }
}
