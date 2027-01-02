package dev.hbrauveres.xove;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V3 on today's data: a fresh database of its own is taken to V2, given rows shaped like
 * production's, then migrated, and every person and request must keep their links.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MigrationTest {

    @Autowired PostgreSQLContainer postgres;

    private String url;

    @BeforeEach
    void freshDatabaseAtV2() throws SQLException {
        String name = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection admin = connect(postgres.getJdbcUrl())) {
            admin.createStatement().execute("create database " + name);
        }
        url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        flyway("2").migrate();
        try (Connection db = connect(url)) {
            db.createStatement().execute("""
                    insert into users (email, name, status, google_subject) values
                      ('ana@x.com', 'Ana Lima', 'MEMBER', 'g-ana'),
                      ('bia@x.com', null, 'PENDING', 'g-bia'),
                      ('caio@x.com', 'Caio Augusto de Albuquerque Vasconcelos Filho', 'DECLINED', 'g-caio'),
                      ('dora@x.com', 'Marília', 'MEMBER', 'g-dora'),
                      ('eli@x.com', 'Ștefan Şule', 'MEMBER', 'g-eli');
                    insert into access_requests (user_id, status, decided_by)
                      select id, 'APPROVED', (select id from users where email = 'ana@x.com')
                      from users where email = 'dora@x.com';
                    insert into access_requests (user_id, status, decided_by)
                      select id, 'DECLINED', (select id from users where email = 'ana@x.com')
                      from users where email = 'caio@x.com';
                    insert into access_requests (user_id, status)
                      select id, 'PENDING' from users where email = 'bia@x.com';
                    """);
        }
    }

    @Test
    void v3KeepsPeopleRequestsAndLinks() throws SQLException {
        flyway("3").migrate();

        try (Connection db = connect(url)) {
            assertThat(rows(db, "select email || ' ' || name || ' ' || status from users order by email")).containsExactly(
                    "ana@x.com Ana Lima MEMBER",
                    "bia@x.com Member PENDING",
                    "caio@x.com Caio Augusto de Albuquerque Vasc DECLINED",
                    "dora@x.com Marília MEMBER",
                    "eli@x.com Ștefan Şule MEMBER");
            assertThat(rows(db, """
                    select u.email || ' ' || r.status || ' ' || coalesce(d.email, '-')
                    from access_requests r join users u on u.id = r.user_id left join users d on d.id = r.decided_by
                    order by u.email""")).containsExactly(
                    "bia@x.com PENDING -",
                    "caio@x.com DECLINED ana@x.com",
                    "dora@x.com APPROVED ana@x.com");
            assertThat(rows(db, "select pg_typeof(id)::text from users limit 1")).containsExactly("uuid");
            assertThat(rows(db, "select pg_typeof(id)::text || pg_typeof(user_id)::text from access_requests limit 1"))
                    .containsExactly("uuiduuid");
            // Every accent mark taken off, as the API does for a new name ("stefan" finds Ștefan).
            assertThat(rows(db, "select name_key from users where email in ('dora@x.com', 'eli@x.com') order by email"))
                    .containsExactly("marilia", "stefan sule");
        }
    }

    @Test
    void everyUserGetsAUniqueValidCode() throws SQLException {
        flyway("3").migrate();

        try (Connection db = connect(url)) {
            List<String> codes = rows(db, "select code from users");
            assertThat(codes).hasSize(5).doesNotHaveDuplicates()
                    .allSatisfy(code -> assertThat(code).matches("[0-9A-HJKMNP-TV-Z]{8}"));
        }
    }

    @Test
    void v6MakesEverySavedImageItsOwnOriginalCroppedWhole() throws SQLException {
        flyway("5").migrate();
        try (Connection db = connect(url)) {
            db.createStatement().execute("""
                    insert into profile_images (user_id, kind, bytes, content_type)
                      select id, 'PICTURE', '\\x0102'::bytea, 'image/jpeg' from users where email = 'ana@x.com';
                    insert into profile_images (user_id, kind, bytes, content_type)
                      select id, 'BANNER', '\\x0304'::bytea, 'image/png' from users where email = 'ana@x.com';
                    update users set picture_version = 3, banner_version = 1 where email = 'ana@x.com';
                    """);
        }

        flyway("6").migrate();

        try (Connection db = connect(url)) {
            assertThat(rows(db, """
                    select o.kind || ' ' || o.width || 'x' || o.height || ' ' || o.crop_x || ',' || o.crop_y || ' '
                      || o.crop_w || 'x' || o.crop_h || ' ' || o.content_type || ' ' || (o.bytes = i.bytes)
                      || ' ' || (o.cut = i.bytes) || ' ' || i.original_version
                    from profile_originals o join profile_images i on i.original_id = o.id
                    order by o.kind""")).containsExactly(
                    "BANNER 1500x500 0,0 1500x500 image/png true true 1",
                    "PICTURE 512x512 0,0 512x512 image/jpeg true true 3");
        }
    }

    @Test
    void v7MarksTodaysMembersAsSetUpAndNoOneElse() throws SQLException {
        flyway("6").migrate();

        flyway("7").migrate();

        try (Connection db = connect(url)) {
            assertThat(rows(db, "select email || ' ' || (set_up_at is not null) from users order by email"))
                    .containsExactly("ana@x.com true", "bia@x.com false", "caio@x.com false", "dora@x.com true",
                            "eli@x.com true");
        }
    }

    /** Also what the previous code, which knows no voice, goes on doing after it. */
    @Test
    void v12LetsEveryoneSpeakInTheRoomsThereAreAndInThoseMadeWithoutSaying() throws SQLException {
        flyway("11").migrate();
        String room = "insert into rooms (id, code, name, asking, created_at) values (gen_random_uuid(), '%s', 'Sala', false, now())";
        try (Connection db = connect(url)) {
            db.createStatement().execute(room.formatted("S0FA0001"));
        }

        flyway("12").migrate();

        try (Connection db = connect(url)) {
            db.createStatement().execute(room.formatted("S0FA0002"));
            assertThat(rows(db, "select code || ' ' || voice from rooms order by code"))
                    .containsExactly("S0FA0001 EVERYONE", "S0FA0002 EVERYONE");
        }
    }

    /** Also what the previous code, which knows no description, goes on doing after it. */
    @Test
    void v13LeavesTheRoomsThereAreAndThoseMadeWithoutSayingWithNoDescription() throws SQLException {
        flyway("12").migrate();
        String room = "insert into rooms (id, code, name, asking, created_at) values (gen_random_uuid(), '%s', 'Sala', false, now())";
        try (Connection db = connect(url)) {
            db.createStatement().execute(room.formatted("S0FA0001"));
        }

        flyway("13").migrate();

        try (Connection db = connect(url)) {
            db.createStatement().execute(room.formatted("S0FA0002"));
            assertThat(rows(db, "select code || ' ' || (description is null) from rooms order by code"))
                    .containsExactly("S0FA0001 true", "S0FA0002 true");
        }
    }

    /** With the day it happened, where the database knows it; not for one short of it, nor what was before they came back. */
    @Test
    void v19GivesWhatWasEarnedByRoomsInvitesAndComments() throws SQLException {
        flyway("18").migrate();
        try (Connection db = connect(url)) {
            db.createStatement().execute("""
                    create temp table p as select n, gen_random_uuid() as id from generate_series(1, 12) n;
                    insert into users (id, code, email, name, name_key, status)
                        select id, 'PERS0N' || lpad(n::text, 2, '0'), 'p' || n || '@y.com', 'P' || n, 'p' || n, 'MEMBER' from p;
                    create temp table r as select n, gen_random_uuid() as id from generate_series(1, 5) n;
                    insert into rooms (id, code, name, asking, created_at)
                        select id, 'R00M000' || n, 'Sala', false, timestamptz '2026-12-01T00:00:00Z' + n * interval '1 day' from r;
                    insert into room_members (room_id, user_id, role, since)
                        select r.id, p.id, 'OWNER', timestamptz '2026-12-01T00:00:00.1Z' + r.n * interval '1 day' from r, p where p.n = 1;
                    insert into room_members (room_id, user_id, role, since)
                        select r.id, p.id, case r.n when 1 then 'MODERATOR' else 'MEMBER' end, timestamptz '2026-12-20T00:00:00Z'
                        from r, p where p.n = 2 and r.n <= 4;
                    insert into room_invites (id, code, room_id, made_by, made_at, ends_at, used_by, used_at)
                        select gen_random_uuid(), 'C0DE' || maker.n || lpad(p.n::text, 3, '0'), r.id, maker.id, now(), now(), p.id,
                            timestamptz '2026-12-10T00:00:00Z' + p.n * interval '1 day'
                        from r, p, p maker where r.n = 1 and (maker.n = 1 and p.n between 2 and 12 or maker.n = 2 and p.n between 3 and 11);
                    insert into profile_comments (id, code, profile_user_id, author_user_id, body, created_at)
                        select gen_random_uuid(), 'H1' || author.n || lpad(p.n::text, 5, '0'), p.id, author.id, 'oi',
                            timestamptz '2026-12-10T00:00:00Z' + p.n * interval '1 day'
                        from p, p author where author.n in (1, 3) and p.n <= 12;
                    insert into access_requests (id, user_id, status, decided_at)
                        select gen_random_uuid(), id, 'APPROVED', '2026-12-12T12:00:00Z' from p where n = 3;
                    """);
        }

        flyway("19").migrate();

        try (Connection db = connect(url)) {
            assertThat(rows(db, """
                    select u.name || ' ' || a.what || case a.what when 'TRUSTED' then '' else ' ' || to_char(a.earned_at at time zone 'UTC', 'YYYY-MM-DD') end
                    from person_achievements a join users u on u.id = a.user_id order by u.name, a.what
                    """)).containsExactly("P1 HOST 2026-12-21", "P1 NEIGHBOUR 2026-12-06", "P1 ROOM_BUILDER 2026-12-02",
                    "P1 WELL_WISHER 2026-12-21", "P2 TRUSTED");
        }
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(url, postgres.getUsername(), postgres.getPassword())
                .target(target).load();
    }

    private Connection connect(String jdbcUrl) throws SQLException {
        return DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
    }

    private static List<String> rows(Connection db, String sql) throws SQLException {
        var result = db.createStatement().executeQuery(sql);
        var rows = new ArrayList<String>();
        while (result.next()) {
            rows.add(result.getString(1));
        }
        return rows;
    }
}
