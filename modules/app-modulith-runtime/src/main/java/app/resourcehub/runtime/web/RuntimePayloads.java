package app.resourcehub.runtime.web;

import app.resourcehub.access.business.structs.IdentityStatus;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.ExceptionType;
import app.resourcehub.reservations.business.structs.SeriesConflictPolicy;
import app.resourcehub.reservations.business.structs.SeriesFrequency;
import app.resourcehub.reservations.business.structs.SeriesModificationScope;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ResourceNature;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class RuntimePayloads {

    private RuntimePayloads() {
        throw new UnsupportedOperationException("Holder class for HTTP request payloads");
    }

    public record PlatformLoginPayload(String email, String adminAddress, String password, String secret) {

        public String resolvedAddress() {
            return (email != null && !email.isBlank()) ? email : adminAddress;
        }

        public char[] resolvedSecret() {
            String value = (password != null && !password.isEmpty()) ? password : secret;
            return value != null ? value.toCharArray() : new char[0];
        }
    }

    public record CreateOrganizationPayload(
        String slug,
        String name,
        String initialTimeZoneId,
        String initialAdminAddress,
        String initialAdminDisplayName,
        String initialAdminSecret,
        String dbHost,
        Integer dbPort
    ) {
    }

    public record LocalAuthPayload(UUID organizationId, String email, String password) {
    }

    public record RefreshTokenPayload(UUID organizationId, String refreshToken) {
    }

    public record LogoutPayload(String accessToken, String refreshToken) {
    }

    public record CreateConsoleUserPayload(
        UserRole role,
        String email,
        String fullName,
        String phone,
        String rawPassword,
        UUID linkedPersonResourceId
    ) {
    }

    public record PatchConsoleUserPayload(
        UserRole role,
        IdentityStatus status,
        UUID linkedPersonResourceId,
        Boolean clearPersonLink
    ) {
    }

    public record CreateResourceTypePayload(
        String code,
        String name,
        String description,
        ResourceNature nature
    ) {
    }

    public record CreateResourcePayload(
        UUID resourceTypeId,
        String code,
        String name,
        String description,
        Integer capacity,
        Boolean requiresApproval,
        Boolean allowProfessionalApproval,
        UUID linkedUserId,
        UUID parentId
    ) {
    }

    public record PatchResourceStatusPayload(ResourceStatus status) {
    }

    public record PatchResourcePayload(
        Integer capacity,
        ResourceStatus status,
        UUID parentId,
        Boolean clearParent
    ) {
    }

    public record WeeklyScheduleEntryPayload(
        Integer dayOfWeek,
        LocalTime startLocalTime,
        LocalTime endLocalTime,
        LocalDate validFrom,
        LocalDate validUntil
    ) {
    }

    public record CreateCalendarExceptionPayload(
        LocalDate exceptionDate,
        ExceptionType type,
        LocalTime startLocalTime,
        LocalTime endLocalTime,
        String reason
    ) {
    }

    public record PreviewTemporalBlockPayload(Instant startAt, Instant endAt) {
    }

    public record CreateTemporalBlockPayload(
        BlockOrigin origin,
        Instant startAt,
        Instant endAt,
        Boolean forcedConfirmation,
        String externalCalendarEventId,
        String reason
    ) {
    }

    public record ReservationLinePayload(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits
    ) {
    }

    public record CreateReservationPayload(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits,
        UUID requestedHolderId,
        List<ReservationLinePayload> lines
    ) {
    }

    public record ModifyReservationPayload(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits,
        List<ReservationLinePayload> lines
    ) {
    }

    public record CancelSessionPayload(
        UUID resourceId,
        Instant sessionStartAt,
        Instant sessionEndAt,
        String reason
    ) {
    }

    public record ApprovalDecisionPayload(String reason) {
    }

    public record CreateRecurringSeriesPayload(
        UUID resourceId,
        Integer requestedUnits,
        UUID requestedHolderId,
        SeriesFrequency frequency,
        Set<DayOfWeek> daysOfWeek,
        SeriesConflictPolicy conflictPolicy,
        LocalTime localStartTime,
        Integer durationMinutes,
        LocalDate seriesStartDate,
        LocalDate seriesEndDate,
        Integer occurrenceCount
    ) {
    }

    public record ModifyRecurringSeriesPayload(
        SeriesModificationScope scope,
        UUID targetReservationId,
        Boolean cancel,
        LocalTime newLocalStartTime,
        Integer newDurationMinutes,
        Integer newRequestedUnits,
        SeriesConflictPolicy conflictPolicy
    ) {
    }

    public record JoinWaitlistPayload(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits,
        WaitlistPromotionMode promotionMode,
        UUID requestedHolderId
    ) {
    }

    public record UpdateOrgSettingsPayload(
        String timeZoneId,
        String defaultCurrencyCode,
        Short maxResourceDepth,
        Integer seriesMaxHorizonDays,
        Integer seriesMaxOccurrences,
        Integer waitlistMaxEntries,
        Integer waitlistOfferWindowMinutes,
        Integer approvalExpirationWindowHours,
        Integer attendanceAutoCompleteWindowHours,
        Boolean allowStandardUserSpaceBooking
    ) {
    }
}
