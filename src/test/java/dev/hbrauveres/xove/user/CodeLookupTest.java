package dev.hbrauveres.xove.user;

import static org.assertj.core.api.Assertions.assertThat;

import dev.hbrauveres.xove.TestcontainersConfiguration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Finding a person by code is an index lookup, never a scan of every account. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class CodeLookupTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void usesTheIndex() {
        // A planner on a tiny table would rather scan it: tell it scans cost too much,
        // which shows whether an index exists to use at all.
        jdbc.execute("set local enable_seqscan = off");

        List<String> plan = jdbc.queryForList("explain select * from users where code = 'K7Q4M2XP'", String.class);

        assertThat(String.join("\n", plan)).contains("users_code_unique");
    }
}
