package dev.hbrauveres.xove.events;

import java.util.Objects;

/**
 * Who may hear an event: the same people who may read the same thing through a request.
 *
 * @param kind who
 * @param code the person ({@link Kind#PERSON}) or the room ({@link Kind#ROOM}, {@link Kind#INSIDE}), else null
 * @param only the kind of stream that hears it, or null for both
 */
public record Audience(Kind kind, String code, Program only) {

    public enum Kind {
        /** Every member: names, pictures and profiles; for the web, today's room too. */
        MEMBERS,
        /** Members who aren't admins: a profile as members read it. */
        MEMBERS_NOT_ADMINS,
        /** Members with a seat in today's room: who's here, and who watches whom. */
        SEATED,
        /** The admins: the access requests and the members' list, and profiles as admins read them. */
        ADMINS,
        /** One person: their seat, their access. */
        PERSON,
        /** A room's members, wherever they are. */
        ROOM,
        /** Those with a seat in a room. */
        INSIDE,
        /** No tab: the API itself, which then tells each tab its own version. */
        NOBODY
    }

    public Audience {
        Objects.requireNonNull(kind, "kind");
        boolean named = kind == Kind.PERSON || kind == Kind.ROOM || kind == Kind.INSIDE;
        if (named != (code != null)) {
            throw new IllegalArgumentException("Only an audience of one person or one room names its code");
        }
    }

    public static Audience members() {
        return new Audience(Kind.MEMBERS, null, null);
    }

    public static Audience membersNotAdmins() {
        return new Audience(Kind.MEMBERS_NOT_ADMINS, null, null);
    }

    public static Audience seated() {
        return new Audience(Kind.SEATED, null, Program.WEB);
    }

    public static Audience admins() {
        return new Audience(Kind.ADMINS, null, null);
    }

    public static Audience person(String code) {
        return new Audience(Kind.PERSON, Objects.requireNonNull(code, "code"), null);
    }

    /** The members of this room: only the desktop app knows rooms. */
    public static Audience room(String room) {
        return new Audience(Kind.ROOM, Objects.requireNonNull(room, "room"), Program.APP);
    }

    /** Those with a seat in this room. */
    public static Audience inside(String room) {
        return new Audience(Kind.INSIDE, Objects.requireNonNull(room, "room"), Program.APP);
    }

    public static Audience nobody() {
        return new Audience(Kind.NOBODY, null, null);
    }

    /** The same people, on one kind of stream. */
    public Audience on(Program program) {
        return new Audience(kind, code, program);
    }
}
