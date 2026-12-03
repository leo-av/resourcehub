package app.resourcehub.reservations.repository;

import app.resourcehub.reservations.repository.logic.local.ApprovalDecisionRepository;
import app.resourcehub.reservations.repository.logic.local.RecurringSeriesRepository;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import javax.sql.DataSource;

public final class R {

    private static ReservationRepository reservationRepository;
    private static ApprovalDecisionRepository approvalDecisionRepository;
    private static RecurringSeriesRepository recurringSeriesRepository;

    private R() {
        throw new UnsupportedOperationException("Static XF repository injector");
    }

    public static void init() {
        reservationRepository = new ReservationRepository();
        approvalDecisionRepository = new ApprovalDecisionRepository();
        recurringSeriesRepository = new RecurringSeriesRepository();
    }

    public static void init(DataSource dataSource) {
        reservationRepository = new ReservationRepository(dataSource);
        approvalDecisionRepository = new ApprovalDecisionRepository(dataSource);
        recurringSeriesRepository = new RecurringSeriesRepository(dataSource);
    }

    public static ReservationRepository reservations() {
        if (reservationRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return reservationRepository;
    }

    public static ApprovalDecisionRepository approvals() {
        if (approvalDecisionRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return approvalDecisionRepository;
    }

    public static RecurringSeriesRepository series() {
        if (recurringSeriesRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return recurringSeriesRepository;
    }

    public static void terminate() {
        reservationRepository = null;
        approvalDecisionRepository = null;
        recurringSeriesRepository = null;
    }
}
