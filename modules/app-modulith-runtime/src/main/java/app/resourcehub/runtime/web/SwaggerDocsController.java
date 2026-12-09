package app.resourcehub.runtime.web;

import app.resourcehub.runtime.config.RuntimeProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SwaggerDocsController {

    private static final String LOCAL_SERVERS_MARKER = "servers:\n";

    private final RuntimeProperties properties;

    public SwaggerDocsController(RuntimeProperties properties) {
        this.properties = properties;
    }

    @GetMapping(value = "/v3/api-docs.yaml", produces = "application/yaml;charset=UTF-8")
    public ResponseEntity<String> getOpenApiYaml() throws IOException {
        String raw = loadOpenApiYaml();
        String slug = properties.getDefaultTenantSlug();
        String localServers = LOCAL_SERVERS_MARKER
            + "  - url: http://localhost:8080\n"
            + "    description: Local Docker Modulith (enrutamiento automatico plataforma / tenant por defecto "
            + slug + ")\n"
            + "  - url: http://" + slug + ".localhost:8080\n"
            + "    description: Local Tenant Host (" + slug + " — AMB-01 /app, AMB-02 /workspace, AMB-03 /console)\n"
            + "  - url: http://platform.localhost:8080\n"
            + "    description: Local Platform Host (/api/v1/error-catalog, /api/v1/auth/login, /api/v1/organizations)\n";
        String enriched = raw.contains("servers:")
            ? raw.replaceFirst("servers:\\r?\\n", Matcher.quoteReplacement(localServers))
            : raw;
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/yaml;charset=UTF-8"))
            .body(enriched);
    }

    @GetMapping(value = {"/", "/swagger-ui", "/swagger-ui.html"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> swaggerUiPage() {
        String html = """
            <!doctype html>
            <html lang="es">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>ResourceHub Modulith — Swagger UI</title>
              <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5/swagger-ui.css" />
            </head>
            <body>
              <div id="swagger-ui"></div>
              <script src="https://unpkg.com/swagger-ui-dist@5/swagger-ui-bundle.js"></script>
              <script>
                window.ui = SwaggerUIBundle({
                  url: '/v3/api-docs.yaml',
                  dom_id: '#swagger-ui',
                  persistAuthorization: true,
                  deepLinking: true
                });
              </script>
            </body>
            </html>
            """;
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }

    private static String loadOpenApiYaml() throws IOException {
        ClassPathResource classpath = new ClassPathResource("openapi/resourcehub-api-v1.yaml");
        if (classpath.exists()) {
            try (InputStream in = classpath.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        Path fallback = Path.of("contracts/openapi/resourcehub-api-v1.yaml");
        if (Files.isRegularFile(fallback)) {
            return Files.readString(fallback, StandardCharsets.UTF_8);
        }
        throw new IOException("No se encontro contracts/openapi/resourcehub-api-v1.yaml");
    }
}
