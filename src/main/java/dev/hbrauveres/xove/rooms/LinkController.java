package dev.hbrauveres.xove.rooms;

import dev.hbrauveres.xove.config.AppPage;
import dev.hbrauveres.xove.user.Codes;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * The links people send each other: an invite's, and a room's own (workspace spec 0450). Anyone may open them, so a code
 * is never looked up: the page is the same for one that exists and one that doesn't, and the app asks once it's open.
 */
@Controller
@Hidden
public class LinkController {

    private final AppPage page;

    LinkController(AppPage page) {
        this.page = page;
    }

    @GetMapping("/i/{code}")
    void invite(@PathVariable String code, HttpServletResponse response) throws IOException {
        open("invite", code, response);
    }

    @GetMapping("/r/{code}")
    void room(@PathVariable String code, HttpServletResponse response) throws IOException {
        open("room", code, response);
    }

    /** What isn't written like a code never goes into the page. */
    private void open(String kind, String typed, HttpServletResponse response) throws IOException {
        Optional<String> code = Codes.read(typed);
        if (code.isEmpty()) {
            response.setStatus(HttpStatus.NOT_FOUND.value());
            page.write(response, new AppPage.Says(true, "This link is not complete", "Copy the whole link, or ask for a new one.",
                    "Open Xovê", "open", AppPage.Does.WAITS));
            return;
        }
        page.write(response, new AppPage.Says(false, "This link opens in Xovê",
                "You need the Xovê app. The code is " + Codes.written(code.get()) + ".",
                "Open Xovê", kind + "?code=" + code.get(), AppPage.Does.OPENS));
    }
}
