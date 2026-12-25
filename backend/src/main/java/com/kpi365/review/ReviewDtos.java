package com.kpi365.review;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

public final class ReviewDtos {

    private ReviewDtos() {}

    public record CreateCycleRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull LocalDate startDate,
            @NotNull LocalDate endDate,
            @NotNull LocalDate targetLockDate,
            @NotNull LocalDate ratingDeadline) {}

    public record CycleView(UUID id, String name, LocalDate startDate, LocalDate endDate, LocalDate targetLockDate,
                            LocalDate ratingDeadline, CycleStatus status, Integer approvalLevels,
                            Integer challengeWindowDays, Instant openedAt, Instant closedAt, int rowVersion) {
        static CycleView of(ReviewCycle c) {
            return new CycleView(c.id, c.name, c.startDate, c.endDate, c.targetLockDate, c.ratingDeadline, c.status,
                    c.approvalLevels, c.challengeWindowDays, c.openedAt, c.closedAt, c.rowVersion);
        }
    }

    /** Counts per state, plus reviews an Admin has to fix and DRAFT reviews past the rating deadline. */
    public record CycleOverview(Map<ReviewState, Long> counts, long needsRater, long needsTemplate, long overdue) {}
}
