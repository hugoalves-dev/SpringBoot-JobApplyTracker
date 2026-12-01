package com.jobtracker.integration;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.User;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.status.StageState;
import org.springframework.jdbc.core.JdbcTemplate;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class ApplicationRepositoryIT extends AbstractIntegrationTest {

    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setName("Test User");
        user.setEmail("repotest@example.com");
        user.setPasswordHash("hashed");
        user = userRepository.save(user);
    }

    @Test
    void save_shouldPersistApplication() {
        JobApplication app = buildApp("Backend Engineer", user);
        JobApplication saved = applicationRepository.save(app);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getVacancyName()).isEqualTo("Backend Engineer");
    }

    @Test
    void findByIdAndUserId_shouldReturnApp_whenExists() {
        JobApplication app = applicationRepository.save(buildApp("Frontend Dev", user));
        Optional<JobApplication> result = applicationRepository.findByIdAndUserId(app.getId(), user.getId());
        assertThat(result).isPresent();
        assertThat(result.get().getVacancyName()).isEqualTo("Frontend Dev");
    }

    @Test
    void findByIdAndUserId_shouldReturnEmpty_whenWrongUser() {
        JobApplication app = applicationRepository.save(buildApp("Frontend Dev", user));
        Optional<JobApplication> result = applicationRepository.findByIdAndUserId(app.getId(), UUID.randomUUID());
        assertThat(result).isEmpty();
    }

    @Test
    void countByUserIdAndArchivedFalse_shouldReturnCorrectCount() {
        applicationRepository.save(buildApp("App 1", user));
        applicationRepository.save(buildApp("App 2", user));
        long count = applicationRepository.countByUserIdAndArchivedFalse(user.getId());
        assertThat(count).isEqualTo(2);
    }

    @Test
    void findUpcomingByUserId_shouldReturnDmRemindersWithinFirst6Hours() {
        JobApplication app = buildApp("Upcoming", user);
        app.setRecruiterDmReminderEnabled(true);
        applicationRepository.save(app);

        var threshold = LocalDateTime.now().minusHours(6);
        var results = applicationRepository.findUpcomingByUserId(user.getId(), threshold);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getVacancyName()).isEqualTo("Upcoming");
    }

    @Test
    void findOverdueByUserId_shouldReturnDmRemindersAfter6Hours() {
        JobApplication app = buildApp("Overdue", user);
        app.setRecruiterDmReminderEnabled(true);
        applicationRepository.save(app);

        var threshold = LocalDateTime.now().plusHours(1);
        var expireThreshold = LocalDateTime.now().minusDays(7);
        var results = applicationRepository.findOverdueByUserId(user.getId(), threshold, expireThreshold);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getVacancyName()).isEqualTo("Overdue");
    }

    @Test
    void reminderQueries_shouldIgnoreApplicationsMarkedToSendLater() {
        JobApplication sendLater = buildApp("Send Later", user);
        sendLater.setStatus(null);
        sendLater.applyStage(new StageState(ApplicationStage.DRAFT, null, null));
        sendLater.setRecruiterDmReminderEnabled(true);
        applicationRepository.save(sendLater);

        var threshold = LocalDateTime.now().minusHours(6);
        var expireThreshold = LocalDateTime.now().minusDays(7);

        assertThat(applicationRepository.findUpcomingByUserId(user.getId(), threshold)).isEmpty();
        assertThat(applicationRepository.findOverdueByUserId(user.getId(), threshold, expireThreshold)).isEmpty();
        assertThat(applicationRepository.countPendingDmRemindersByUserId(user.getId())).isZero();
    }

    @Test
    void findAll_pageable_shouldReturnPaged() {
        for (int i = 0; i < 5; i++) {
            applicationRepository.save(buildApp("App " + i, user));
        }
        Page<JobApplication> page = applicationRepository.findAll(PageRequest.of(0, 3));
        assertThat(page.getContent()).hasSize(3);
        assertThat(page.getTotalElements()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void dashboardCountsReadTheStageModel() {
        save(new StageState(ApplicationStage.DRAFT, null, null));
        save(new StageState(ApplicationStage.APPLIED, null, WaitingOn.COMPANY));
        save(new StageState(ApplicationStage.ASSESSMENT, null, WaitingOn.CANDIDATE));
        save(new StageState(ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null));
        save(new StageState(ApplicationStage.OFFER, ApplicationOutcome.ROLE_CANCELLED, null));
        JobApplication stale = save(new StageState(ApplicationStage.APPLIED, null, null));
        JobApplication legacy = buildApp("Legacy", user);
        legacy.setLegacyStatus("garbage");
        legacy = applicationRepository.saveAndFlush(legacy);
        jdbcTemplate.update("UPDATE job_applications SET updated_at = ? WHERE id IN (?, ?)",
                LocalDateTime.now().minusDays(45), stale.getId(), legacy.getId());

        UUID userId = user.getId();
        assertThat(applicationRepository.countByUserIdAndArchivedFalse(userId)).isEqualTo(7);
        assertThat(applicationRepository.countByUserIdAndToSendLaterTrueAndArchivedFalse(userId)).isEqualTo(1);
        assertThat(applicationRepository.countByUserIdAndOutcomeAndArchivedFalse(userId, ApplicationOutcome.REJECTED)).isEqualTo(1);
        assertThat(applicationRepository.countWaitingOnCompany(userId)).isEqualTo(2);
        assertThat(applicationRepository.countGhosting(userId, LocalDateTime.now().minusDays(30))).isEqualTo(1);
    }

    @Test
    void dmRemindersIncludeStageOnlyRecordsAndExcludeDrafts() {
        JobApplication sent = save(new StageState(ApplicationStage.APPLIED, null, null));
        sent.setRecruiterDmReminderEnabled(true);
        applicationRepository.save(sent);
        JobApplication draft = save(new StageState(ApplicationStage.DRAFT, null, null));
        draft.setRecruiterDmReminderEnabled(true);
        applicationRepository.save(draft);

        assertThat(applicationRepository.countPendingDmRemindersByUserId(user.getId())).isEqualTo(1);
        assertThat(applicationRepository.findUpcomingByUserId(user.getId(), LocalDateTime.now().minusHours(6)))
                .extracting(JobApplication::getId).containsExactly(sent.getId());
    }

    private JobApplication save(StageState state) {
        JobApplication app = buildApp("Stage " + state.stage(), user);
        app.setStatus(null);
        app.applyStage(state);
        return applicationRepository.saveAndFlush(app);
    }

    private JobApplication buildApp(String vacancyName, User user) {
        JobApplication app = new JobApplication();
        app.setVacancyName(vacancyName);
        app.setOrganization("HR");
        app.setStatus("RH");
        app.setApplicationDate(LocalDate.now().minusDays(1));
        app.setUser(user);
        return app;
    }
}
