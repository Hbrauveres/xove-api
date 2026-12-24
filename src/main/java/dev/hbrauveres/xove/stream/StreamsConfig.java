package dev.hbrauveres.xove.stream;

import dev.hbrauveres.xove.config.XoveProperties;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One list of streams for the whole app: Spring creates it once and hands the same one to everyone. */
@Configuration
class StreamsConfig {

    /** As many places and the qualities as the room's settings say (specs 0191, 0386). */
    @Bean
    Streams streams(XoveProperties properties, Clock clock) {
        XoveProperties.Room room = properties.room();
        StreamQualities qualities = StreamQualities.parse(room.screenQualities(), room.cameraQualities());
        return new Streams(room.streamPlaces(), qualities, clock);
    }

    /** Who has which stream on their stage (spec 0104). */
    @Bean
    Watching watching() {
        return new Watching();
    }
}
