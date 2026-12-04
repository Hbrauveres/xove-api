package dev.hbrauveres.xove.profile;

/** An account on another network: the name there, and a link ({@code https}) or null. */
public record AccountView(Network network, String handle, String url) {
}
