package app.resourcehub.events.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;

public class EventsBusinessException extends SharedDomainException {

    public EventsBusinessException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
