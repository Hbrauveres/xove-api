package dev.hbrauveres.xove.auth.app;

import dev.hbrauveres.xove.config.AppPage;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;

/**
 * The page the browser ends on after a sign-in the desktop app started (workspace specs 0398, 0445 and 0446,
 * ADR-0160). It's the answer to Google's way back itself, so the code is never in an address the browser keeps.
 */
@Component
public class AppSignInPage {

    private static final String LINK = "signed-in?";

    private final AppPage page;

    public AppSignInPage(AppPage page) {
        this.page = page;
    }

    /** @param code of letters, digits, "-" and "_" */
    void done(HttpServletResponse response, String code) throws IOException {
        page.write(response, new AppPage.Says(false, "You're signed in to the app", "You can close this tab.",
                "Continue to Xovê", LINK + "code=" + code, AppPage.Does.OPENS_ONCE));
    }

    void failed(HttpServletResponse response, String error) throws IOException {
        page.write(response, new AppPage.Says(true, "Sign-in was not completed", "Try again in the app.",
                "Go back to Xovê", LINK + "error=" + error, AppPage.Does.OPENS_ONCE));
    }
}
