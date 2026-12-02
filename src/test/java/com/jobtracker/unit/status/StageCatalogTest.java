package com.jobtracker.unit.status;

import com.jobtracker.dto.application.StageCatalogResponse;
import com.jobtracker.service.status.StageCatalog;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StageCatalogTest {

    @Test
    void listsEveryKeyInFunnelOrderWithPortugueseLabelsAndCriteria() {
        StageCatalogResponse catalog = StageCatalog.catalog();

        assertThat(catalog.stages()).extracting(StageCatalogResponse.Option::key).containsExactly(
                "DRAFT", "APPLIED", "RECRUITER_SCREEN", "HIRING_MANAGER", "ASSESSMENT", "INTERVIEW", "OFFER");
        assertThat(catalog.outcomes()).extracting(StageCatalogResponse.Option::key)
                .containsExactly("HIRED", "REJECTED", "ROLE_CANCELLED", "WITHDREW");
        assertThat(catalog.waitingOn()).extracting(StageCatalogResponse.Option::label).containsExactly("Empresa", "Eu");
        assertThat(catalog.stages().get(1).label()).isEqualTo("Candidatura enviada");
        assertThat(catalog.stages()).allSatisfy(option -> assertThat(option.description()).isNotBlank());
        assertThat(catalog.outcomes()).allSatisfy(option -> assertThat(option.description()).isNotBlank());
    }
}
