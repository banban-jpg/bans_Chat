package egovframework.example.ai.question;

import com.fasterxml.jackson.databind.ObjectMapper;
import egovframework.example.ai.provider.ChatProvider;
import egovframework.example.auth.domain.AccountStatus;
import egovframework.example.auth.domain.SecurityRole;
import egovframework.example.auth.domain.SessionActor;
import egovframework.example.document.service.DocumentSearchService;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicit single-call Oracle evidence plus live Gemini contract check. */
@Tag("oracle-integration")
@Tag("gemini-live")
@EnabledIfEnvironmentVariable(named = "ORACLE_GEMINI_QUESTION_TEST", matches = "YES")
@SpringBootTest
@ActiveProfiles({"oracle", "gemini-live"})
class AiQuestionLiveOracleIT {
    @Autowired DocumentSearchService documents;
    @Autowired ChatProvider provider;

    @Test void currentVacationEvidenceProducesExactGeminiQuote() throws Exception {
        var actor = new SessionActor("EMP-001", "D01", AccountStatus.ACTIVE, Set.of(SecurityRole.EMPLOYEE));
        var hits = documents.search(actor, "휴가 신청", 0, 5);
        assertThat(hits.items()).hasSize(1);
        var hit = hits.items().getFirst();
        var source = documents.externalSource(actor, hit.documentId(), hit.versionId(), hit.fragmentId());
        var body = source.content();
        var excerpt = body.substring(0, body.offsetByCodePoints(0,
                Math.min(GroundedPrompt.MAX_EXCERPT, body.codePointCount(0, body.length()))));
        var intent = new QuestionPolicy().review("연차 신청 절차").orElseThrow();
        var draft = provider.grounded(actor, new GroundedPrompt(intent, excerpt, Duration.ofSeconds(10)));
        var json = new ObjectMapper().readTree(draft.text());
        assertThat(json.isObject()).as("nodeType=%s size=%s", json.getNodeType(), json.size()).isTrue();
        assertThat(json.size()).isEqualTo(2);
        assertThat(json.path("evidenceId").asText()).isEqualTo("S1");
        assertThat(json.path("quote").asText()).isEqualTo(excerpt);
    }
}
