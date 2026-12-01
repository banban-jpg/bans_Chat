package egovframework.example.ai.question;

import egovframework.example.ai.provider.*;
import egovframework.example.audit.domain.AiQuestionEvent;
import egovframework.example.audit.repository.AiQuestionAudit;
import egovframework.example.auth.domain.AuthenticatedEmployee;
import egovframework.example.auth.repository.AccountRepository;
import egovframework.example.auth.service.CurrentSessionService;
import egovframework.example.document.service.DocumentSearchService;
import egovframework.example.organization.service.OrganizationService;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@Tag("oracle-integration") @Tag("gemini-live")
@EnabledIfEnvironmentVariable(named="BANS_GEMINI_SQL_TEST",matches="YES")
@SpringBootTest @ActiveProfiles({"oracle","oracle-it"})
class AiSqlQuestionLiveOracleIT {
    @Autowired Environment environment;
    @Autowired GeminiSettings settings;
    @Autowired CurrentSessionService sessions;
    @Autowired AccountRepository accounts;
    @Autowired OrganizationService organization;
    @Autowired DocumentSearchService documents;
    @Autowired SqlQuestionService sqlQuestions;
    @Autowired AiQuestionAudit audit;
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void geminiWritesSqlOracleExecutesItAndGeminiComposesAnswer() throws Exception {
        assertTrue(settings.externalTransferAcknowledged() && settings.freeTierConfirmed(), "Live activation required");
        var live = new GeminiSettings("gemini",settings.model(),true,true,settings.maxOutputTokens(),1,2,2,
                settings.connectTimeout(),settings.readTimeout());
        var identity = new AuthenticatedEmployee("EMP-002",accounts.find("EMP-002").orElseThrow().credentialsVersion());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(identity,null,List.of()));
        SecurityContextHolder.setContext(context);
        var session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
        var request = new MockHttpServletRequest();
        request.setSession(session);
        request.setContent("{\"question\":\"emp002 전ㅂㄴㄴ번 뭐지\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var event = new AtomicReference<AiQuestionEvent>();
        try (var provider = new GeminiProvider(live,environment.getProperty("GOOGLE_API_KEY",""),Clock.systemUTC())) {
            var service = new AiQuestionService(sessions,new QuestionPolicy(),organization,documents,provider,
                    recorded->{event.set(recorded);audit.record(recorded);},Clock.systemUTC(),sqlQuestions);
            var answer = service.answer(request);
            assertTrue(answer.answerType()==QuestionModels.AnswerType.STRUCTURED, "Structured Oracle response required");
            assertTrue(answer.answer().contains("2102"), "Current extension must be grounded");
            assertEquals(2,event.get().providerCalls(),"SQL generation and answer composition must both call Gemini");
            assertEquals(AiQuestionEvent.Model.GEMINI_FLASH_LITE,event.get().model());
        }
    }
}
