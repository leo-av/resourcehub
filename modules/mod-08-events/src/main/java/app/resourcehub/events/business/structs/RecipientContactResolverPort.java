package app.resourcehub.events.business.structs;

import java.util.Optional;
import java.util.UUID;

@FunctionalInterface
public interface RecipientContactResolverPort {
    Optional<RecipientContact> resolve(UUID recipientUserId);
}
