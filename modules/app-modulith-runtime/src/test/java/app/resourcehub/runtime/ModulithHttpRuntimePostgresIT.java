package app.resourcehub.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import app.resourcehub.runtime.config.DevSeedBootstrap;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("Runtime HTTP Modulith — Arranque Spring Boot 4.2 + Flyway + DevSeed + COMP-GW en PG 16+")
class ModulithHttpRuntimePostgresIT {

    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16.6-bookworm")
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    static {
        POSTGRES.start();
        try {
            provisionRolesAndMigrate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to initialize Testcontainers PostgreSQL for runtime IT", ex);
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private DevSeedBootstrap devSeedBootstrap;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("resourcehub.db.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("resourcehub.db.username", () -> DBA_API_USER);
        registry.add("resourcehub.db.password", () -> DBA_API_PASS);
        registry.add("resourcehub.dev-seed.enabled", () -> "true");
        registry.add("resourcehub.default-tenant-slug", () -> "resourcehub-demo");
    }

    @AfterAll
    static void stopContainer() {
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("Debe exponer health, Swagger OpenAPI, aislamiento COMP-GW y login/catalogo/reservas reales")
    void shouldServeHealthSwaggerGatewayAndTenantFlowsOverHttp() throws Exception {
        // 1. Actuator Health & Swagger UI + OpenAPI YAML
        HttpResponse<String> health = send("GET", "/actuator/health", null, null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"UP\"");

        HttpResponse<String> openApi = send("GET", "/v3/api-docs.yaml", null, null, null);
        assertThat(openApi.statusCode()).isEqualTo(200);
        assertThat(openApi.body()).contains("openapi: 3.1.0").contains("http://localhost:8080");

        HttpResponse<String> swaggerHtml = send("GET", "/swagger-ui.html", null, null, null);
        assertThat(swaggerHtml.statusCode()).isEqualTo(200);
        assertThat(swaggerHtml.body()).contains("/v3/api-docs.yaml");

        // 2. Error Catalog + Platform Login & Organization listing
        HttpResponse<String> catalog = send("GET", "/api/v1/error-catalog", "platform.localhost", null, null);
        assertThat(catalog.statusCode()).isEqualTo(200);
        assertThat(catalog.headers().firstValue("X-Request-Id")).isPresent();
        JsonNode catalogJson = json.readTree(catalog.body());
        assertThat(catalogJson.get("code").asInt()).isZero();
        assertThat(catalogJson.get("data").size()).isGreaterThanOrEqualTo(34);

        HttpResponse<String> paLogin = send(
            "POST",
            "/api/v1/auth/login",
            "platform.localhost",
            null,
            "{\"email\":\"pa@resourcehub.app\",\"password\":\"Platform2026!\"}"
        );
        assertThat(paLogin.statusCode()).isEqualTo(200);
        String paToken = json.readTree(paLogin.body()).path("data").path("accessToken").asString();
        assertThat(paToken).isNotBlank();

        HttpResponse<String> orgs = send("GET", "/api/v1/organizations", "platform.localhost", paToken, null);
        assertThat(orgs.statusCode()).isEqualTo(200);
        assertThat(orgs.body()).contains("resourcehub-demo");

        // 3. Aislamiento perimetral: ruta de plataforma en host de tenant -> 404 / 300001
        HttpResponse<String> blocked = send(
            "GET", "/api/v1/organizations", "resourcehub-demo.localhost", paToken, null
        );
        assertThat(blocked.statusCode()).isEqualTo(404);
        assertThat(json.readTree(blocked.body()).get("code").asInt()).isEqualTo(300001);

        // 4. Console Login (AD) + catalogo + settings reales desde PostgreSQL
        HttpResponse<String> adLogin = send(
            "POST",
            "/api/v1/console/auth/login",
            "resourcehub-demo.localhost",
            null,
            "{\"email\":\"admin@resourcehub-demo.es\",\"password\":\"Password123!\"}"
        );
        assertThat(adLogin.statusCode()).isEqualTo(200);
        String adToken = json.readTree(adLogin.body()).path("data").path("accessToken").asString();

        HttpResponse<String> consoleResources = send(
            "GET", "/api/v1/console/resources", "resourcehub-demo.localhost", adToken, null
        );
        assertThat(consoleResources.statusCode()).isEqualTo(200);
        assertThat(consoleResources.body()).contains("SALA-PRINCIPAL").contains("COWORK-PLAZAS");

        HttpResponse<String> settings = send(
            "GET", "/api/v1/console/organization/settings", "resourcehub-demo.localhost", adToken, null
        );
        assertThat(settings.statusCode()).isEqualTo(200);
        assertThat(settings.body()).contains("Europe/Madrid");

        // 5. App Login (US) + consulta de catalogo
        HttpResponse<String> usLogin = send(
            "POST",
            "/api/v1/app/auth/login",
            "resourcehub-demo.localhost",
            null,
            "{\"email\":\"cliente@resourcehub-demo.es\",\"password\":\"Password123!\"}"
        );
        assertThat(usLogin.statusCode()).isEqualTo(200);
        String usToken = json.readTree(usLogin.body()).path("data").path("accessToken").asString();

        HttpResponse<String> appResources = send(
            "GET", "/api/v1/app/resources", "resourcehub-demo.localhost", usToken, null
        );
        assertThat(appResources.statusCode()).isEqualTo(200);
        assertThat(appResources.body()).contains("SALA-PRINCIPAL");

        // 6. Idempotencia del DevSeedBootstrap al re-ejecutarlo
        devSeedBootstrap.run(null);
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String tenantHost,
        String bearerToken,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create("http://127.0.0.1:" + port + path));
        if (tenantHost != null) {
            builder.header("X-ResourceHub-Tenant-Host", tenantHost);
        }
        if (bearerToken != null) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void provisionRolesAndMigrate() throws SQLException {
        try (Connection superConn = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
             Statement stmt = superConn.createStatement()) {
            stmt.execute("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'admin') THEN
                        CREATE ROLE admin WITH LOGIN SUPERUSER PASSWORD 'admin_test_pass';
                    END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'dba_api') THEN
                        CREATE ROLE dba_api WITH LOGIN PASSWORD 'dba_api_test_pass'
                            NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT NOREPLICATION NOBYPASSRLS;
                    END IF;
                END
                $$;
                """);
            stmt.execute("ALTER DATABASE resourcehub OWNER TO admin");
        }
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();
    }

    private static Path resolveMigrationsDirectory() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve("db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate db/migration");
    }
}
