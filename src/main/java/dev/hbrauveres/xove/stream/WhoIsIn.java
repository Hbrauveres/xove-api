package dev.hbrauveres.xove.stream;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who is in a room, the first to arrive first, and what each one shares, the oldest first: what its members'
 * list of rooms shows (workspace #454). Less than {@link OutsideView}: no covers, no queue.
 */
public record WhoIsIn(List<Face> here, List<Live> streams) {

    public static final WhoIsIn NOBODY = new WhoIsIn(List.of(), List.of());

    /** Someone in the room; {@code picture}: its address, or null. */
    public record Face(String code, String name, String picture) {
    }

    /**
     * A live screen or camera, of someone who is in {@code here}.
     *
     * @param preview its person lets Home show a small picture of it
     */
    public record Live(String code, String kind, boolean preview) {
    }

    /** Which one, and nothing of how it is. */
    public record Share(String code, String kind) {
    }

    public static WhoIsIn of(OutsideView room) {
        List<Face> here = room.people().stream().map(p -> new Face(p.code(), p.name(), p.picture())).toList();
        // The two are read one after the other: whoever left in between shares nothing.
        Set<String> codes = here.stream().map(Face::code).collect(Collectors.toSet());
        return new WhoIsIn(here, room.streams().stream().filter(s -> codes.contains(s.code()))
                .map(s -> new Live(s.code(), s.kind(), s.preview())).toList());
    }

    public int people() {
        return here.size();
    }

    public boolean live() {
        return !streams.isEmpty();
    }
}
