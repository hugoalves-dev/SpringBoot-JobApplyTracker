package com.jobtracker.unit;

import com.jobtracker.dto.application.*;
import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.User;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import org.mockito.ArgumentCaptor;
import com.jobtracker.dto.application.UpdateStageRequest;
import com.jobtracker.service.status.GhostingPolicy;
import com.jobtracker.service.status.StageState;
import com.jobtracker.exception.BadRequestException;
import com.jobtracker.exception.ResourceNotFoundException;
import com.jobtracker.mapper.ApplicationMapper;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.ApplicationStatusRepository;
import com.jobtracker.repository.InterviewEventRepository;
import com.jobtracker.service.ApplicationService;
import com.jobtracker.service.GamificationService;
import com.jobtracker.service.InterviewMetricsService;
import com.jobtracker.util.SecurityUtils;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;

@ExtendWith(MockitoExtension.class)
class ApplicationServiceTest {

    private static final UUID USER_UUID  = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID APP_UUID   = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID OTHER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000099");

    @Mock private ApplicationRepository applicationRepository;
    @Mock private ApplicationStatusRepository applicationStatusRepository;
    @Mock private InterviewEventRepository interviewEventRepository;
    @Mock private ApplicationMapper applicationMapper;
    @Mock private GamificationService gamificationService;
    @Mock private InterviewMetricsService interviewMetricsService;
    @Mock private SecurityUtils securityUtils;
    @Mock(answer = RETURNS_DEEP_STUBS) private Tracer tracer;

    @org.mockito.Spy
    private GhostingPolicy ghostingPolicy = new GhostingPolicy(java.time.Clock.systemDefaultZone(), 30);

    @InjectMocks
    private ApplicationService applicationService;

    private User user;
    private JobApplication app;
    private ApplicationResponse response;

    @BeforeEach
    void setUp() {
        user = buildUser(USER_UUID, "user@example.com");
        app = buildApplication(APP_UUID, user);
        response = buildApplicationResponse(APP_UUID);
    }

    @Test
    void create_shouldSaveAndReturnResponse() {
        ApplicationRequest request = buildRequest();
        when(securityUtils.getCurrentUser()).thenReturn(user);
        when(applicationRepository.save(any(JobApplication.class))).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        ApplicationResponse result = applicationService.create(request);
        assertThat(result.id()).isEqualTo(APP_UUID);
        verify(applicationRepository).save(any(JobApplication.class));
        verify(interviewMetricsService).recordStageTransition(app, null, ApplicationStage.APPLIED);
        verify(gamificationService).onApplicationCreated(app);
    }

