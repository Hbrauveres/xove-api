package dev.hbrauveres.xove.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class ConfirmMarkTest {

    static final Instant SIGNED_IN = Instant.parse("2026-12-08T20:00:00Z");

    MockHttpSession session = new MockHttpSession();

    ConfirmMark at(Instant now) {
        return new ConfirmMark(Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void anAccountThatExistedIsAskedAfterSigningIn() {
        at(SIGNED_IN).signedIn(session, true);
        assertThat(at(SIGNED_IN).visit(session)).isTrue();
    }

    @Test
    void aNewAccountIsNotAsked() {
        at(SIGNED_IN).signedIn(session, false);
        assertThat(at(SIGNED_IN).visit(session)).isFalse();
    }

    @Test
    void continuingClearsTheMarkUntilTheNextLongAbsence() {
        at(SIGNED_IN).signedIn(session, true);
        at(SIGNED_IN).clear(session);
        assertThat(at(SIGNED_IN.plusSeconds(60)).visit(session)).isFalse();
    }

    @Test
    void aVisitJustUnderThreeDaysLaterGoesStraightIn() {
        at(SIGNED_IN).signedIn(session, false);
        assertThat(at(SIGNED_IN.plus(Duration.ofDays(3)).minusSeconds(1)).visit(session)).isFalse();
    }

    @Test
    void aVisitThreeDaysLaterAsksUntilContinued() {
        at(SIGNED_IN).signedIn(session, false);
        Instant back = SIGNED_IN.plus(Duration.ofDays(3));
        assertThat(at(back).visit(session)).isTrue();
        assertThat(at(back.plusSeconds(5)).visit(session)).as("a reload still asks").isTrue();
        at(back.plusSeconds(10)).clear(session);
        assertThat(at(back.plusSeconds(20)).visit(session)).isFalse();
    }

    @Test
    void eachVisitRenewsTheLastVisit() {
        at(SIGNED_IN).signedIn(session, false);
        at(SIGNED_IN.plus(Duration.ofDays(2))).visit(session);
        assertThat(at(SIGNED_IN.plus(Duration.ofDays(4))).visit(session)).isFalse();
    }

    @Test
    void aSessionFromBeforeThisStartsCountingNow() {
        assertThat(at(SIGNED_IN).visit(session)).isFalse();
        assertThat(at(SIGNED_IN.plus(Duration.ofDays(3))).visit(session)).isTrue();
    }

    @Test
    void theDesktopAppIsAskedAsABrowserIsAndKnownAsAnApp() {
        assertThat(ConfirmMark.isApp(session)).isFalse();
        at(SIGNED_IN).appSignedIn(session, true);
        assertThat(ConfirmMark.isApp(session)).isTrue();
        assertThat(at(SIGNED_IN).visit(session)).isTrue();
    }
}
