package com.kpi365.review;

import com.kpi365.common.ApiException;
import com.kpi365.review.Workflow.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.kpi365.review.ReviewState.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowTest {

    static final List<Object[]> TABLE = List.of(
            new Object[]{DRAFT, Action.SUBMIT, IN_APPROVAL},
            new Object[]{IN_APPROVAL, Action.APPROVE_LAST, RATED},
            new Object[]{IN_APPROVAL, Action.SEND_BACK, DRAFT},
            new Object[]{RATED, Action.ACCEPT, FINAL},
            new Object[]{RATED, Action.EXPIRE, FINAL},
            new Object[]{RATED, Action.CHALLENGE, DISPUTED},
            new Object[]{DISPUTED, Action.DECIDE, FINAL},
            new Object[]{FINAL, Action.REOPEN, DRAFT},
            new Object[]{DRAFT, Action.CANCEL, CANCELLED},
            new Object[]{IN_APPROVAL, Action.CANCEL, CANCELLED},
            new Object[]{RATED, Action.CANCEL, CANCELLED},
            new Object[]{DISPUTED, Action.CANCEL, CANCELLED});

    static Stream<Arguments> allowed() {
        return TABLE.stream().map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("allowed")
    void allowedTransitions(ReviewState from, Action a, ReviewState to) {
        assertEquals(to, Workflow.next(from, a));
    }

    @Test
    void everyOtherPair_isInvalidTransition() {
        Set<String> allowed = new HashSet<>();
        for (Object[] row : TABLE) allowed.add(row[0] + "/" + row[1]);
        int checked = 0;
        for (ReviewState s : ReviewState.values()) {
            for (Action a : Action.values()) {
                if (allowed.contains(s + "/" + a)) continue;
                ApiException e = assertThrows(ApiException.class, () -> Workflow.next(s, a), s + "/" + a);
                assertEquals(409, e.status());
                assertEquals("INVALID_TRANSITION", e.code());
                checked++;
            }
        }
        assertEquals(6 * 9 - TABLE.size(), checked);
    }

    @Test
    void finalAndCancelled_cannotBeCancelled() {
        assertThrows(ApiException.class, () -> Workflow.next(FINAL, Action.CANCEL));
        assertThrows(ApiException.class, () -> Workflow.next(CANCELLED, Action.CANCEL));
    }
}
