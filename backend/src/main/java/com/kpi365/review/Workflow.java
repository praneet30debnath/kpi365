package com.kpi365.review;

import com.kpi365.common.ApiException;

import java.util.EnumMap;
import java.util.Map;

import static com.kpi365.review.ReviewState.*;

/** The review state machine (spec §6). Every state change goes through {@link #next}. */
public final class Workflow {

    public enum Action { SUBMIT, APPROVE_LAST, SEND_BACK, ACCEPT, CHALLENGE, EXPIRE, DECIDE, REOPEN, CANCEL }

    private static final Map<ReviewState, Map<Action, ReviewState>> MOVES = new EnumMap<>(ReviewState.class);

    static {
        allow(DRAFT, Action.SUBMIT, IN_APPROVAL);
        allow(IN_APPROVAL, Action.APPROVE_LAST, RATED);
        allow(IN_APPROVAL, Action.SEND_BACK, DRAFT);
        allow(RATED, Action.ACCEPT, FINAL);
        allow(RATED, Action.EXPIRE, FINAL);
        allow(RATED, Action.CHALLENGE, DISPUTED);
        allow(DISPUTED, Action.DECIDE, FINAL);
        allow(FINAL, Action.REOPEN, DRAFT);
        for (ReviewState s : new ReviewState[]{DRAFT, IN_APPROVAL, RATED, DISPUTED}) allow(s, Action.CANCEL, CANCELLED);
    }

    private Workflow() {}

    private static void allow(ReviewState from, Action a, ReviewState to) {
        MOVES.computeIfAbsent(from, k -> new EnumMap<>(Action.class)).put(a, to);
    }

    public static ReviewState next(ReviewState from, Action a) {
        ReviewState to = MOVES.getOrDefault(from, Map.of()).get(a);
        if (to == null) {
            throw ApiException.conflict("INVALID_TRANSITION", "This review is " + from + " and cannot be " + verb(a) + " now");
        }
        return to;
    }

    private static String verb(Action a) {
        return switch (a) {
            case SUBMIT -> "submitted";
            case APPROVE_LAST -> "approved";
            case SEND_BACK -> "sent back";
            case ACCEPT -> "accepted";
            case CHALLENGE -> "challenged";
            case EXPIRE -> "finalized";
            case DECIDE -> "decided";
            case REOPEN -> "reopened";
            case CANCEL -> "cancelled";
        };
    }
}
