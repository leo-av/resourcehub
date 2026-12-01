package app.resourcehub.platform.api.logic.services;

import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public class PlatformAuthService {

    public ResponseWrapper<PlatformAuthTokenBundle> login(
        PlatformLoginCommand command,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        PlatformAuthTokenBundle bundle = B.platformAuth().login(command, effectiveRequestId);
        return ResponseWrapper.ok("OK", bundle, effectiveRequestId, effectiveClock(clock).instant());
    }

    public InternalProblem toInternalProblem(SharedDomainException ex, String instancePath, String requestId) {
        ErrorCode code = ex.getErrorCode();
        int httpStatus = mapHttpStatus(code);
        return new InternalProblem(
            URI.create("https://internal.resourcehub/problems/" + code.name().toLowerCase().replace('_', '-')),
            code.name(),
            httpStatus,
            ex.getMessage(),
            instancePath != null ? instancePath : "/api/v1/auth/login",
            code,
            effectiveRequestId(requestId),
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private static int mapHttpStatus(ErrorCode code) {
        if (code == ErrorCode.VALIDATION_FAILED || code == ErrorCode.MALFORMED_REQUEST) {
            return 400;
        }
        if (code == ErrorCode.UNAUTHENTICATED || code == ErrorCode.INVALID_CREDENTIALS) {
            return 401;
        }
        if (code == ErrorCode.NO_PERMISSION || code == ErrorCode.SCOPE_VIOLATION) {
            return 403;
        }
        if (code == ErrorCode.ALREADY_EXISTS) {
            return 409;
        }
        return 500;
    }

    private static String effectiveRequestId(String requestId) {
        return (requestId == null || requestId.isBlank()) ? UUID.randomUUID().toString() : requestId;
    }

    private static Clock effectiveClock(Clock clock) {
        return clock != null ? clock : Clock.systemUTC();
    }
}
