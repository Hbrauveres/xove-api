package dev.hbrauveres.xove.user;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The names and pictures of the people who came into the room, by code, kept in memory so the
 * room's 2-second poll never reads the database. Filled when someone enters, updated when they
 * save their profile. Holds at most the members who came in since the API started.
 */
@Component
public class PeopleDirectory {

    /** {@code picture} and {@code banner}: the image's version, 0 when there's none. */
    public record Person(String name, int picture) {
    }

    static final String UNKNOWN_NAME = "Member";

    private final Map<String, Person> people = new ConcurrentHashMap<>();

    public void remember(String code, String name, int picture) {
        people.put(code, new Person(name, picture));
    }

    public void renamed(String code, String name) {
        people.computeIfPresent(code, (c, p) -> new Person(name, p.picture()));
    }

    public void pictureChanged(String code, int picture) {
        people.computeIfPresent(code, (c, p) -> new Person(p.name(), picture));
    }

    public String nameOf(String code) {
        Person person = people.get(code);
        return person == null ? UNKNOWN_NAME : person.name();
    }

    /** The picture's address, or null for the initial on the person's hue. */
    public String pictureOf(String code) {
        Person person = people.get(code);
        return person == null ? null : ImageAddress.of(code, "picture", person.picture());
    }
}
