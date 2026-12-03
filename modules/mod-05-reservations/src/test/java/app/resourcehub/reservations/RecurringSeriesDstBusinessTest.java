package app.resourcehub.reservations;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.logic.instance.ScheduleBusiness;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.availability.repository.logic.local.TemporalBlockRepository;
import app.resourcehub.availability.repository.logic.local.WeeklyScheduleRepository;
import app.resourcehub.availability.repository.structs.StoredRecurringSchedule;
import app.resourcehub.availability.repository.structs.StoredTemporalBlock;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.reservations.api.logic.services.AppReservationService;
import app.resourcehub.reservations.business.logic.instance.RecurringSeriesBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.RecurringSeriesResult;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.SeriesConflictPolicy;
import app.resourcehub.reservations.business.structs.SeriesFrequency;
import app.resourcehub.reservations.business.structs.SeriesLimits;
import app.resourcehub.reservations.business.structs.SeriesModificationScope;
import app.resourcehub.reservations.repository.logic.local.RecurringSeriesRepository;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredReservationSeries;
import app.resourcehub.reservations.repository.structs.StoredSeriesBatchModifyOutcome;
import app.resourcehub.reservations.repository.structs.StoredSeriesInsertOutcome;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.repository.logic.local.AuditLogRepository;
import app.resourcehub.traceability.repository.logic.local.ReservationHistoryRepository;
import app.resourcehub.traceability.repository.structs.StoredAuditLog;
import app.resourcehub.traceability.repository.structs.StoredReservationHistory;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-057 & TT-058 [PRU-01 / ADR-013 / AC-015 / AC-016] — Series Recurrentes DST y Políticas")
class RecurringSeriesDstBusinessTest {

    private static final Instant T0 = Instant.parse("2027-03-01T07:00:00Z");
    private static final UUID ORG_ID = UUID.fromString("01936a00-0000-7000-8000-000000000001");
    private static final OrganizationContext MADRID_ORG =
        new OrganizationContext(ORG_ID, "resourcehub-demo", "Europe/Madrid");
    private static final OrganizationContext NEW_YORK_ORG =
        new OrganizationContext(ORG_ID, "resourcehub-ny", "America/New_York");
    private static final UUID TYPE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000010");
    private static final UUID ROOM_ID = UUID.fromString("01936b00-0000-7000-8000-000000000050");

    private static final ActorContext CLIENT_1 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000001"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext CLIENT_2 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000002"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext MANAGER = new ActorContext(
        UUID.fromString("01936c00-0002-7000-8000-000000000001"),
        ORG_ID, ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
    );

    private MutableClock clock;
    private InMemoryWeeklyScheduleRepo scheduleRepo;
    private InMemoryReservationRepo reservationRepo;
    private RecurringSeriesRepository seriesRepo;
    private InMemoryHistoryRepo historyRepo;
    private InMemoryAuditRepo auditRepo;
    private InMemoryOutboxRepo outboxRepo;
    private ScheduleBusiness scheduleBusiness;
    private AvailabilityRulesBusiness rulesBusiness;
    private ReservationBusiness reservationBusiness;
    private RecurringSeriesBusiness seriesBusiness;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        scheduleRepo = new InMemoryWeeklyScheduleRepo();
        InMemoryTemporalBlockRepo blockRepo = new InMemoryTemporalBlockRepo();
        reservationRepo = new InMemoryReservationRepo();
        seriesRepo = new InMemorySeriesRepo(reservationRepo);
        historyRepo = new InMemoryHistoryRepo();
        auditRepo = new InMemoryAuditRepo();
        outboxRepo = new InMemoryOutboxRepo();
        ReservationHistoryBusiness historyBusiness = new ReservationHistoryBusiness(historyRepo, clock);
        AuditLogBusiness auditBusiness = new AuditLogBusiness(auditRepo, clock);
        OutboxPublisherBusiness outboxBusiness = new OutboxPublisherBusiness(outboxRepo, e -> {
        }, clock);

