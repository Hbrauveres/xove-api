package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.config.XoveProperties;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The page the browser ends on after a sign-in the desktop app started (workspace specs 0398, 0445 and 0446,
 * ADR-0160): it opens the app by its link, and its button opens it again. It's the answer to Google's way back itself,
 * so the code is never in an address the browser keeps. It has the look of the app's own first screens.
 */
@Component
public class AppSignInPage {

    private final String template;
    private final String link;
    private final SecureRandom random = new SecureRandom();

    public AppSignInPage(XoveProperties settings) {
        this.link = settings.appLink() + "://signed-in?";
        this.template = new String(file("app-sign-in.html"), StandardCharsets.UTF_8)
                .replace("{{text-font}}", Base64.getEncoder().encodeToString(file("text.woff2")))
                .replace("{{title-font}}", Base64.getEncoder().encodeToString(file("title.woff2")));
    }

    /** From {@code resources/pages/}. The fonts go inside the page: it loads nothing. */
    private static byte[] file(String name) {
        try {
            return new ClassPathResource("pages/" + name).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void done(HttpServletResponse response, String code) throws IOException {
        write(response, "done", "You're signed in to the app", "You can close this tab.", "Continue to Xovê", "code=" + code);
    }

    void failed(HttpServletResponse response, String error) throws IOException {
        write(response, "failed", "Sign-in was not completed", "Try again in the app.", "Go back to Xovê", "error=" + error);
    }

    /** Every value put in is ours: fixed words, the setting, and a code of letters, digits, "-" and "_". */
    private void write(HttpServletResponse response, String look, String title, String line, String button,
            String answer) throws IOException {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        // Only this page's own style and script, nothing from elsewhere, and never inside another page.
        response.setHeader("Content-Security-Policy", "default-src 'none'; font-src data:; img-src data:; style-src 'nonce-"
                + nonce + "'; script-src 'nonce-" + nonce + "'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        // Its address has what Google sent.
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().write(template
                .replace("{{nonce}}", nonce)
                .replace("{{look}}", look)
                .replace("{{title}}", title)
                .replace("{{line}}", line)
                .replace("{{button}}", button)
                .replace("{{link}}", link + answer));
    }
}
