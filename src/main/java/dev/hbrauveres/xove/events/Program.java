package dev.hbrauveres.xove.events;

/**
 * What a stream is open for (workspace ADR-0165). The web knows today's one room and nothing of the rooms
 * people create; the desktop app is the other way round.
 */
public enum Program {
    WEB,
    APP
}
