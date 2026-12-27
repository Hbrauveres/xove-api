package dev.hbrauveres.xove.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.web.csrf.CsrfToken;

/**
 * The parts of the OpenAPI description the controllers can't say themselves (ADR-0067): its
 * title and version, a server of "/" (so the file never names a host or a port), how a caller
 * signs in, and the errors every protected call can get. Only used when XOVE_API_DOCS=true.
 */
@Configuration
public class OpenApiConfig {

    static final String SESSION = "session";
    static final String PROBLEM = "Problem";
    static final String PROBLEM_REF = "#/components/schemas/" + PROBLEM;
    static final String PROBLEM_JSON = "application/problem+json";

    /** No session: LiveKit's webhook proves itself with its signature, the desktop app's trade with its secret. */
    private static final Set<String> NO_SESSION = Set.of("/api/livekit/webhook", "/api/auth/app/session");
    private static final String FORBIDDEN_READ =
            "Not allowed: problem details for a member call from a non-member; Spring's error body for an admin call";
    private static final String FORBIDDEN_CHANGE =
            "Without the CSRF token (Spring's error body), or not allowed (problem details for a member call)";
    /** Any signed-in person may call it, member or not. */
    private static final String ME = "/api/me";

    static {
        // The CSRF token Spring hands GET /api/me isn't a parameter the caller sends
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(CsrfToken.class);
    }

    @Bean
    OpenAPI xoveOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Xovê API")
                        .version("v1")
                        .description("""
                                The API of Xovê, a private room where invited friends share their screens \
                                and cameras. Every path is under /api, on the web app's own origin. A \
                                signed-in call carries the session cookie; every POST, PUT and DELETE also \
                                sends the XSRF-TOKEN cookie's value in the X-XSRF-TOKEN header. Errors from the \
                                controllers are RFC 9457 problem details; a 401 has no body. Signing in \
                                (Google) and logging out aren't listed: see docs/api.md."""))
                .servers(List.of(new Server().url("/")))
                .components(new Components()
                        .addSecuritySchemes(SESSION, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name("XOVE_SESSION")
                                .description("The session cookie, set after signing in with Google")));
    }

    /**
     * Who may call what, and the errors springdoc can't see. Every operation but {@link #NO_SESSION} needs
     * a session: signed out it gets 401, with no body (Spring Security's entry point). It can get
     * 403 too, except GET /api/me, which any signed-in person may call. The other 4xx and 5xx
     * answers come from the controllers, as problem details.
     */
    @Bean
    OpenApiCustomizer protectedCallsCustomizer() {
        return openApi -> {
            // Added here, not only on the OpenAPI bean: springdoc drops schemas nothing pointed at yet
            openApi.getComponents().addSchemas(PROBLEM, problemSchema());
            openApi.getPaths().forEach((path, item) ->
                    item.readOperationsMap().forEach((method, operation) -> {
                        if (!NO_SESSION.contains(path)) {
                            protect(path, method, operation);
                        }
                        operation.getResponses().forEach(OpenApiConfig::problemBody);
                    }));
        };
    }

    private static void protect(String path, PathItem.HttpMethod method, Operation operation) {
        operation.addSecurityItem(new SecurityRequirement().addList(SESSION));
        ApiResponses responses = operation.getResponses();
        responses.putIfAbsent("401", new ApiResponse().description("Not signed in (no body)"));
        if (!(method == PathItem.HttpMethod.GET && path.equals(ME))) {
            responses.putIfAbsent("403", new ApiResponse()
                    .description(method == PathItem.HttpMethod.GET ? FORBIDDEN_READ : FORBIDDEN_CHANGE));
        }
    }

    /**
     * A 4xx or 5xx the controllers declare is a problem, whatever springdoc guessed from the method's
     * return type; 401 and 403 come from security and say their own body.
     */
    private static void problemBody(String code, ApiResponse response) {
        boolean error = code.startsWith("4") || code.startsWith("5");
        if (error && !code.equals("401") && !code.equals("403")) {
            response.content(new Content().addMediaType(PROBLEM_JSON,
                    new MediaType().schema(new Schema<>().$ref(PROBLEM_REF))));
        }
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .description("RFC 9457 problem details; the web app shows detail")
                .addProperty("type", new StringSchema())
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema().description("A message for the person"))
                .addProperty("instance", new StringSchema())
                .addProperty("reason", new StringSchema()
                        .description("Only on some answers, for the web app: \"full\" when every stream place is taken (XOVE_STREAM_PLACES)"));
    }
}
