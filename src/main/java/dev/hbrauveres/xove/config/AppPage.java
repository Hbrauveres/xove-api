package dev.hbrauveres.xove.config;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * A page of ours that opens the desktop app by its link, with a button that opens it again (workspace specs 0398, 0445,
 * 0446 and 0450, ADR-0160). It has the look of the app's own first screens, and loads nothing.
 */
@Component
public class AppPage {

    /** What the page does once it's drawn. */
    public enum Does {
        /** Opens the app. */
        OPENS,
        /** Opens the app, and forgets its own address, so a reload doesn't ask for it twice. */
        OPENS_ONCE,
        /** Waits for the button. */
        WAITS
    }

    /**
     * What the page says, as plain text: {@link #write} escapes it, whoever it came from.
     *
     * @param calm the quieter look, for what didn't work
     * @param link what the app is told, after {@code xove://}
     */
    public record Says(boolean calm, String title, String line, String button, String link, Does does) {
    }

    private final String template;
    private final String scheme;
    private final SecureRandom random = new SecureRandom();

    public AppPage(XoveProperties settings) {
        this.scheme = settings.appLink() + "://";
        this.template = new String(file("app.html"), StandardCharsets.UTF_8)
                .replace("{{text-font}}", Base64.getEncoder().encodeToString(file("text.woff2")))
                .replace("{{title-font}}", Base64.getEncoder().encodeToString(file("title.woff2")));
    }

    /** From {@code resources/pages/}. The fonts go inside the page. */
    private static byte[] file(String name) {
        try {
            return new ClassPathResource("pages/" + name).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void write(HttpServletResponse response, Says says) throws IOException {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        // Only this page's own style and script, nothing from elsewhere, and never inside another page.
        response.setHeader("Content-Security-Policy", "default-src 'none'; font-src data:; img-src data:; style-src 'nonce-"
                + nonce + "'; script-src 'nonce-" + nonce + "'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        // Its address has what Google sent, or a code.
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().write(template
                .replace("{{nonce}}", nonce)
                .replace("{{look}}", says.calm() ? "failed" : "done")
                .replace("{{does}}", says.does().name())
                .replace("{{title}}", escaped(says.title()))
                .replace("{{line}}", escaped(says.line()))
                .replace("{{button}}", escaped(says.button()))
                .replace("{{link}}", escaped(scheme + says.link())));
    }

    /** As text inside the page, never as a piece of it. */
    private static String escaped(String text) {
        return HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name());
    }
}
