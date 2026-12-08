package dev.hbrauveres.xove.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Spring's request to Google, plus {@code prompt=select_account} when the sign-in starts with
 * {@code choose=1}: "Use another account" (workspace spec 0295) shows Google's account chooser
 * instead of signing straight back into the account Google already knows.
 */
public class AccountChooserResolver implements OAuth2AuthorizationRequestResolver {

    private final DefaultOAuth2AuthorizationRequestResolver spring;

    public AccountChooserResolver(ClientRegistrationRepository registrations, String baseUri) {
        this.spring = new DefaultOAuth2AuthorizationRequestResolver(registrations, baseUri);
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        return withChooser(request, spring.resolve(request));
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registrationId) {
        return withChooser(request, spring.resolve(request, registrationId));
    }

    private static OAuth2AuthorizationRequest withChooser(HttpServletRequest request, OAuth2AuthorizationRequest google) {
        if (google == null || !"1".equals(request.getParameter("choose"))) return google;
        var extra = new HashMap<>(google.getAdditionalParameters());
        extra.put("prompt", "select_account");
        return OAuth2AuthorizationRequest.from(google).additionalParameters(extra).build();
    }
}
