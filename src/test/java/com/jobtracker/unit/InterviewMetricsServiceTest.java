package com.jobtracker.unit;

import com.jobtracker.entity.InterviewEvent;
import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import org.mockito.ArgumentCaptor;
import com.jobtracker.entity.User;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.InterviewEventRepository;
import com.jobtracker.service.InterviewMetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class InterviewMetricsServiceTest {

    @Mock
    private ApplicationRepository applicationRepository;

    @Mock
    private InterviewEventRepository eventRepository;

    private InterviewMetricsService service;
    private User user;
    private JobApplication application;

    @BeforeEach
    void setUp() {
        service = new InterviewMetricsService(applicationRepository, eventRepository);

        user = new User();
        user.setId(UUID.fromString("00000000-0000-0000-0000-000000000001"));

        application = new JobApplication();
        application.setId(UUID.fromString("00000000-0000-0000-0000-000000000002"));
        application.setUser(user);
    }

    @Test
    void enteringAProgressStageRecordsOneEventWithTheStageNames() {
        application.setInterviewCount(2);
        service.recordStageTransition(application, ApplicationStage.APPLIED, ApplicationStage.RECRUITER_SCREEN);

        ArgumentCaptor<InterviewEvent> event = ArgumentCaptor.forClass(InterviewEvent.class);
        verify(eventRepository).save(event.capture());
        assertThat(event.getValue().getOldStatus()).isEqualTo("APPLIED");
        assertThat(event.getValue().getNewStatus()).isEqualTo("RECRUITER_SCREEN");
        assertThat(application.getInterviewCount()).isEqualTo(2);
    }

    @Test
    void creatingDirectlyInAProgressStageRecordsAnEvent() {
        service.recordStageTransition(application, null, ApplicationStage.ASSESSMENT);
        verify(eventRepository).save(any());
    }

    @Test
    void movingBetweenProgressStagesRecordsNothing() {
        service.recordStageTransition(application, ApplicationStage.ASSESSMENT, ApplicationStage.INTERVIEW);
        verify(eventRepository, never()).save(any());
    }

    @Test
    void nonProgressTransitionsRecordNothing() {
        service.recordStageTransition(application, ApplicationStage.DRAFT, ApplicationStage.APPLIED);
        service.recordStageTransition(application, ApplicationStage.APPLIED, ApplicationStage.APPLIED);
        service.recordStageTransition(application, ApplicationStage.APPLIED, null);
        verify(eventRepository, never()).save(any());
    }
}