    @Test
    void getById_shouldReturnApplication_whenFoundAndBelongsToUser() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationMapper.toResponse(app)).thenReturn(response);

        ApplicationResponse result = applicationService.getById(APP_UUID);
        assertThat(result.id()).isEqualTo(APP_UUID);
    }

    @Test
    void getById_shouldThrow_whenNotFound() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(OTHER_UUID, USER_UUID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> applicationService.getById(OTHER_UUID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void update_shouldUpdateAndReturnResponse() {
        ApplicationRequest request = buildRequest();
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        ApplicationResponse result = applicationService.update(APP_UUID, request);
        assertThat(result).isNotNull();
        verify(gamificationService).onApplicationUpdated(eq(app), eq(ApplicationStage.APPLIED), eq(false), eq("Follow up this week"));
        verify(interviewMetricsService).recordStageTransition(app, ApplicationStage.APPLIED, ApplicationStage.APPLIED);
    }

    @Test
    void updateStatus_shouldUpdateStatus() {
        UpdateStatusRequest statusRequest = new UpdateStatusRequest("RH");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        ApplicationResponse result = applicationService.updateStatus(APP_UUID, statusRequest);
        assertThat(result).isNotNull();
        assertThat(app.getStatus()).isEqualTo("RH");
        verify(interviewMetricsService).recordStageTransition(app, ApplicationStage.APPLIED, ApplicationStage.APPLIED);
        verify(gamificationService).onApplicationStageUpdated(app, ApplicationStage.APPLIED);
    }

    @Test
    void updateStatus_shouldNotChangeArchiveState() {
        LocalDateTime archivedAt = LocalDateTime.now().minusDays(1);
        app.setArchived(true);
        app.setArchivedAt(archivedAt);
        UpdateStatusRequest statusRequest = new UpdateStatusRequest("Rejected");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.updateStatus(APP_UUID, statusRequest);

        assertThat(app.getStatus()).isEqualTo("Rejected");
        assertThat(app.isArchived()).isTrue();
        assertThat(app.getArchivedAt()).isEqualTo(archivedAt);
    }

    @Test
    void updateStatus_shouldClearApplicationDate_whenMarkedToSendLater() {
        UpdateStatusRequest statusRequest = new UpdateStatusRequest(null);
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.updateStatus(APP_UUID, statusRequest);

        assertThat(app.getStatus()).isNull();
        assertThat(app.getApplicationDate()).isNull();
    }

    @Test
    void updateStatus_shouldThrow_whenInvalidStatus() {
        UpdateStatusRequest statusRequest = new UpdateStatusRequest("INVALID_STATUS");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));

        assertThatThrownBy(() -> applicationService.updateStatus(APP_UUID, statusRequest))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot be converted");
    }

    @Test
    void updateReminder_shouldToggleReminder() {
        UpdateReminderRequest reminderRequest = new UpdateReminderRequest(true);
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.updateReminder(APP_UUID, reminderRequest);
        assertThat(app.isRecruiterDmReminderEnabled()).isTrue();
    }

    @Test
    void update_shouldClearApplicationDate_whenMarkedToSendLater() {
        ApplicationRequest request = new ApplicationRequest(
                "Software Engineer",
                "Recruiter",
                "HR",
                "https://example.com/job",
                LocalDate.now(),
                false,
                false,
                null,
                null,
                false,
                "Follow up this week",
                null,
                null
        );
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.update(APP_UUID, request);

        assertThat(app.getStatus()).isNull();
        assertThat(app.getApplicationDate()).isNull();
    }

    @Test
    void archive_shouldArchiveApplication() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.archive(APP_UUID);
        verify(applicationRepository).save(app);
        assertThat(app.isArchived()).isTrue();
        assertThat(app.getArchivedAt()).isNotNull();
    }

    @Test
    void restore_shouldRestoreApplicationWithoutChangingStatus() {
        app.setArchived(true);
        app.setArchivedAt(LocalDateTime.now().minusDays(1));
        app.setStatus("Rejected");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.restore(APP_UUID);

        assertThat(app.isArchived()).isFalse();
        assertThat(app.getArchivedAt()).isNull();
        assertThat(app.getStatus()).isEqualTo("Rejected");
        verify(applicationRepository).save(app);
    }

    @Test
    void patch_shouldRestoreArchivedApplicationWithoutChangingStatus() {
        app.setArchived(true);
        app.setArchivedAt(LocalDateTime.now().minusDays(1));
        app.setStatus("Rejected");
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(false);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isArchived()).isFalse();
        assertThat(app.getArchivedAt()).isNull();
        assertThat(app.getStatus()).isEqualTo("Rejected");
        verify(applicationRepository).save(app);
    }

    @Test
    void patch_shouldArchiveAndStampArchivedAt() {
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(true);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isArchived()).isTrue();
        assertThat(app.getArchivedAt()).isNotNull();
    }

    @Test
    void patch_archivingAlreadyArchivedApplication_keepsOriginalArchivedAt() {
        LocalDateTime originalArchivedAt = LocalDateTime.now().minusDays(3);
        app.setArchived(true);
        app.setArchivedAt(originalArchivedAt);
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(true);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isArchived()).isTrue();
        assertThat(app.getArchivedAt()).isEqualTo(originalArchivedAt);
    }

    @Test
    void patch_restoringActiveApplication_isIdempotent() {
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(false);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isArchived()).isFalse();
        assertThat(app.getArchivedAt()).isNull();
    }

    @Test
    void patch_shouldLeaveOmittedFieldsUnchanged() {
        app.setRecruiterName("Original Recruiter");
        app.setPlatform("LinkedIn");
        app.setInterviewScheduled(true);
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setNote("Updated note");

        applicationService.patch(APP_UUID, request);

        assertThat(app.getNote()).isEqualTo("Updated note");
        assertThat(app.getVacancyName()).isEqualTo("Software Engineer");
        assertThat(app.getRecruiterName()).isEqualTo("Original Recruiter");
        assertThat(app.getPlatform()).isEqualTo("LinkedIn");
        assertThat(app.isInterviewScheduled()).isTrue();
        assertThat(app.getStatus()).isEqualTo("RH");
        assertThat(app.getApplicationDate()).isEqualTo(LocalDate.now());
    }

    @Test
    void patch_shouldValidateStatusAgainstRepository() {
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus("Technical Test");

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStatus()).isEqualTo("Technical Test");
        verify(interviewMetricsService).recordStageTransition(app, ApplicationStage.APPLIED, ApplicationStage.ASSESSMENT);
    }

    @Test
    void create_withExplicitStage_storesOnlyADisplayLegacyLabel() {
        when(securityUtils.getCurrentUser()).thenReturn(user);
        when(applicationRepository.save(any(JobApplication.class))).thenAnswer(invocation -> invocation.getArgument(0));

        applicationService.create(stageRequest(ApplicationStage.APPLIED, LocalDate.now()));

        ArgumentCaptor<JobApplication> saved = ArgumentCaptor.forClass(JobApplication.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getStage()).isEqualTo(ApplicationStage.APPLIED);
        assertThat(saved.getValue().getStatus()).isEqualTo("RH");
        assertThat(saved.getValue().isToSendLater()).isFalse();
    }

    @Test
    void create_withLegacyRh_storesStageAndKeepsTheLegacyValue() {
        when(securityUtils.getCurrentUser()).thenReturn(user);
        when(applicationRepository.save(any(JobApplication.class))).thenAnswer(invocation -> invocation.getArgument(0));

        applicationService.create(buildRequest());

        ArgumentCaptor<JobApplication> saved = ArgumentCaptor.forClass(JobApplication.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getStage()).isEqualTo(ApplicationStage.APPLIED);
        assertThat(saved.getValue().getStatus()).isEqualTo("RH");
    }

    @Test
    void patch_noteOnly_onUnconvertedRecord_isRejected() {
        makeUnconverted("garbage");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setNote("new note");

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("legacy status");
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void archiveOnlyPatch_onUnconvertedRecord_succeeds() {
        makeUnconverted("garbage");
        stubPatchLookup();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(true);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isArchived()).isTrue();
        assertThat(app.getStage()).isNull();
        assertThat(app.getLegacyStatus()).isEqualTo("garbage");
    }

    @Test
    void markDmSentAndReminder_onUnconvertedRecord_succeed() {
        makeUnconverted("garbage");
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);

        applicationService.updateReminder(APP_UUID, new UpdateReminderRequest(true));
        applicationService.markDmSent(APP_UUID, new MarkDmSentRequest());

        assertThat(app.isRecruiterDmReminderEnabled()).isTrue();
        assertThat(app.getStage()).isNull();
    }

    @Test
    void patch_clearingApplicationDate_onOpenStage_isRejected() {
        app.applyStage(new StageState(ApplicationStage.APPLIED, null, null));
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setApplicationDate(null);

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("applicationDate");
    }

    @Test
    void updateStage_toDraft_clearsTheDate() {
        app.applyStage(new StageState(ApplicationStage.APPLIED, null, null));
        stubPatchLookup();

        applicationService.updateStage(APP_UUID, new UpdateStageRequest(ApplicationStage.DRAFT, null, null));

        assertThat(app.getStage()).isEqualTo(ApplicationStage.DRAFT);
        assertThat(app.getApplicationDate()).isNull();
        assertThat(app.isToSendLater()).isTrue();
        assertThat(app.getStatus()).isNull();
    }

    @Test
    void updateStage_resolvesAnUnconvertedRecord() {
        makeUnconverted("Approved?");
        stubPatchLookup();

        applicationService.updateStage(APP_UUID,
                new UpdateStageRequest(ApplicationStage.OFFER, ApplicationOutcome.HIRED, null));

        assertThat(app.getStage()).isEqualTo(ApplicationStage.OFFER);
        assertThat(app.getOutcome()).isEqualTo(ApplicationOutcome.HIRED);
        assertThat(app.getLegacyStatus()).isNull();
    }

    @Test
    void stageWrite_leavesADisplayOnlyLegacyLabelThatTheOldFormEchoesBackSafely() {
        stubPatchLookup();
        applicationService.updateStage(APP_UUID, new UpdateStageRequest(ApplicationStage.OFFER, ApplicationOutcome.HIRED, null));
        assertThat(app.getStatus()).isEqualTo("Approved");

        applicationService.update(APP_UUID, new ApplicationRequest("Software Engineer", "Recruiter", "HR",
                "https://example.com/job", LocalDate.now(), false, false, null, app.getStatus(), false,
                "edited note", null, null));

        assertThat(app.getStage()).isEqualTo(ApplicationStage.OFFER);
        assertThat(app.getOutcome()).isEqualTo(ApplicationOutcome.HIRED);
        assertThat(app.getNote()).isEqualTo("edited note");
    }

    @Test
    void update_withOutcomeButNoStage_keepsTheCurrentStage() {
        app.applyStage(new StageState(ApplicationStage.ASSESSMENT, null, null));
        stubPatchLookup();

        applicationService.update(APP_UUID, new ApplicationRequest("Software Engineer", "Recruiter", "HR",
                "https://example.com/job", LocalDate.now(), false, false, null, null, false, "n", null, null,
                null, ApplicationOutcome.REJECTED, null));

        assertThat(app.getStage()).isEqualTo(ApplicationStage.ASSESSMENT);
        assertThat(app.getOutcome()).isEqualTo(ApplicationOutcome.REJECTED);
        assertThat(app.getApplicationDate()).isNotNull();
    }

    @Test
    void create_withOutcomeButNoStage_isRejected() {
        assertThatThrownBy(() -> applicationService.create(new ApplicationRequest("Software Engineer", "Recruiter",
                "HR", null, LocalDate.now(), false, false, null, null, false, null, null, null,
                null, ApplicationOutcome.REJECTED, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("stage");
    }

    @Test
    void patch_reminderOnly_onUnconvertedRecord_succeeds() {
        makeUnconverted("garbage");
        stubPatchLookup();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setRecruiterDmReminderEnabled(true);

        applicationService.patch(APP_UUID, request);

        assertThat(app.isRecruiterDmReminderEnabled()).isTrue();
        assertThat(app.getStage()).isNull();
        assertThat(app.getLegacyStatus()).isEqualTo("garbage");
    }

    @Test
    void patch_legacyRejected_onDraftWithoutDate_isRejected() {
        app.applyStage(new StageState(ApplicationStage.DRAFT, null, null));
        app.setStatus(null);
        stubLookupOnly();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus("Rejected");

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot be rejected");
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void updateStatus_legacyRejected_onDraftWithoutDate_isRejected() {
        app.applyStage(new StageState(ApplicationStage.DRAFT, null, null));
        app.setStatus(null);
        stubLookupOnly();

        assertThatThrownBy(() -> applicationService.updateStatus(APP_UUID, new UpdateStatusRequest("Rejected")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot be rejected");
    }

    @Test
    void patch_noteOnly_onConvertedRecordWithoutDate_explainsWhy() {
        app.applyStage(new StageState(ApplicationStage.OFFER, ApplicationOutcome.HIRED, null));
        app.setApplicationDate(null);
        stubLookupOnly();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setNote("new note");

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("at stage OFFER but has no applicationDate stored");
    }

    @Test
    void patch_toDraft_onClosedRecord_asksForOutcomeNull() {
        app.applyStage(new StageState(ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null));
        stubLookupOnly();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStage(ApplicationStage.DRAFT);

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("closed as REJECTED")
                .hasMessageContaining("\"outcome\": null");
    }

    @Test
    void patch_toDraftWithOutcomeNull_onClosedRecord_reopensAsDraft() {
        app.applyStage(new StageState(ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null));
        stubPatchLookup();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStage(ApplicationStage.DRAFT);
        request.setOutcome(null);

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStage()).isEqualTo(ApplicationStage.DRAFT);
        assertThat(app.getOutcome()).isNull();
        assertThat(app.getApplicationDate()).isNull();
    }

    @Test
    void patch_applicationDateOnly_onDraft_isRejected() {
        app.applyStage(new StageState(ApplicationStage.DRAFT, null, null));
        stubLookupOnly();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setApplicationDate(LocalDate.now());

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("A DRAFT has no applicationDate");
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void patch_applicationDateWithStage_onDraft_marksItAsSent() {
        app.applyStage(new StageState(ApplicationStage.DRAFT, null, null));
        stubPatchLookup();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStage(ApplicationStage.APPLIED);
        request.setApplicationDate(LocalDate.now());

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStage()).isEqualTo(ApplicationStage.APPLIED);
        assertThat(app.getApplicationDate()).isEqualTo(LocalDate.now());
    }

    @Test
    void delete_unconvertedRecord_succeeds() {
        makeUnconverted("garbage");
        stubLookupOnly();

        applicationService.delete(APP_UUID);

        verify(applicationRepository).delete(app);
    }

    @Test
    void archiveAndRestore_unconvertedRecord_keepItUnconverted() {
        makeUnconverted("garbage");
        stubPatchLookup();

        applicationService.archive(APP_UUID);
        assertThat(app.isArchived()).isTrue();
        applicationService.restore(APP_UUID);

        assertThat(app.isArchived()).isFalse();
        assertThat(app.getStage()).isNull();
        assertThat(app.getLegacyStatus()).isEqualTo("garbage");
    }

    @SuppressWarnings("unchecked")
    @Test
    void getAll_sortByStageOrLegacyStatus_ordersInTheSpecificationNotThePageable() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.<JobApplication>of()));

        applicationService.getAll(filterArchived(false), 0, 10, "stage,asc");
        applicationService.getAll(filterArchived(false), 0, 10, "status,desc");

        var pageable = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(applicationRepository, org.mockito.Mockito.times(2)).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getAllValues()).allSatisfy(p -> assertThat(p.getSort().isUnsorted()).isTrue());
    }

    private void stubLookupOnly() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
    }

    private void makeUnconverted(String legacy) {
        app.setStatus(legacy);
        app.setLegacyStatus(legacy);
        app.setStage(null);
    }

    private ApplicationRequest stageRequest(ApplicationStage stage, LocalDate date) {
        return new ApplicationRequest("Software Engineer", "Recruiter", "HR", "https://example.com/job", date,
                false, false, null, null, false, "Follow up this week", null, null, stage, null, null);
    }

    @Test
    void create_dualWritesTheDerivedStage() {
        when(securityUtils.getCurrentUser()).thenReturn(user);
        when(applicationRepository.save(any(JobApplication.class))).thenAnswer(invocation -> invocation.getArgument(0));

        applicationService.create(buildRequest());

        ArgumentCaptor<JobApplication> saved = ArgumentCaptor.forClass(JobApplication.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getStage()).isEqualTo(ApplicationStage.APPLIED);
        assertThat(saved.getValue().getLegacyStatus()).isNull();
    }

    @Test
    void updateStatus_rejectionKeepsTheLastStageAsOutcome() {
        app.setStatus("Technical Test");
        app.applyStage(new StageState(ApplicationStage.ASSESSMENT, null, null));
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);

        applicationService.updateStatus(APP_UUID, new UpdateStatusRequest("Rejected"));

        assertThat(app.getStage()).isEqualTo(ApplicationStage.ASSESSMENT);
        assertThat(app.getOutcome()).isEqualTo(ApplicationOutcome.REJECTED);
        assertThat(app.getLegacyStatus()).isNull();
    }

    @Test
    void patch_clearingStatus_dualWritesDraft() {
        stubPatchLookup();
        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus(null);

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStage()).isEqualTo(ApplicationStage.DRAFT);
        assertThat(app.getOutcome()).isNull();
    }

    @Test
    void patch_applicationDateOnly_keepsStatusWithoutRevalidatingIt() {
        LocalDate newDate = LocalDate.now().minusDays(5);
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setApplicationDate(newDate);

        applicationService.patch(APP_UUID, request);

        assertThat(app.getApplicationDate()).isEqualTo(newDate);
        assertThat(app.getStatus()).isEqualTo("RH");
        assertThat(app.isToSendLater()).isFalse();
    }

    @Test
    void patch_shouldRejectUnknownStatus() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus("Nope");

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot be converted");
    }

    @Test
    void patch_clearingStatus_movesApplicationBackToDraft() {
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus(null);

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStatus()).isNull();
        assertThat(app.getApplicationDate()).isNull();
        assertThat(app.isToSendLater()).isTrue();
    }

    @Test
    void patch_clearingApplicationDateWhileStatusIsSet_shouldThrow() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setApplicationDate(null);

        assertThatThrownBy(() -> applicationService.patch(APP_UUID, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("applicationDate is required");
    }

    @Test
    void patch_shouldNotArchiveWhenStatusBecomesRejected() {
        stubPatchLookup();

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setStatus("Rejected");

        applicationService.patch(APP_UUID, request);

        assertThat(app.getStatus()).isEqualTo("Rejected");
        assertThat(app.isArchived()).isFalse();
        assertThat(app.getArchivedAt()).isNull();
    }

    @Test
    void patch_emptyPayload_leavesApplicationUntouched() {
        stubPatchLookup();

        applicationService.patch(APP_UUID, new ApplicationPatchRequest());

        assertThat(app.getStatus()).isEqualTo("RH");
        assertThat(app.getNote()).isEqualTo("Follow up this week");
        assertThat(app.isArchived()).isFalse();
    }

    @Test
    void patch_shouldThrow_whenApplicationBelongsToAnotherUser() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(OTHER_UUID, USER_UUID)).thenReturn(Optional.empty());

        ApplicationPatchRequest request = new ApplicationPatchRequest();
        request.setArchived(false);

        assertThatThrownBy(() -> applicationService.patch(OTHER_UUID, request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(applicationRepository, never()).save(any(JobApplication.class));
    }

    private void stubPatchLookup() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);
    }

    @Test
    void markDmSent_shouldAwardOnlyOnFirstSend() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.markDmSent(APP_UUID, new MarkDmSentRequest());

        assertThat(app.getRecruiterDmSentAt()).isNotNull();
        verify(gamificationService).onRecruiterDmSent(app, true);
    }

    @Test
    void markDmSent_shouldNotAwardAgainWhenAlreadySent() {
        app.setRecruiterDmSentAt(LocalDateTime.now().minusDays(1));
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));
        when(applicationRepository.save(app)).thenReturn(app);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        applicationService.markDmSent(APP_UUID, new MarkDmSentRequest());

        verify(gamificationService).onRecruiterDmSent(app, false);
    }

    @Test
    void archive_shouldThrow_whenNotFound() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(OTHER_UUID, USER_UUID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> applicationService.archive(OTHER_UUID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void delete_shouldRemoveInterviewEventsBeforeDeletingApplication() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(APP_UUID, USER_UUID)).thenReturn(Optional.of(app));

        applicationService.delete(APP_UUID);

        var inOrder = inOrder(interviewEventRepository, applicationRepository);
        inOrder.verify(interviewEventRepository).deleteByApplication_Id(APP_UUID);
        inOrder.verify(applicationRepository).delete(app);
    }

    @Test
    void delete_shouldThrow_whenApplicationNotFound() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findByIdAndUserId(OTHER_UUID, USER_UUID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> applicationService.delete(OTHER_UUID))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(interviewEventRepository);
    }

    @SuppressWarnings("unchecked")
    @Test
    void getAll_shouldReturnPagedResponse() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        PageImpl<JobApplication> page = new PageImpl<>(List.of(app));
        when(applicationRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);
        when(applicationMapper.toResponse(app)).thenReturn(response);

        ApplicationPageResponse result = applicationService.getAll(filterArchived(false), 0, 10, null);
        assertThat(result.applications()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(1);
    }

    @Test
    void getAll_shouldThrow_whenInvalidSortField() {
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        assertThatThrownBy(() -> applicationService.getAll(filterArchived(false), 0, 10, "invalidField,asc"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Invalid sort field");
    }

    private static ApplicationFilter filterArchived(Boolean archived) {
        return new ApplicationFilter(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, archived);
    }

    @Test
    void getUpcoming_shouldReturnList() {
        LocalDateTime before = LocalDateTime.now();
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findUpcomingByUserId(eq(USER_UUID), any(LocalDateTime.class)))
                .thenReturn(List.of(app));
        when(applicationMapper.toResponse(app)).thenReturn(response);

        List<ApplicationResponse> result = applicationService.getUpcoming();
        LocalDateTime after = LocalDateTime.now();

        ArgumentCaptor<LocalDateTime> thresholdCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(applicationRepository).findUpcomingByUserId(eq(USER_UUID), thresholdCaptor.capture());

        LocalDateTime expectedMin = before.minusHours(6).minusSeconds(1);
        LocalDateTime expectedMax = after.minusHours(6).plusSeconds(1);
        assertThat(thresholdCaptor.getValue()).isBetween(expectedMin, expectedMax);
        assertThat(result).hasSize(1);
    }

    @Test
    void getOverdue_shouldReturnList() {
        LocalDateTime before = LocalDateTime.now();
        when(securityUtils.getCurrentUserId()).thenReturn(USER_UUID);
        when(applicationRepository.findOverdueByUserId(eq(USER_UUID), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());

        List<ApplicationResponse> result = applicationService.getOverdue();
        LocalDateTime after = LocalDateTime.now();

        ArgumentCaptor<LocalDateTime> thresholdCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> expireCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(applicationRepository).findOverdueByUserId(eq(USER_UUID), thresholdCaptor.capture(), expireCaptor.capture());

        LocalDateTime expectedMin = before.minusHours(6).minusSeconds(1);
        LocalDateTime expectedMax = after.minusHours(6).plusSeconds(1);
        assertThat(thresholdCaptor.getValue()).isBetween(expectedMin, expectedMax);

        LocalDateTime expireMin = before.minusDays(2).minusSeconds(1);
        LocalDateTime expireMax = after.minusDays(2).plusSeconds(1);
        assertThat(expireCaptor.getValue()).isBetween(expireMin, expireMax);
        assertThat(result).isEmpty();
    }

    private User buildUser(UUID id, String email) {
        User u = new User();
        u.setId(id);
        u.setName("Test User");
        u.setEmail(email);
        u.setPasswordHash("hashed");
        return u;
    }

    private JobApplication buildApplication(UUID id, User user) {
        JobApplication a = new JobApplication();
        a.setId(id);
        a.setVacancyName("Software Engineer");
        a.setOrganization("HR");
        a.setStatus("RH");
        a.setApplicationDate(LocalDate.now());
        a.applyStage(new StageState(ApplicationStage.APPLIED, null, null));
        a.setNote("Follow up this week");
        a.setUser(user);
        return a;
    }

    private ApplicationRequest buildRequest() {
        return new ApplicationRequest(
            "Software Engineer", "Recruiter", "HR",
            "https://example.com/job", LocalDate.now(),
            false, false, null, "RH", false, "Follow up this week", null, null
        );
    }

    private ApplicationResponse buildApplicationResponse(UUID id) {
        return new ApplicationResponse(id, "Software Engineer", "Recruiter", "HR",
                "https://example.com/job", LocalDate.now(), false, false, null, "RH",
                false, LocalDateTime.now(), "Follow up this week", null, false, null, null, null, null, null, null,
                false, 0, LocalDateTime.now(), LocalDateTime.now(), null, null, null, null, false);
    }
}
