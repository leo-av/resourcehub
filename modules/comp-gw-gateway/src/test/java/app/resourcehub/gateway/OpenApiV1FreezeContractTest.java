package app.resourcehub.gateway;

import app.resourcehub.shared.business.structs.ErrorCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TT-031 [PRU-04 / HITO-01] — Congelación OpenAPI v1 de Corto Plazo y Biyección con Servicios Java")
class OpenApiV1FreezeContractTest {

    private static final List<String> REQUIRED_FROZEN_PATHS = List.of(
        "/api/v1/error-catalog",
        "/api/v1/app/auth/login",
        "/api/v1/app/auth/refresh",
        "/api/v1/app/auth/logout",
        "/api/v1/app/auth/me",
        "/api/v1/app/resource-types",
        "/api/v1/app/resources",
        "/api/v1/app/resources/{resourceId}/availability",
        "/api/v1/app/reservations",
        "/api/v1/app/reservations/{reservationId}",
        "/api/v1/app/reservations/{reservationId}/cancel",
        "/api/v1/app/reservations/{reservationId}/history",
        "/api/v1/workspace/auth/login",
        "/api/v1/workspace/auth/refresh",
        "/api/v1/workspace/auth/logout",
        "/api/v1/workspace/auth/me",
        "/api/v1/workspace/resources/{resourceId}/blocks",
        "/api/v1/workspace/agenda",
        "/api/v1/workspace/sessions/cancel",
        "/api/v1/console/auth/login",
        "/api/v1/console/auth/refresh",
        "/api/v1/console/auth/logout",
        "/api/v1/console/auth/me",
        "/api/v1/console/users",
        "/api/v1/console/users/{userId}",
        "/api/v1/console/resource-types",
        "/api/v1/console/resources",
        "/api/v1/console/resources/{resourceId}/status",
        "/api/v1/console/resources/{resourceId}/schedules",
        "/api/v1/console/resources/{resourceId}/exceptions",
        "/api/v1/console/resources/{resourceId}/blocks",
        "/api/v1/console/blocks/{blockId}/release",
        "/api/v1/console/reservations",
        "/api/v1/console/reservations/{reservationId}",
        "/api/v1/console/reservations/{reservationId}/cancel",
        "/api/v1/console/audit-logs"
    );

    private static final List<String> REQUIRED_SCHEMAS = List.of(
        "ResponseWrapper",
        "ResponseWrapperVoid",
        "ResponseWrapperError",
        "ErrorDetail",
        "PageResponse",
        "ErrorCatalogEntry",
        "AuthTokenBundle",
        "UserProfile",
        "LocalAuthCommand",
        "RefreshTokenCommand",
        "LogoutCommand",
        "CreateConsoleUserCommand",
        "PatchConsoleUserCommand",
        "UserManagement",
        "CreateResourceTypeCommand",
        "ResourceType",
        "CreateResourceCommand",
        "PatchResourceStatusCommand",
        "CatalogResource",
        "WeeklyScheduleEntry",
        "RecurringScheduleSlot",
        "CreateCalendarExceptionCommand",
        "CalendarException",
        "CreateTemporalBlockCommand",
        "TemporalBlock",
        "EffectiveAvailability",
        "ReservationLineRequest",
        "CreateReservationCommand",
        "ModifyReservationCommand",
        "Reservation",
        "ReservationLineItem",
        "BackOfficeReservation",
        "ProfessionalAgenda",
        "CancelProfessionalSessionCommand",
        "ProfessionalSessionCancelResult",
        "ReservationHistoryEntry",
        "AuditLogEntry"
    );

