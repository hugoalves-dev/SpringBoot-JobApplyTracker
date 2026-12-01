package com.jobtracker.repository;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ApplicationRepository extends JpaRepository<JobApplication, UUID>, JpaSpecificationExecutor<JobApplication> {

    Optional<JobApplication> findByIdAndUserId(UUID id, UUID userId);

    long countByUserIdAndArchivedFalse(UUID userId);

    @Query("SELECT COALESCE(SUM(a.interviewCount), 0) FROM JobApplication a WHERE a.user.id = :userId AND a.archived = false")
    long sumInterviewCountByUserId(@Param("userId") UUID userId);

    long countByUserIdAndInterviewScheduledTrueAndArchivedFalse(UUID userId);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.status = :status AND a.archived = false")
    long countByUserIdAndStatusAndArchivedFalse(@Param("userId") UUID userId, @Param("status") String status);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.toSendLater = false AND a.recruiterDmReminderEnabled = true AND a.recruiterDmSentAt IS NULL AND a.archived = false")
    long countPendingDmRemindersByUserId(@Param("userId") UUID userId);

    long countByUserIdAndToSendLaterTrueAndArchivedFalse(UUID userId);

    long countByUserIdAndOutcomeAndArchivedFalse(UUID userId, ApplicationOutcome outcome);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.archived = false " +
           "AND a.stage IS NOT NULL AND a.stage <> com.jobtracker.entity.enums.ApplicationStage.DRAFT " +
           "AND a.outcome IS NULL AND (a.waitingOn IS NULL OR a.waitingOn <> com.jobtracker.entity.enums.WaitingOn.CANDIDATE)")
    long countWaitingOnCompany(@Param("userId") UUID userId);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.applicationDate >= :fromDate AND a.archived = false")
    long countByUserIdAndApplicationDateSince(@Param("userId") UUID userId, @Param("fromDate") java.time.LocalDate fromDate);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.applicationDate = :date AND a.archived = false")
    long countByUserIdAndApplicationDateAndArchivedFalse(@Param("userId") UUID userId, @Param("date") java.time.LocalDate date);

    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.status IN :statuses AND a.archived = false")
    long countByUserIdAndStatusInAndArchivedFalse(@Param("userId") UUID userId, @Param("statuses") List<String> statuses);

    List<JobApplication> findAllByUser_IdAndArchivedFalse(UUID userId);

    @Query("SELECT a FROM JobApplication a WHERE a.user.id = :userId AND a.toSendLater = false AND a.recruiterDmReminderEnabled = true AND a.recruiterDmSentAt IS NULL AND a.createdAt > :reminderThreshold AND a.archived = false ORDER BY a.createdAt ASC")
    List<JobApplication> findUpcomingByUserId(@Param("userId") UUID userId, @Param("reminderThreshold") LocalDateTime reminderThreshold);

    @Query("SELECT a FROM JobApplication a WHERE a.user.id = :userId AND a.toSendLater = false AND a.recruiterDmReminderEnabled = true AND a.recruiterDmSentAt IS NULL AND a.createdAt <= :reminderThreshold AND a.createdAt > :expireThreshold AND a.archived = false ORDER BY a.createdAt ASC")
    List<JobApplication> findOverdueByUserId(@Param("userId") UUID userId, @Param("reminderThreshold") LocalDateTime reminderThreshold, @Param("expireThreshold") LocalDateTime expireThreshold);

    /** Same terms as {@code GhostingPolicy#isGhosting}. */
    @Query("SELECT COUNT(a) FROM JobApplication a WHERE a.user.id = :userId AND a.archived = false " +
           "AND a.stage IS NOT NULL AND a.stage <> com.jobtracker.entity.enums.ApplicationStage.DRAFT " +
           "AND a.outcome IS NULL AND (a.waitingOn IS NULL OR a.waitingOn <> com.jobtracker.entity.enums.WaitingOn.CANDIDATE) " +
           "AND a.updatedAt < :cutoff")
    long countGhosting(@Param("userId") UUID userId, @Param("cutoff") LocalDateTime cutoff);

    List<JobApplication> findTop500ByLegacyStatusIsNullAndStageIsNullOrderByIdAsc();

    /** Bulk update so the backfill does not bump {@code updatedAt}, which ghosting is calculated from. */
    @Modifying
    @Query("UPDATE JobApplication a SET a.stage = :stage, a.outcome = :outcome, a.waitingOn = :waitingOn, " +
           "a.legacyStatus = :legacyStatus WHERE a.id = :id AND a.legacyStatus IS NULL AND a.stage IS NULL")
    int applyStatusMapping(@Param("id") UUID id,
                           @Param("stage") ApplicationStage stage,
                           @Param("outcome") ApplicationOutcome outcome,
                           @Param("waitingOn") WaitingOn waitingOn,
                           @Param("legacyStatus") String legacyStatus);

    /**
     * Atomically sets {@code driveVacancyFolderId} on an application only when the column is
     * currently {@code NULL}.  Returns the number of rows updated (1 on success, 0 if another
     * concurrent request already stored a folder ID).  Callers should re-read the entity to
     * obtain the winning folder ID when this method returns 0.
     */
    @Modifying
    @Transactional
    @Query("UPDATE JobApplication a SET a.driveVacancyFolderId = :folderId WHERE a.id = :id AND a.driveVacancyFolderId IS NULL")
    int setDriveVacancyFolderIdIfAbsent(@Param("id") UUID id, @Param("folderId") String folderId);

    @Query("SELECT a FROM JobApplication a WHERE a.user.id = :userId AND a.archived = false AND " +
           "(LOWER(a.vacancyName) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
           "LOWER(a.organization) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
           "LOWER(a.recruiterName) LIKE LOWER(CONCAT('%', :query, '%')) OR " +
           "LOWER(a.note) LIKE LOWER(CONCAT('%', :query, '%')))")
    List<JobApplication> searchApplications(@Param("userId") UUID userId, @Param("query") String query, Pageable pageable);
}
