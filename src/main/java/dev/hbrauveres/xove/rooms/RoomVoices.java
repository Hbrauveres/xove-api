package dev.hbrauveres.xove.rooms;

import org.springframework.stereotype.Component;

/** Who may speak in each room, asked of the database every time: what was saved last is what counts. */
@Component
public class RoomVoices {

    private final RoomRepository rooms;

    RoomVoices(RoomRepository rooms) {
        this.rooms = rooms;
    }

    /** By the room's code; a room that's gone has no one to speak in it. */
    public Voice of(String room) {
        return rooms.voiceOf(room).orElse(Voice.NOBODY);
    }
}
