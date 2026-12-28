package dev.hbrauveres.xove.config;

import dev.hbrauveres.xove.auth.AccountChooserResolver;
import dev.hbrauveres.xove.auth.AdminAuthoritiesMapper;
import dev.hbrauveres.xove.auth.LoginSuccessHandler;
import dev.hbrauveres.xove.auth.SignInReturn;
import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, LoginSuccessHandler loginSuccessHandler,
                                            AdminAuthoritiesMapper adminAuthoritiesMapper,
                                            ClientRegistrationRepository registrations)
            throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                // A refused request is forwarded to the error page: let that forward through,
                // so a signed-out caller gets the real status (a 403), not a 401 for the error page
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/api/health", "/api/health/**").permitAll()
                .requestMatchers("/api/oauth2/**", "/api/login/**").permitAll()
                // The OpenAPI description and its page: served only when XOVE_API_DOCS=true (a developer's
                // machine); off, nothing serves these addresses and they answer 404
                .requestMatchers("/api/docs", "/api/docs/**").permitAll()
                // The desktop app has no session yet; it proves itself with its secret (spec 0398)
                .requestMatchers("/api/auth/app/session").permitAll()
                // The links people send: a page that says nothing about what they open (spec 0450)
                .requestMatchers(HttpMethod.GET, "/i/*", "/r/*").permitAll()
                // LiveKit has no login; the webhook checks LiveKit's signature itself
                .requestMatchers("/api/livekit/webhook").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())

            // Google login, with every URL under /api so Caddy routes it to this app
            .oauth2Login(oauth -> oauth
                .loginPage("/")
                .authorizationEndpoint(e -> e.baseUri("/api/oauth2/authorization")
                    .authorizationRequestResolver(new AccountChooserResolver(registrations, "/api/oauth2/authorization")))
                .redirectionEndpoint(e -> e.baseUri("/api/login/oauth2/code/*"))
                .userInfoEndpoint(u -> u.userAuthoritiesMapper(adminAuthoritiesMapper))
                .successHandler(loginSuccessHandler)
                .failureHandler((request, response, ex) -> {
                    log.warn("Google login failed: {}", ex.getMessage());
                    response.sendRedirect(SignInReturn.after(SignInReturn.take(request), null, "login-failed"));
                }))
            // Where the sign-in comes back to: kept before Spring sends the browser to Google
            .addFilterBefore(new SignInReturn(), OAuth2AuthorizationRequestRedirectFilter.class)

            // An API answers 401, it doesn't redirect to a login page
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))

            .logout(logout -> logout
                .logoutUrl("/api/auth/logout")
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))

            // CSRF for a single-page app: token in a readable XSRF-TOKEN cookie,
            // sent back by the frontend in the X-XSRF-TOKEN header
            .csrf(csrf -> csrf.spa().ignoringRequestMatchers("/api/livekit/webhook", "/api/auth/app/session"));

        return http.build();
    }
}
