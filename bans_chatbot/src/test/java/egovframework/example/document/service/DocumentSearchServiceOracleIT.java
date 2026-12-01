package egovframework.example.document.service;

import egovframework.example.auth.domain.AccountStatus;
import egovframework.example.auth.domain.SecurityRole;
import egovframework.example.auth.domain.SessionActor;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicit read-only Oracle check for the reviewed vacation question's evidence path. */
@Tag("oracle-integration")
@EnabledIfEnvironmentVariable(named = "ORACLE_DOCUMENT_SEARCH_TEST", matches = "YES")
@SpringBootTest
@ActiveProfiles({"oracle", "oracle-it"})
class DocumentSearchServiceOracleIT {
    @Autowired DocumentSearchService documents;

    @Test void vacationEvidenceIsReadableAndAllowedForExternalAi() {
        var actor = new SessionActor("EMP-001", "D01", AccountStatus.ACTIVE, Set.of(SecurityRole.EMPLOYEE));
        var page = documents.search(actor, "휴가 신청", 0, 5);
        assertThat(page.items()).hasSize(1);
        var hit = page.items().getFirst();
        assertThat(documents.externalSource(actor, hit.documentId(), hit.versionId(), hit.fragmentId()).content()).isNotBlank();
    }
}
