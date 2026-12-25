package com.kpi365.review;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kpi365.kpi.Direction;
import com.kpi365.kpi.FieldType;
import com.kpi365.kpi.Unit;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    public record PersonRef(UUID id, String name) {}

    /** Hidden values are null and left out of the JSON. Targets are always shown. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ItemView(UUID fieldId, String name, String description, FieldType type, Unit unit, String unitLabel,
                           int weight, Direction direction, BigDecimal target, BigDecimal actual, Integer rating,
                           Boolean yes, Integer score, String comment) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ApprovalView(int seq, PersonRef approver, Decision decision, String comment, Instant decidedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DisputeView(String reason, Instant createdAt, PersonRef skipLevel, String skipLevelComment,
                              DisputeOutcome outcome, String resolutionComment, PersonRef decidedBy, Instant decidedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewView(UUID id, UUID cycleId, String cycleName, CycleStatus cycleStatus, PersonRef employee,
                             PersonRef rater, UUID templateId, ReviewState state, int round, int rowVersion,
                             Instant targetsAcknowledgedAt, Instant ratedAt, Instant challengeDeadline,
                             boolean challengeUsed, BigDecimal finalScore, List<ItemView> items,
                             List<ApprovalView> approvals, DisputeView dispute, Set<ReviewAccess.Role> viewerRoles) {}

    /** A row in review lists (mine, team, admin). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewSummary(UUID id, UUID cycleId, String cycleName, PersonRef employee, PersonRef rater,
                                UUID templateId, ReviewState state, int round, int rowVersion,
                                Instant targetsAcknowledgedAt, BigDecimal finalScore) {}

    /** An open dispute in the Admin queue. {@code blocked}: no Admin is free of a conflict of interest. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DisputeRow(UUID reviewId, UUID cycleId, PersonRef employee, PersonRef rater, String reason,
                             Instant createdAt, PersonRef skipLevel, String skipLevelComment, boolean blocked,
                             int rowVersion) {}
}
