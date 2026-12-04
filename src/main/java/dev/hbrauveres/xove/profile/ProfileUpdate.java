package dev.hbrauveres.xove.profile;

import java.util.List;

/** What the edit page saves at once: the name, the About and the accounts in their order. */
public record ProfileUpdate(String name, String about, List<AccountView> accounts) {
}
