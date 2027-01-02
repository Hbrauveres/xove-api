package dev.hbrauveres.xove.user;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/** Who was on Xovê first: whose account was made within a month from the day of the first one, by the day in UTC. */
@Component
public class Founders {

    private final UserRepository users;

    Founders(UserRepository users) {
        this.users = users;
    }

    public boolean isOne(User person) {
        return users.firstMadeAt().filter(first -> !day(person.getCreatedAt()).isAfter(day(first).plusMonths(1))).isPresent();
    }

    private static LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, ZoneOffset.UTC);
    }
}
