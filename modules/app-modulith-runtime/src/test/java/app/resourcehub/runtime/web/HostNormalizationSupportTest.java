package app.resourcehub.runtime.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Runtime HTTP — Normalizacion de hosts locales (*.localhost) hacia COMP-GW")
class HostNormalizationSupportTest {

    @Test
    @DisplayName("Debe normalizar platform.localhost y platform.resourcehub.app al host canonico de plataforma")
    void shouldNormalizePlatformHosts() {
        assertThat(HostNormalizationSupport.normalizeForGateway(
            "platform.localhost:4174", null, "/api/v1/organizations", "resourcehub-demo"
        )).isEqualTo("platform.resourcehub.app");

        assertThat(HostNormalizationSupport.normalizeForGateway(
            "platform.resourcehub.app", null, "/api/v1/error-catalog", "resourcehub-demo"
        )).isEqualTo("platform.resourcehub.app");
    }

    @Test
    @DisplayName("Debe normalizar subdominios <slug>.localhost al sufijo canonico .resourcehub.app")
    void shouldNormalizeTenantLocalhostSubdomains() {
        assertThat(HostNormalizationSupport.normalizeForGateway(
            "resourcehub-demo.localhost:4173", null, "/api/v1/app/resources", "resourcehub-demo"
        )).isEqualTo("resourcehub-demo.resourcehub.app");

        assertThat(HostNormalizationSupport.normalizeForGateway(
            "org-beta.localhost:8080", null, "/api/v1/console/users", "resourcehub-demo"
        )).isEqualTo("org-beta.resourcehub.app");
    }

    @Test
    @DisplayName("Debe enrutar localhost plano segun path o cabecera explicita X-Tenant-Slug para Swagger UI")
    void shouldRoutePlainLocalhostForSwaggerUi() {
        assertThat(HostNormalizationSupport.normalizeForGateway(
            "localhost:8080", null, "/api/v1/error-catalog", "resourcehub-demo"
        )).isEqualTo("platform.resourcehub.app");

        assertThat(HostNormalizationSupport.normalizeForGateway(
            "localhost:8080", null, "/api/v1/app/resources", "resourcehub-demo"
        )).isEqualTo("resourcehub-demo.resourcehub.app");

        assertThat(HostNormalizationSupport.normalizeForGateway(
            "localhost:8080", "org-alfa", "/api/v1/app/resources", "resourcehub-demo"
        )).isEqualTo("org-alfa.resourcehub.app");
    }
}
