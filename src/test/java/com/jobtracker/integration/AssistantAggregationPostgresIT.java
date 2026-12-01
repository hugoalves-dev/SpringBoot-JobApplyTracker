package com.jobtracker.integration;

import com.jobtracker.config.AssistantProperties;
import com.jobtracker.config.SemanticSearchProperties;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.assistant.AssistantApplicationQueryRepository;
import com.jobtracker.repository.semantic.SemanticEmbeddingRepository;
import com.jobtracker.service.assistant.ApplicationAggregation;
import com.jobtracker.service.assistant.ApplicationAggregation.GroupBy;
import com.jobtracker.service.assistant.ApplicationPeriod;
import com.jobtracker.service.assistant.AssistantApplicationQueryService;
import com.jobtracker.service.semantic.SemanticSearchService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

/**
 * Exercises the aggregation SQL against PostgreSQL with the real Flyway chain. Uses a Testcontainer;
 * set {@code -Dsemantic.it.jdbc-url=...} (plus -user/-password) to reuse an existing pgvector-enabled
 * database instead, like {@link SemanticSearchPostgresIT}. The target schema is wiped.
 */
class AssistantAggregationPostgresIT {
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static PostgreSQLContainer<?> container;
    private static NamedParameterJdbcTemplate jdbc;

    private AssistantApplicationQueryService service;
    private UUID alice;
    private UUID bob;
    private LocalDate today;

    @BeforeAll
    static void startDatabase() {
        String url = System.getProperty("semantic.it.jdbc-url");
        String user = System.getProperty("semantic.it.user", "postgres");
        String password = System.getProperty("semantic.it.password", "");
        if (url == null) {
            container = new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.7-pg18").asCompatibleSubstituteFor("postgres"));
            container.start();
            url = container.getJdbcUrl();
            user = container.getUsername();
            password = container.getPassword();
        }
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        Flyway flyway = Flyway.configure().dataSource(dataSource)
                .locations("classpath:db/migration/postgresql").cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        jdbc = new NamedParameterJdbcTemplate(dataSource);
    }

    @AfterAll
    static void stopDatabase() {
        if (container != null) container.stop();
    }

    @BeforeEach
    void setUp() {
        jdbc.getJdbcTemplate().update("DELETE FROM job_applications");
        AssistantProperties properties = new AssistantProperties();
        properties.setTimeZone(ZONE);
        service = new AssistantApplicationQueryService(new AssistantApplicationQueryRepository(jdbc),
                mock(ApplicationRepository.class), properties, mock(SemanticSearchService.class),
                new SemanticSearchProperties(), mock(SemanticEmbeddingRepository.class), new SimpleMeterRegistry());
        alice = user("alice");
        bob = user("bob");
        today = LocalDate.now(ZONE);
    }

    @Test
    void ranksCompaniesByCalculatedGhostingThisYear() {
        LocalDate thisYear = today.withDayOfYear(1);
        stale(application(alice, "Acme", "APPLIED", null, thisYear, false));
        stale(application(alice, " acme ", "ASSESSMENT", null, thisYear, false));
        stale(application(alice, "Acme", "APPLIED", null, thisYear, true));
        application(alice, "Acme", "APPLIED", null, thisYear, false);
        stale(application(alice, "Globex", "INTERVIEW", null, thisYear, false));
        stale(application(alice, "Globex", "APPLIED", "REJECTED", thisYear, false));
        stale(application(alice, "Initech", "APPLIED", null, thisYear.minusDays(1), false));
        stale(application(bob, "Globex", "APPLIED", null, thisYear, false));

        ApplicationAggregation result = service.aggregate(alice, GroupBy.ORGANIZATION, List.of("Ghosting"), null,
                ApplicationPeriod.Relative.THIS_YEAR, null, null, null, null);

        assertThat(result.groups()).extracting(ApplicationAggregation.Group::rank,
                        ApplicationAggregation.Group::organization, ApplicationAggregation.Group::applications)
                .containsExactly(tuple(1, "Acme", 2L), tuple(2, "Globex", 1L));
        assertThat(result.totalApplications()).isEqualTo(3);
        assertThat(result.statuses()).containsExactly("Ghosting");
    }

