package app.resourcehub.events;

import app.resourcehub.events.api.A;
import app.resourcehub.events.business.B;
import app.resourcehub.events.business.structs.EventBusPort;
import app.resourcehub.events.business.structs.NotificationChannelPort;
import app.resourcehub.events.business.structs.RecipientContactResolverPort;
import app.resourcehub.events.repository.R;
import java.time.Clock;
import javax.sql.DataSource;

public final class XF {

    private XF() {
        throw new UnsupportedOperationException("Utility XF architecture entry point");
    }

    public static void init() {
        R.init();
        B.init();
        A.init();
    }

    public static void init(DataSource dataSource) {
        R.init(dataSource);
        B.init();
        A.init();
    }

    public static void init(
        DataSource dataSource,
        Clock clock,
        EventBusPort eventBusPort,
        RecipientContactResolverPort contactResolver,
        NotificationChannelPort channelPort
    ) {
        R.init(dataSource);
        B.init(clock, eventBusPort, contactResolver, channelPort);
        A.init(clock);
    }

    public static void terminate() {
        A.terminate();
        B.terminate();
        R.terminate();
    }
}
