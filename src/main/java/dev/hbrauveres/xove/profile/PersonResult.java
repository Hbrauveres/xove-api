package dev.hbrauveres.xove.profile;

/** A search result: the code tells two people with the same name apart. */
public record PersonResult(String code, String name, String picture) {
}
