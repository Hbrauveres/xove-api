package dev.hbrauveres.xove.config;

import dev.hbrauveres.xove.auth.AdminAuthoritiesMapper;
import dev.hbrauveres.xove.auth.app.AppSignInHandler;
import dev.hbrauveres.xove.auth.app.AppSignInStart;
import dev.hbrauveres.xove.auth.app.PendingSignIns;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;

/**
 * A Google sign-in that the desktop app started in the browser (workspace spec 0398, ADR-0158). It has
 * its own filter chain, before the web's ({@link SecurityConfig}), so the browser's session and its
 * CSRF cookie are never read or changed: whoever is signed in to the web there stays, and nobody else is.
 */
@Configuration
public class AppSignInSecurityConfig {

    private static final String START = "/api/oauth2/authorization";

    @Bean
    @Order(1)
    SecurityFilterChain appSignInFilterChain(HttpSecurity http, AppSignInHandler handler, PendingSignIns pending,
                                             AdminAuthoritiesMapper adminAuthoritiesMapper,
                                             ClientRegistrationRepository registrations) throws Exception {
        http
            .securityMatcher(AppSignInStart::isOurs)
            .authorizeHttpRequests(auth -> auth.anyRequest().denyAll())
            .oauth2Login(oauth -> oauth
                .loginPage("/")
                .authorizationEndpoint(e -> e.baseUri(START)
                    .authorizationRequestResolver(new AppSignInStart.Resolver(registrations, START))
                    .authorizationRequestRepository(pending))
                .redirectionEndpoint(e -> e.baseUri("/api/login/oauth2/code/*"))
                .userInfoEndpoint(u -> u.userAuthoritiesMapper(adminAuthoritiesMapper))
                .successHandler(handler)
                .failureHandler(handler))
            .addFilterBefore(new AppSignInStart(), OAuth2AuthorizationRequestRedirectFilter.class)
            // Who signed in is known for this request alone.
            .securityContext(context -> context.securityContextRepository(new RequestAttributeSecurityContextRepository()))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
            // CSRF stays on, with a token nobody has: both steps are GETs, which Google's `state` guards, and
            // anything else is refused. The web's own token is in a cookie, which this never touches.
            .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }
}
