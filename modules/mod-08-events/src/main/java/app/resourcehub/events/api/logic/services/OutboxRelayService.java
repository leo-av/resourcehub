package app.resourcehub.events.api.logic.services;

import app.resourcehub.events.business.B;
import app.resourcehub.events.business.structs.OutboxRelayReport;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import java.time.Clock;

public class OutboxRelayService {

    private final Clock clock;

    public OutboxRelayService() {
        this(Clock.systemUTC());
    }

    public OutboxRelayService(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public ResponseWrapper<OutboxRelayReport> relayPendingBatch(int batchSize, String requestId) {
        OutboxRelayReport report = B.outbox().relayPendingBatch(batchSize);
        return ResponseWrapper.ok("Lote de eventos Outbox procesado.", report, requestId, clock.instant());
    }
}
