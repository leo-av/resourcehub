package app.resourcehub.events.api;

import app.resourcehub.events.api.logic.services.OutboxRelayService;
import java.time.Clock;

public final class A {

    private static OutboxRelayService outboxRelayService;

    private A() {
        throw new UnsupportedOperationException("Static XF api injector");
    }

    public static void init() {
        init(Clock.systemUTC());
    }

    public static void init(Clock clock) {
        outboxRelayService = new OutboxRelayService(clock);
    }

    public static void terminate() {
        outboxRelayService = null;
    }

    public static OutboxRelayService outboxRelay() {
        if (outboxRelayService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return outboxRelayService;
    }
}
