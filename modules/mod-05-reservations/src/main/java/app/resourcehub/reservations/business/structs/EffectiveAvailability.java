package app.resourcehub.reservations.business.structs;

import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.TimeInterval;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EffectiveAvailability(
    UUID resourceId,
    ResourceStatus resourceStatus,
    int capacity,
    Instant rangeStart,
    Instant rangeEnd,
    List<TimeInterval> availableWindows,
    List<CapacityWindow> availableCapacityWindows
) {

    public EffectiveAvailability(
        UUID resourceId,
        ResourceStatus resourceStatus,
        int capacity,
        Instant rangeStart,
        Instant rangeEnd,
        List<TimeInterval> availableWindows
    ) {
        this(
            resourceId,
            resourceStatus,
            capacity,
            rangeStart,
            rangeEnd,
            availableWindows,
            buildDefaultCapacityWindows(availableWindows, capacity)
        );
    }

    public EffectiveAvailability {
        availableWindows = availableWindows == null ? List.of() : List.copyOf(availableWindows);
        availableCapacityWindows = availableCapacityWindows == null
            ? List.of()
            : List.copyOf(availableCapacityWindows);
    }

    private static List<CapacityWindow> buildDefaultCapacityWindows(List<TimeInterval> windows, int capacity) {
        if (windows == null || windows.isEmpty()) {
            return List.of();
        }
        int safeCapacity = Math.max(capacity, 0);
        return windows.stream()
            .map(w -> new CapacityWindow(w.startAt(), w.endAt(), safeCapacity))
            .toList();
    }

    public record CapacityWindow(
        Instant startAt,
        Instant endAt,
        int remainingCapacity
    ) {
    }
}
