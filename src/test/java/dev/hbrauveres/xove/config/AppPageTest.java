package dev.hbrauveres.xove.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

class AppPageTest {

    final AppPage page = new AppPage(new XoveProperties(null, null, "xove-test"));

    @Test
    void whatThePageSaysIsNeverReadAsHtml() throws Exception {
        var response = new MockHttpServletResponse();
        String typed = "\"><script>alert('x')</script>&";

        page.write(response, new AppPage.Says(false, typed, typed, typed, typed, AppPage.Does.WAITS));

        String shown = "&quot;&gt;&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;&amp;";
        assertThat(response.getContentAsString()).doesNotContain("<script>alert").contains(
                "<title>" + shown + " - Xovê</title>",
                "<h1>" + shown + "</h1>",
                "<p>" + shown + "</p>",
                "href=\"xove-test://" + shown + "\">" + shown + "</a>");
    }
}
