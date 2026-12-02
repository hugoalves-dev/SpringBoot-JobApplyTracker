package com.jobtracker.service;

import com.jobtracker.entity.InterviewEvent;
import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.InterviewEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class InterviewMetricsService {

    private final ApplicationRepository applicationRepository;
    private final InterviewEventRepository eventRepository;

    public InterviewMetricsService(ApplicationRepository applicationRepository,
                                   InterviewEventRepository eventRepository) {
        this.applicationRepository = applicationRepository;
        this.eventRepository = eventRepository;
    }

    /** Records entering the human-contact part of the funnel; moving inside it is not a new interview. */
    @Transactional
    public void recordStageTransition(JobApplication application, ApplicationStage from, ApplicationStage to) {
        if (to == null || !to.isProgress() || (from != null && from.isProgress())) {
            return;
        }
        InterviewEvent event = new InterviewEvent();
        event.setUser(application.getUser());
        event.setApplication(application);
        event.setOldStatus(from == null ? null : from.name());
        event.setNewStatus(to.name());
        event.setOccurredAt(LocalDateTime.now());
        eventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public long getInterviewCount(UUID userId) {
        return applicationRepository.sumInterviewCountByUserId(userId);
    }
}
