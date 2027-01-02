package dev.hbrauveres.xove.stream;

import java.util.Map;
import java.util.Set;

/**
 * What goes on in a room at one moment, by people's codes.
 *
 * @param seated   who is in it
 * @param present  of those, whose app is connected to the API
 * @param live     what each one shares
 * @param watching what plays at each one's, of what's live; it can be their own. Nobody with nothing on
 */
public record RoomMoment(Set<String> seated, Set<String> present, Map<String, Set<StreamKind>> live,
                         Map<String, Watched> watching) {
}