    @Test
    @DisplayName("HITO-01 OpenAPI v1: debe existir contracts/openapi/resourcehub-api-v1.yaml completo y congelado")
    void shouldFreezeOpenApiV1SpecificationWithAllShortTermChannelsAndResponseWrapper() throws IOException {
        Path repoRoot = resolveRepoRoot();
        Path openApiPath = repoRoot.resolve("contracts/openapi/resourcehub-api-v1.yaml");
        assertThat(openApiPath)
            .as("El contrato OpenAPI congelado de HITO-01 debe existir en contracts/openapi/resourcehub-api-v1.yaml")
            .exists()
            .isRegularFile();

        String yaml = Files.readString(openApiPath);
        assertThat(yaml)
            .contains("openapi: 3.1.0")
            .contains("version: \"1.0.0\"")
            .contains("X-Request-Id")
            .contains("bearerAppAuth")
            .contains("bearerWorkspaceAuth")
            .contains("bearerConsoleAuth");

        Set<String> declaredPaths = extractIndentedKeys(yaml, "paths:", 2);
        assertThat(declaredPaths).containsAll(REQUIRED_FROZEN_PATHS);

        // Ninguna ruta debe quedar fuera del alcance congelado de Corto Plazo (MVP-0..MVP-2)
        for (String path : declaredPaths) {
            assertThat(path)
                .as("Todas las rutas congeladas en HITO-01 deben pertenecer a error-catalog o canales v1")
                .satisfiesAnyOf(
                    p -> assertThat(p).isEqualTo("/api/v1/error-catalog"),
                    p -> assertThat(p).startsWith("/api/v1/app/"),
                    p -> assertThat(p).startsWith("/api/v1/workspace/"),
                    p -> assertThat(p).startsWith("/api/v1/console/")
                );
        }

        Set<String> declaredSchemas = extractIndentedKeys(yaml, "schemas:", 4);
        assertThat(declaredSchemas).containsAll(REQUIRED_SCHEMAS);

        // Ningun schema DTO/Entity/Model puede aparecer en el contrato XF congelado
        for (String schemaName : declaredSchemas) {
            assertThat(schemaName)
                .doesNotEndWith("DTO")
                .doesNotEndWith("Dto")
                .doesNotEndWith("Entity")
                .doesNotEndWith("Model");
        }
    }

    @Test
    @DisplayName("HITO-01 OpenAPI v1: el catalogo FFMMCC y operaciones Java deben corresponder 1:1 con el YAML congelado")
    void shouldMatchV2ErrorCatalogAndJavaServiceOperationsOneToOne() throws IOException {
        Path repoRoot = resolveRepoRoot();
        Path openApiPath = repoRoot.resolve("contracts/openapi/resourcehub-api-v1.yaml");
        assertThat(openApiPath).exists();
        String yaml = Files.readString(openApiPath);

        // Verificar que V2__init_platform_catalog_and_error_catalog.sql esta cubierto 1:1 por ErrorCode enum
        Path v2SqlPath = repoRoot.resolve("db/migration/platform/V2__init_platform_catalog_and_error_catalog.sql");
        String v2Sql = Files.readString(v2SqlPath);
        Map<String, String> sqlCodes = new LinkedHashMap<>();
        Matcher sqlMatcher = Pattern.compile(
            "'([A-Z0-9_]+)',\\s*(\\d+),\\s*\\d+,\\s*\\d+,\\s*\\d+"
        ).matcher(v2Sql);
        while (sqlMatcher.find()) {
            sqlCodes.put(sqlMatcher.group(1), sqlMatcher.group(2));
        }

        assertThat(sqlCodes).hasSize(ErrorCode.values().length);
        for (ErrorCode errorCode : ErrorCode.values()) {
            assertThat(sqlCodes).containsKey(errorCode.name());
        }

        // Todos los codigos FFMMCC de Corto Plazo deben aparecer documentados en la tabla x-error-catalog
        for (ErrorCode shortTermCode : List.of(
            ErrorCode.OK,
            ErrorCode.VALIDATION_FAILED,
            ErrorCode.MALFORMED_REQUEST,
            ErrorCode.UNAUTHENTICATED,
            ErrorCode.INVALID_CREDENTIALS,
            ErrorCode.SCOPE_VIOLATION,
            ErrorCode.NO_PERMISSION,
            ErrorCode.NOT_FOUND,
            ErrorCode.ALREADY_EXISTS,
            ErrorCode.TRANSITION_NOT_ALLOWED,
            ErrorCode.BOOKING_CONFLICT,
            ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE,
            ErrorCode.AVAILABILITY_INVALID_INTERVAL,
            ErrorCode.AVAILABILITY_OUTSIDE_HOURS,
            ErrorCode.AVAILABILITY_RESOURCE_BLOCKED,
            ErrorCode.INTERNAL_ERROR,
            ErrorCode.SERVICE_UNAVAILABLE
        )) {
            String ffmmcc = sqlCodes.get(shortTermCode.name());
            assertThat(yaml)
                .as("El codigo %s (%s) debe estar en x-error-catalog del OpenAPI congelado", shortTermCode, ffmmcc)
                .contains(shortTermCode.name())
                .contains(ffmmcc);
        }

        // Verificar que cada endpoint principal tiene su metodo Java correspondiente en los *Service reales
        assertServiceContains(repoRoot, "mod-01-platform", "ErrorCatalogService.java", "getErrorCatalog");
        assertServiceContains(repoRoot, "mod-02-access", "AppAuthService.java", "login", "refresh", "logout", "me");
        assertServiceContains(repoRoot, "mod-02-access", "WorkspaceAuthService.java", "login", "refresh", "logout", "me");
        assertServiceContains(repoRoot, "mod-02-access", "ConsoleAuthService.java", "login", "refresh", "logout", "me");
        assertServiceContains(
            repoRoot,
            "mod-02-access",
            "ConsoleUserService.java",
            "createUser",
            "listUsers",
            "getUser",
            "patchUser"
        );
        assertServiceContains(
            repoRoot,
            "mod-03-resources",
            "AppCatalogService.java",
            "listResourceTypes",
            "listResources"
        );
        assertServiceContains(
            repoRoot,
            "mod-03-resources",
            "ConsoleCatalogService.java",
            "createResourceType",
            "listResourceTypes",
            "createResource",
            "patchResourceStatus",
            "listResources"
        );
        assertServiceContains(
            repoRoot,
            "mod-04-availability",
            "ConsoleAvailabilityService.java",
            "replaceWeeklySchedule",
            "listWeeklySchedules",
            "createException",
            "listExceptions",
            "createBlock",
            "releaseBlock",
            "registerWorkspaceSelfBlock"
        );
        assertServiceContains(
            repoRoot,
            "mod-05-reservations",
            "AppReservationService.java",
            "getEffectiveAvailability",
            "createReservation",
            "modifyReservation",
            "cancelReservation",
            "listOwnReservations",
            "getOwnReservation"
        );
        assertServiceContains(
            repoRoot,
            "mod-05-reservations",
            "ConsoleReservationService.java",
            "createReservation",
            "listReservations",
            "modifyReservation",
            "cancelReservation"
        );
        assertServiceContains(
            repoRoot,
            "mod-05-reservations",
            "WorkspaceAgendaService.java",
            "getAgenda",
            "cancelSession"
        );
        assertServiceContains(repoRoot, "mod-07-traceability", "AppHistoryService.java", "getReservationHistory");
        assertServiceContains(repoRoot, "mod-07-traceability", "ConsoleAuditService.java", "listAuditLogs");
    }

