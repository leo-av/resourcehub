package app.resourcehub.reservations;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.logic.instance.ScheduleBusiness;
import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.availability.repository.logic.local.TemporalBlockRepository;
import app.resourcehub.availability.repository.logic.local.WeeklyScheduleRepository;
import app.resourcehub.availability.repository.structs.StoredRecurringSchedule;
import app.resourcehub.availability.repository.structs.StoredTemporalBlock;
import app.resourcehub.reservations.api.logic.services.WorkspaceAgendaService;
import app.resourcehub.reservations.business.logic.instance.EffectiveAvailabilityBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.structs.AgendaSessionItem;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.ProfessionalAgenda;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationPage;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredAgendaEntry;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import app.resourcehub.shared.business.structs.TimeInterval;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import app.resourcehub.traceability.repository.logic.local.AuditLogRepository;
import app.resourcehub.traceability.repository.logic.local.ReservationHistoryRepository;
import app.resourcehub.traceability.repository.structs.AuditLogQueryFilter;
import app.resourcehub.traceability.repository.structs.StoredAuditLog;
import app.resourcehub.traceability.repository.structs.StoredReservationHistory;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TT-010 & TT-012 [PRU-01] — Disponibilidad Efectiva (D-5) y Reserva Simple (AC-003)")
class ReservationsBusinessTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-11-27T16:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
    private static final UUID ORG_ID = UUID.fromString("01936a00-0000-7000-8000-000000000001");
    private static final UUID TYPE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000010");
    private static final UUID RESOURCE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000020");
    private static final UUID DISABLED_RESOURCE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000021");
    private static final OrganizationContext MADRID_ORG =
        new OrganizationContext(ORG_ID, "resourcehub-demo", "Europe/Madrid");

    private static final ActorContext CLIENT_USER_1 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000001"),
        ORG_ID,
        ActorType.USER,
        "US",
        OperationalScope.AMB_01_CLIENT,
        null,
        Set.of()
    );
    private static final ActorContext CLIENT_USER_2 = new ActorContext(
        UUID.fromString("01936c00-0002-7000-8000-000000000002"),
        ORG_ID,
        ActorType.USER,
        "US",
        OperationalScope.AMB_01_CLIENT,
        null,
        Set.of()
    );
    private static final ActorContext CONSOLE_MANAGER = new ActorContext(
        UUID.fromString("01936c00-0003-7000-8000-000000000003"),
        ORG_ID,
        ActorType.USER,
        "MG",
        OperationalScope.AMB_03_MANAGEMENT,
        null,
        Set.of()
    );

    private InMemoryWeeklyScheduleRepository scheduleRepository;
    private InMemoryTemporalBlockRepository blockRepository;
    private InMemoryReservationRepository reservationRepository;
    private Map<UUID, CatalogResource> catalog;
    private ScheduleBusiness scheduleBusiness;
    private AvailabilityRulesBusiness rulesBusiness;
    private EffectiveAvailabilityBusiness availabilityBusiness;
    private ReservationBusiness reservationBusiness;
    private Function<UUID, CatalogResource> catalogLookup;

    @BeforeEach
    void setUp() {
        scheduleRepository = new InMemoryWeeklyScheduleRepository();
        blockRepository = new InMemoryTemporalBlockRepository();
        reservationRepository = new InMemoryReservationRepository();
        catalog = new LinkedHashMap<>();
        catalog.put(RESOURCE_ID, sampleResource(RESOURCE_ID, ResourceStatus.AVAILABLE));
        catalog.put(DISABLED_RESOURCE_ID, sampleResource(DISABLED_RESOURCE_ID, ResourceStatus.DISABLED));
        catalogLookup = id -> {
            CatalogResource found = catalog.get(id);
            if (found == null) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Resource not found: " + id);
            }
            return found;
        };
        scheduleBusiness = new ScheduleBusiness(scheduleRepository, catalogLookup, FIXED_CLOCK);
        rulesBusiness = new AvailabilityRulesBusiness(blockRepository, scheduleBusiness, catalogLookup, FIXED_CLOCK);
        availabilityBusiness = new EffectiveAvailabilityBusiness(
            reservationRepository,
            () -> rulesBusiness,
            catalogLookup
        );
        reservationBusiness = new ReservationBusiness(
            reservationRepository,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            FIXED_CLOCK
        );

        // Lunes 2026-11-30 en Europe/Madrid (UTC+1 -> 08:00Z..14:00Z = 09:00..15:00 local)
        scheduleBusiness.replaceWeeklySchedules(
            RESOURCE_ID,
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(15, 0), null, null))
        );
    }

    @Test
    @DisplayName("Validacion de constructores en EffectiveAvailabilityBusiness y ReservationBusiness")
    void shouldRejectNullDependenciesInConstructors() {
        assertThatThrownBy(() -> new EffectiveAvailabilityBusiness(null, () -> rulesBusiness, catalogLookup))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EffectiveAvailabilityBusiness(reservationRepository, null, catalogLookup))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EffectiveAvailabilityBusiness(reservationRepository, () -> rulesBusiness, null))
            .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
            new ReservationBusiness(null, () -> scheduleBusiness, () -> rulesBusiness, catalogLookup, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
            new ReservationBusiness(reservationRepository, null, () -> rulesBusiness, catalogLookup, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
            new ReservationBusiness(reservationRepository, () -> scheduleBusiness, null, catalogLookup, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
            new ReservationBusiness(reservationRepository, () -> scheduleBusiness, () -> rulesBusiness, null, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
            new ReservationBusiness(reservationRepository, () -> scheduleBusiness, () -> rulesBusiness, catalogLookup, null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("TT-010: Disponibilidad efectiva D-5 Niveles 1, 2, 4 y 5 + borde/vacio")
    void shouldCalculateEffectiveAvailabilityAcrossD5Levels() {
        Instant rangeStart = Instant.parse("2026-11-30T07:00:00Z");
        Instant rangeEnd = Instant.parse("2026-11-30T15:00:00Z");

        // Bloqueo Nivel 2 en [09:00Z, 10:00Z) (= 10:00..11:00 Madrid)
        rulesBusiness.registerBlock(
            RESOURCE_ID,
            BlockOrigin.MAINTENANCE,
            Instant.parse("2026-11-30T09:00:00Z"),
            Instant.parse("2026-11-30T10:00:00Z"),
            false,
            null,
            "Limpieza",
            CONSOLE_MANAGER.userId()
        );

        // Reserva simple Nivel 5 en [11:00Z, 12:00Z) (= 12:00..13:00 Madrid)
        Reservation booked = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T11:00:00Z"),
                Instant.parse("2026-11-30T12:00:00Z"),
                null,
                null
            ),
            MADRID_ORG
        );
        assertThat(booked.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Otro rango anterior solo cubre 13:00..14:00 para probar window no solapada con otras lineas
        EffectiveAvailability effective = availabilityBusiness.calculate(
            RESOURCE_ID,
            rangeStart,
            rangeEnd,
            MADRID_ORG
        );
        assertThat(effective.resourceStatus()).isEqualTo(ResourceStatus.AVAILABLE);
        assertThat(effective.availableWindows()).containsExactly(
            new TimeInterval(Instant.parse("2026-11-30T08:00:00Z"), Instant.parse("2026-11-30T09:00:00Z")),
            new TimeInterval(Instant.parse("2026-11-30T10:00:00Z"), Instant.parse("2026-11-30T11:00:00Z")),
            new TimeInterval(Instant.parse("2026-11-30T12:00:00Z"), Instant.parse("2026-11-30T14:00:00Z"))
        );

        // Cuando la reserva cubre exactamente toda la subventana consultada -> disponible queda vacio (break)
        EffectiveAvailability fullyOccupied = availabilityBusiness.calculate(
            RESOURCE_ID,
            Instant.parse("2026-11-30T11:00:00Z"),
            Instant.parse("2026-11-30T12:00:00Z"),
            MADRID_ORG
        );
        assertThat(fullyOccupied.availableWindows()).isEmpty();

        // Reserva en [13:00Z, 14:00Z) deja borde final cubierto sin trailing slice
        reservationBusiness.createReservation(
            CLIENT_USER_2,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T13:00:00Z"),
                Instant.parse("2026-11-30T14:00:00Z"),
                1,
                CLIENT_USER_2.userId()
            ),
            MADRID_ORG
        );
        EffectiveAvailability tailRemoved = availabilityBusiness.calculate(
            RESOURCE_ID,
            Instant.parse("2026-11-30T12:00:00Z"),
            Instant.parse("2026-11-30T14:00:00Z"),
            MADRID_ORG
        );
        assertThat(tailRemoved.availableWindows()).containsExactly(
            new TimeInterval(Instant.parse("2026-11-30T12:00:00Z"), Instant.parse("2026-11-30T13:00:00Z"))
        );

        // Reserva al inicio [08:00Z, 09:00Z) no deja slice previo
        reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T08:00:00Z"),
                Instant.parse("2026-11-30T09:00:00Z"),
                1,
                null
            ),
            MADRID_ORG
        );
        assertThat(availabilityBusiness.calculate(
            RESOURCE_ID,
            Instant.parse("2026-11-30T08:00:00Z"),
            Instant.parse("2026-11-30T09:00:00Z"),
            MADRID_ORG
        ).availableWindows()).isEmpty();

        // Nivel 1 DISABLED -> ventanas vacias
        EffectiveAvailability disabledAvailability = availabilityBusiness.calculate(
            DISABLED_RESOURCE_ID,
            rangeStart,
            rangeEnd,
            MADRID_ORG
        );
        assertThat(disabledAvailability.resourceStatus()).isEqualTo(ResourceStatus.DISABLED);
        assertThat(disabledAvailability.availableWindows()).isEmpty();

        // Domingo 2026-11-29 sin horario semanal -> empty en Nivel 4
        EffectiveAvailability sundayAvailability = availabilityBusiness.calculate(
            RESOURCE_ID,
            Instant.parse("2026-11-29T08:00:00Z"),
            Instant.parse("2026-11-29T14:00:00Z"),
            MADRID_ORG
        );
        assertThat(sundayAvailability.availableWindows()).isEmpty();

        // Parametros nulos e intervalos invalidos
        TimeInterval validRange = new TimeInterval(rangeStart, rangeEnd);
        assertThatThrownBy(() -> availabilityBusiness.calculate(null, validRange, MADRID_ORG))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> availabilityBusiness.calculate(RESOURCE_ID, null, MADRID_ORG))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> availabilityBusiness.calculate(RESOURCE_ID, validRange, null))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> availabilityBusiness.calculate(RESOURCE_ID, rangeEnd, rangeStart, MADRID_ORG))
            .isInstanceOf(SharedDomainException.class)
            .extracting(ex -> ((SharedDomainException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_INVALID_INTERVAL);
    }

    @Test
    @DisplayName("TT-012: AC-003 adyacencia [10:00,11:00) + [11:00,12:00), paginacion y lookup propio")
    void shouldCreateContiguousReservationsAndQueryOwnReservations() {
        Instant t10 = Instant.parse("2026-11-30T09:00:00Z");
        Instant t11 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t12 = Instant.parse("2026-11-30T11:00:00Z");

        Reservation r1 = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, t10, t11, null, null),
            MADRID_ORG
        );
        Reservation r2 = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, t11, t12, 1, CLIENT_USER_1.userId()),
            MADRID_ORG
        );

        assertThat(r1.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(r1.lines()).hasSize(1);
        assertThat(r1.lines().getFirst().status()).isEqualTo("ACTIVE");
        assertThat(r2.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Solapamiento parcial entre r1 y r2 -> BOOKING_CONFLICT
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_2,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T09:30:00Z"),
                Instant.parse("2026-11-30T10:30:00Z"),
                1,
                null
            ),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        // Listado paginado propio vs usuario sin reservas
        ReservationPage page1 = reservationBusiness.listOwnReservations(CLIENT_USER_1, 1, 1);
        assertThat(page1.totalItems()).isEqualTo(2);
        assertThat(page1.totalPages()).isEqualTo(2);
        assertThat(page1.items()).hasSize(1);

        ReservationPage emptyPage = reservationBusiness.listOwnReservations(CLIENT_USER_2, 1, 10);
        assertThat(emptyPage.totalItems()).isZero();
        assertThat(emptyPage.totalPages()).isZero();
        assertThat(emptyPage.items()).isEmpty();

        // Consulta puntual: titular OK, ajeno e inexistente -> NOT_FOUND
        assertThat(reservationBusiness.getOwnReservation(CLIENT_USER_1, r1.id()).id()).isEqualTo(r1.id());
        assertThatThrownBy(() -> reservationBusiness.getOwnReservation(CLIENT_USER_2, r1.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> reservationBusiness.getOwnReservation(CLIENT_USER_1, UUID.randomUUID()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("TT-012: Discriminacion exacta de errores D-5 (500301, 500402, 500403), ambito y 0 DELETE")
    void shouldEnforceAllDomainValidationAndErrorCodes() {
        Instant tStart = Instant.parse("2026-11-30T09:00:00Z");
        Instant tEnd = Instant.parse("2026-11-30T10:00:00Z");

        // Seguridad y validaciones de entrada
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            null,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.UNAUTHENTICATED);

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);

        assertThatThrownBy(() -> reservationBusiness.createReservation(CLIENT_USER_1, null, MADRID_ORG))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(null, tStart, tEnd, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 1, null),
            null
        ))
            .isInstanceOf(ReservationsBusinessException.class);

        // Intento reserva asistida desde AMB_01 -> NO_PERMISSION
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 1, CLIENT_USER_2.userId()),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);

        // requestedUnits < 1 -> VALIDATION_FAILED; requestedUnits > capacity (cap=1) -> BOOKING_CAPACITY_EXCEEDED
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 0, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 2, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        // Recurso DISABLED -> CATALOG_RESOURCE_NOT_BOOKABLE (500301)
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(DISABLED_RESOURCE_ID, tStart, tEnd, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE);

        // Fuera de horario semanal (domingo 2026-11-29 o parcialmente fuera 13:30..14:30Z) -> AVAILABILITY_OUTSIDE_HOURS
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-29T09:00:00Z"),
                Instant.parse("2026-11-29T10:00:00Z"),
                1,
                null
            ),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_OUTSIDE_HOURS);

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T13:30:00Z"),
                Instant.parse("2026-11-30T14:30:00Z"),
                1,
                null
            ),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_OUTSIDE_HOURS);

        // Recurso bloqueado -> AVAILABILITY_RESOURCE_BLOCKED (500403)
        rulesBusiness.registerBlock(
            RESOURCE_ID,
            BlockOrigin.MANUAL,
            tStart,
            tEnd,
            false,
            null,
            "Cerrado por reparacion",
            CONSOLE_MANAGER.userId()
        );
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, tStart, tEnd, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_RESOURCE_BLOCKED);

        // Validaciones paginacion y getOwnReservation null id
        assertThatThrownBy(() -> reservationBusiness.listOwnReservations(CLIENT_USER_1, 0, 10))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.listOwnReservations(CLIENT_USER_1, 1, 0))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.listOwnReservations(CLIENT_USER_1, 1, 101))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.getOwnReservation(CLIENT_USER_1, null))
            .isInstanceOf(ReservationsBusinessException.class);

        // TT-014: orden canonico de claves y traduccion SQLState 23P01 vs propagacion de otros errores SQL
        UUID u1 = UUID.fromString("01936b00-0000-7000-8000-000000000001");
        UUID u2 = UUID.fromString("01936b00-0000-7000-8000-000000000002");
        assertThat(ReservationRepository.canonicalLockOrder(null)).isEmpty();
        assertThat(ReservationRepository.canonicalLockOrder(List.of())).isEmpty();
        assertThat(ReservationRepository.canonicalLockOrder(Arrays.asList(u2, u1, u2, null)))
            .containsExactly(u1, u2);

        reservationRepository.forcedSqlStateOnCanonicalInsert = "23P01";
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T12:00:00Z"),
                Instant.parse("2026-11-30T13:00:00Z"),
                1,
                null
            ),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        reservationRepository.forcedSqlStateOnCanonicalInsert = "22001";
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                RESOURCE_ID,
                Instant.parse("2026-11-30T12:00:00Z"),
                Instant.parse("2026-11-30T13:00:00Z"),
                1,
                null
            ),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsRepositoryException.class);
        reservationRepository.forcedSqlStateOnCanonicalInsert = null;

        // Garantizar 0 metodos DELETE en ReservationRepository
        List<String> deleteMethods = Arrays.stream(ReservationRepository.class.getDeclaredMethods())
            .map(Method::getName)
            .filter(name -> name.toLowerCase().startsWith("delete"))
            .toList();
        assertThat(deleteMethods).isEmpty();
    }

    @Test
    @DisplayName("TT-018 & TT-019 [PRU-01 / AC-010]: Modificacion integral excluyendo propia reserva y cancelacion HOLDER/MANAGEMENT")
    void shouldModifyExcludingOwnLinesRollbackOnConflictAndCancelSafely() {
        Instant t09Z = Instant.parse("2026-11-30T09:00:00Z");
        Instant t10Z = Instant.parse("2026-11-30T10:00:00Z");
        Instant t11Z = Instant.parse("2026-11-30T11:00:00Z");
        Instant t12Z = Instant.parse("2026-11-30T12:00:00Z");
        Instant t13Z = Instant.parse("2026-11-30T13:00:00Z");

        Reservation own = reservationBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(RESOURCE_ID, t09Z, t11Z, 1, null), MADRID_ORG
        );
        Reservation other = reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(RESOURCE_ID, t12Z, t13Z, 1, null), MADRID_ORG
        );

        // 1. Modificar franja solapando consigo misma [09:00, 11:00) -> [09:30, 11:30) tiene exito (version=2)
        Instant t0930Z = Instant.parse("2026-11-30T09:30:00Z");
        Instant t1130Z = Instant.parse("2026-11-30T11:30:00Z");
        Reservation modified = reservationBusiness.modifyReservation(
            CLIENT_USER_1,
            own.id(),
            new ModifyReservationCommand(RESOURCE_ID, t0930Z, t1130Z, 1),
            MADRID_ORG
        );
        assertThat(modified.version()).isEqualTo(2);
        assertThat(modified.lines().getFirst().startAt()).isEqualTo(t0930Z);
        assertThat(modified.lines().getFirst().endAt()).isEqualTo(t1130Z);

        // 2. AC-010: Fallo por conflicto contra reserva de tercero [12:00, 13:00) deja intacta version=2 y [09:30, 11:30)
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1,
            own.id(),
            new ModifyReservationCommand(RESOURCE_ID, t12Z, t13Z, 1),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        Reservation intact = reservationBusiness.getOwnReservation(CLIENT_USER_1, own.id());
        assertThat(intact.version()).isEqualTo(2);
        assertThat(intact.lines().getFirst().startAt()).isEqualTo(t0930Z);

        // 3. Validaciones de entrada y SQLState 23P01 / optimista / repositorio en modifyReservation
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, null, new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), null, MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(null, t09Z, t10Z, 1), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), null
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 2), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, UUID.randomUUID(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_2, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, null), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);

        reservationRepository.forcedSqlStateOnCanonicalInsert = "23P01";
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);
        reservationRepository.forcedSqlStateOnCanonicalInsert = "22001";
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        )).isInstanceOf(ReservationsRepositoryException.class);
        reservationRepository.forcedSqlStateOnCanonicalInsert = null;
        reservationRepository.forceVersionMismatchOnNextUpdate = true;
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // 4. TT-019: Cancelacion por HOLDER y MANAGEMENT, liberacion inmediata y validaciones de estado/ambito
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(null, own.id()))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(CLIENT_USER_1, null))
            .isInstanceOf(ReservationsBusinessException.class);
        ActorContext nonAdminConsole = new ActorContext(
            UUID.randomUUID(), ORG_ID, ActorType.USER, "US", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(nonAdminConsole, own.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(CLIENT_USER_2, own.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(CLIENT_USER_1, UUID.randomUUID()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);

        reservationRepository.forceVersionMismatchOnNextUpdate = true;
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(CLIENT_USER_1, own.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        Reservation cancelledByHolder = reservationBusiness.cancelReservation(CLIENT_USER_1, own.id());
        assertThat(cancelledByHolder.status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(cancelledByHolder.lines().getFirst().status()).isEqualTo("RELEASED");

        // Volver a reservar la franja liberada y cancelar ya CANCELLED -> TRANSITION_NOT_ALLOWED
        Reservation rebooked = reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(RESOURCE_ID, t0930Z, t1130Z, 1, null), MADRID_ORG
        );
        assertThat(rebooked.status()).isEqualTo(ReservationStatus.CONFIRMED);

        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_1, own.id(), new ModifyReservationCommand(RESOURCE_ID, t09Z, t10Z, 1), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(CLIENT_USER_1, own.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // Cancelacion administrativa en consola sobre reserva de tercero
        Reservation cancelledByConsole = reservationBusiness.cancelReservation(CONSOLE_MANAGER, other.id());
        assertThat(cancelledByConsole.status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(cancelledByConsole.lines().getFirst().status()).isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("TT-021 [PRU-01 / AC-008..009]: Triple Aserción histórico REQUIRED y auditoría REQUIRES_NEW")
    void shouldEmitTripleAssertionHistoryAndAutonomousAuditLogs() {
        InMemoryHistoryRepository historyRepo = new InMemoryHistoryRepository();
        InMemoryAuditRepository auditRepo = new InMemoryAuditRepository();
        ReservationHistoryBusiness historyBusiness = new ReservationHistoryBusiness(historyRepo, FIXED_CLOCK);
        AuditLogBusiness auditBusiness = new AuditLogBusiness(auditRepo, FIXED_CLOCK);
        ReservationBusiness tracedBusiness = new ReservationBusiness(
            reservationRepository,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalog::get,
            FIXED_CLOCK,
            () -> historyBusiness,
            () -> auditBusiness
        );

        Instant t09 = Instant.parse("2026-11-30T09:00:00Z");
        Instant t10 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t11 = Instant.parse("2026-11-30T11:00:00Z");
        Instant t12 = Instant.parse("2026-11-30T12:00:00Z");

        Reservation created = tracedBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(RESOURCE_ID, t09, t10, 1, null),
            MADRID_ORG,
            "corr-create"
        );
        Reservation modified = tracedBusiness.modifyReservation(
            CLIENT_USER_1,
            created.id(),
            new ModifyReservationCommand(RESOURCE_ID, t11, t12, 1),
            MADRID_ORG,
            "corr-modify"
        );
        Reservation cancelled = tracedBusiness.cancelReservation(CLIENT_USER_1, modified.id(), "corr-cancel");
        assertThat(cancelled.status()).isEqualTo(ReservationStatus.CANCELLED);

        List<StoredReservationHistory> history = historyRepo.findByReservationId(created.id());
        assertThat(history).hasSize(3);
        assertThat(history.get(0).changeType()).isEqualTo(HistoryChangeType.CREATED.name());
        assertThat(history.get(0).correlationId()).isEqualTo("corr-create");
        assertThat(history.get(1).changeType()).isEqualTo(HistoryChangeType.MODIFIED.name());
        assertThat(history.get(1).snapshotBeforeJson()).contains("\"version\":1");
        assertThat(history.get(1).snapshotAfterJson()).contains("\"version\":2");
        assertThat(history.get(2).changeType()).isEqualTo(HistoryChangeType.CANCELLED.name());

        // Fallos de negocio registran REJECTED en auditoría y 0 entradas extra en histórico
        assertThatThrownBy(() -> tracedBusiness.modifyReservation(
            CLIENT_USER_1,
            created.id(),
            new ModifyReservationCommand(RESOURCE_ID, t09, t10, 1),
            MADRID_ORG,
            "corr-reject-mod"
        )).isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> tracedBusiness.cancelReservation(CLIENT_USER_1, created.id(), "corr-reject-can"))
            .isInstanceOf(ReservationsBusinessException.class);
        assertThatThrownBy(() -> tracedBusiness.createReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(RESOURCE_ID, t09, t10, 1, null),
            MADRID_ORG,
            "corr-reject-scope"
        )).isInstanceOf(ReservationsBusinessException.class);
        ActorContext platformAdmin = new ActorContext(
            CONSOLE_MANAGER.userId(), null, ActorType.PLATFORM_ADMIN, "PA", OperationalScope.PLATFORM, null, Set.of()
        );
        assertThatThrownBy(() -> tracedBusiness.createReservation(
            platformAdmin,
            new CreateReservationCommand(RESOURCE_ID, t09, t10, 1, null),
            MADRID_ORG,
            " "
        )).isInstanceOf(ReservationsBusinessException.class);

        assertThat(historyRepo.findByReservationId(created.id())).hasSize(3);
        List<StoredAuditLog> auditEntries = auditRepo.findByFilter(
            new AuditLogQueryFilter(null, null, null, null, null, null), 20, 0
        );
        assertThat(auditEntries).hasSize(6);
        assertThat(auditEntries.stream().filter(a -> AuditOutcome.ACCEPTED.name().equals(a.outcome())).count())
            .isEqualTo(3L);
        assertThat(auditEntries.stream().filter(a -> AuditOutcome.REJECTED.name().equals(a.outcome())).count())
            .isEqualTo(3L);
    }

    @Test
    @DisplayName("TT-025: GET /workspace/agenda devuelve agenda propia ordenada, filtra por rango y bloquea accesos invalidos")
    void shouldReturnProfessionalAgendaAndEnforceWorkspaceSecurity() {
        UUID personPro1 = UUID.fromString("01936b00-0000-7000-8000-000000000051");
        UUID personPro2 = UUID.fromString("01936b00-0000-7000-8000-000000000052");
        catalog.put(personPro1, sampleResource(personPro1, ResourceStatus.AVAILABLE));
        catalog.put(personPro2, sampleResource(personPro2, ResourceStatus.AVAILABLE));

        ReservationBusiness proBusiness = this.reservationBusiness;

        scheduleBusiness.replaceWeeklySchedules(
            personPro1,
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(16, 0), null, null))
        );
        scheduleBusiness.replaceWeeklySchedules(
            personPro2,
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(16, 0), null, null))
        );

        Instant t09 = Instant.parse("2026-11-30T08:00:00Z");
        Instant t10 = Instant.parse("2026-11-30T09:00:00Z");
        Instant t11 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t12 = Instant.parse("2026-11-30T11:00:00Z");

        Reservation rLate = proBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(personPro1, t11, t12, 1, null), MADRID_ORG, "c-late"
        );
        Reservation rCancelled = proBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(personPro1, t09, t10, 1, null), MADRID_ORG, "c-can"
        );
        proBusiness.cancelReservation(CLIENT_USER_1, rCancelled.id(), "c-can-do");
        Reservation rEarly = proBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(personPro1, t10, t11, 1, null), MADRID_ORG, "c-early"
        );
        proBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(personPro2, t10, t11, 1, null), MADRID_ORG, "c-pro2"
        );

        ActorContext pro1Actor = new ActorContext(
            UUID.fromString("01936c00-0010-7000-8000-000000000051"),
            ORG_ID,
            ActorType.USER,
            "EM",
            OperationalScope.AMB_02_PROFESSIONAL,
            personPro1,
            Set.of()
        );
        ActorContext proNoLink = new ActorContext(
            UUID.randomUUID(), ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_02_PROFESSIONAL, null, Set.of()
        );
        ActorContext usBadScope = new ActorContext(
            UUID.randomUUID(), ORG_ID, ActorType.USER, "US", OperationalScope.AMB_02_PROFESSIONAL, personPro1, Set.of()
        );
        ActorContext proMissingRes = new ActorContext(
            UUID.randomUUID(), ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_02_PROFESSIONAL, UUID.randomUUID(), Set.of()
        );

        // Guardias de seguridad
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(null, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.UNAUTHENTICATED);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(CLIENT_USER_1, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(usBadScope, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(proNoLink, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(proMissingRes, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);

        // Rango parcial o invertido
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(pro1Actor, t09, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(pro1Actor, null, t12))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(pro1Actor, t11, t11))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Agenda completa ordenada cronologicamente (solo activas de pro1)
        ProfessionalAgenda fullAgenda = proBusiness.getOwnProfessionalAgenda(pro1Actor, null, null);
        assertThat(fullAgenda.personResourceId()).isEqualTo(personPro1);
        assertThat(fullAgenda.items()).extracting(AgendaSessionItem::reservationId)
            .containsExactly(rEarly.id(), rLate.id());
        assertThat(fullAgenda.items()).extracting(AgendaSessionItem::holderId)
            .containsExactly(CLIENT_USER_2.userId(), CLIENT_USER_1.userId());

        // Filtro por rango [t09, t11) excluye [t11, t12)
        ProfessionalAgenda morningAgenda = proBusiness.getOwnProfessionalAgenda(pro1Actor, t09, t11);
        assertThat(morningAgenda.items()).extracting(AgendaSessionItem::reservationId)
            .containsExactly(rEarly.id());

        // Si el recurso PERSON queda DISABLED (RN-ACC-003), el profesional pierde acceso a su agenda
        catalog.put(personPro1, sampleResource(personPro1, ResourceStatus.DISABLED));
        assertThatThrownBy(() -> proBusiness.getOwnProfessionalAgenda(pro1Actor, null, null))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);

        // Verificacion WorkspaceAgendaService.toInternalProblem
        WorkspaceAgendaService wsService = new WorkspaceAgendaService();
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "bad"), null, null
        ).status()).isEqualTo(400);
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.SCOPE_VIOLATION, "forbidden"), "/api/v1/workspace/agenda", "r-1"
        ).status()).isEqualTo(403);
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "unauth"), null, "r-2"
        ).status()).isEqualTo(401);
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.NOT_FOUND, "missing"), null, "r-3"
        ).status()).isEqualTo(404);
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.TRANSITION_NOT_ALLOWED, "conflict"), null, "r-4"
        ).status()).isEqualTo(409);
        assertThat(wsService.toInternalProblem(
            new ReservationsBusinessException(ErrorCode.INTERNAL_ERROR, "err"), null, "r-5"
        ).status()).isEqualTo(500);
    }

    @Test
    @DisplayName("TT-027 [AC-021] — GM1 en WebCliente (NO_PERMISSION) vs BackOffice (OK) sobre US2 y EM2 vs EM1 en Workspace")
    void shouldEnforceAc021GymDomainGuardInReservationBusiness() {
        Instant monday09 = Instant.parse("2026-11-30T09:00:00Z");
        Instant monday10 = Instant.parse("2026-11-30T10:00:00Z");
        Instant monday11 = Instant.parse("2026-11-30T11:00:00Z");
        scheduleBusiness.replaceWeeklySchedules(
            RESOURCE_ID,
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null))
        );

        Reservation us2Booking = reservationBusiness.createReservation(
            CLIENT_USER_2,
            new CreateReservationCommand(RESOURCE_ID, monday09, monday10, 1, null),
            MADRID_ORG
        );

        UUID gm1UserId = UUID.fromString("01936a00-0099-7000-8000-000000000101");
        UUID em1PersonRes = UUID.fromString("01936a00-0099-7000-8000-000000000201");
        UUID em2PersonRes = UUID.fromString("01936a00-0099-7000-8000-000000000202");

        ActorContext gm1App = new ActorContext(
            gm1UserId, ORG_ID, ActorType.USER, "MG", OperationalScope.AMB_01_CLIENT, em1PersonRes, Set.of()
        );
        ActorContext gm1Console = new ActorContext(
            gm1UserId, ORG_ID, ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, em1PersonRes, Set.of()
        );
        ActorContext em2Workspace = new ActorContext(
            UUID.randomUUID(), ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_02_PROFESSIONAL, em2PersonRes, Set.of()
        );

        // AC-021(a): GM1 en WebCliente no puede modificar ni cancelar reserva de US2 -> NO_PERMISSION (200004)
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            gm1App, us2Booking.id(), new ModifyReservationCommand(RESOURCE_ID, monday10, monday11, 1), MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);

        assertThatThrownBy(() -> reservationBusiness.cancelReservation(gm1App, us2Booking.id()))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);

        // AC-021(a): GM1 en BackOffice (AMB-03) sí modifica y cancela la reserva de US2
        Reservation modifiedByGm1 = reservationBusiness.modifyReservation(
            gm1Console, us2Booking.id(), new ModifyReservationCommand(RESOURCE_ID, monday10, monday11, 1), MADRID_ORG
        );
        assertThat(modifiedByGm1.version()).isEqualTo(2);

        Reservation cancelledByGm1 = reservationBusiness.cancelReservation(gm1Console, us2Booking.id());
        assertThat(cancelledByGm1.status()).isEqualTo(ReservationStatus.CANCELLED);

        // AC-021(b): EM2 solo accede a su propio recurso PERSON y recibe NO_PERMISSION sobre EM1
        reservationBusiness.assertWorkspaceSessionAccess(em2Workspace, em2PersonRes);
        assertThatThrownBy(() -> reservationBusiness.assertWorkspaceSessionAccess(em2Workspace, em1PersonRes))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);
    }

    @Test
    @DisplayName("TT-028 [PRU-01 / PRU-05] — Reservas asistidas (AC-006), listado hidratado DTD-005 y matriz PERSON/SPACE")
    void shouldSupportAssistedReservationsHydratedListingAndD12Matrix() {
        UUID spaceTypeId = UUID.fromString("01936b00-0000-7000-8000-000000000101");
        UUID personTypeId = UUID.fromString("01936b00-0000-7000-8000-000000000102");
        UUID spaceResId = UUID.fromString("01936b00-0000-7000-8000-000000000201");
        UUID personResId = UUID.fromString("01936b00-0000-7000-8000-000000000202");

        catalog.put(spaceResId, new CatalogResource(
            spaceResId, spaceTypeId, "SALA-INT", "Sala Interna", null, ResourceStatus.AVAILABLE,
            1, false, false, null, spaceResId, "s_int", (short) 0, null, FIXED_NOW, FIXED_NOW
        ));
        catalog.put(personResId, new CatalogResource(
            personResId, personTypeId, "PRO-FISIO", "Fisio Uno", null, ResourceStatus.AVAILABLE,
            1, false, false, null, personResId, "p_fisio", (short) 0, UUID.randomUUID(), FIXED_NOW, FIXED_NOW
        ));
        scheduleBusiness.replaceWeeklySchedules(
            spaceResId, List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null))
        );
        scheduleBusiness.replaceWeeklySchedules(
            personResId, List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null))
        );

        UUID inactiveUserId = UUID.fromString("01936c00-0009-7000-8000-000000000009");
        InMemoryHistoryRepository historyRepo = new InMemoryHistoryRepository();
        InMemoryAuditRepository auditRepo = new InMemoryAuditRepository();
        ReservationBusiness assistedBusiness = new ReservationBusiness(
            reservationRepository,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            FIXED_CLOCK,
            () -> new ReservationHistoryBusiness(historyRepo, FIXED_CLOCK),
            () -> new AuditLogBusiness(auditRepo, FIXED_CLOCK),
            resId -> personResId.equals(resId)
                ? app.resourcehub.shared.business.structs.ResourceNature.PERSON
                : app.resourcehub.shared.business.structs.ResourceNature.SPACE,
            userId -> !inactiveUserId.equals(userId),
            ids -> {
                Map<UUID, app.resourcehub.reservations.business.structs.ReservationActorSummary> out =
                    new java.util.HashMap<>();
                for (UUID id : ids) {
                    out.put(id, new app.resourcehub.reservations.business.structs.ReservationActorSummary(
                        id, "Nombre " + id.toString().substring(0, 4), false
                    ));
                }
                return out;
            }
        );

        Instant s1 = Instant.parse("2026-11-30T09:00:00Z");
        Instant e1 = Instant.parse("2026-11-30T10:00:00Z");
        Instant s2 = Instant.parse("2026-11-30T10:00:00Z");
        Instant e2 = Instant.parse("2026-11-30T11:00:00Z");

        // AC-006 / CU-RES-005: MG en AMB-03 crea reserva asistida sobre PERSON para CLIENT_USER_2
        Reservation assisted = assistedBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(personResId, s1, e1, 1, CLIENT_USER_2.userId()),
            MADRID_ORG,
            "corr-assisted-1"
        );
        assertThat(assisted.requesterId()).isEqualTo(CONSOLE_MANAGER.userId());
        assertThat(assisted.holderId()).isEqualTo(CLIENT_USER_2.userId());
        assertThat(assisted.originScope()).isEqualTo(OperationalScope.AMB_03_MANAGEMENT);

        // CU-RES-007 / AC-008: EM en AMB-01 puede reservar SPACE; US en AMB-01 recibe NO_PERMISSION por defecto
        ActorContext emClient = new ActorContext(
            UUID.fromString("01936c00-0004-7000-8000-000000000004"),
            ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        Reservation emSpace = assistedBusiness.createReservation(
            emClient,
            new CreateReservationCommand(spaceResId, s1, e1, 1, null),
            MADRID_ORG,
            "corr-em-space"
        );
        assertThat(emSpace.holderId()).isEqualTo(emClient.userId());

        assertThatThrownBy(() -> assistedBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(spaceResId, s2, e2, 1, null),
            MADRID_ORG,
            "corr-us-space-denied"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);

        // Titular inactivo rechazado (RN-ACC-002)
        assertThatThrownBy(() -> assistedBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s2, e2, 1, inactiveUserId),
            MADRID_ORG,
            "corr-inactive-holder"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // DTD-005 Listado hidratado de consola con requesterSummary y holderSummary sin PII en tablas
        var page = assistedBusiness.listConsoleReservations(CONSOLE_MANAGER, CLIENT_USER_2.userId(), 1, 10);
        assertThat(page.totalItems()).isEqualTo(1L);
        assertThat(page.items().getFirst().requesterSummary().userId()).isEqualTo(CONSOLE_MANAGER.userId());
        assertThat(page.items().getFirst().holderSummary().userId()).isEqualTo(CLIENT_USER_2.userId());
    }

    @Test
    @DisplayName("TT-028 [PRU-01] — Validaciones de reserva asistida, paginacion de consola, fallback de resumen y D-12 en modify")
    void shouldCoverAssistedReservationValidationPaginationAndFallbacks() {
        UUID spaceResId = UUID.fromString("01936a00-0000-7000-8000-000000000093");
        catalog.put(spaceResId, sampleResource(spaceResId, ResourceStatus.AVAILABLE));
        scheduleBusiness.replaceWeeklySchedules(
            spaceResId, List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null))
        );
        InMemoryReservationRepository customRepo = new InMemoryReservationRepository();
        InMemoryHistoryRepository customHistory = new InMemoryHistoryRepository();
        InMemoryAuditRepository customAudit = new InMemoryAuditRepository();

        ReservationBusiness consoleBusiness = new ReservationBusiness(
            customRepo,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            FIXED_CLOCK,
            () -> new ReservationHistoryBusiness(customHistory, FIXED_CLOCK),
            () -> new AuditLogBusiness(customAudit, FIXED_CLOCK),
            id -> app.resourcehub.shared.business.structs.ResourceNature.SPACE,
            null,
            ids -> null
        );

        Instant s1 = Instant.parse("2026-11-30T09:00:00Z");
        Instant e1 = Instant.parse("2026-11-30T10:00:00Z");
        Instant s2 = Instant.parse("2026-11-30T11:00:00Z");
        Instant e2 = Instant.parse("2026-11-30T12:00:00Z");

        // CorrelationId null + requestedUnits null (default 1) + actorSummaryResolver null -> fallback
        Reservation assisted = consoleBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s1, e1, null, CLIENT_USER_2.userId()),
            MADRID_ORG,
            null
        );
        assertThat(assisted.holderId()).isEqualTo(CLIENT_USER_2.userId());

        // Validaciones de comando nulo, sin requestedHolderId, sin orgContext y requestedUnits != 1
        assertThatThrownBy(() -> consoleBusiness.createAssistedReservation(CONSOLE_MANAGER, null, MADRID_ORG, "c-null"))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s2, e2, 1, null),
            MADRID_ORG,
            "c-no-holder"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s2, e2, 1, CLIENT_USER_2.userId()),
            null,
            "c-no-org"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s2, e2, 0, CLIENT_USER_2.userId()),
            MADRID_ORG,
            "c-zero-units"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(spaceResId, s2, e2, 2, CLIENT_USER_2.userId()),
            MADRID_ORG,
            "c-bad-units"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        // Permisos y paginacion de listConsoleReservations
        assertThatThrownBy(() -> consoleBusiness.listConsoleReservations(CLIENT_USER_1, null, 1, 10))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);

        assertThatThrownBy(() -> consoleBusiness.listConsoleReservations(CONSOLE_MANAGER, null, 0, 10))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.listConsoleReservations(CONSOLE_MANAGER, null, 1, 0))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> consoleBusiness.listConsoleReservations(CONSOLE_MANAGER, null, 1, 101))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        var emptyPage = consoleBusiness.listConsoleReservations(CONSOLE_MANAGER, UUID.randomUUID(), 1, 10);
        assertThat(emptyPage.totalItems()).isZero();
        assertThat(emptyPage.totalPages()).isZero();
        assertThat(emptyPage.items()).isEmpty();

        var fallbackPage = consoleBusiness.listConsoleReservations(CONSOLE_MANAGER, null, 1, 10);
        assertThat(fallbackPage.totalItems()).isEqualTo(1L);
        assertThat(fallbackPage.items().getFirst().requesterSummary().displayName())
            .isEqualTo("Usuario no disponible");
        assertThat(fallbackPage.items().getFirst().holderSummary().displayName())
            .isEqualTo("Usuario no disponible");

        // Modificacion bloqueada por matriz D-12 cuando un US intenta mover su reserva a SPACE con lookup activo
        assertThatThrownBy(() -> consoleBusiness.modifyReservation(
            CLIENT_USER_2,
            assisted.id(),
            new ModifyReservationCommand(spaceResId, s2, e2, 1),
            MADRID_ORG,
            "c-mod-space-denied"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);
    }

    @Test
    @DisplayName("TT-029 [PRU-01 / PRU-05] — Cancelacion en cascada por profesional y rechazo en recurso ajeno")
    void shouldCancelProfessionalSessionAtomicallyAndRejectOtherProfessionals() {
        UUID personP1 = UUID.fromString("01936a00-0000-7000-8000-000000000701");
        UUID personP2 = UUID.fromString("01936a00-0000-7000-8000-000000000702");
        UUID spaceS1 = UUID.fromString("01936a00-0000-7000-8000-000000000703");
        catalog.put(personP1, sampleResource(personP1, ResourceStatus.AVAILABLE));
        catalog.put(personP2, sampleResource(personP2, ResourceStatus.AVAILABLE));
        catalog.put(spaceS1, sampleResource(spaceS1, ResourceStatus.AVAILABLE));
        List<WeeklyScheduleEntry> monday = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)
        );
        scheduleBusiness.replaceWeeklySchedules(personP1, monday);
        scheduleBusiness.replaceWeeklySchedules(personP2, monday);
        scheduleBusiness.replaceWeeklySchedules(spaceS1, monday);

        Instant s1 = Instant.parse("2026-11-30T18:00:00Z");
        Instant m1 = Instant.parse("2026-11-30T18:30:00Z");
        Instant e1 = Instant.parse("2026-11-30T19:00:00Z");
        List<app.resourcehub.reservations.business.structs.SessionCancelledNotification> emitted = new ArrayList<>();
        InMemoryHistoryRepository histRepo = new InMemoryHistoryRepository();
        InMemoryAuditRepository audRepo = new InMemoryAuditRepository();
        ReservationBusiness trackedBusiness = new ReservationBusiness(
            reservationRepository,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            FIXED_CLOCK,
            () -> new ReservationHistoryBusiness(histRepo, FIXED_CLOCK),
            () -> new AuditLogBusiness(audRepo, FIXED_CLOCK),
            null,
            null,
            null,
            emitted::add
        );

        // Reserva compuesta P1 + SPACE S1 para CLIENT_USER_1 [18:00,18:30) y cita P1 para CLIENT_USER_2 [18:30,19:00)
        Reservation r1 = trackedBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(
                List.of(
                    new app.resourcehub.reservations.business.structs.ReservationLineRequest(personP1, s1, m1, 1),
                    new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceS1, s1, e1, 1)
                ),
                CLIENT_USER_1.userId()
            ),
            MADRID_ORG,
            "c-ses-1"
        );
        Reservation r2 = trackedBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(personP1, m1, e1, 1, null), MADRID_ORG, "c-ses-2"
        );
        assertThat(r1.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(r2.status()).isEqualTo(ReservationStatus.CONFIRMED);

        ActorContext pro1 = new ActorContext(
            UUID.fromString("01936c00-0071-7000-8000-000000000071"),
            ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_02_PROFESSIONAL, personP1, Set.of()
        );
        ActorContext pro2 = new ActorContext(
            UUID.fromString("01936c00-0072-7000-8000-000000000072"),
            ORG_ID, ActorType.USER, "EM", OperationalScope.AMB_02_PROFESSIONAL, personP2, Set.of()
        );

        // AC-021: pro2 no puede cancelar sesion de personP1 -> NO_PERMISSION + auditoria REJECTED
        assertThatThrownBy(() -> trackedBusiness.cancelProfessionalSession(
            pro2,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personP1, s1, e1, "No autorizado"
            ),
            "corr-pro2-denied"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NO_PERMISSION);

        // Validaciones de comando nulo / fechas nulas / intervalo invertido
        assertThatThrownBy(() -> trackedBusiness.cancelProfessionalSession(
            pro1,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personP1, e1, s1, null
            ),
            null
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> trackedBusiness.cancelProfessionalSession(pro1, null, "c-null"))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Cascada atomica AC-022: ambas reservas (incluida S1 compuesta) canceladas y 2 notificaciones emitidas
        var result = trackedBusiness.cancelProfessionalSession(
            pro1,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personP1, s1, e1, "Baja medica profesional"
            ),
            "corr-pro-cancel"
        );
        assertThat(result.cancelledReservationsCount()).isEqualTo(2);
        assertThat(result.cancelledReservationIds()).containsExactlyInAnyOrder(r1.id(), r2.id());
        assertThat(result.affectedHolderUserIds()).containsExactlyInAnyOrder(
            CLIENT_USER_1.userId(), CLIENT_USER_2.userId()
        );
        assertThat(result.notificationsEmitted()).isEqualTo(2);
        assertThat(emitted).hasSize(2);
        assertThat(reservationRepository.findById(r1.id()).orElseThrow().lines())
            .allMatch(l -> "RELEASED".equals(l.status()));

        // Cancelacion idempotente de sesion vacia (sin apuntados)
        var emptyResult = trackedBusiness.cancelProfessionalSession(
            pro1,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personP1, s1, e1, null
            ),
            "corr-pro-cancel-empty"
        );
        assertThat(emptyResult.cancelledReservationsCount()).isZero();
        assertThat(emptyResult.notificationsEmitted()).isZero();

        // Recurso PERSON deshabilitado rechazado con SCOPE_VIOLATION
        catalog.put(personP1, sampleResource(personP1, ResourceStatus.DISABLED));
        assertThatThrownBy(() -> trackedBusiness.cancelProfessionalSession(
            pro1,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personP1, s1, e1, null
            ),
            "corr-pro-disabled"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("TT-030 [PRU-01 / PRU-05] — Reserva compuesta Todo o Nada 1..n lineas y error lines[i]")
    void shouldCreateAndModifyAtomicCompositeReservationsAndReportLineErrors() {
        UUID spaceId = UUID.fromString("01936a00-0000-7000-8000-000000000801");
        UUID equipId = UUID.fromString("01936a00-0000-7000-8000-000000000802");
        UUID personId = UUID.fromString("01936a00-0000-7000-8000-000000000803");
        catalog.put(spaceId, sampleResource(spaceId, ResourceStatus.AVAILABLE));
        catalog.put(equipId, sampleResource(equipId, ResourceStatus.AVAILABLE));
        catalog.put(personId, sampleResource(personId, ResourceStatus.AVAILABLE));
        List<WeeklyScheduleEntry> monday = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)
        );
        scheduleBusiness.replaceWeeklySchedules(spaceId, monday);
        scheduleBusiness.replaceWeeklySchedules(equipId, monday);
        scheduleBusiness.replaceWeeklySchedules(personId, monday);

        Instant s1 = Instant.parse("2026-11-30T09:00:00Z");
        Instant e1 = Instant.parse("2026-11-30T10:00:00Z");
        Instant s2 = Instant.parse("2026-11-30T11:00:00Z");
        Instant e2 = Instant.parse("2026-11-30T12:00:00Z");
        var lineSpace = new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceId, s1, e1, 1);
        var lineEquip = new app.resourcehub.reservations.business.structs.ReservationLineRequest(equipId, s1, e1, 1);
        var linePerson = new app.resourcehub.reservations.business.structs.ReservationLineRequest(personId, s1, e1, 1);

        Reservation composite = reservationBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(List.of(lineSpace, lineEquip, linePerson), CLIENT_USER_2.userId()),
            MADRID_ORG,
            "corr-comp-1"
        );
        assertThat(composite.lines()).hasSize(3);
        assertThat(composite.lines().get(0).lineNumber()).isEqualTo((short) 1);
        assertThat(composite.lines().get(2).lineNumber()).isEqualTo((short) 3);

        // Fallos multiples por linea: lines[0] nula, lines[1] units=2, lines[2] autocolision con lines[3] y ocupada
        Instant s3 = Instant.parse("2026-11-30T14:00:00Z");
        Instant e3 = Instant.parse("2026-11-30T15:00:00Z");
        ReservationsBusinessException multiLineEx = org.assertj.core.api.Assertions.catchThrowableOfType(
            ReservationsBusinessException.class,
            () -> reservationBusiness.createAssistedReservation(
                CONSOLE_MANAGER,
                new CreateReservationCommand(
                    List.of(
                        new app.resourcehub.reservations.business.structs.ReservationLineRequest(null, s3, e3, 1),
                        new app.resourcehub.reservations.business.structs.ReservationLineRequest(equipId, s3, e3, 2),
                        new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceId, s3, e3, null),
                        new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceId, s3, e3, 1),
                        new app.resourcehub.reservations.business.structs.ReservationLineRequest(personId, s1, e1, 1)
                    ),
                    CLIENT_USER_2.userId()
                ),
                MADRID_ORG,
                "corr-comp-multi-fail"
            )
        );
        assertThat(multiLineEx).isNotNull();
        assertThat(multiLineEx.getLineErrors()).extracting(err -> err.lineIndex()).containsExactly(0, 1, 3, 4);
        assertThat(reservationRepository.findAllAggregatesByOptionalHolderId(null, 50, 0)).hasSize(1);

        // Modificacion compuesta 3 -> 2 -> 3 lineas + reporte de conflicto 23P01 forzado por repo
        Reservation modified = reservationBusiness.modifyReservation(
            CLIENT_USER_2,
            composite.id(),
            new ModifyReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceId, s2, e2, 1),
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(equipId, s2, e2, 1)
            )),
            MADRID_ORG,
            "corr-comp-mod"
        );
        assertThat(modified.lines()).hasSize(2);

        // Intervalos adyacentes en el mismo recurso permitidos y error de conflicto concurrente en insert/modify
        Reservation disjointSameResource = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(
                List.of(
                    new app.resourcehub.reservations.business.structs.ReservationLineRequest(
                        spaceId, e3.plusSeconds(3600), e3.plusSeconds(7200), 1
                    ),
                    new app.resourcehub.reservations.business.structs.ReservationLineRequest(
                        spaceId, e3, e3.plusSeconds(3600), 1
                    )
                ),
                null
            ),
            MADRID_ORG,
            "corr-comp-disjoint"
        );
        assertThat(disjointSameResource.lines()).hasSize(2);

        // Cobertura de guardas nulas/vacias y conflictos 23P01 forzados en create y modify
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(List.of(), null),
            MADRID_ORG,
            "corr-empty-create"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> reservationBusiness.createAssistedReservation(
            CONSOLE_MANAGER,
            new CreateReservationCommand(List.of(), CLIENT_USER_2.userId()),
            MADRID_ORG,
            "corr-empty-assisted"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            null,
            composite.id(),
            new ModifyReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(spaceId, s2, e2, 1)
            )),
            MADRID_ORG,
            null
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.UNAUTHENTICATED);

        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_2,
            composite.id(),
            new ModifyReservationCommand(List.of()),
            MADRID_ORG,
            "corr-empty-modify"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        Instant s4 = Instant.parse("2026-11-30T17:00:00Z");
        Instant e4 = Instant.parse("2026-11-30T18:00:00Z");
        reservationRepository.forcedSqlStateOnCanonicalInsert = "23P01";
        try {
            assertThatThrownBy(() -> reservationBusiness.createReservation(
                CLIENT_USER_1,
                new CreateReservationCommand(
                    List.of(new app.resourcehub.reservations.business.structs.ReservationLineRequest(
                        equipId, s4, e4, 1
                    )),
                    null
                ),
                MADRID_ORG,
                "corr-23p01-create"
            )).isInstanceOf(ReservationsBusinessException.class)
                .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.BOOKING_CONFLICT);

            assertThatThrownBy(() -> reservationBusiness.modifyReservation(
                CLIENT_USER_2,
                composite.id(),
                new ModifyReservationCommand(List.of(
                    new app.resourcehub.reservations.business.structs.ReservationLineRequest(equipId, s4, e4, 1)
                )),
                MADRID_ORG,
                "corr-23p01-modify"
            )).isInstanceOf(ReservationsBusinessException.class)
                .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.BOOKING_CONFLICT);
        } finally {
            reservationRepository.forcedSqlStateOnCanonicalInsert = null;
        }

        // Guardas de entrada en cancelProfessionalSession + cancelReservation con rol no autorizado
        ActorContext proUser = new ActorContext(
            UUID.fromString("01936c00-0005-7000-8000-000000000005"),
            ORG_ID,
            ActorType.USER,
            "PF",
            OperationalScope.AMB_02_PROFESSIONAL,
            personId,
            Set.of()
        );
        assertThatThrownBy(() -> reservationBusiness.cancelProfessionalSession(
            null,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(personId, s3, e3, null),
            null
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.UNAUTHENTICATED);

        assertThatThrownBy(() -> reservationBusiness.cancelProfessionalSession(proUser, null, "corr-null-cmd"))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> reservationBusiness.cancelProfessionalSession(
            proUser,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personId, null, e3, null
            ),
            "corr-null-start"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThatThrownBy(() -> reservationBusiness.cancelProfessionalSession(
            proUser,
            new app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand(
                personId, s3, null, null
            ),
            "corr-null-end"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        ActorContext wrongMgmtRole = new ActorContext(
            CONSOLE_MANAGER.userId(),
            ORG_ID,
            ActorType.USER,
            "US",
            OperationalScope.AMB_03_MANAGEMENT,
            null,
            Set.of()
        );
        assertThatThrownBy(() -> reservationBusiness.cancelReservation(
            wrongMgmtRole, composite.id(), "corr-bad-mgmt-cancel"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("TT-045 [PRU-01 / RN-CAT-003]: capacidad multiple, ocupacion acumulada y ventanas restantes")
    void tt045MultipleCapacityAndRemainingWindows() {
        UUID coworkingId = UUID.fromString("01936b00-0000-7000-8000-000000000099");
        catalog.put(coworkingId, sampleResource(coworkingId, ResourceStatus.AVAILABLE, 10));

        // Horario semanal lunes 2026-11-30 09:00..15:00 CET
        scheduleBusiness.replaceWeeklySchedules(
            coworkingId,
            List.of(new WeeklyScheduleEntry(
                1,
                LocalTime.of(9, 0),
                LocalTime.of(15, 0),
                null,
                null
            ))
        );

        Instant s10 = Instant.parse("2026-11-30T09:00:00Z"); // 10:00 CET
        Instant e12 = Instant.parse("2026-11-30T11:00:00Z"); // 12:00 CET
        Instant s1030 = Instant.parse("2026-11-30T09:30:00Z"); // 10:30 CET
        Instant e1130 = Instant.parse("2026-11-30T10:30:00Z"); // 11:30 CET
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z"); // 13:00 CET
        Instant dayStart = Instant.parse("2026-11-30T08:00:00Z"); // 09:00 CET
        Instant dayEnd = Instant.parse("2026-11-30T14:00:00Z"); // 15:00 CET

        // Reserva 1: 6 plazas [10:00, 12:00) -> CONFIRMED, is_exclusive=false
        Reservation first = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(coworkingId, s10, e12, 6, null),
            MADRID_ORG
        );
        assertThat(first.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(first.lines()).hasSize(1);
        assertThat(first.lines().get(0).requestedUnits()).isEqualTo(6);
        assertThat(first.lines().get(0).exclusive()).isFalse();

        // Disponibilidad efectiva mantiene ventana abierta con remainingCapacity = 4 en [10:00, 12:00)
        assertThat(availabilityBusiness.calculateRemainingCapacity(
            coworkingId, new TimeInterval(s10, e12), MADRID_ORG
        )).isEqualTo(4);
        EffectiveAvailability availAfterFirst = availabilityBusiness.calculate(
            coworkingId, new TimeInterval(dayStart, dayEnd), MADRID_ORG
        );
        assertThat(availAfterFirst.capacity()).isEqualTo(10);
        assertThat(availAfterFirst.availableWindows())
            .containsExactly(new TimeInterval(dayStart, dayEnd));
        assertThat(availAfterFirst.availableCapacityWindows()).containsExactly(
            new EffectiveAvailability.CapacityWindow(dayStart, s10, 10),
            new EffectiveAvailability.CapacityWindow(s10, e12, 4),
            new EffectiveAvailability.CapacityWindow(e12, dayEnd, 10)
        );

        // Reserva 2: 4 plazas [10:30, 11:30) -> CONFIRMED (pico = 6 + 4 = 10)
        Reservation second = reservationBusiness.createReservation(
            CLIENT_USER_2,
            new CreateReservationCommand(coworkingId, s1030, e1130, 4, null),
            MADRID_ORG
        );
        assertThat(second.lines().get(0).requestedUnits()).isEqualTo(4);
        assertThat(availabilityBusiness.calculateRemainingCapacity(
            coworkingId, new TimeInterval(s1030, e1130), MADRID_ORG
        )).isZero();
        assertThat(availabilityBusiness.calculateRemainingCapacity(
            coworkingId, new TimeInterval(s10, e12), MADRID_ORG
        )).isZero();
        assertThat(availabilityBusiness.calculateRemainingCapacity(
            coworkingId, new TimeInterval(s10, s1030), MADRID_ORG
        )).isEqualTo(4);

        // Tramo saturado [10:30, 11:30) desaparece de availableWindows y de availableCapacityWindows
        EffectiveAvailability availAfterSecond = availabilityBusiness.calculate(
            coworkingId, new TimeInterval(dayStart, dayEnd), MADRID_ORG
        );
        assertThat(availAfterSecond.availableWindows()).containsExactly(
            new TimeInterval(dayStart, s1030),
            new TimeInterval(e1130, dayEnd)
        );
        assertThat(availAfterSecond.availableCapacityWindows()).containsExactly(
            new EffectiveAvailability.CapacityWindow(dayStart, s10, 10),
            new EffectiveAvailability.CapacityWindow(s10, s1030, 4),
            new EffectiveAvailability.CapacityWindow(e1130, e12, 4),
            new EffectiveAvailability.CapacityWindow(e12, dayEnd, 10)
        );

        // Reserva 3: +1 plaza en [10:30, 11:30) -> BOOKING_CAPACITY_EXCEEDED (400502)
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(coworkingId, s1030, e1130, 1, null),
            MADRID_ORG
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        // Reserva adyacente [12:00, 13:00) por 10 plazas -> CONFIRMED (semiabierto [s, e))
        Reservation adjacent = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(coworkingId, e12, e13, 10, null),
            MADRID_ORG
        );
        assertThat(adjacent.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Modificar Reserva 2 de 4 a 5 plazas -> excede capacidad (6 + 5 = 11 > 10) -> BOOKING_CAPACITY_EXCEEDED
        assertThatThrownBy(() -> reservationBusiness.modifyReservation(
            CLIENT_USER_2,
            second.id(),
            new ModifyReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(coworkingId, s1030, e1130, 5)
            )),
            MADRID_ORG,
            "corr-mod-exceed"
        ))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        // Modificar Reserva 2 de 4 a 3 plazas -> CONFIRMED, libera 1 plaza en [10:30, 11:30)
        Reservation reduced = reservationBusiness.modifyReservation(
            CLIENT_USER_2,
            second.id(),
            new ModifyReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(coworkingId, s1030, e1130, 3)
            )),
            MADRID_ORG,
            "corr-mod-reduce"
        );
        assertThat(reduced.lines().get(0).requestedUnits()).isEqualTo(3);
        assertThat(availabilityBusiness.calculateRemainingCapacity(
            coworkingId, new TimeInterval(s1030, e1130), MADRID_ORG
        )).isEqualTo(1);
        assertThat(reservationRepository.findMaxCommittedFutureUnits(coworkingId, dayStart)).isEqualTo(10);
        assertThat(reservationRepository.findMaxCommittedFutureUnits(coworkingId, e13)).isZero();
    }

    @Test
    @DisplayName("TT-047 [PRU-01 / RN-CAT-004 / AC-013]: contencion bidireccional padre-hijo y libertad entre hermanos")
    void tt047BidirectionalHierarchyContentionAndSiblingIndependence() {
        UUID pabellonId = UUID.fromString("01936b00-0000-7000-8000-000000000801");
        UUID alaNorteId = UUID.fromString("01936b00-0000-7000-8000-000000000802");
        UUID pistaAId = UUID.fromString("01936b00-0000-7000-8000-000000000803");
        UUID pistaBId = UUID.fromString("01936b00-0000-7000-8000-000000000804");

        catalog.put(pabellonId, sampleResource(pabellonId, ResourceStatus.AVAILABLE, 1, null, pabellonId, "r_pab", (short) 1));
        catalog.put(alaNorteId, sampleResource(alaNorteId, ResourceStatus.AVAILABLE, 1, pabellonId, pabellonId, "r_pab.r_ala", (short) 2));
        catalog.put(pistaAId, sampleResource(pistaAId, ResourceStatus.AVAILABLE, 1, alaNorteId, pabellonId, "r_pab.r_ala.r_a", (short) 3));
        catalog.put(pistaBId, sampleResource(pistaBId, ResourceStatus.AVAILABLE, 1, alaNorteId, pabellonId, "r_pab.r_ala.r_b", (short) 3));

        WeeklyScheduleEntry monday = new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(15, 0), null, null);
        for (UUID id : List.of(pabellonId, alaNorteId, pistaAId, pistaBId)) {
            scheduleBusiness.replaceWeeklySchedules(id, List.of(monday));
        }

        Function<UUID, app.resourcehub.resources.business.structs.ResourceHierarchyFamily> hierarchyLookup = id -> {
            CatalogResource pab = catalog.get(pabellonId);
            CatalogResource ala = catalog.get(alaNorteId);
            CatalogResource pa = catalog.get(pistaAId);
            CatalogResource pb = catalog.get(pistaBId);
            if (pabellonId.equals(id)) {
                return new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
                    pab, List.of(), List.of(ala, pa, pb)
                );
            }
            if (alaNorteId.equals(id)) {
                return new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
                    ala, List.of(pab), List.of(pa, pb)
                );
            }
            if (pistaAId.equals(id)) {
                return new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
                    pa, List.of(pab, ala), List.of()
                );
            }
            if (pistaBId.equals(id)) {
                return new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
                    pb, List.of(pab, ala), List.of()
                );
            }
            return new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
                catalogLookup.apply(id), List.of(), List.of()
            );
        };
        rulesBusiness.registerHierarchyFamilyLookup(hierarchyLookup);
        availabilityBusiness.registerHierarchyFamilyLookup(hierarchyLookup);
        reservationBusiness.registerHierarchyFamilyLookup(hierarchyLookup);

        Instant s10 = Instant.parse("2026-11-30T09:00:00Z"); // 10:00 CET
        Instant e11 = Instant.parse("2026-11-30T10:00:00Z"); // 11:00 CET
        Instant s12 = Instant.parse("2026-11-30T11:00:00Z"); // 12:00 CET
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z"); // 13:00 CET
        Instant s13 = Instant.parse("2026-11-30T12:00:00Z");
        Instant e14 = Instant.parse("2026-11-30T13:00:00Z");

        // 1. Reservar hijo Pista-A [10:00, 11:00) -> CONFIRMED
        Reservation resA = reservationBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(pistaAId, s10, e11, 1, null), MADRID_ORG
        );
        assertThat(resA.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(resA.lines().get(0).resourceRootId()).isEqualTo(pabellonId);

        // 2. Hijo ocupado bloquea a ancestros (Pabellon, AlaNorte) pero deja libre a hermano Pista-B (AC-013)
        assertThat(availabilityBusiness.calculateRemainingCapacity(pabellonId, new TimeInterval(s10, e11), MADRID_ORG)).isZero();
        assertThat(availabilityBusiness.calculateRemainingCapacity(alaNorteId, new TimeInterval(s10, e11), MADRID_ORG)).isZero();
        assertThat(availabilityBusiness.calculateRemainingCapacity(pistaBId, new TimeInterval(s10, e11), MADRID_ORG)).isEqualTo(1);

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(pabellonId, s10, e11, 1, null), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(alaNorteId, s10, e11, 1, null), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        Reservation resB = reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(pistaBId, s10, e11, 1, null), MADRID_ORG
        );
        assertThat(resB.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // 3. Reservar padre Pabellon [12:00, 13:00) bloquea a descendientes (AlaNorte, Pista-A, Pista-B)
        Reservation resParent = reservationBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(pabellonId, s12, e13, 1, null), MADRID_ORG
        );
        assertThat(resParent.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(availabilityBusiness.calculateRemainingCapacity(pistaAId, new TimeInterval(s12, e13), MADRID_ORG)).isZero();

        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_2, new CreateReservationCommand(pistaAId, s12, e13, 1, null), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        // 4. Reserva compuesta intentando [Pabellon, Pista-A] solapados -> BOOKING_CONFLICT intra-reserva; [Pista-A, Pista-B] -> OK
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(pabellonId, s13, e14, 1),
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(pistaAId, s13, e14, 1)
            ), null),
            MADRID_ORG,
            "corr-hier-intra"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        Reservation compositeSiblings = reservationBusiness.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(pistaAId, s13, e14, 1),
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(pistaBId, s13, e14, 1)
            ), null),
            MADRID_ORG,
            "corr-hier-siblings"
        );
        assertThat(compositeSiblings.lines()).hasSize(2);

        // 5. Padre DISABLED -> hijo Pista-A devuelve CATALOG_RESOURCE_NOT_BOOKABLE (500301)
        catalog.put(pabellonId, sampleResource(pabellonId, ResourceStatus.DISABLED, 1, null, pabellonId, "r_pab", (short) 1));
        assertThatThrownBy(() -> reservationBusiness.createReservation(
            CLIENT_USER_1, new CreateReservationCommand(pistaAId, s13, e14, 1, null), MADRID_ORG
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE);
    }

    @Test
    @DisplayName("TT-048 & TT-049 [PRU-01/04 / D-44]: previewBlockConflicts, rechazo 400401 y confirmForce atómico")
    void tt048AndTt049ForcedManualBlockOrchestrationAndPreview() {
        UUID pabellonId = UUID.fromString("01960000-0000-7000-8000-000000004801");
        UUID pistaAId = UUID.fromString("01960000-0000-7000-8000-000000004802");
        UUID pistaBId = UUID.fromString("01960000-0000-7000-8000-000000004803");
        UUID proyectorId = UUID.fromString("01960000-0000-7000-8000-000000004804");

        CatalogResource pabellon = sampleResource(pabellonId, ResourceStatus.AVAILABLE, 1, null, pabellonId, "r_pab48", (short) 1);
        CatalogResource pistaA = sampleResource(pistaAId, ResourceStatus.AVAILABLE, 1, pabellonId, pabellonId, "r_pab48.r_pa48", (short) 2);
        CatalogResource pistaB = sampleResource(pistaBId, ResourceStatus.AVAILABLE, 1, pabellonId, pabellonId, "r_pab48.r_pb48", (short) 2);
        CatalogResource proyector = sampleResource(proyectorId, ResourceStatus.AVAILABLE, 1, null, proyectorId, "r_proj48", (short) 1);

        Map<UUID, CatalogResource> localCatalog = new LinkedHashMap<>();
        localCatalog.put(pabellonId, pabellon);
        localCatalog.put(pistaAId, pistaA);
        localCatalog.put(pistaBId, pistaB);
        localCatalog.put(proyectorId, proyector);

        Function<UUID, CatalogResource> localLookup = id -> {
            CatalogResource found = localCatalog.get(id);
            if (found == null) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Resource not found");
            }
            return found;
        };

        Map<UUID, app.resourcehub.resources.business.structs.ResourceHierarchyFamily> families = new LinkedHashMap<>();
        families.put(pabellonId, new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
            pabellon, List.of(), List.of(pistaA, pistaB)
        ));
        families.put(pistaAId, new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
            pistaA, List.of(pabellon), List.of()
        ));
        families.put(pistaBId, new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
            pistaB, List.of(pabellon), List.of()
        ));
        families.put(proyectorId, new app.resourcehub.resources.business.structs.ResourceHierarchyFamily(
            proyector, List.of(), List.of()
        ));

        InMemoryWeeklyScheduleRepository scheduleRepo = new InMemoryWeeklyScheduleRepository();
        InMemoryTemporalBlockRepository blockRepo = new InMemoryTemporalBlockRepository();
        InMemoryReservationRepository repo = new InMemoryReservationRepository();
        InMemoryHistoryRepository historyRepo = new InMemoryHistoryRepository();
        InMemoryAuditRepository auditRepo = new InMemoryAuditRepository();
        ReservationHistoryBusiness historyBiz = new ReservationHistoryBusiness(historyRepo, FIXED_CLOCK);
        AuditLogBusiness auditBiz = new AuditLogBusiness(auditRepo, FIXED_CLOCK);

        ScheduleBusiness schedBiz = new ScheduleBusiness(scheduleRepo, localLookup, FIXED_CLOCK);
        AvailabilityRulesBusiness rulesBiz = new AvailabilityRulesBusiness(blockRepo, schedBiz, localLookup, FIXED_CLOCK);
        rulesBiz.registerHierarchyFamilyLookup(families::get);

        ReservationBusiness resBiz = new ReservationBusiness(
            repo, () -> schedBiz, () -> rulesBiz, localLookup, FIXED_CLOCK, () -> historyBiz, () -> auditBiz
        );
        resBiz.registerHierarchyFamilyLookup(families::get);

        List<app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification> notifications = new ArrayList<>();
        app.resourcehub.reservations.business.logic.instance.ManualBlockOrchestratorBusiness orchestrator =
            new app.resourcehub.reservations.business.logic.instance.ManualBlockOrchestratorBusiness(
                repo, () -> rulesBiz, localLookup, FIXED_CLOCK, () -> historyBiz, () -> auditBiz, notifications::add
            );
        orchestrator.registerHierarchyFamilyLookup(families::get);

        for (UUID id : List.of(pabellonId, pistaAId, pistaBId, proyectorId)) {
            schedBiz.replaceWeeklySchedules(
                id,
                List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null))
            );
        }

        Instant s10 = Instant.parse("2026-11-30T09:00:00Z"); // 10:00 CET
        Instant e11 = Instant.parse("2026-11-30T10:00:00Z"); // 11:00 CET
        Instant s12 = Instant.parse("2026-11-30T11:00:00Z"); // 12:00 CET
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z"); // 13:00 CET

        Reservation compRes = resBiz.createReservation(
            CLIENT_USER_1,
            new CreateReservationCommand(List.of(
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(pistaAId, s10, e11, 1),
                new app.resourcehub.reservations.business.structs.ReservationLineRequest(proyectorId, s12, e13, 1)
            ), null),
            MADRID_ORG,
            "corr-res-comp"
        );
        Reservation siblingRes = resBiz.createReservation(
            CLIENT_USER_2,
            new CreateReservationCommand(pistaBId, s10, e11, 1, null),
            MADRID_ORG,
            "corr-res-sib"
        );

        // ESC-01: preview sobre Pista-A en [10:00, 11:00) -> solo compRes (NO hermano Pista-B)
        var preview = orchestrator.previewBlockConflicts(CONSOLE_MANAGER, pistaAId, s10, e11, "req-prev-1");
        assertThat(preview.resourceId()).isEqualTo(pistaAId);
        assertThat(preview.conflictingCount()).isEqualTo(1);
        assertThat(preview.requiresForceConfirmation()).isTrue();
        assertThat(preview.conflictingReservations())
            .extracting(app.resourcehub.reservations.business.structs.ConflictingReservationItem::reservationId)
            .containsExactly(compRes.id());

        // ESC-02: executeManualBlock con forcedConfirmation=false -> AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT (400401)
        assertThatThrownBy(() -> orchestrator.executeManualBlock(
            CONSOLE_MANAGER,
            pistaAId,
            new app.resourcehub.availability.business.structs.CreateTemporalBlockCommand(
                BlockOrigin.MANUAL,
                s10,
                e11,
                false,
                null,
                "Averia electrica"
            ),
            "req-block-reject"
        )).isInstanceOf(ReservationsBusinessException.class)
            .satisfies(ex -> {
                ReservationsBusinessException rbe = (ReservationsBusinessException) ex;
                assertThat(rbe.getErrorCode()).isEqualTo(ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT);
                assertThat(rbe.getConflictDetails()).hasSize(1);
            });
        assertThat(blockRepo.findActiveOverlapping(pistaAId, s10, e11)).isEmpty();
        assertThat(repo.findById(compRes.id()).orElseThrow().reservation().status()).isEqualTo("CONFIRMED");

        // ESC-03: executeManualBlock con forcedConfirmation=true sobre Pabellon
        // crea bloqueo y cancela compRes (entera) + siblingRes
        var forced = orchestrator.executeManualBlock(
            CONSOLE_MANAGER,
            pabellonId,
            new app.resourcehub.availability.business.structs.CreateTemporalBlockCommand(
                BlockOrigin.MAINTENANCE,
                s10,
                e11,
                true,
                null,
                "Corte general pabellon"
            ),
            "req-block-force"
        );
        assertThat(forced.block().forcedConfirmation()).isTrue();
        assertThat(forced.cancelledReservationsCount()).isEqualTo(2);
        assertThat(forced.cancelledReservationIds()).containsExactlyInAnyOrder(compRes.id(), siblingRes.id());
        assertThat(notifications).hasSize(2);

        var updatedComp = repo.findById(compRes.id()).orElseThrow();
        assertThat(updatedComp.reservation().status()).isEqualTo("CANCELLED");
        assertThat(updatedComp.reservation().cancellationSource()).isEqualTo("FORCED_MANUAL_BLOCK");
        assertThat(updatedComp.reservation().causedByBlockId()).isEqualTo(forced.block().id());
        assertThat(updatedComp.lines()).allMatch(l -> "RELEASED".equals(l.status()));
        assertThat(historyRepo.findByReservationId(compRes.id()))
            .anyMatch(h -> "CANCELLED".equals(h.changeType()) && "CANCELLED".equals(h.newStatus()));
        assertThat(auditRepo.countByFilter(new AuditLogQueryFilter(
            null, null, null, null, null, null
        ))).isGreaterThanOrEqualTo(3L);

        // ESC-02/TT-049: toInternalProblem mapea AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT -> HTTP 409 + conflictingReservations[]
        var consoleSvc = new app.resourcehub.reservations.api.logic.services.ConsoleReservationService();
        var conflictEx = new ReservationsBusinessException(
            ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT,
            "Active reservations conflict",
            List.of(),
            preview.conflictingReservations()
        );
        var problem = consoleSvc.toInternalProblem(conflictEx, "/api/v1/console/resources/" + pistaAId + "/blocks", "req-p");
        assertThat(problem.status()).isEqualTo(409);
        assertThat(problem.lineErrors()).hasSize(1);

        // Guardas de entrada y scopes en previewBlockConflicts / executeManualBlock
        assertThatThrownBy(() -> orchestrator.previewBlockConflicts(CLIENT_USER_1, pistaAId, s10, e11, "req-403"))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThatThrownBy(() -> orchestrator.previewBlockConflicts(CONSOLE_MANAGER, pistaAId, e11, s10, "req-422"))
            .isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_INVALID_INTERVAL);
        assertThatThrownBy(() -> orchestrator.executeManualBlock(
            CONSOLE_MANAGER,
            pistaAId,
            new app.resourcehub.availability.business.structs.CreateTemporalBlockCommand(
                BlockOrigin.CALENDAR, s10, e11, true, "ev-cal", "Bad"
            ),
            "req-cal-bad"
        )).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Bloqueo sin conflictos con confirmForce=false -> OK y sin cancelaciones
        var cleanPreview = orchestrator.previewBlockConflicts(CONSOLE_MANAGER, proyectorId, s10, e11, "req-prev-clean");
        assertThat(cleanPreview.conflictingCount()).isZero();
        assertThat(cleanPreview.requiresForceConfirmation()).isFalse();
        var cleanBlock = orchestrator.executeManualBlock(
            CONSOLE_MANAGER,
            proyectorId,
            new app.resourcehub.availability.business.structs.CreateTemporalBlockCommand(
                BlockOrigin.MANUAL, s10, e11, false, null, "Revision optica"
            ),
            "req-block-clean"
        );
        assertThat(cleanBlock.cancelledReservationsCount()).isZero();
        assertThat(cleanBlock.block().forcedConfirmation()).isFalse();
    }

    private static CatalogResource sampleResource(UUID id, ResourceStatus status) {
        return sampleResource(id, status, 1, null, id, "r_demo", (short) 0);
    }

    private static CatalogResource sampleResource(UUID id, ResourceStatus status, int capacity) {
        return sampleResource(id, status, capacity, null, id, "r_demo", (short) 0);
    }

    private static CatalogResource sampleResource(
        UUID id,
        ResourceStatus status,
        int capacity,
        UUID parentId,
        UUID rootId,
        String hierarchyPath,
        short depth
    ) {
        return new CatalogResource(
            id,
            TYPE_ID,
            "RES-" + id.toString().substring(0, 4),
            "Sala Demo",
            null,
            status,
            capacity,
            false,
            false,
            parentId,
            rootId,
            hierarchyPath,
            depth,
            null,
            FIXED_NOW,
            FIXED_NOW
        );
    }

    private static final class InMemoryWeeklyScheduleRepository extends WeeklyScheduleRepository {

        private final Map<UUID, List<StoredRecurringSchedule>> store = new LinkedHashMap<>();

        @Override
        public List<StoredRecurringSchedule> replaceForResource(UUID resourceId, List<StoredRecurringSchedule> slots) {
            List<StoredRecurringSchedule> copy = List.copyOf(slots);
            store.put(resourceId, copy);
            return copy;
        }

        @Override
        public List<StoredRecurringSchedule> findByResourceId(UUID resourceId) {
            return store.getOrDefault(resourceId, List.of());
        }
    }

    private static final class InMemoryTemporalBlockRepository extends TemporalBlockRepository {

        private final Map<UUID, StoredTemporalBlock> store = new LinkedHashMap<>();

        @Override
        public StoredTemporalBlock insert(StoredTemporalBlock block) {
            store.put(block.id(), block);
            return block;
        }

        @Override
        public List<StoredTemporalBlock> findActiveOverlapping(UUID resourceId, Instant rangeStart, Instant rangeEnd) {
            return store.values().stream()
                .filter(b -> b.active()
                    && b.resourceId().equals(resourceId)
                    && b.startAt().isBefore(rangeEnd)
                    && rangeStart.isBefore(b.endAt()))
                .sorted(Comparator.comparing(StoredTemporalBlock::startAt))
                .toList();
        }
    }

    private static final class InMemoryReservationRepository extends ReservationRepository {

        private final Map<UUID, StoredReservationAggregate> store = new LinkedHashMap<>();
        private String forcedSqlStateOnCanonicalInsert;
        private boolean forceVersionMismatchOnNextUpdate;

        @Override
        public StoredReservationAggregate insertAggregate(
            StoredReservation header,
            List<StoredReservationLine> lines
        ) {
            StoredReservationAggregate agg = new StoredReservationAggregate(header, List.copyOf(lines));
            store.put(header.id(), agg);
            return agg;
        }

        @Override
        public StoredReservationAggregate insertAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> lines
        ) {
            if (forcedSqlStateOnCanonicalInsert != null) {
                throw new ReservationsRepositoryException("Forced failure", null, forcedSqlStateOnCanonicalInsert);
            }
            return insertAggregate(header, lines);
        }

        @Override
        public StoredReservationAggregate insertAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> lines,
            Map<UUID, Integer> capacityByResourceId
        ) {
            return insertAggregateWithCanonicalLocks(canonicalResourceRoots, header, lines);
        }

        @Override
        public StoredReservationAggregate insertAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> lines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
        ) {
            return insertAggregateWithCanonicalLocks(
                canonicalResourceRoots,
                header,
                lines,
                capacityByResourceId,
                hierarchyRelatedIdsByResourceId,
                null
            );
        }

        @Override
        public StoredReservationAggregate insertAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> lines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            return insertAggregateWithCanonicalLocks(canonicalResourceRoots, header, lines);
        }

        @Override
        public int findMaxCommittedFutureUnits(UUID resourceId, Instant fromInclusive) {
            List<StoredReservationLine> futureLines = store.values().stream()
                .filter(agg -> "CONFIRMED".equals(agg.reservation().status())
                    || "PENDING".equals(agg.reservation().status()))
                .flatMap(agg -> agg.lines().stream())
                .filter(line -> "ACTIVE".equals(line.status())
                    && line.resourceId().equals(resourceId)
                    && line.endAt().isAfter(fromInclusive))
                .toList();
            record Event(Instant at, int delta) { }
            List<Event> events = new ArrayList<>();
            for (StoredReservationLine line : futureLines) {
                Instant clippedStart = line.startAt().isBefore(fromInclusive) ? fromInclusive : line.startAt();
                events.add(new Event(clippedStart, line.requestedUnits()));
                events.add(new Event(line.endAt(), -line.requestedUnits()));
            }
            events.sort(Comparator.comparing(Event::at).thenComparingInt(Event::delta));
            int running = 0;
            int peak = 0;
            for (Event ev : events) {
                running += ev.delta();
                if (running > peak) {
                    peak = running;
                }
            }
            return peak;
        }

        @Override
        public Optional<StoredReservationAggregate> findById(UUID reservationId) {
            return Optional.ofNullable(store.get(reservationId));
        }

        @Override
        public long countByHolderId(UUID holderId) {
            return store.values().stream()
                .filter(a -> a.reservation().holderId().equals(holderId))
                .count();
        }

        @Override
        public List<StoredReservationAggregate> findAggregatesByHolderId(UUID holderId, int limit, int offset) {
            List<StoredReservationAggregate> owned = new ArrayList<>();
            for (StoredReservationAggregate agg : store.values()) {
                if (agg.reservation().holderId().equals(holderId)) {
                    owned.add(agg);
                }
            }
            owned.sort(Comparator.comparing((StoredReservationAggregate a) -> a.reservation().createdAt()).reversed());
            int from = Math.min(offset, owned.size());
            int to = Math.min(offset + limit, owned.size());
            return List.copyOf(owned.subList(from, to));
        }

        @Override
        public List<StoredReservationAggregate> findAllAggregatesByOptionalHolderId(
            UUID holderId,
            int limit,
            int offset
        ) {
            List<StoredReservationAggregate> matching = new ArrayList<>();
            for (StoredReservationAggregate agg : store.values()) {
                if (holderId == null || agg.reservation().holderId().equals(holderId)) {
                    matching.add(agg);
                }
            }
            matching.sort(
                Comparator.comparing((StoredReservationAggregate a) -> a.reservation().createdAt()).reversed()
                    .thenComparing(a -> a.reservation().id(), Comparator.reverseOrder())
            );
            int from = Math.min(offset, matching.size());
            int to = Math.min(offset + limit, matching.size());
            return List.copyOf(matching.subList(from, to));
        }

        @Override
        public long countAllByOptionalHolderId(UUID holderId) {
            if (holderId == null) {
                return store.size();
            }
            return store.values().stream()
                .filter(agg -> agg.reservation().holderId().equals(holderId))
                .count();
        }

        @Override
        public List<StoredAgendaEntry> findActiveAgendaLinesByResource(
            UUID resourceId,
            Instant fromInclusive,
            Instant toExclusive
        ) {
            return store.values().stream()
                .filter(agg -> "CONFIRMED".equals(agg.reservation().status())
                    || "PENDING".equals(agg.reservation().status()))
                .flatMap(agg -> agg.lines().stream()
                    .filter(line -> "ACTIVE".equals(line.status())
                        && line.resourceId().equals(resourceId)
                        && (fromInclusive == null
                            || (line.startAt().isBefore(toExclusive) && fromInclusive.isBefore(line.endAt()))))
                    .map(line -> new StoredAgendaEntry(agg.reservation(), line)))
                .sorted(Comparator.comparing((StoredAgendaEntry entry) -> entry.line().startAt())
                    .thenComparing(entry -> entry.line().id()))
                .toList();
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlapping(
            UUID resourceId,
            Instant rangeStart,
            Instant rangeEnd
        ) {
            return store.values().stream()
                .flatMap(agg -> agg.lines().stream())
                .filter(line -> "ACTIVE".equals(line.status())
                    && line.resourceId().equals(resourceId)
                    && line.startAt().isBefore(rangeEnd)
                    && rangeStart.isBefore(line.endAt()))
                .sorted(Comparator.comparing(StoredReservationLine::startAt))
                .toList();
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlappingExcludingReservation(
            UUID resourceId,
            Instant rangeStart,
            Instant rangeEnd,
            UUID excludedReservationId
        ) {
            return store.values().stream()
                .flatMap(agg -> agg.lines().stream())
                .filter(line -> "ACTIVE".equals(line.status())
                    && !line.reservationId().equals(excludedReservationId)
                    && line.resourceId().equals(resourceId)
                    && line.startAt().isBefore(rangeEnd)
                    && rangeStart.isBefore(line.endAt()))
                .sorted(Comparator.comparing(StoredReservationLine::startAt))
                .toList();
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlappingForResources(
            List<UUID> resourceIds,
            Instant rangeStart,
            Instant rangeEnd,
            UUID excludedReservationId
        ) {
            if (resourceIds == null || resourceIds.isEmpty()) {
                return List.of();
            }
            Set<UUID> targetSet = Set.copyOf(resourceIds);
            return store.values().stream()
                .flatMap(agg -> agg.lines().stream())
                .filter(line -> "ACTIVE".equals(line.status())
                    && (excludedReservationId == null || !line.reservationId().equals(excludedReservationId))
                    && targetSet.contains(line.resourceId())
                    && line.startAt().isBefore(rangeEnd)
                    && rangeStart.isBefore(line.endAt()))
                .sorted(Comparator.comparing(StoredReservationLine::startAt))
                .toList();
        }

        @Override
        public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            UUID reservationId,
            int expectedVersion,
            Instant updatedAt,
            List<StoredReservationLine> replacementLines
        ) {
            if (forcedSqlStateOnCanonicalInsert != null) {
                throw new ReservationsRepositoryException("Forced failure", null, forcedSqlStateOnCanonicalInsert, 0);
            }
            if (forceVersionMismatchOnNextUpdate) {
                forceVersionMismatchOnNextUpdate = false;
                return Optional.empty();
            }
            StoredReservationAggregate current = store.get(reservationId);
            if (current == null || current.reservation().version() != expectedVersion) {
                return Optional.empty();
            }
            StoredReservation h = current.reservation();
            StoredReservation updatedHeader = new StoredReservation(
                h.id(), h.requesterId(), h.holderId(), h.originScope(), h.status(),
                h.pendingReason(), h.expiresAt(), h.seriesId(), h.seriesOccurrenceIndex(),
                h.totalAmountMinor(), h.currencyCode(), h.paymentStatus(), h.attendanceStatus(),
                h.attendanceMarkedByUserId(), h.attendanceMarkedAt(), h.cancellationSource(),
                h.causedByBlockId(), h.version() + 1, h.createdAt(), updatedAt
            );
            StoredReservationAggregate next = new StoredReservationAggregate(
                updatedHeader,
                List.copyOf(replacementLines)
            );
            store.put(reservationId, next);
            return Optional.of(next);
        }

        @Override
        public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            UUID reservationId,
            int expectedVersion,
            Instant updatedAt,
            List<StoredReservationLine> replacementLines,
            Map<UUID, Integer> capacityByResourceId
        ) {
            return modifyAggregateWithCanonicalLocks(
                canonicalResourceRoots,
                reservationId,
                expectedVersion,
                updatedAt,
                replacementLines
            );
        }

        @Override
        public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            UUID reservationId,
            int expectedVersion,
            Instant updatedAt,
            List<StoredReservationLine> replacementLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
        ) {
            return modifyAggregateWithCanonicalLocks(
                canonicalResourceRoots,
                reservationId,
                expectedVersion,
                updatedAt,
                replacementLines
            );
        }

        @Override
        public List<app.resourcehub.reservations.repository.structs.StoredCancelledTransition>
                cancelReservationsByPersonSessionWithCanonicalLock(
            UUID personResourceId,
            Instant sessionStartAt,
            Instant sessionEndAt,
            String cancellationSource,
            Instant updatedAt
        ) {
            List<app.resourcehub.reservations.repository.structs.StoredCancelledTransition> out = new ArrayList<>();
            for (StoredReservationAggregate current : List.copyOf(store.values())) {
                StoredReservation h = current.reservation();
                if (!"PENDING".equals(h.status()) && !"CONFIRMED".equals(h.status())) {
                    continue;
                }
                boolean matches = current.lines().stream().anyMatch(line -> "ACTIVE".equals(line.status())
                    && line.resourceId().equals(personResourceId)
                    && line.startAt().isBefore(sessionEndAt)
                    && sessionStartAt.isBefore(line.endAt()));
                if (!matches) {
                    continue;
                }
                StoredReservation updatedHeader = new StoredReservation(
                    h.id(), h.requesterId(), h.holderId(), h.originScope(), "CANCELLED",
                    null, null, h.seriesId(), h.seriesOccurrenceIndex(),
                    h.totalAmountMinor(), h.currencyCode(), h.paymentStatus(), h.attendanceStatus(),
                    h.attendanceMarkedByUserId(), h.attendanceMarkedAt(), cancellationSource,
                    null, h.version() + 1, h.createdAt(), updatedAt
                );
                List<StoredReservationLine> releasedLines = current.lines().stream()
                    .map(line -> new StoredReservationLine(
                        line.id(), line.reservationId(), line.lineNumber(),
                        line.resourceId(), line.resourceRootId(), line.startAt(), line.endAt(),
                        line.requestedUnits(), line.exclusive(),
                        "ACTIVE".equals(line.status()) ? "RELEASED" : line.status(),
                        line.lineAmountMinor(), line.currencyCode()
                    ))
                    .toList();
                StoredReservationAggregate after = new StoredReservationAggregate(updatedHeader, releasedLines);
                store.put(h.id(), after);
                out.add(new app.resourcehub.reservations.repository.structs.StoredCancelledTransition(current, after));
            }
            return List.copyOf(out);
        }

        @Override
        public List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine>
                findActiveConflictingLines(
            List<UUID> familyResourceIds,
            Instant rangeStart,
            Instant rangeEnd
        ) {
            if (familyResourceIds == null || familyResourceIds.isEmpty()) {
                return List.of();
            }
            List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine> matches =
                new ArrayList<>();
            for (StoredReservationAggregate agg : store.values()) {
                StoredReservation r = agg.reservation();
                if (!"PENDING".equals(r.status()) && !"CONFIRMED".equals(r.status())) {
                    continue;
                }
                for (StoredReservationLine line : agg.lines()) {
                    if ("ACTIVE".equals(line.status())
                        && familyResourceIds.contains(line.resourceId())
                        && line.startAt().isBefore(rangeEnd)
                        && rangeStart.isBefore(line.endAt())) {
                        matches.add(new app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine(
                            r, line
                        ));
                    }
                }
            }
            return List.copyOf(matches);
        }

        @Override
        public <T> app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<T>
                executeManualBlockWithCanonicalLocks(
            UUID rootResourceId,
            List<UUID> familyResourceIds,
            Instant rangeStart,
            Instant rangeEnd,
            boolean confirmForce,
            String cancellationSource,
            Instant updatedAt,
            java.util.function.Supplier<T> blockCreator,
            java.util.function.Function<T, UUID> blockIdExtractor
        ) {
            List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine> conflicts =
                findActiveConflictingLines(familyResourceIds, rangeStart, rangeEnd);
            if (!conflicts.isEmpty() && !confirmForce) {
                return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                    null, true, conflicts, List.of()
                );
            }
            T block = blockCreator.get();
            UUID blockId = blockIdExtractor.apply(block);
            if (conflicts.isEmpty()) {
                return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                    block, false, List.of(), List.of()
                );
            }
            List<UUID> resIds = conflicts.stream().map(c -> c.reservation().id()).distinct().toList();
            List<app.resourcehub.reservations.repository.structs.StoredCancelledTransition> transitions =
                new ArrayList<>();
            for (UUID id : resIds) {
                StoredReservationAggregate before = store.get(id);
                StoredReservation h = before.reservation();
                StoredReservation updatedHeader = new StoredReservation(
                    h.id(), h.requesterId(), h.holderId(), h.originScope(), "CANCELLED",
                    null, null, h.seriesId(), h.seriesOccurrenceIndex(),
                    h.totalAmountMinor(), h.currencyCode(), h.paymentStatus(), h.attendanceStatus(),
                    h.attendanceMarkedByUserId(), h.attendanceMarkedAt(), cancellationSource,
                    blockId, h.version() + 1, h.createdAt(), updatedAt
                );
                List<StoredReservationLine> releasedLines = before.lines().stream()
                    .map(line -> new StoredReservationLine(
                        line.id(), line.reservationId(), line.lineNumber(),
                        line.resourceId(), line.resourceRootId(), line.startAt(), line.endAt(),
                        line.requestedUnits(), line.exclusive(),
                        "ACTIVE".equals(line.status()) ? "RELEASED" : line.status(),
                        line.lineAmountMinor(), line.currencyCode()
                    ))
                    .toList();
                StoredReservationAggregate after = new StoredReservationAggregate(updatedHeader, releasedLines);
                store.put(id, after);
                transitions.add(new app.resourcehub.reservations.repository.structs.StoredCancelledTransition(
                    before, after
                ));
            }
            return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                block, false, conflicts, transitions
            );
        }

        @Override
        public Optional<StoredReservation> updateStatus(
            UUID reservationId,
            String newStatus,
            String pendingReason,
            Instant expiresAt,
            String cancellationSource,
            UUID causedByBlockId,
            int expectedVersion,
            Instant updatedAt
        ) {
            if (forceVersionMismatchOnNextUpdate) {
                forceVersionMismatchOnNextUpdate = false;
                return Optional.empty();
            }
            StoredReservationAggregate current = store.get(reservationId);
            if (current == null || current.reservation().version() != expectedVersion) {
                return Optional.empty();
            }
            StoredReservation h = current.reservation();
            StoredReservation updatedHeader = new StoredReservation(
                h.id(), h.requesterId(), h.holderId(), h.originScope(), newStatus,
                pendingReason, expiresAt, h.seriesId(), h.seriesOccurrenceIndex(),
                h.totalAmountMinor(), h.currencyCode(), h.paymentStatus(), h.attendanceStatus(),
                h.attendanceMarkedByUserId(), h.attendanceMarkedAt(), cancellationSource,
                causedByBlockId, h.version() + 1, h.createdAt(), updatedAt
            );
            List<StoredReservationLine> updatedLines = current.lines().stream()
                .map(line -> new StoredReservationLine(
                    line.id(), line.reservationId(), line.lineNumber(),
                    line.resourceId(), line.resourceRootId(), line.startAt(), line.endAt(),
                    line.requestedUnits(), line.exclusive(),
                    "CANCELLED".equals(newStatus) ? "RELEASED" : line.status(),
                    line.lineAmountMinor(), line.currencyCode()
                ))
                .toList();
            store.put(reservationId, new StoredReservationAggregate(updatedHeader, updatedLines));
            return Optional.of(updatedHeader);
        }
    }

    private static javax.sql.DataSource dummyDataSource() {
        return (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(
            ReservationsBusinessTest.class.getClassLoader(),
            new Class<?>[]{javax.sql.DataSource.class},
            (proxy, method, args) -> null
        );
    }

    private static final class InMemoryHistoryRepository extends ReservationHistoryRepository {

        private final List<StoredReservationHistory> entries = new ArrayList<>();

        private InMemoryHistoryRepository() {
            super(dummyDataSource());
        }

        @Override
        public StoredReservationHistory insert(StoredReservationHistory entry) {
            entries.add(entry);
            return entry;
        }

        @Override
        public List<StoredReservationHistory> findByReservationId(UUID reservationId) {
            return entries.stream()
                .filter(item -> item.reservationId().equals(reservationId))
                .sorted(Comparator.comparing(StoredReservationHistory::occurredAt))
                .toList();
        }
    }

    private static final class InMemoryAuditRepository extends AuditLogRepository {

        private final List<StoredAuditLog> entries = new ArrayList<>();

        private InMemoryAuditRepository() {
            super(dummyDataSource());
        }

        @Override
        public StoredAuditLog insertAutonomous(StoredAuditLog entry) {
            entries.add(entry);
            return entry;
        }

        @Override
        public List<StoredAuditLog> findByFilter(AuditLogQueryFilter filter, int limit, int offset) {
            int toIndex = Math.min(offset + limit, entries.size());
            return List.copyOf(entries.subList(Math.min(offset, entries.size()), toIndex));
        }

        @Override
        public long countByFilter(AuditLogQueryFilter filter) {
            return entries.size();
        }
    }
}
