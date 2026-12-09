package app.resourcehub.reservations;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.policies.business.structs.CreatePolicyCommand;
import app.resourcehub.policies.business.structs.PenaltyEffect;
import app.resourcehub.policies.business.structs.PoliciesBusinessException;
import app.resourcehub.policies.business.structs.PolicyParameters;
import app.resourcehub.policies.business.structs.PolicyRule;
import app.resourcehub.policies.business.structs.PolicyTargetScope;
import app.resourcehub.policies.business.structs.UpdatePolicyCommand;
import app.resourcehub.policies.repository.R;
import app.resourcehub.policies.repository.structs.StoredPenaltyRecord;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.PatchResourceStatusCommand;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.PolicyType;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.traceability.business.structs.AuditLogEntry;
import app.resourcehub.traceability.business.structs.AuditLogFilter;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-065 & TT-066 [PRU-03..07 / AC-018 / OPEN-01] — Motor 6 Políticas en PostgreSQL 16+")
class PoliciesEnginePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final String DEMO_HOST = "resourcehub-demo.resourcehub.app";
    private static final Instant T0 = Instant.parse("2027-04-05T08:00:00Z");

    private static final MutableClock TEST_CLOCK = new MutableClock(T0);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;

    @BeforeAll
    static void startPostgres() throws SQLException {
        POSTGRES.start();
        provisionRoles();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();

        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        app.resourcehub.platform.XF.init(dbaApiDataSource);
        app.resourcehub.access.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.resources.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.availability.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.traceability.XF.init(dbaApiDataSource, TEST_CLOCK, actorIds -> Map.of());
        app.resourcehub.gateway.XF.init(
            () -> app.resourcehub.platform.business.B.errorCatalog().loadErrorCatalog(),
            TEST_CLOCK
        );
        app.resourcehub.events.XF.init(dbaApiDataSource, TEST_CLOCK, null, null, null);
        app.resourcehub.policies.XF.init(dbaApiDataSource, TEST_CLOCK);
        XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            null,
            null,
            actorIds -> Map.of(),
            null,
            null,
            () -> 24,
            null,
            () -> WaitlistSettings.DEFAULT
        );
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.policies.XF.terminate();
        app.resourcehub.events.XF.terminate();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("ESC-POL-01..06: V16 Flyway, CRUD [Solo AD], 6 tipos política, COMP-GW 500601..04 y Audit policyId")
    void shouldCertifySixPolicyTypesAndMod05IntegrationWithTripleAssertion() throws SQLException {
        TEST_CLOCK.setInstant(T0);
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgCtx = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());
        UUID bootstrapAdminId = UUID.fromString("0196a500-0001-7000-8000-000000000001");
        ActorContext bootstrapAdmin = new ActorContext(
            bootstrapAdminId, org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );

        UserManagement adUser = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.AD, "ad-pol@demo.es", "Admin Pol", "+34610000001", "PassPol!123".toCharArray(), null
            ),
            "req-pol-ad",
            TEST_CLOCK
        ).data();
        UserManagement mgUser = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.MG, "mg-pol@demo.es", "Manager Pol", "+34610000002", "PassPol!123".toCharArray(), null
            ),
            "req-pol-mg",
            TEST_CLOCK
        ).data();
        UserManagement c1User = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.US, "c1-pol@demo.es", "Holder Uno", "+34610000003", "PassPol!123".toCharArray(), null
            ),
            "req-pol-c1",
            TEST_CLOCK
        ).data();
        UserManagement c2User = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.US, "c2-pol@demo.es", "Holder Dos", "+34610000004", "PassPol!123".toCharArray(), null
            ),
            "req-pol-c2",
            TEST_CLOCK
        ).data();

        ActorContext ad = actor(adUser.id(), org.id(), "AD", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext mg = actor(mgUser.id(), org.id(), "MG", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext c1 = actor(c1User.id(), org.id(), "US", OperationalScope.AMB_01_CLIENT);
        ActorContext c2 = actor(c2User.id(), org.id(), "US", OperationalScope.AMB_01_CLIENT);

        ResourceType roomType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            ad, new CreateResourceTypeCommand("POL-ROOM", "Salas Política", null, ResourceNature.SPACE),
            "req-pol-rt", TEST_CLOCK
        ).data();
        ResourceType vipType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            ad, new CreateResourceTypeCommand("POL-VIP", "Salas Aprobación", null, ResourceNature.SPACE),
            "req-pol-vt", TEST_CLOCK
        ).data();
        CatalogResource room1 = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            ad, new CreateResourceCommand(roomType.id(), "SALA-P1", "Sala Pol 1", null, 1, false, false, null),
            "req-pol-r1", TEST_CLOCK
        ).data();
        CatalogResource roomApr = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            ad, new CreateResourceCommand(
                vipType.id(), "SALA-APR", "Sala Aprobación Política", null, 1, false, false, null
            ),
            "req-pol-r2", TEST_CLOCK
        ).data();
        CatalogResource disabledRoom = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            ad, new CreateResourceCommand(roomType.id(), "SALA-OFF", "Sala Deshabilitada", null, 1, false, false, null),
            "req-pol-r3", TEST_CLOCK
        ).data();
        app.resourcehub.resources.api.A.consoleCatalog().patchResourceStatus(
            ad, disabledRoom.id(), new PatchResourceStatusCommand(ResourceStatus.DISABLED),
            "req-pol-dis", TEST_CLOCK
        );

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            fullWeek.add(new WeeklyScheduleEntry(day, LocalTime.of(8, 0), LocalTime.of(22, 0), null, null));
        }
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            ad, room1.id(), fullWeek, "req-pol-s1", TEST_CLOCK
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            ad, roomApr.id(), fullWeek, "req-pol-s2", TEST_CLOCK
        );

        // 1. ESC-POL-01: MG no puede crear (403 200004); AD crea y actualiza; MG lista
        PoliciesBusinessException mgCreateEx = catchThrowableOfType(
            () -> app.resourcehub.policies.api.A.consolePolicy().createPolicy(
                mg,
                new CreatePolicyCommand(
                    "POL-MG-DENY", "No permitido", PolicyType.PRIORITY,
                    PolicyTargetScope.ORGANIZATION, null, null, PolicyParameters.priority(10)
                ),
                "req-pol-mg-deny",
                TEST_CLOCK
            ),
            PoliciesBusinessException.class
        );
        GatewayResponse<Void> gw200004 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            gatewayRequest("POST", "/api/v1/console/policies", "req-pol-mg-deny"),
            app.resourcehub.policies.api.A.consolePolicy().toInternalProblem(
                mgCreateEx, "/api/v1/console/policies", "req-pol-mg-deny"
            )
        );
        assertThat(gw200004.httpStatus()).isEqualTo(403);
        assertThat(gw200004.body().code()).isEqualTo(200004);

        PolicyRule windowPolicy = app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-WIN-ORG", "Ventana Org", PolicyType.BOOKING_WINDOW,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.bookingWindow(60, 20160, 30, 180)
            ),
            "req-pol-win-c",
            TEST_CLOCK
        ).data();
        PolicyRule updatedWin = app.resourcehub.policies.api.A.consolePolicy().updatePolicy(
            ad,
            windowPolicy.id(),
            new UpdatePolicyCommand(
                "Ventana Org v2",
                PolicyParameters.bookingWindow(60, 20160, 30, 120),
                true
            ),
            "req-pol-win-u",
            TEST_CLOCK
        ).data();
        assertThat(updatedWin.version()).isEqualTo(2);

        ResponseWrapper<PageResponse<PolicyRule>> mgPage = app.resourcehub.policies.api.A.consolePolicy()
            .listPolicies(mg, 1, 20, "req-pol-list", TEST_CLOCK);
        assertThat(mgPage.data().totalItems()).isEqualTo(1L);

        // 2. ESC-POL-02: violación BOOKING_WINDOW (duración 180 > max 120) -> 500601 + policyId
        ReservationLineRequest tooLongReq = new ReservationLineRequest(
            room1.id(),
            Instant.parse("2027-04-06T10:00:00Z"),
            Instant.parse("2027-04-06T13:00:00Z"),
            1
        );
        ReservationsBusinessException winEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                c1, new CreateReservationCommand(List.of(tooLongReq), null), orgCtx, "req-win-fail", TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(winEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_WINDOW_VIOLATED);
        assertThat(winEx.getPolicyId()).isEqualTo(windowPolicy.id());
        GatewayResponse<Void> gw500601 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            gatewayRequest("POST", "/api/v1/app/reservations", "req-win-fail"),
            A.appReservations().toInternalProblem(winEx, "/api/v1/app/reservations", "req-win-fail")
        );
        assertThat(gw500601.httpStatus()).isEqualTo(422);
        assertThat(gw500601.body().code()).isEqualTo(500601);

        // 3. ESC-POL-03 [AC-018 / RN-ACC-002]: QUOTA evaluada sobre holder en reserva asistida MG
        PolicyRule quotaPolicy = app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-QUOTA-SEM", "Max 2 por semana móvil", PolicyType.QUOTA,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.quota(2, 168)
            ),
            "req-pol-quota-c",
            TEST_CLOCK
        ).data();

        Reservation r1 = A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                room1.id(), Instant.parse("2027-04-06T10:00:00Z"), Instant.parse("2027-04-06T11:00:00Z"), 1
            )), null),
            orgCtx, "req-q-r1", TEST_CLOCK
        ).data();
        A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                room1.id(), Instant.parse("2027-04-07T10:00:00Z"), Instant.parse("2027-04-07T11:00:00Z"), 1
            )), null),
            orgCtx, "req-q-r2", TEST_CLOCK
        );

        String quotaFailReqId = "req-q-mg-fail";
        ReservationsBusinessException quotaEx = catchThrowableOfType(
            () -> A.consoleReservations().createReservation(
                mg,
                new CreateReservationCommand(List.of(new ReservationLineRequest(
                    room1.id(), Instant.parse("2027-04-08T10:00:00Z"), Instant.parse("2027-04-08T11:00:00Z"), 1
                )), c1User.id()),
                orgCtx,
                quotaFailReqId,
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(quotaEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_QUOTA_EXCEEDED);
        assertThat(quotaEx.getPolicyId()).isEqualTo(quotaPolicy.id());
        GatewayResponse<Void> gw500602 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            gatewayRequest("POST", "/api/v1/console/reservations", quotaFailReqId),
            A.consoleReservations().toInternalProblem(quotaEx, "/api/v1/console/reservations", quotaFailReqId)
        );
        assertThat(gw500602.httpStatus()).isEqualTo(422);
        assertThat(gw500602.body().code()).isEqualTo(500602);
        assertThat(countHolderReservations(c1User.id())).isEqualTo(2);

        List<AuditLogEntry> quotaAudits = app.resourcehub.traceability.business.B.audit()
            .listAuditLogs(
                ad,
                new AuditLogFilter(null, "RESERVATION_CREATE", AuditOutcome.REJECTED, quotaFailReqId, null, null),
                1,
                10
            )
            .items();
        assertThat(quotaAudits).hasSize(1);
        assertThat(quotaAudits.getFirst().violatedRuleOrPolicyId()).isEqualTo(quotaPolicy.id().toString());

        // Modificación propia excluye r1 y pasa validación QUOTA
        Reservation r1Modified = A.appReservations().modifyReservation(
            c1,
            r1.id(),
            new ModifyReservationCommand(List.of(new ReservationLineRequest(
                room1.id(), Instant.parse("2027-04-06T12:00:00Z"), Instant.parse("2027-04-06T13:00:00Z"), 1
            ))),
            orgCtx,
            "req-q-r1-mod",
            TEST_CLOCK
        ).data();
        assertThat(r1Modified.version()).isEqualTo(2);

        // 4. ESC-POL-04: CANCELLATION rechaza en /app (500603) y permite en /console
        PolicyRule cancelPolicy = app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-CANC-2H", "Antelación cancelación 120m", PolicyType.CANCELLATION,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.cancellation(120, 50)
            ),
            "req-pol-canc-c",
            TEST_CLOCK
        ).data();

        TEST_CLOCK.setInstant(Instant.parse("2027-04-06T11:30:00Z"));
        ReservationsBusinessException cancelEx = catchThrowableOfType(
            () -> A.appReservations().cancelReservation(c1, r1.id(), "req-canc-late", TEST_CLOCK),
            ReservationsBusinessException.class
        );
        assertThat(cancelEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_CANCELLATION_WINDOW_EXPIRED);
        assertThat(cancelEx.getPolicyId()).isEqualTo(cancelPolicy.id());
        GatewayResponse<Void> gw500603 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            gatewayRequest("POST", "/api/v1/app/reservations/" + r1.id() + "/cancel", "req-canc-late"),
            A.appReservations().toInternalProblem(cancelEx, "/api/v1/app/reservations", "req-canc-late")
        );
        assertThat(gw500603.httpStatus()).isEqualTo(422);
        assertThat(gw500603.body().code()).isEqualTo(500603);
        assertThat(A.appReservations().getOwnReservation(c1, r1.id(), "req-r1-still", TEST_CLOCK)
            .data().status()).isEqualTo(ReservationStatus.CONFIRMED);

        Reservation mgCancelled = A.consoleReservations().cancelReservation(
            mg, r1.id(), "req-canc-mg-ok", TEST_CLOCK
        ).data();
        assertThat(mgCancelled.status()).isEqualTo(ReservationStatus.CANCELLED);

        // 5. ESC-POL-05: APPROVAL_RULE, PRIORITY en Waitlist y PENALTY_ACTIVE (500604)
        app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-APR-VIP", "Aprobación dinámica VIP", PolicyType.APPROVAL_RULE,
                PolicyTargetScope.RESOURCE_TYPE, vipType.id(), null,
                PolicyParameters.approvalRule(true, null)
            ),
            "req-pol-apr-c",
            TEST_CLOCK
        );
        app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-PRIO-US", "Prioridad VIP", PolicyType.PRIORITY,
                PolicyTargetScope.ORGANIZATION, null, "US",
                PolicyParameters.priority(75)
            ),
            "req-pol-prio-c",
            TEST_CLOCK
        );
        PolicyRule penaltyPolicy = app.resourcehub.policies.api.A.consolePolicy().createPolicy(
            ad,
            new CreatePolicyCommand(
                "POL-PEN-NO-SHOW", "Restricción 48h", PolicyType.PENALTY,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.penalty(PenaltyEffect.TEMPORARY_RESTRICTION, 48, null, null, null, 1)
            ),
            "req-pol-pen-c",
            TEST_CLOCK
        ).data();

        TEST_CLOCK.setInstant(Instant.parse("2027-04-06T12:00:00Z"));
        Reservation pendingByPolicy = A.appReservations().createReservation(
            c2,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                roomApr.id(), Instant.parse("2027-04-10T10:00:00Z"), Instant.parse("2027-04-10T11:00:00Z"), 1
            )), null),
            orgCtx,
            "req-apr-by-pol",
            TEST_CLOCK
        ).data();
        assertThat(pendingByPolicy.status()).isEqualTo(ReservationStatus.PENDING);

        WaitlistEntry wlWithPrio = A.appReservations().joinWaitlist(
            c1,
            new JoinWaitlistCommand(
                roomApr.id(),
                Instant.parse("2027-04-10T10:00:00Z"),
                Instant.parse("2027-04-10T11:00:00Z"),
                1,
                WaitlistPromotionMode.OFFER
            ),
            orgCtx,
            "req-wl-prio",
            TEST_CLOCK
        ).data();
        assertThat(wlWithPrio.priorityScore()).isEqualTo(75);

        R.policies().insertPenaltyRecord(new StoredPenaltyRecord(
            UUID.randomUUID(),
            c2User.id(),
            pendingByPolicy.id(),
            penaltyPolicy.id(),
            PenaltyEffect.TEMPORARY_RESTRICTION.name(),
            "ACTIVE",
            TEST_CLOCK.instant().minusSeconds(60),
            TEST_CLOCK.instant().plusSeconds(48 * 3600L),
            null,
            null,
            null,
            null,
            null,
            TEST_CLOCK.instant()
        ));
        ReservationsBusinessException penEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                c2,
                new CreateReservationCommand(List.of(new ReservationLineRequest(
                    room1.id(), Instant.parse("2027-04-15T10:00:00Z"), Instant.parse("2027-04-15T11:00:00Z"), 1
                )), null),
                orgCtx,
                "req-pen-fail",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(penEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_PENALTY_ACTIVE);
        assertThat(penEx.getPolicyId()).isEqualTo(penaltyPolicy.id());
        GatewayResponse<Void> gw500604 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            gatewayRequest("POST", "/api/v1/app/reservations", "req-pen-fail"),
            A.appReservations().toInternalProblem(penEx, "/api/v1/app/reservations", "req-pen-fail")
        );
        assertThat(gw500604.httpStatus()).isEqualTo(422);
        assertThat(gw500604.body().code()).isEqualTo(500604);

        // 6. ESC-POL-06 [RN-POL-001]: Invariante de núcleo prevalece (recurso DISABLED)
        ReservationsBusinessException disabledEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                c1,
                new CreateReservationCommand(List.of(new ReservationLineRequest(
                    disabledRoom.id(), Instant.parse("2027-04-15T10:00:00Z"),
                    Instant.parse("2027-04-15T11:00:00Z"), 1
                )), null),
                orgCtx,
                "req-dis-inv",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(disabledEx.getErrorCode()).isEqualTo(ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE);
    }

    private static int countHolderReservations(UUID holderId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM reservations.reservation WHERE holder_id = ? AND status = 'CONFIRMED'";
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, holderId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static ActorContext actor(UUID userId, UUID orgId, String role, OperationalScope scope) {
        return new ActorContext(userId, orgId, ActorType.USER, role, scope, null, Set.of());
    }

    private static GatewayRequest gatewayRequest(String method, String path, String requestId) {
        return new GatewayRequest(DEMO_HOST, path, method, Map.of("X-Request-Id", requestId), null);
    }

    private static void provisionRoles() throws SQLException {
        try (Connection superConn = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
             Statement stmt = superConn.createStatement()) {
            stmt.execute("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'admin') THEN
                        CREATE ROLE admin WITH LOGIN SUPERUSER PASSWORD 'admin_test_pass';
                    END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'dba_api') THEN
                        CREATE ROLE dba_api WITH LOGIN PASSWORD 'dba_api_test_pass'
                            NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT NOREPLICATION NOBYPASSRLS;
                    END IF;
                END
                $$;
                """);
            stmt.execute("ALTER DATABASE resourcehub OWNER TO admin");
        }
    }

    private static Path resolveMigrationsDirectory() {
        Path direct = Path.of("db/migration");
        if (Files.isDirectory(direct)) {
            return direct;
        }
        Path parent = Path.of("../db/migration");
        if (Files.isDirectory(parent)) {
            return parent;
        }
        return Path.of("../../db/migration");
    }

    private static final class MutableClock extends Clock {

        private Instant currentInstant;

        private MutableClock(Instant initialInstant) {
            this.currentInstant = initialInstant;
        }

        private void setInstant(Instant instant) {
            this.currentInstant = instant;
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
            return currentInstant;
        }
    }

    private static final class SimpleDriverDataSource implements DataSource {

        private final String url;
        private final String username;
        private final String password;

        private SimpleDriverDataSource(String url, String username, String password) {
            this.url = url;
            this.username = username;
            this.password = password;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(url, username, password);
        }

        @Override
        public Connection getConnection(String u, String p) throws SQLException {
            return DriverManager.getConnection(url, u, p);
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException("No parent logger");
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            if (iface.isInstance(this)) {
                return iface.cast(this);
            }
            throw new SQLException("Not a wrapper for " + iface.getName());
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return iface.isInstance(this);
        }
    }
}
