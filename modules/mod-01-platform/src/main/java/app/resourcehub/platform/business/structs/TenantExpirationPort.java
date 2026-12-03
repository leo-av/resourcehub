package app.resourcehub.platform.business.structs;

import app.resourcehub.platform.repository.structs.StoredOrganization;
import java.time.Instant;

@FunctionalInterface
public interface TenantExpirationPort {

    int expirePendingReservations(StoredOrganization organization, Instant now, String correlationId);
}
