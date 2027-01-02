package dev.hbrauveres.xove.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** docs/events.md lists every event the code has, and only those (workspace spec 0282). */
class EventsDocTest {

    /** A table row whose first cell is an event's name in backticks. */
    static final Pattern ROW = Pattern.compile("^\\| `([a-z-]+(?:\\.[a-z]+)?)` \\|", Pattern.MULTILINE);

    @Test
    void theTableNamesEveryEvent() throws Exception {
        String doc = Files.readString(Path.of("docs/events.md"));
        String table = doc.substring(doc.indexOf("## Every event"), doc.indexOf("## Inside the API"));
        Set<String> documented = new java.util.TreeSet<>();
        Matcher row = ROW.matcher(table);
        while (row.find()) {
            documented.add(row.group(1));
        }

        Set<String> inCode = Arrays.stream(XoveEvent.class.getPermittedSubclasses())
                .filter(kind -> !kind.isAnnotationPresent(XoveEvent.Internal.class))
                .map(XoveEvent::nameOf).collect(Collectors.toCollection(java.util.TreeSet::new));
        inCode.add("snapshot");

        assertThat(documented).isEqualTo(inCode);
    }
}
