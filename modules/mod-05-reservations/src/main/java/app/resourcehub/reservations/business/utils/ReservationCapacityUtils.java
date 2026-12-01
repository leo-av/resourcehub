package app.resourcehub.reservations.business.utils;

import app.resourcehub.reservations.business.structs.EffectiveAvailability.CapacityWindow;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.shared.business.structs.TimeInterval;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

public final class ReservationCapacityUtils {

    private ReservationCapacityUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static int peakOccupiedUnits(
        List<StoredReservationLine> activeLines,
        Instant slotStart,
        Instant slotEnd
    ) {
        if (activeLines == null || activeLines.isEmpty() || !slotStart.isBefore(slotEnd)) {
            return 0;
        }
        List<Instant> eventTimes = new ArrayList<>(activeLines.size() * 2);
        List<Integer> eventDeltas = new ArrayList<>(activeLines.size() * 2);
        for (StoredReservationLine line : activeLines) {
            Instant start = line.startAt().isBefore(slotStart) ? slotStart : line.startAt();
            Instant end = line.endAt().isAfter(slotEnd) ? slotEnd : line.endAt();
            if (start.isBefore(end)) {
                eventTimes.add(start);
                eventDeltas.add(line.requestedUnits());
                eventTimes.add(end);
                eventDeltas.add(-line.requestedUnits());
            }
        }
        if (eventTimes.isEmpty()) {
            return 0;
        }
        Integer[] order = new Integer[eventTimes.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(
            order,
            Comparator.comparing((Integer idx) -> eventTimes.get(idx))
                .thenComparingInt(idx -> eventDeltas.get(idx))
        );
        int running = 0;
        int peak = 0;
        for (Integer idx : order) {
            running += eventDeltas.get(idx);
            if (running > peak) {
                peak = running;
            }
        }
        return peak;
    }

    public static List<CapacityWindow> buildCapacityWindows(
        List<TimeInterval> openWindows,
        List<StoredReservationLine> activeLines,
        int capacity
    ) {
        if (openWindows == null || openWindows.isEmpty() || capacity <= 0) {
            return List.of();
        }
        List<StoredReservationLine> lines = activeLines == null ? List.of() : activeLines;
        List<CapacityWindow> result = new ArrayList<>();
        for (TimeInterval window : openWindows) {
            TreeSet<Instant> points = new TreeSet<>();
            points.add(window.startAt());
            points.add(window.endAt());
            for (StoredReservationLine line : lines) {
                if (line.startAt().isBefore(window.endAt()) && window.startAt().isBefore(line.endAt())) {
                    Instant clampedStart = line.startAt().isBefore(window.startAt())
                        ? window.startAt()
                        : line.startAt();
                    Instant clampedEnd = line.endAt().isAfter(window.endAt())
                        ? window.endAt()
                        : line.endAt();
                    if (clampedStart.isBefore(clampedEnd)) {
                        points.add(clampedStart);
                        points.add(clampedEnd);
                    }
                }
            }
            List<Instant> ordered = new ArrayList<>(points);
            for (int i = 0; i < ordered.size() - 1; i++) {
                Instant segStart = ordered.get(i);
                Instant segEnd = ordered.get(i + 1);
                int occupied = 0;
                for (StoredReservationLine line : lines) {
                    if (!line.startAt().isAfter(segStart) && !line.endAt().isBefore(segEnd)) {
                        occupied += line.requestedUnits();
                    }
                }
                int remaining = Math.max(capacity - occupied, 0);
                if (remaining > 0) {
                    appendMergedCapacityWindow(result, segStart, segEnd, remaining);
                }
            }
        }
        return List.copyOf(result);
    }

    public static List<TimeInterval> toAvailableIntervals(List<CapacityWindow> capacityWindows) {
        if (capacityWindows == null || capacityWindows.isEmpty()) {
            return List.of();
        }
        List<TimeInterval> merged = new ArrayList<>();
        for (CapacityWindow cw : capacityWindows) {
            if (cw.remainingCapacity() <= 0) {
                continue;
            }
            if (!merged.isEmpty()) {
                TimeInterval prev = merged.getLast();
                if (prev.endAt().equals(cw.startAt())) {
                    merged.set(merged.size() - 1, new TimeInterval(prev.startAt(), cw.endAt()));
                    continue;
                }
            }
            merged.add(new TimeInterval(cw.startAt(), cw.endAt()));
        }
        return List.copyOf(merged);
    }

    public static boolean coversInterval(List<TimeInterval> windows, TimeInterval target) {
        if (windows == null || windows.isEmpty() || target == null) {
            return false;
        }
        Instant cursor = target.startAt();
        for (TimeInterval w : windows) {
            if (w.endAt().compareTo(cursor) <= 0) {
                continue;
            }
            if (w.startAt().isAfter(cursor)) {
                return false;
            }
            if (!w.endAt().isBefore(target.endAt())) {
                return true;
            }
            cursor = w.endAt();
        }
        return !cursor.isBefore(target.endAt());
    }

    private static void appendMergedCapacityWindow(
        List<CapacityWindow> target,
        Instant segStart,
        Instant segEnd,
        int remaining
    ) {
        if (!target.isEmpty()) {
            CapacityWindow last = target.getLast();
            if (last.endAt().equals(segStart) && last.remainingCapacity() == remaining) {
                target.set(target.size() - 1, new CapacityWindow(last.startAt(), segEnd, remaining));
                return;
            }
        }
        target.add(new CapacityWindow(segStart, segEnd, remaining));
    }
}
