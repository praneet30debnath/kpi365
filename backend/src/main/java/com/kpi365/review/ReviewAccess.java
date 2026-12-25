package com.kpi365.review;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The one place that decides how a viewer relates to a review (spec §6.1–6.2), and so what they may see.
 * Runs inside the caller's tenant-scoped transaction.
 */
@ApplicationScoped
public class ReviewAccess {

    public enum Role { EMPLOYEE, RATER, APPROVER, SKIP_LEVEL, ANCESTOR, ADMIN, NONE }

    private static final Set<ReviewState> SHOWN_TO_EMPLOYEE = EnumSet.of(ReviewState.RATED, ReviewState.DISPUTED, ReviewState.FINAL);

    @Inject EntityManager em;

    @Transactional(Transactional.TxType.MANDATORY)
    public Set<Role> rolesOf(Review r, UUID viewer, boolean viewerIsAdmin) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        boolean isEmployee = viewer.equals(r.employeeId);
        if (isEmployee) roles.add(Role.EMPLOYEE);
        if (viewer.equals(r.raterId)) roles.add(Role.RATER);
        if (ApprovalStep.count("reviewId = ?1 and round = ?2 and approverId = ?3", r.id, r.round, viewer) > 0) {
            roles.add(Role.APPROVER);
        }
        if (Dispute.count("reviewId = ?1 and round = ?2 and skipLevelId = ?3", r.id, r.round, viewer) > 0) {
            roles.add(Role.SKIP_LEVEL);
        }
        if (!isEmployee && ancestorsOf(r.employeeId, r.companyId).contains(viewer)) roles.add(Role.ANCESTOR);
        if (viewerIsAdmin && !isEmployee) roles.add(Role.ADMIN);
        if (roles.isEmpty()) roles.add(Role.NONE);
        return roles;
    }

    /** Marks, scores, comments, approvals and disputes. The employee and their wider management only from RATED. */
    public static boolean marksVisible(Set<Role> roles, ReviewState state) {
        if (roles.contains(Role.RATER) || roles.contains(Role.APPROVER) || roles.contains(Role.SKIP_LEVEL)
                || roles.contains(Role.ADMIN)) {
            return true;
        }
        return (roles.contains(Role.EMPLOYEE) || roles.contains(Role.ANCESTOR)) && SHOWN_TO_EMPLOYEE.contains(state);
    }

    /** Everyone above {@code employee} in the current hierarchy. */
    @Transactional(Transactional.TxType.MANDATORY)
    @SuppressWarnings("unchecked")
    public Set<UUID> ancestorsOf(UUID employee, UUID companyId) {
        List<UUID> ids = em.createNativeQuery("""
                        with recursive up(id) as (
                            select manager_id from app_user where id = :e and company_id = :c
                            union
                            select u.manager_id from app_user u join up on u.id = up.id
                            where u.company_id = :c and u.manager_id is not null)
                        select id from up where id is not null""", UUID.class)
                .setParameter("e", employee).setParameter("c", companyId).getResultList();
        return new HashSet<>(ids);
    }

    /** Everyone below {@code manager} (direct and indirect reports). */
    @Transactional(Transactional.TxType.MANDATORY)
    @SuppressWarnings("unchecked")
    public Set<UUID> subtreeOf(UUID manager, UUID companyId) {
        List<UUID> ids = em.createNativeQuery("""
                        with recursive down(id) as (
                            select id from app_user where manager_id = :m and company_id = :c
                            union
                            select u.id from app_user u join down on u.manager_id = down.id where u.company_id = :c)
                        select id from down""", UUID.class)
                .setParameter("m", manager).setParameter("c", companyId).getResultList();
        return new HashSet<>(ids);
    }
}
