package egovframework.example.ai.question;

import com.fasterxml.jackson.databind.ObjectMapper;
import egovframework.example.ai.provider.GeminiProvider;
import egovframework.example.ai.provider.GeminiSettings;
import egovframework.example.ai.provider.QuestionPlannerProvider;
import egovframework.example.auth.domain.AccountStatus;
import egovframework.example.auth.domain.SecurityRole;
import egovframework.example.auth.domain.SessionActor;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Explicit one-call check of the document question's real provider response shape. */
@Tag("gemini-live")
@EnabledIfSystemProperty(named = "bans.gemini.smoke", matches = "YES")
@EnabledIfEnvironmentVariable(named = "BANS_GEMINI_SMOKE", matches = "YES")
class GeminiGroundedLiveSmokeIT {
    @Test void oneSyntheticDocumentExcerpt() throws Exception {
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_FREE_TIER_CONFIRMED")), "Free-tier review required");
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_TRANSFER_ACKNOWLEDGED")), "External transfer acknowledgement required");
        String key = System.getenv("GOOGLE_API_KEY");
        Assumptions.assumeTrue(key != null && !key.isBlank(), "Environment key required");
        var settings = new GeminiSettings("gemini", "gemini-3.5-flash-lite", true, true, 256, 1, 1, 1,
                Duration.ofSeconds(3), Duration.ofSeconds(10));
        var policy = new QuestionPolicy();
        var intent = policy.review(policy.examples().getFirst()).orElseThrow();
        String excerpt = "가상 회사에서는 휴가 신청서를 제출한 뒤 승인 상태를 확인합니다.";
        var prompt = new GroundedPrompt(intent, excerpt, Duration.ofSeconds(10));
        var actor = new SessionActor("EMP-001", "D01", AccountStatus.ACTIVE, Set.of(SecurityRole.EMPLOYEE));
        try (var provider = new GeminiProvider(settings, key, Clock.systemUTC())) {
            var result = provider.grounded(actor, prompt);
            assertTrue(!result.mock(), "Expected live provider");
            var draft = new ObjectMapper().readTree(result.text());
            assertTrue(draft.isObject() && draft.size() == 3 && draft.path("fields").isArray() && draft.path("fields").isEmpty() && "S1".equals(draft.path("evidenceId").asText())
                    && excerpt.equals(draft.path("quote").asText()), "Grounded JSON contract failed");
        }
    }
    @Test void oneSyntheticContactQuestionSelectsReadIntent() throws Exception {
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_FREE_TIER_CONFIRMED")), "Free-tier review required");
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_TRANSFER_ACKNOWLEDGED")), "External transfer acknowledgement required");
        String key=System.getenv("GOOGLE_API_KEY");
        Assumptions.assumeTrue(key!=null&&!key.isBlank(),"Environment key required");
        var settings=new GeminiSettings("gemini","gemini-3.5-flash-lite",true,true,256,1,1,1,
                Duration.ofSeconds(3),Duration.ofSeconds(10));
        var actor=new SessionActor("EMP-001","D01",AccountStatus.ACTIVE,Set.of(SecurityRole.EMPLOYEE));
        try(var provider=new GeminiProvider(settings,key,Clock.systemUTC())){
            QuestionPlannerProvider planner=provider;
            var result=planner.plan(actor,new QuestionPlanPrompt("가상인사 01 연락처",Duration.ofSeconds(10)));
            var draft=new ObjectMapper().readTree(result.text());
            assertTrue(!result.mock()&&draft.isObject()&&draft.size() == 3 && draft.path("fields").isArray() && draft.path("fields").isEmpty()
                    &&"CONTACT".equals(draft.path("kind").asText())
                    &&"가상인사01".equals(draft.path("query").asText()),"Planner JSON contract failed");
        }
    }
    @Test void oneSyntheticDocumentQuestionSelectsReadIntent() throws Exception {
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_FREE_TIER_CONFIRMED")), "Free-tier review required");
        Assumptions.assumeTrue("YES".equals(System.getenv("BANS_GEMINI_TRANSFER_ACKNOWLEDGED")), "External transfer acknowledgement required");
        String key = System.getenv("GOOGLE_API_KEY");
        Assumptions.assumeTrue(key != null && !key.isBlank(), "Environment key required");
        var settings = new GeminiSettings("gemini", "gemini-3.5-flash-lite", true, true, 256, 1, 1, 1,
                Duration.ofSeconds(3), Duration.ofSeconds(10));
        var actor = new SessionActor("EMP-001", "D01", AccountStatus.ACTIVE, Set.of(SecurityRole.EMPLOYEE));
        try (var provider = new GeminiProvider(settings, key, Clock.systemUTC())) {
            var result = provider.plan(actor, new QuestionPlanPrompt("연차 신청 절차 알려줘", Duration.ofSeconds(10)));
            var draft = new ObjectMapper().readTree(result.text());
            assertTrue(!result.mock() && draft.isObject() && draft.size() == 3 && draft.path("fields").isArray() && draft.path("fields").isEmpty()
                    && "DOCUMENT".equals(draft.path("kind").asText()), "Expected DOCUMENT read intent");
        }
    }
}
