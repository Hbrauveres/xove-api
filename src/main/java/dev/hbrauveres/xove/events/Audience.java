package dev.hbrauveres.xove.events;

import java.util.Objects;

/**
 * Who may hear an event: the same people who may read the same thing through a request.
 *
 * @param kind who
 * @param code the person, for {@link Kind#PERSON} only
 */
public record Audience(Kind kind, String code) {

    public enum Kind {
        /** Every member: the room's streams and seats, names and pictures. */
        MEMBERS,
        /** Members who aren't admins: a profile as members read it. */
        MEMBERS_NOT_ADMINS,
        /** Members with a seat: who's here, and who watches whom. */
        SEATED,
        /** The admins: the access requests and the members' list, and profiles as admins read them. */
        ADMINS,
        /** One person: their seat, their access. */
        PERSON,
        /** No tab: the API itself, which then tells each tab its own version. */
        NOBODY
    }

    public Audience {
        Objects.requireNonNull(kind, "kind");
        if ((kind == Kind.PERSON) != (code != null)) {
            throw new IllegalArgumentException("Only an audience of one person names its code");
        }
    }

    public static Audience members() {
        return new Audience(Kind.MEMBERS, null);
    }

    public static Audience membersNotAdmins() {
        return new Audience(Kind.MEMBERS_NOT_ADMINS, null);
    }

    public static Audience seated() {
        return new Audience(Kind.SEATED, null);
    }

    public static Audience admins() {
        return new Audience(Kind.ADMINS, null);
    }

    public static Audience nobody() {
        return new Audience(Kind.NOBODY, null);
    }

    public static Audience person(String code) {
        return new Audience(Kind.PERSON, Objects.requireNonNull(code, "code"));
    }
}
