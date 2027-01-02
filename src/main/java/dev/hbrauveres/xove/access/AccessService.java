package dev.hbrauveres.xove.access;

import dev.hbrauveres.xove.config.XoveProperties;
import dev.hbrauveres.xove.counting.Counts;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.rooms.RoomInvites;
import dev.hbrauveres.xove.rooms.RoomService;
import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserStatus;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Every rule about who gets in: requesting, approving, declining and removing. */
@Service
public class AccessService {

    static final int MAX_MESSAGE_LENGTH = 500;

    private final AccessRequestRepository requests;
    private final UserRepository users;
    private final XoveProperties properties;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final EventPublisher events;
    private final RoomService rooms;
    private final RoomInvites invites;
    private final Counts counts;

    public AccessService(AccessRequestRepository requests, UserRepository users, XoveProperties properties,
                         FindByIndexNameSessionRepository<? extends Session> sessions, EventPublisher events,
                         RoomService rooms, RoomInvites invites, Counts counts) {
        this.counts = counts;
        this.invites = invites;
        this.rooms = rooms;
        this.events = events;
        this.requests = requests;
        this.users = users;
        this.properties = properties;
        this.sessions = sessions;
    }

    /** {@code invite}: the room invite they came with, or null. It waits with them, for them only. */
    @Transactional
    public void requestAccess(User me, String message, String invite) {
        // Held and read again: the same request can be sent twice at once.
        User user = users.hold(me.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (user.getStatus() == UserStatus.MEMBER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already have access");
        }
        if (user.getStatus() == UserStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your request is already waiting for approval");
        }
        String cleaned = message == null ? null : message.strip();
        if (cleaned != null && cleaned.length() > MAX_MESSAGE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Message is too long (max " + MAX_MESSAGE_LENGTH + " characters)");
        }

        if (invite != null && !invite.isBlank()) {
            invites.holdFor(user, invite);
        }
        AccessRequest request = requests.save(new AccessRequest(user, cleaned == null || cleaned.isEmpty() ? null : cleaned));
        user.changeStatus(UserStatus.PENDING);
        users.save(user);
        // Once saved, the admins' list has it, and the person's own tabs know (workspace spec 0282).
        events.publish(new XoveEvent.AccessUpdated(user.getCode(), UserStatus.PENDING));
        events.publish(new XoveEvent.AccessRequested(AccessRequestView.from(request)));
    }

    @Transactional(readOnly = true)
    public List<AccessRequestView> pendingRequests(User admin) {
        requireAdmin(admin);
        return requests.findByStatusOrderByCreatedAtAsc(AccessRequestStatus.PENDING).stream()
                .map(AccessRequestView::from)
                .toList();
    }

    @Transactional
    public void approve(String code, User admin) {
        decide(code, admin, AccessRequestStatus.APPROVED, UserStatus.MEMBER);
    }

    @Transactional
    public void decline(String code, User admin) {
        decide(code, admin, AccessRequestStatus.DECLINED, UserStatus.DECLINED);
    }

    @Transactional(readOnly = true)
    public List<MemberView> members(User admin) {
        requireAdmin(admin);
        return users.findByStatusOrderByNameAsc(UserStatus.MEMBER).stream()
                .map(user -> MemberView.from(user, properties.isAdmin(user.getEmail())))
                .toList();
    }

    /** Takes access away, signs the person out everywhere, and forgets what was counted of them. */
    @Transactional
    public void removeMember(String code, User admin) {
        requireAdmin(admin);
        User member = Codes.read(code).flatMap(users::findByCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such user"));
        if (properties.isAdmin(member.getEmail())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Admins can't be removed here; take them out of ADMIN_EMAILS instead");
        }
        member.changeStatus(UserStatus.NONE);
        // Written now: a room they're making at this moment is made before this, and found below, or refused.
        users.saveAndFlush(member);
        rooms.leaveAll(member);
        counts.forget(member.getId());
        events.publish(new XoveEvent.AccessUpdated(member.getCode(), UserStatus.NONE));
        events.publish(new XoveEvent.MemberRemoved(member.getCode()));

        if (member.getGoogleSubject() != null) {
            sessions.findByPrincipalName(member.getGoogleSubject()).keySet().forEach(sessions::deleteById);
        }
    }

    /** A person has at most one pending request, so their code names it. */
    private void decide(String code, User admin, AccessRequestStatus decision, UserStatus newUserStatus) {
        requireAdmin(admin);
        // Held before anything about them is read, so of two admins at once only one decides.
        User person = Codes.read(code).flatMap(users::idOf).flatMap(users::hold)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such request"));
        AccessRequest request = requests.findByUserIdAndStatus(person.getId(), AccessRequestStatus.PENDING)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "This request was already decided"));
        request.decide(decision, admin);
        request.getUser().changeStatus(newUserStatus);
        users.flush();
        if (newUserStatus == UserStatus.MEMBER) {
            invites.cameWith(person);
        } else {
            invites.letGo(person);
        }
        events.publish(new XoveEvent.AccessUpdated(person.getCode(), newUserStatus));
        events.publish(new XoveEvent.AccessDecided(person.getCode()));
        if (newUserStatus == UserStatus.MEMBER) {
            events.publish(new XoveEvent.MemberAdded(MemberView.from(person, properties.isAdmin(person.getEmail()))));
        }
    }

    /** Second line of defense: the security config already blocks non-admins from /api/admin. */
    private void requireAdmin(User user) {
        if (!properties.isAdmin(user.getEmail())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