    private static void assertServiceContains(
        Path repoRoot,
        String moduleDir,
        String serviceFileName,
        String... methodNames
    ) throws IOException {
        Path pkgRoot = repoRoot.resolve("modules").resolve(moduleDir).resolve("src/main/java");
        Path matched;
        try (var stream = Files.walk(pkgRoot)) {
            matched = stream
                .filter(p -> p.getFileName().toString().equals(serviceFileName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No existe servicio " + serviceFileName));
        }
        String src = Files.readString(matched);
        for (String method : methodNames) {
            assertThat(src)
                .as("El servicio %s debe exponer %s", serviceFileName, method)
                .contains(" " + method + "(");
        }
    }

    private static Set<String> extractIndentedKeys(String yaml, String sectionHeader, int indentSpaces) {
        Set<String> keys = new LinkedHashSet<>();
        boolean inSection = false;
        String prefix = " ".repeat(indentSpaces);
        for (String rawLine : yaml.split("\\R")) {
            String trimmed = rawLine.trim();
            if (!inSection) {
                if (trimmed.equals(sectionHeader)) {
                    inSection = true;
                }
                continue;
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int currentIndent = countLeadingSpaces(rawLine);
            if (currentIndent < indentSpaces) {
                break;
            }
            if (currentIndent == indentSpaces && trimmed.endsWith(":")) {
                String key = trimmed.substring(0, trimmed.length() - 1).trim();
                if ((key.startsWith("\"") && key.endsWith("\""))
                    || (key.startsWith("'") && key.endsWith("'"))) {
                    key = key.substring(1, key.length() - 1);
                }
                keys.add(key);
            }
        }
        return keys;
    }

    private static int countLeadingSpaces(String line) {
        int count = 0;
        while (count < line.length() && line.charAt(count) == ' ') {
            count++;
        }
        return count;
    }

    private static Path resolveRepoRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            if (Files.exists(current.resolve("pom.xml")) && Files.isDirectory(current.resolve("modules"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Unable to locate ResourceHub repository root");
    }
}