    @Test
    void reportsTiesAndTheirSplitAtTheLimit() {
        for (String company : List.of("Acme", "Globex", "Initech")) {
            application(alice, company, "ASSESSMENT", "REJECTED", today, false);
        }

        ApplicationAggregation result = service.aggregate(alice, GroupBy.ORGANIZATION, List.of("Rejected"), null,
                null, null, null, null, 2);

        assertThat(result.groups()).extracting(ApplicationAggregation.Group::rank).containsOnly(1);
        assertThat(result.groups()).hasSize(2);
        assertThat(result.truncated()).isTrue();
        assertThat(result.tieAtCutoff()).isTrue();
        assertThat(result.totalGroups()).isEqualTo(3);
    }

    @Test
    void groupsByPhaseWithoutDoubleCounting() {
        application(alice, "Acme", "ASSESSMENT", "REJECTED", today, false);
        application(alice, "Acme", "APPLIED", "REJECTED", today, false);
        application(alice, "Acme", "INTERVIEW", "REJECTED", today, false);
        application(alice, "Acme", "ASSESSMENT", null, today, false);
        application(alice, "Acme", "ASSESSMENT", null, today, false);

        ApplicationAggregation result = service.aggregate(alice, GroupBy.STATUS, null, null, null, null, null,
                false, null);

        assertThat(result.groups()).extracting(ApplicationAggregation.Group::status,
                        ApplicationAggregation.Group::statusLabel, ApplicationAggregation.Group::applications)
                .containsExactly(tuple("REJECTED", "Rejeitada", 3L), tuple("ASSESSMENT", "Teste técnico", 2L));
        assertThat(result.totalApplications()).isEqualTo(5);
    }

    @Test
    void filtersByExplicitPeriodAndArchivedScope() {
        application(alice, "Acme", "APPLIED", "REJECTED", LocalDate.of(2025, 3, 1), true);
        application(alice, "Acme", "APPLIED", "REJECTED", LocalDate.of(2025, 3, 2), false);
        application(alice, "Acme", "APPLIED", "REJECTED", LocalDate.of(2024, 12, 31), true);
        application(alice, "Acme", "DRAFT", null, null, true);

        ApplicationAggregation result = service.aggregate(alice, GroupBy.ORGANIZATION_AND_STATUS, null, "ACME",
                ApplicationPeriod.Relative.THIS_YEAR, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
                true, null);

        assertThat(result.groups()).extracting(ApplicationAggregation.Group::organization,
                        ApplicationAggregation.Group::status, ApplicationAggregation.Group::applications)
                .containsExactly(tuple("Acme", "REJECTED", 1L));
    }

    @Test
    void returnsAnExplicitEmptyResultForAnotherUsersData() {
        stale(application(bob, "Acme", "APPLIED", null, today, false));

        ApplicationAggregation result = service.aggregate(alice, null, List.of("Ghosting"), null,
                ApplicationPeriod.Relative.THIS_YEAR, null, null, null, null);

        assertThat(result.groups()).isEmpty();
        assertThat(result.note()).isEqualTo("No applications match these filters.");
    }

    private UUID user(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, name, email, password_hash, created_at, updated_at)
                VALUES (:id, :name, :email, 'x', now(), now())""",
                Map.of("id", id, "name", name, "email", name + "-" + id + "@example.com"));
        return id;
    }

    private UUID application(UUID userId, String organization, String stage, String outcome, LocalDate applied,
                             boolean archived) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO job_applications (id, user_id, vacancy_name, organization, archived, stage, outcome,
                    to_send_later, application_date, created_at, updated_at)
                VALUES (:id, :userId, 'Engineer', :organization, :archived, :stage, :outcome, :draft, :applied,
                    now(), now())""",
                new MapSqlParameterSource().addValue("id", id).addValue("userId", userId)
                        .addValue("organization", organization).addValue("archived", archived)
                        .addValue("stage", stage).addValue("outcome", outcome)
                        .addValue("draft", "DRAFT".equals(stage)).addValue("applied", applied));
        return id;
    }

    private void stale(UUID applicationId) {
        jdbc.update("UPDATE job_applications SET updated_at = now() - INTERVAL '45 days' WHERE id = :id",
                Map.of("id", applicationId));
    }
}
