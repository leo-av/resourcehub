package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.PlatformAdminAccount;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.platform.business.utils.PlatformJwtUtils;
import app.resourcehub.platform.business.utils.PlatformPasswordUtils;
import app.resourcehub.platform.repository.logic.local.PlatformAdminRepository;
import app.resourcehub.platform.repository.structs.StoredPlatformAdmin;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class PlatformAuthBusiness {

    private static final Duration ACCESS_TOKEN_TTL = Duration.ofHours(1);

    private final PlatformAdminRepository adminRepository;
    private final PlatformAuditBusiness auditBusiness;
    private final Clock clock;
    private final KeyPair keyPair;

    public PlatformAuthBusiness(
        PlatformAdminRepository adminRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock
    ) {
        if (adminRepository == null) {
            throw new IllegalArgumentException("adminRepository must not be null");
        }
        this.adminRepository = adminRepository;
        this.auditBusiness = auditBusiness;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.keyPair = PlatformJwtUtils.generateEd25519KeyPair();
    }

    public PlatformAdminAccount registerPlatformAdmin(String adminAddress, String displayName, char[] secret) {
        if (adminAddress == null || adminAddress.isBlank()
            || displayName == null || displayName.isBlank()
            || secret == null || secret.length == 0) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "adminAddress, displayName and secret are mandatory"
            );
        }
        String normalizedAddress = adminAddress.trim().toLowerCase(Locale.ROOT);
        if (adminRepository.findByAddress(normalizedAddress).isPresent()) {
            throw new PlatformBusinessException(
                ErrorCode.ALREADY_EXISTS,
                "Platform administrator already exists"
            );
        }
        Instant now = clock.instant();
        StoredPlatformAdmin stored = adminRepository.insert(new StoredPlatformAdmin(
            UuidV7Utils.generate(),
            normalizedAddress,
            displayName.trim(),
            PlatformPasswordUtils.hash(secret),
            "ACTIVE",
            now,
            now
        ));
        return new PlatformAdminAccount(
            stored.id(),
            stored.adminAddress(),
            stored.displayName(),
            stored.status(),
            stored.createdAt(),
            stored.updatedAt()
        );
    }

    public PlatformAuthTokenBundle login(PlatformLoginCommand command, String correlationId) {
        if (command == null || command.adminAddress() == null || command.adminAddress().isBlank()
            || command.secret() == null || command.secret().length == 0) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "adminAddress and secret are mandatory"
            );
        }
        StoredPlatformAdmin admin = adminRepository.findByAddress(command.adminAddress().trim())
            .orElse(null);
        if (admin == null
            || !"ACTIVE".equals(admin.status())
            || !PlatformPasswordUtils.matches(command.secret(), admin.credentialDigest())) {
            if (auditBusiness != null) {
                auditBusiness.record(
                    correlationId,
                    admin != null ? admin.id() : null,
                    null,
                    "PLATFORM_AUTH_LOGIN",
                    "REJECTED",
                    ErrorCode.INVALID_CREDENTIALS.name(),
                    "{\"reason\":\"INVALID_CREDENTIALS\"}"
                );
            }
            throw new PlatformBusinessException(ErrorCode.INVALID_CREDENTIALS, "Invalid platform credentials");
        }

        Instant now = clock.instant();
        Instant expiresAt = now.plus(ACCESS_TOKEN_TTL);
        ActorContext actor = new ActorContext(
            admin.id(),
            null,
            ActorType.PLATFORM_ADMIN,
            "PA",
            OperationalScope.PLATFORM,
            null,
            Set.of()
        );
        String jwt = PlatformJwtUtils.signAccessToken(actor, now, expiresAt, keyPair.getPrivate());
        if (auditBusiness != null) {
            auditBusiness.record(
                correlationId,
                admin.id(),
                null,
                "PLATFORM_AUTH_LOGIN",
                "ACCEPTED",
                null,
                "{\"scope\":\"PLATFORM\"}"
            );
        }
        return new PlatformAuthTokenBundle(
            "Bearer",
            jwt,
            expiresAt,
            admin.id(),
            ActorType.PLATFORM_ADMIN,
            "PA",
            OperationalScope.PLATFORM
        );
    }

    public ActorContext validateToken(String accessToken) {
        ActorContext actor = PlatformJwtUtils.verifyAndParse(accessToken, keyPair.getPublic(), clock.instant());
        UUID adminId = actor.userId();
        StoredPlatformAdmin admin = adminRepository.findById(adminId)
            .orElseThrow(() -> new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Unknown platform admin"));
        if (!"ACTIVE".equals(admin.status())) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Platform admin is not ACTIVE");
        }
        return actor;
    }
}
