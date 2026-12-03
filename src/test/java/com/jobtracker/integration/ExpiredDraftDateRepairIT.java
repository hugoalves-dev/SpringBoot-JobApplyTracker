package com.jobtracker.integration;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.User;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the V42 data repair against real rows shaped like the production ones it targets. */
class ExpiredDraftDateRepairIT extends AbstractIntegrationTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 10, 25, 14, 30);
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 11, 2, 0, 0);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private ApplicationRepository applicationRepository;

    private User user;

    @BeforeEach
    void setUp() {
        jdbc.update("DROP TABLE IF EXISTS application_date_repair_backup_20261203");
        jdbc.update("DELETE FROM job_applications");
        User user = new User();
        user.setName("Repair");
        user.setEmail("repair-" + UUID.randomUUID() + "@example.com");
        user.setPasswordHash("x");
        this.user = userRepository.save(user);
    }

    @Test
    void expiredDraftsGetTheirCreationDayAsApplicationDateAndAreBackedUp() throws Exception {
        UUID rejectedDraft = insert("Rejected", null, "DRAFT", null, "Rejected");
        UUID ghostingOverRejected = insert("Ghosting", "Rejected", null, null, "Ghosting");
        UUID missedDeadline = insert("Ghosting", "TARDE_DEMAIS", null, null, "Ghosting");
        UUID ghostingOverGhosting = insert("Ghosting", "GHOSTING", null, null, "Ghosting");
        UUID plainDraft = insert(null, null, "DRAFT", null, "TO_SEND_LATER");
        UUID rejectedWithDate = insert("Rejected", null, "APPLIED", LocalDate.of(2026, 9, 1), "Rejected");

        runRepair();

        for (UUID repaired : new UUID[]{rejectedDraft, ghostingOverRejected}) {
            Map<String, Object> row = row(repaired);
            assertThat(row.get("application_date")).isEqualTo(Date.valueOf(CREATED.toLocalDate()));
            assertThat(row.get("stage")).isEqualTo("APPLIED");
            assertThat(row.get("outcome")).isNull();
            assertThat(row.get("waiting_on")).isEqualTo("COMPANY");
            assertThat(row.get("to_send_later")).isEqualTo(false);
            assertThat(row.get("updated_at")).isEqualTo(Timestamp.valueOf(UPDATED));
            assertThat(row.get("legacy_status")).isNotNull();
        }
        assertThat(row(missedDeadline).get("stage")).isNull();
        assertThat(row(ghostingOverGhosting).get("stage")).isNull();
        assertThat(row(plainDraft).get("stage")).isEqualTo("DRAFT");
        assertThat(row(missedDeadline).get("application_date")).isNull();
        assertThat(row(ghostingOverGhosting).get("application_date")).isNull();
        assertThat(row(plainDraft).get("application_date")).isNull();
        assertThat(row(rejectedWithDate).get("application_date")).isEqualTo(Date.valueOf(LocalDate.of(2026, 9, 1)));

        assertThat(jdbc.queryForList("SELECT id FROM application_date_repair_backup_20261203", UUID.class))
                .containsExactlyInAnyOrder(rejectedDraft, ghostingOverRejected);
        Map<String, Object> backup = jdbc.queryForMap(
                "SELECT stage, application_date, to_send_later FROM application_date_repair_backup_20261203 WHERE id = ?",
                rejectedDraft);
        assertThat(backup.get("stage")).isEqualTo("DRAFT");
        assertThat(backup.get("application_date")).isNull();
    }

    @Test
    void runningTheRepairTwiceChangesNothingMore() throws Exception {
        UUID rejectedDraft = insert("Rejected", null, "DRAFT", null, "Rejected");
        runRepair();
        Map<String, Object> first = row(rejectedDraft);

        runRepair();

        assertThat(row(rejectedDraft)).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_date_repair_backup_20261203", Long.class))
                .isEqualTo(1L);
    }

    private void runRepair() throws Exception {
        String sql = new ClassPathResource("db/migration/postgresql/V42__repair_expired_draft_application_dates.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        jdbc.execute(sql);
    }

    private UUID insert(String status, String previous, String stage, LocalDate date, String legacy) {
        JobApplication app = new JobApplication();
        app.setUser(user);
        app.setVacancyName("Engineer");
        app.setOrganization("Acme");
        UUID id = applicationRepository.saveAndFlush(app).getId();
        jdbc.update("""
                UPDATE job_applications SET status = ?, previous_status = ?, stage = ?, outcome = NULL, waiting_on = NULL,
                    legacy_status = ?, application_date = ?, to_send_later = ?, created_at = ?, updated_at = ?
                WHERE id = ?""",
                status, previous, stage, legacy, date == null ? null : Date.valueOf(date),
                "DRAFT".equals(stage), Timestamp.valueOf(CREATED), Timestamp.valueOf(UPDATED), id);
        return id;
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM job_applications WHERE id = ?", id);
    }
}