        CatalogResource room = new CatalogResource(
            ROOM_ID, TYPE_ID, "SALA-DST", "Sala DST", null,
            ResourceStatus.AVAILABLE, 1, false, false, null, ROOM_ID, "/SALA-DST", (short) 0,
            null, T0, T0
        );
        Function<UUID, CatalogResource> catalogLookup = id -> ROOM_ID.equals(id) ? room : null;
        scheduleBusiness = new ScheduleBusiness(scheduleRepo, catalogLookup, clock);
        rulesBusiness = new AvailabilityRulesBusiness(blockRepo, scheduleBusiness, catalogLookup, clock);
        reservationBusiness = new ReservationBusiness(
            reservationRepo,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            clock,
            () -> historyBusiness,
            () -> auditBusiness,
            () -> outboxBusiness,
            null,
            id -> true,
            ids -> Map.of(),
            null
        );
        seriesBusiness = new RecurringSeriesBusiness(
            seriesRepo,
            reservationRepo,
            reservationBusiness,
            () -> rulesBusiness,
            catalogLookup,
            clock
        );

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            fullWeek.add(new WeeklyScheduleEntry(day, LocalTime.of(0, 0), LocalTime.of(23, 59), null, null));
        }
        scheduleBusiness.replaceWeeklySchedules(ROOM_ID, fullWeek);
    }

    @AfterEach
    void tearDown() {
        app.resourcehub.reservations.business.B.terminate();
    }

    @Test
    @DisplayName("TT-057 [PRU-01 / AC-016]: Serie semanal 09:00 Europe/Madrid mantiene hora local al cruzar DST primavera")
    void shouldPreserveMadridLocalWallTimeAcrossSpringDstTransition() {
        CreateRecurringSeriesCommand cmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.WEEKLY,
            Set.of(DayOfWeek.SUNDAY),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(9, 0),
            60,
            LocalDate.of(2027, 3, 21),
            LocalDate.of(2027, 4, 4)
        );

        RecurringSeriesResult result = seriesBusiness.createRecurringSeries(CLIENT_1, cmd, MADRID_ORG, "corr-dst-1");

        assertThat(result.series().createdOccurrences()).isEqualTo(3);
        assertThat(result.series().skippedOccurrences()).isZero();
        assertThat(result.reservations()).hasSize(3);

        ZoneId madrid = ZoneId.of("Europe/Madrid");
        // 2027-03-21 (CET +01:00 -> 08:00Z), 2027-03-28 (DST jump! CEST +02:00 -> 07:00Z), 2027-04-04 (07:00Z)
        assertThat(result.reservations().get(0).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-03-21T08:00:00Z"));
        assertThat(result.reservations().get(1).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-03-28T07:00:00Z"));
        assertThat(result.reservations().get(2).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-04-04T07:00:00Z"));

        for (Reservation occ : result.reservations()) {
            ZonedDateTime localStart = occ.lines().get(0).startAt().atZone(madrid);
            assertThat(localStart.toLocalTime()).isEqualTo(LocalTime.of(9, 0));
        }
    }

    @Test
    @DisplayName("TT-057 [PRU-01 / ADR-013]: Spring Forward gap omite en SKIP_CONFLICTS y falla en ALL_OR_NOTHING")
    void shouldHandleSpringForwardGapInNewYorkAndEuropeMadrid() {
        // America/New_York spring forward: 2027-03-14 02:00 -> 03:00 (02:30 no existe)
        CreateRecurringSeriesCommand skipCmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.WEEKLY,
            Set.of(DayOfWeek.SUNDAY),
            SeriesConflictPolicy.SKIP_CONFLICTS,
            LocalTime.of(2, 30),
            60,
            LocalDate.of(2027, 3, 7),
            LocalDate.of(2027, 3, 21)
        );

        RecurringSeriesResult skipped = seriesBusiness.createRecurringSeries(
            CLIENT_1, skipCmd, NEW_YORK_ORG, "corr-ny-gap-skip"
        );
        assertThat(skipped.series().requestedOccurrences()).isEqualTo(3);
        assertThat(skipped.series().createdOccurrences()).isEqualTo(2);
        assertThat(skipped.series().skippedOccurrences()).isEqualTo(1);
        assertThat(skipped.skippedOccurrences()).hasSize(1);
        assertThat(skipped.skippedOccurrences().get(0).localDate()).isEqualTo(LocalDate.of(2027, 3, 14));
        assertThat(skipped.skippedOccurrences().get(0).reasonDetail()).contains("DST_NON_EXISTENT_LOCAL_TIME");

        // Europe/Madrid spring forward: 2027-03-28 02:00 -> 03:00 (02:30 no existe)
        CreateRecurringSeriesCommand atomicCmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.WEEKLY,
            Set.of(DayOfWeek.SUNDAY),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(2, 30),
            60,
            LocalDate.of(2027, 3, 21),
            LocalDate.of(2027, 4, 4)
        );
        ReservationsBusinessException ex = catchThrowableOfType(
            () -> seriesBusiness.createRecurringSeries(CLIENT_2, atomicCmd, MADRID_ORG, "corr-mad-gap-fail"),
            ReservationsBusinessException.class
        );
        assertThat(ex).isNotNull();
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.AVAILABILITY_INVALID_INTERVAL);
    }

    @Test
    @DisplayName("TT-057 [PRU-01 / ADR-013]: Fall Back overlap en Madrid y New York selecciona determinísticamente la primera ocurrencia")
    void shouldSelectEarlierOffsetOnFallBackOverlapPerAdr013() {
        clock.setInstant(Instant.parse("2027-10-01T00:00:00Z"));
        // Europe/Madrid fall back: 2027-10-31 03:00 -> 02:00 (02:30 occurs at 00:30Z CEST and 01:30Z CET)
        CreateRecurringSeriesCommand madridCmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.WEEKLY,
            Set.of(DayOfWeek.SUNDAY),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(2, 30),
            45,
            LocalDate.of(2027, 10, 24),
            LocalDate.of(2027, 11, 7)
        );
        RecurringSeriesResult madridRes = seriesBusiness.createRecurringSeries(
            CLIENT_1, madridCmd, MADRID_ORG, "corr-madrid-overlap"
        );
        // Must pick +02:00 earlier offset -> 2027-10-31T00:30:00Z
        assertThat(madridRes.reservations().get(1).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-10-31T00:30:00Z"));
        assertThat(madridRes.reservations().get(2).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-11-07T01:30:00Z"));
    }

    @Test
    @DisplayName("TT-057 [PRU-01]: Exceso de seriesMaxOccurrences o seriesMaxHorizonDays lanza 500501 HTTP 422")
    void shouldRejectSeriesExceedingConfiguredOrgLimitsWith500501() {
        seriesBusiness.registerSeriesLimitsLookup(() -> new SeriesLimits(30, 4));
        CreateRecurringSeriesCommand tooManyOcc = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.WEEKLY,
            Set.of(DayOfWeek.MONDAY),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(10, 0),
            60,
            LocalDate.of(2027, 3, 1),
            5
        );

        ReservationsBusinessException occEx = catchThrowableOfType(
            () -> seriesBusiness.createRecurringSeries(CLIENT_1, tooManyOcc, MADRID_ORG, "corr-limit-occ"),
            ReservationsBusinessException.class
        );
        assertThat(occEx).isNotNull();
        assertThat(occEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED);

        AppReservationService appService = new AppReservationService();
        assertThat(appService.toInternalProblem(occEx, "/api/v1/app/recurring-series", "corr-limit-occ")
            .status()).isEqualTo(422);

        CreateRecurringSeriesCommand tooFarHorizon = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.MONTHLY,
            Set.of(),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(10, 0),
            60,
            LocalDate.of(2027, 3, 1),
            LocalDate.of(2027, 5, 1)
        );
        ReservationsBusinessException horEx = catchThrowableOfType(
            () -> seriesBusiness.createRecurringSeries(CLIENT_1, tooFarHorizon, MADRID_ORG, "corr-limit-hor"),
            ReservationsBusinessException.class
        );
        assertThat(horEx).isNotNull();
        assertThat(horEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("TT-058 [PRU-01 / AC-015]: ALL_OR_NOTHING revierte todo ante un conflicto y SKIP_CONFLICTS crea 3 de 4")
    void shouldEnforceAllOrNothingRollbackVsSkipConflicts() {
        // Conflicto en la 2ª ocurrencia: 2027-03-09 10:00..11:00 Madrid (09:00Z..10:00Z)
        reservationBusiness.createReservation(
            CLIENT_2,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                ROOM_ID, Instant.parse("2027-03-09T09:00:00Z"), Instant.parse("2027-03-09T10:00:00Z"), 1
            )), null),
            MADRID_ORG,
            "corr-blocker"
        );
        int existingCountBefore = reservationRepo.countAll();

        CreateRecurringSeriesCommand atomicCmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.DAILY,
            Set.of(),
            SeriesConflictPolicy.ALL_OR_NOTHING,
            LocalTime.of(10, 0),
            60,
            LocalDate.of(2027, 3, 8),
            4
        );
        ReservationsBusinessException atomicEx = catchThrowableOfType(
            () -> seriesBusiness.createRecurringSeries(CLIENT_1, atomicCmd, MADRID_ORG, "corr-aon"),
            ReservationsBusinessException.class
        );
        assertThat(atomicEx).isNotNull();
        assertThat(atomicEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
        assertThat(reservationRepo.countAll()).isEqualTo(existingCountBefore);

        CreateRecurringSeriesCommand skipCmd = new CreateRecurringSeriesCommand(
            ROOM_ID,
            SeriesFrequency.DAILY,
            Set.of(),
            SeriesConflictPolicy.SKIP_CONFLICTS,
            LocalTime.of(10, 0),
            60,
            LocalDate.of(2027, 3, 8),
            4
        );
        RecurringSeriesResult skipResult = seriesBusiness.createRecurringSeries(
            CLIENT_1, skipCmd, MADRID_ORG, "corr-skip"
        );
        assertThat(skipResult.series().createdOccurrences()).isEqualTo(3);
        assertThat(skipResult.series().skippedOccurrences()).isEqualTo(1);
        assertThat(skipResult.reservations()).hasSize(3);
        assertThat(skipResult.skippedOccurrences()).hasSize(1);
        assertThat(skipResult.skippedOccurrences().get(0).occurrenceIndex()).isEqualTo(2);
        assertThat(skipResult.skippedOccurrences().get(0).reasonCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
    }

    @Test
    @DisplayName("TT-058 [PRU-01 / D-18]: Edición y cancelación por alcance (THIS_OCCURRENCE, THIS_AND_FOLLOWING, ALL_FUTURE)")
    void shouldModifyAndCancelSeriesByScopeLeavingPastUntouched() {
        RecurringSeriesResult created = seriesBusiness.createRecurringSeries(
            MANAGER,
            new CreateRecurringSeriesCommand(
                ROOM_ID, 1, CLIENT_1.userId(),
                SeriesFrequency.WEEKLY, Set.of(DayOfWeek.MONDAY), SeriesConflictPolicy.ALL_OR_NOTHING,
                LocalTime.of(10, 0), 60, LocalDate.of(2027, 3, 8), null, 4
            ),
            MADRID_ORG,
            "corr-series-scope-create"
        );
        assertThat(created.reservations()).hasSize(4);
        assertThat(created.series().holderId()).isEqualTo(CLIENT_1.userId());
        assertThat(created.series().requesterId()).isEqualTo(MANAGER.userId());

        // Advance clock past occurrence 1 (2027-03-08) and mark it COMPLETED in repo
        UUID occ1Id = created.reservations().get(0).id();
        UUID occ2Id = created.reservations().get(1).id();
        UUID occ3Id = created.reservations().get(2).id();
        UUID occ4Id = created.reservations().get(3).id();
        reservationRepo.forceCompletedStatus(occ1Id, Instant.parse("2027-03-09T10:00:00Z"));
        clock.setInstant(Instant.parse("2027-03-10T08:00:00Z"));

        // Client 2 cannot touch Client 1's series
        ReservationsBusinessException crossScopeEx = catchThrowableOfType(
            () -> seriesBusiness.modifyRecurringSeries(
                CLIENT_2,
                created.series().id(),
                ModifyRecurringSeriesCommand.cancelScope(SeriesModificationScope.ALL_FUTURE, null),
                MADRID_ORG,
                "corr-cross"
            ),
            ReservationsBusinessException.class
        );
        assertThat(crossScopeEx).isNotNull();
        assertThat(crossScopeEx.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        // ALL_FUTURE reschedule from 10:00 -> 14:00 leaves COMPLETED occ1 untouched and updates occ2..occ4
        RecurringSeriesResult modified = seriesBusiness.modifyRecurringSeries(
            CLIENT_1,
            created.series().id(),
            new ModifyRecurringSeriesCommand(
                SeriesModificationScope.ALL_FUTURE, null, false,
                LocalTime.of(14, 0), 90, null, SeriesConflictPolicy.ALL_OR_NOTHING
            ),
            MADRID_ORG,
            "corr-series-modify"
        );
        assertThat(modified.reservations()).hasSize(3);
        assertThat(modified.untouchedReservations()).hasSize(1);
        assertThat(modified.untouchedReservations().get(0).id()).isEqualTo(occ1Id);
        for (Reservation r : modified.reservations()) {
            assertThat(r.lines().get(0).startAt().atZone(ZoneId.of("Europe/Madrid")).toLocalTime())
                .isEqualTo(LocalTime.of(14, 0));
            assertThat(r.lines().get(0).endAt())
                .isEqualTo(r.lines().get(0).startAt().plusSeconds(90 * 60L));
        }

        // THIS_AND_FOLLOWING cancel starting from occ3 keeps occ2 active and cancels occ3 & occ4
        RecurringSeriesResult cancelled = seriesBusiness.modifyRecurringSeries(
            CLIENT_1,
            created.series().id(),
            ModifyRecurringSeriesCommand.cancelScope(SeriesModificationScope.THIS_AND_FOLLOWING, occ3Id),
            MADRID_ORG,
            "corr-series-cancel-tail"
        );
        assertThat(cancelled.reservations()).hasSize(2);
        assertThat(cancelled.reservations()).extracting(Reservation::id).containsExactlyInAnyOrder(occ3Id, occ4Id);
        assertThat(cancelled.reservations()).allMatch(r -> r.status() == ReservationStatus.CANCELLED);
        assertThat(reservationRepo.findById(occ2Id).orElseThrow().reservation().status())
            .isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("TT-057 & TT-058 [PRU-01]: Serie MONTHLY con fin de mes y cancelación THIS_OCCURRENCE")
    void shouldSupportMonthlyRecurrenceAndThisOccurrenceCancel() {
        clock.setInstant(Instant.parse("2028-01-15T08:00:00Z"));
        RecurringSeriesResult monthly = seriesBusiness.createRecurringSeries(
            CLIENT_1,
            new CreateRecurringSeriesCommand(
                ROOM_ID,
                SeriesFrequency.MONTHLY,
                Set.of(),
                SeriesConflictPolicy.ALL_OR_NOTHING,
                LocalTime.of(11, 0),
                60,
                LocalDate.of(2028, 1, 31),
                3
            ),
            MADRID_ORG,
            "corr-monthly"
        );
        assertThat(monthly.reservations()).hasSize(3);
        ZoneId madrid = ZoneId.of("Europe/Madrid");
        assertThat(monthly.reservations().get(0).lines().get(0).startAt().atZone(madrid).toLocalDate())
            .isEqualTo(LocalDate.of(2028, 1, 31));
        assertThat(monthly.reservations().get(1).lines().get(0).startAt().atZone(madrid).toLocalDate())
            .isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(monthly.reservations().get(2).lines().get(0).startAt().atZone(madrid).toLocalDate())
            .isEqualTo(LocalDate.of(2028, 3, 31));

        UUID secondId = monthly.reservations().get(1).id();
        RecurringSeriesResult singleCancel = seriesBusiness.cancelRecurringSeries(
            CLIENT_1,
            monthly.series().id(),
            SeriesModificationScope.THIS_OCCURRENCE,
            secondId,
            MADRID_ORG,
            "corr-cancel-single"
        );
        assertThat(singleCancel.reservations()).hasSize(1);
        assertThat(singleCancel.reservations().get(0).id()).isEqualTo(secondId);
        assertThat(singleCancel.reservations().get(0).status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservationRepo.findById(monthly.reservations().get(0).id()).orElseThrow()
            .reservation().status()).isEqualTo("CONFIRMED");
        assertThat(reservationRepo.findById(monthly.reservations().get(2).id()).orElseThrow()
            .reservation().status()).isEqualTo("CONFIRMED");
    }

    private static final class InMemorySeriesRepo extends RecurringSeriesRepository {
        private final InMemoryReservationRepo reservationRepo;
        private final Map<UUID, StoredReservationSeries> seriesMap = new LinkedHashMap<>();

        private InMemorySeriesRepo(InMemoryReservationRepo reservationRepo) {
            this.reservationRepo = reservationRepo;
        }

        @Override
        public StoredSeriesInsertOutcome insertSeriesWithCanonicalLocksAndExpiration(
            List<UUID> canonicalResourceRoots,
            StoredReservationSeries series,
            List<StoredReservationAggregate> aggregates,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Instant referenceNow,
            Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            seriesMap.put(series.id(), series);
            for (StoredReservationAggregate agg : aggregates) {
                reservationRepo.headers.put(agg.reservation().id(), agg.reservation());
                reservationRepo.lines.put(agg.reservation().id(), List.copyOf(agg.lines()));
            }
            return new StoredSeriesInsertOutcome(series, aggregates, List.of());
        }

        @Override
        public Optional<StoredReservationSeries> findSeriesById(UUID seriesId) {
            return Optional.ofNullable(seriesMap.get(seriesId));
        }

        @Override
        public List<StoredReservationAggregate> findSeriesAggregates(UUID seriesId) {
            List<StoredReservationAggregate> list = new ArrayList<>();
            for (StoredReservation h : reservationRepo.headers.values()) {
                if (seriesId.equals(h.seriesId())) {
                    list.add(new StoredReservationAggregate(
                        h, reservationRepo.lines.getOrDefault(h.id(), List.of())
                    ));
                }
            }
            list.sort((a, b) -> Integer.compare(
                a.reservation().seriesOccurrenceIndex() != null ? a.reservation().seriesOccurrenceIndex() : 0,
                b.reservation().seriesOccurrenceIndex() != null ? b.reservation().seriesOccurrenceIndex() : 0
            ));
            return list;
        }

        @Override
        public StoredSeriesBatchModifyOutcome cancelSeriesOccurrencesWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            List<UUID> reservationIds,
            String cancellationSource,
            Instant referenceNow
        ) {
            List<StoredReservationAggregate> beforeList = new ArrayList<>();
            List<StoredReservationAggregate> afterList = new ArrayList<>();
            for (UUID id : reservationIds) {
                StoredReservation prev = reservationRepo.headers.get(id);
                List<StoredReservationLine> prevLines = reservationRepo.lines.getOrDefault(id, List.of());
                beforeList.add(new StoredReservationAggregate(prev, prevLines));
                StoredReservation updated = new StoredReservation(
                    prev.id(), prev.requesterId(), prev.holderId(), prev.originScope(),
                    "CANCELLED", null, null, prev.seriesId(), prev.seriesOccurrenceIndex(),
                    prev.totalAmountMinor(), prev.currencyCode(), prev.paymentStatus(),
                    prev.attendanceStatus(), prev.attendanceMarkedByUserId(), prev.attendanceMarkedAt(),
                    cancellationSource, prev.causedByBlockId(), prev.version() + 1,
                    prev.createdAt(), referenceNow
                );
                List<StoredReservationLine> releasedLines = prevLines.stream().map(l -> new StoredReservationLine(
                    l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                    l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), "RELEASED",
                    l.lineAmountMinor(), l.currencyCode()
                )).toList();
                reservationRepo.headers.put(id, updated);
                reservationRepo.lines.put(id, releasedLines);
                afterList.add(new StoredReservationAggregate(updated, releasedLines));
            }
            return new StoredSeriesBatchModifyOutcome(beforeList, afterList, List.of());
        }

        @Override
        public StoredSeriesBatchModifyOutcome modifySeriesOccurrencesWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            List<StoredReservationAggregate> updatedAggregates,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Instant referenceNow,
            Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            List<StoredReservationAggregate> beforeList = new ArrayList<>();
            List<StoredReservationAggregate> afterList = new ArrayList<>();
            for (StoredReservationAggregate target : updatedAggregates) {
                UUID id = target.reservation().id();
                StoredReservation prev = reservationRepo.headers.get(id);
                List<StoredReservationLine> prevLines = reservationRepo.lines.getOrDefault(id, List.of());
                beforeList.add(new StoredReservationAggregate(prev, prevLines));
                StoredReservation updated = new StoredReservation(
                    prev.id(), prev.requesterId(), prev.holderId(), prev.originScope(),
                    prev.status(), prev.pendingReason(), prev.expiresAt(),
                    prev.seriesId(), prev.seriesOccurrenceIndex(),
                    prev.totalAmountMinor(), prev.currencyCode(), prev.paymentStatus(),
                    prev.attendanceStatus(), prev.attendanceMarkedByUserId(), prev.attendanceMarkedAt(),
                    prev.cancellationSource(), prev.causedByBlockId(), prev.version() + 1,
                    prev.createdAt(), referenceNow
                );
                reservationRepo.headers.put(id, updated);
                reservationRepo.lines.put(id, List.copyOf(target.lines()));
                afterList.add(new StoredReservationAggregate(updated, List.copyOf(target.lines())));
            }
            return new StoredSeriesBatchModifyOutcome(beforeList, afterList, List.of());
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void setInstant(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private static final class InMemoryWeeklyScheduleRepo extends WeeklyScheduleRepository {
        private final Map<UUID, List<StoredRecurringSchedule>> store = new LinkedHashMap<>();

        @Override
        public List<StoredRecurringSchedule> replaceForResource(
            UUID resourceId, List<StoredRecurringSchedule> entries
        ) {
            store.put(resourceId, List.copyOf(entries));
            return entries;
        }

        @Override
        public List<StoredRecurringSchedule> findByResourceId(UUID resourceId) {
            return store.getOrDefault(resourceId, List.of());
        }
    }

    private static final class InMemoryTemporalBlockRepo extends TemporalBlockRepository {
        @Override
        public List<StoredTemporalBlock> findActiveOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd
        ) {
            return List.of();
        }
    }

    private static final class InMemoryReservationRepo extends ReservationRepository {
        private final Map<UUID, StoredReservation> headers = new LinkedHashMap<>();
        private final Map<UUID, List<StoredReservationLine>> lines = new LinkedHashMap<>();

        int countAll() {
            return headers.size();
        }

        void forceCompletedStatus(UUID reservationId, Instant now) {
            StoredReservation prev = headers.get(reservationId);
            if (prev != null) {
                headers.put(reservationId, new StoredReservation(
                    prev.id(), prev.requesterId(), prev.holderId(), prev.originScope(),
                    "COMPLETED", null, null, prev.seriesId(), prev.seriesOccurrenceIndex(),
                    prev.totalAmountMinor(), prev.currencyCode(), prev.paymentStatus(),
                    "COMPLETED", prev.attendanceMarkedByUserId(), now, null, null,
                    prev.version() + 1, prev.createdAt(), now
                ));
            }
        }

        @Override
        public app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome
            insertAggregateWithCanonicalLocksAndExpiration(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> resLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Instant referenceNow,
            Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            headers.put(header.id(), header);
            lines.put(header.id(), List.copyOf(resLines));
            return new app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome(
                new StoredReservationAggregate(header, resLines), List.of()
            );
        }

        @Override
        public Optional<StoredReservationAggregate> findById(UUID reservationId) {
            StoredReservation h = headers.get(reservationId);
            if (h == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredReservationAggregate(h, lines.getOrDefault(reservationId, List.of())));
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd, Instant referenceNow
        ) {
            List<StoredReservationLine> out = new ArrayList<>();
            for (var entry : lines.entrySet()) {
                for (StoredReservationLine l : entry.getValue()) {
                    if (l.resourceId().equals(resourceId) && "ACTIVE".equals(l.status())
                        && l.startAt().isBefore(rangeEnd) && rangeStart.isBefore(l.endAt())) {
                        out.add(l);
                    }
                }
            }
            return out;
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlappingForResources(
            List<UUID> resourceIds, Instant rangeStart, Instant rangeEnd,
            UUID excludedReservationId, Instant referenceNow
        ) {
            return List.of();
        }
    }

    private static final class InMemoryHistoryRepo extends ReservationHistoryRepository {
        private final List<StoredReservationHistory> entries = new ArrayList<>();

        @Override
        public StoredReservationHistory insert(StoredReservationHistory entry) {
            entries.add(entry);
            return entry;
        }
    }

    private static final class InMemoryAuditRepo extends AuditLogRepository {
        private final List<StoredAuditLog> entries = new ArrayList<>();

        @Override
        public StoredAuditLog insertAutonomous(StoredAuditLog entry) {
            entries.add(entry);
            return entry;
        }
    }

    private static final class InMemoryOutboxRepo extends OutboxEventRepository {
        private final List<StoredOutboxEvent> events = new ArrayList<>();

        @Override
        public StoredOutboxEvent insert(StoredOutboxEvent event) {
            events.add(event);
            return event;
        }
    }
}
