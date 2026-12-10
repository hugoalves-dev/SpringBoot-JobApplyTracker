package com.jobtracker.repository;

import com.jobtracker.dto.application.ApplicationFilter;
import com.jobtracker.dto.export.ExportFilters;
import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.status.StatusFilterTranslator;
import java.time.LocalDateTime;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Single source of truth for the job-application query predicates.
 *
 * <p>Both the listing endpoint and the export module build their queries here, so an export can
 * never see rows the listing would hide — every specification is anchored on the owning user.
 */
public final class ApplicationSpecifications {

    /** Pseudo-status the API uses for drafts, persisted as a {@code NULL} status. */
    public static final String TO_SEND_LATER_STATUS = "TO_SEND_LATER";

    private ApplicationSpecifications() {
    }

    /** Predicates used by {@code GET /api/v1/applications}. Archived defaults to {@code false}. */
    public static Specification<JobApplication> forFilter(UUID userId, ApplicationFilter filter, LocalDateTime ghostingCutoff) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("user").get("id"), userId));
            predicates.add(cb.equal(root.get("archived"),
                    filter.archived() != null ? filter.archived() : Boolean.FALSE));

            addSearch(predicates, cb, root, filter.search());

            if (StringUtils.hasText(filter.status())) {
                predicates.add(statusPredicate(cb, root, filter.status(), ghostingCutoff));
            }
            if (filter.stage() != null) {
                predicates.add(cb.equal(root.get("stage"), filter.stage()));
            }
            if (filter.outcome() != null) {
                predicates.add(cb.equal(root.get("outcome"), filter.outcome()));
            }
            if (Boolean.TRUE.equals(filter.ghosting())) {
                predicates.add(ghosting(cb, root, ghostingCutoff));
            }

            addLike(predicates, cb, root, "vacancyName", filter.vacancyName());
            addLike(predicates, cb, root, "recruiterName", filter.recruiterName());
            addLike(predicates, cb, root, "organization", filter.organization());
            addLike(predicates, cb, root, "note", filter.note());
            addLike(predicates, cb, root, "platform", filter.platform());

            addApplicationDateRange(predicates, cb, root,
                    filter.applicationDateFrom(), filter.applicationDateTo());

            if (filter.nextStepDateFrom() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("nextStepDateTime"),
                        filter.nextStepDateFrom().atStartOfDay()));
            }
            if (filter.nextStepDateTo() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("nextStepDateTime"),
                        filter.nextStepDateTo().atTime(LocalTime.MAX)));
            }

            if (filter.interviewScheduled() != null) {
                predicates.add(cb.equal(root.get("interviewScheduled"), filter.interviewScheduled()));
            }
            if (filter.recruiterDmReminderEnabled() != null) {
                predicates.add(cb.equal(root.get("recruiterDmReminderEnabled"), filter.recruiterDmReminderEnabled()));
            }
            if (filter.rhAcceptedConnection() != null) {
                predicates.add(cb.equal(root.get("rhAcceptedConnection"), filter.rhAcceptedConnection()));
            }
            if (filter.toSendLater() != null) {
                predicates.add(cb.equal(root.get("toSendLater"), filter.toSendLater()));
            }

            if (filter.interviewCountMin() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("interviewCount"), filter.interviewCountMin()));
            }
            if (filter.interviewCountMax() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("interviewCount"), filter.interviewCountMax()));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * Predicates used by the export module. The only intentional difference from
     * {@link #forFilter} is the archive default: an export with {@code archived = null} covers both
     * active and archived applications, because an export is a backup of everything the user owns.
     */
    public static Specification<JobApplication> forExport(UUID userId, ExportFilters filters, LocalDateTime ghostingCutoff) {
        ExportFilters safeFilters = filters != null ? filters : ExportFilters.empty();
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("user").get("id"), userId));

            if (safeFilters.archived() != null) {
                predicates.add(cb.equal(root.get("archived"), safeFilters.archived()));
            }

            addSearch(predicates, cb, root, safeFilters.search());

            List<String> statuses = safeFilters.status() == null ? List.of() : safeFilters.status().stream()
                    .filter(StringUtils::hasText)
                    .toList();
            if (!statuses.isEmpty()) {
                Predicate[] statusPredicates = statuses.stream()
                        .map(status -> statusPredicate(cb, root, status, ghostingCutoff))
                        .toArray(Predicate[]::new);
                predicates.add(cb.or(statusPredicates));
            }

            if (safeFilters.stage() != null && !safeFilters.stage().isEmpty()) {
                predicates.add(root.get("stage").in(safeFilters.stage()));
            }
            if (safeFilters.outcome() != null && !safeFilters.outcome().isEmpty()) {
                predicates.add(root.get("outcome").in(safeFilters.outcome()));
            }
            if (Boolean.TRUE.equals(safeFilters.ghosting())) {
                predicates.add(ghosting(cb, root, ghostingCutoff));
            }

            addLike(predicates, cb, root, "organization", safeFilters.organization());
            addLike(predicates, cb, root, "platform", safeFilters.platform());

            addApplicationDateRange(predicates, cb, root,
                    safeFilters.applicationDateFrom(), safeFilters.applicationDateTo());

            if (safeFilters.interviewScheduled() != null) {
                predicates.add(cb.equal(root.get("interviewScheduled"), safeFilters.interviewScheduled()));
            }
            if (safeFilters.toSendLater() != null) {
                predicates.add(cb.equal(root.get("toSendLater"), safeFilters.toSendLater()));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private static Predicate statusPredicate(CriteriaBuilder cb, Root<JobApplication> root, String status,
                                             LocalDateTime ghostingCutoff) {
        StatusFilterTranslator.Target target = StatusFilterTranslator.translate(status);
        return switch (target.kind()) {
            case DRAFT -> cb.equal(root.get("stage"), ApplicationStage.DRAFT);
            case GHOSTING -> ghosting(cb, root, ghostingCutoff);
            case STAGE -> cb.and(cb.equal(root.get("stage"), target.stage()), cb.isNull(root.get("outcome")));
            case OUTCOME -> cb.equal(root.get("outcome"), target.outcome());
            case LEGACY -> cb.and(cb.isNull(root.get("stage")), cb.equal(root.get("legacyStatus"), target.legacy()));
        };
    }

    /**
     * Orders by funnel position (DRAFT first) instead of the enum name; unconverted records come last. Ties fall back
     * to newest first so paging stays stable. The pageable must be unsorted, or its sort replaces this one.
     */
    public static Specification<JobApplication> orderedByStage(Specification<JobApplication> spec, boolean ascending) {
        return (root, query, cb) -> {
            CriteriaBuilder.SimpleCase<ApplicationStage, Integer> position = cb.selectCase(root.get("stage"));
            for (ApplicationStage stage : ApplicationStage.values()) {
                position.when(stage, stage.ordinal());
            }
            Expression<Integer> rank = position.otherwise(ApplicationStage.values().length);
            query.orderBy(ascending ? cb.asc(rank) : cb.desc(rank), cb.desc(root.get("createdAt")), cb.asc(root.get("id")));
            return spec.toPredicate(root, query, cb);
        };
    }

    /** Same terms as {@code GhostingPolicy#isGhosting}. */
    private static Predicate ghosting(CriteriaBuilder cb, Root<JobApplication> root, LocalDateTime cutoff) {
        return cb.and(
                cb.isFalse(root.get("archived")),
                cb.isNotNull(root.get("stage")),
                cb.notEqual(root.get("stage"), ApplicationStage.DRAFT),
                cb.isNull(root.get("outcome")),
                cb.or(cb.isNull(root.get("waitingOn")), cb.notEqual(root.get("waitingOn"), WaitingOn.CANDIDATE)),
                cb.lessThan(root.get("updatedAt"), cutoff));
    }

    /** Global free-text search: match the query against every meaningful text column. */
    private static void addSearch(List<Predicate> predicates, CriteriaBuilder cb,
                                  Root<JobApplication> root, String search) {
        if (!StringUtils.hasText(search)) {
            return;
        }
        String like = "%" + search.trim().toLowerCase() + "%";
        predicates.add(cb.or(
                cb.like(cb.lower(root.get("vacancyName")), like),
                cb.like(cb.lower(root.get("recruiterName")), like),
                cb.like(cb.lower(root.get("organization")), like),
                cb.like(cb.lower(root.get("note")), like),
                cb.like(cb.lower(root.get("platform")), like),
                cb.like(cb.lower(root.get("status")), like),
                cb.like(cb.lower(root.get("legacyStatus")), like),
                cb.like(cb.lower(root.get("stage").as(String.class)), like),
                cb.like(cb.lower(root.get("outcome").as(String.class)), like)
        ));
    }

    private static void addApplicationDateRange(List<Predicate> predicates, CriteriaBuilder cb,
                                                Root<JobApplication> root,
                                                java.time.LocalDate from, java.time.LocalDate to) {
        if (from != null) {
            predicates.add(cb.greaterThanOrEqualTo(root.get("applicationDate"), from));
        }
        if (to != null) {
            predicates.add(cb.lessThanOrEqualTo(root.get("applicationDate"), to));
        }
    }

    private static void addLike(List<Predicate> predicates, CriteriaBuilder cb,
                                Root<JobApplication> root, String field, String value) {
        if (StringUtils.hasText(value)) {
            predicates.add(cb.like(cb.lower(root.get(field)), "%" + value.trim().toLowerCase() + "%"));
        }
    }
}
