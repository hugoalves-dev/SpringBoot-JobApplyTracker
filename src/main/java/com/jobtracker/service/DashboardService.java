package com.jobtracker.service;

import com.jobtracker.dto.dashboard.DashboardSummaryResponse;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.service.status.GhostingPolicy;
import com.jobtracker.util.SecurityUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class DashboardService {

    private final ApplicationRepository applicationRepository;
    private final InterviewMetricsService interviewMetricsService;
    private final SecurityUtils securityUtils;
    private final GhostingPolicy ghostingPolicy;

    public DashboardService(ApplicationRepository applicationRepository,
                            InterviewMetricsService interviewMetricsService,
                            SecurityUtils securityUtils,
                            GhostingPolicy ghostingPolicy) {
        this.ghostingPolicy = ghostingPolicy;
        this.applicationRepository = applicationRepository;
        this.interviewMetricsService = interviewMetricsService;
        this.securityUtils = securityUtils;
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary() {
        return getSummary(securityUtils.getCurrentUserId());
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary(UUID userId) {
        long totalApplications = applicationRepository.countByUserIdAndArchivedFalse(userId);

        long waitingResponses = applicationRepository.countWaitingOnCompany(userId);

        long interviewsScheduled = applicationRepository.countByUserIdAndInterviewScheduledTrueAndArchivedFalse(userId);
        long interviewCount = interviewMetricsService.getInterviewCount(userId);

        long overdueFollowUps = applicationRepository.findOverdueByUserId(userId, LocalDateTime.now().minusHours(6), LocalDateTime.now().minusDays(2)).size();

        long dmRemindersEnabled = applicationRepository.countPendingDmRemindersByUserId(userId);

        long toSendLater = applicationRepository.countByUserIdAndStageAndArchivedFalse(userId, ApplicationStage.DRAFT);

        long rejectedCount = applicationRepository.countByUserIdAndOutcomeAndArchivedFalse(userId, ApplicationOutcome.REJECTED);
        long ghostingCount = applicationRepository.countGhosting(userId, ghostingPolicy.cutoff());

        double averageDailyApplications = roundToTwoDecimals(
            applicationRepository.countByUserIdAndApplicationDateSince(userId, LocalDate.now().minusDays(29)) / 30.0
        );
        double averageWeeklyApplications = roundToTwoDecimals(
            applicationRepository.countByUserIdAndApplicationDateSince(userId, LocalDate.now().minusWeeks(11)) / 12.0
        );
        double averageMonthlyApplications = roundToTwoDecimals(
            applicationRepository.countByUserIdAndApplicationDateSince(userId, LocalDate.now().minusMonths(11)) / 12.0
        );

        return new DashboardSummaryResponse(
                totalApplications,
                waitingResponses,
                interviewsScheduled,
                interviewCount,
                overdueFollowUps,
                dmRemindersEnabled,
                toSendLater,
                rejectedCount,
                ghostingCount,
                averageDailyApplications,
                averageWeeklyApplications,
                averageMonthlyApplications
        );
    }

    private double roundToTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
