package egovframework.example.ai.question;

import egovframework.example.ai.provider.MockGeminiProvider;
import egovframework.example.ai.provider.ChatProvider;
import egovframework.example.ai.provider.QuestionPlannerProvider;
import egovframework.example.audit.mapper.AiQuestionAuditMapper;
import egovframework.example.auth.domain.AuthenticatedEmployee;
import egovframework.example.auth.repository.AccountRepository;
import egovframework.example.auth.service.CurrentSessionService;
import egovframework.example.document.service.DocumentSearchService;
import egovframework.example.organization.service.OrganizationService;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Tag("oracle-integration") @EnabledIfEnvironmentVariable(named="ORACLE_AI_QUESTION_TEST",matches="YES")
@SpringBootTest @ActiveProfiles({"oracle","oracle-it"})
class AiQuestionOracleIT {
    @Autowired CurrentSessionService sessions;
    @Autowired AccountRepository accounts;
    @Autowired OrganizationService organization;
    @Autowired DocumentSearchService documents;
    @Autowired AiQuestionAuditMapper audit;
    @Autowired JdbcTemplate jdbc;
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test @Transactional void seededOracleReadFlowWithMockProviderAndMapperAuditRollsBack() throws Exception {
        jdbc.update("UPDATE employee_account SET account_status='ACTIVE' WHERE employee_id=(SELECT employee_id FROM employee WHERE employee_code='EMP-002')");
        // Direct mapper joins the rollback test transaction; this does not test production REQUIRES_NEW durability.
        var service = new AiQuestionService(sessions,new QuestionPolicy(),organization,documents,new MockGeminiProvider(),event->{assertThat(audit.insert(event)).isEqualTo(1);},Clock.systemUTC());
        for(String question:List.of("연차 신청 절차","출장비 담당자","가상인사02 연락처","가상인사02 연락처 알려줘",
                "인사팀 직원들 이름이랑 내선 알려줘","우리 팀 직원 이름과 내선","EMP-002 이메일 뭐야?",
                "가상인사02 전화번호 알려줘","출장비 정산 담당자가 누구야?")){
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new UsernamePasswordAuthenticationToken(new AuthenticatedEmployee("EMP-002",accounts.find("EMP-002").orElseThrow().credentialsVersion()),null,List.of()));
            SecurityContextHolder.setContext(context); var session=new MockHttpSession();
            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
            var request=new MockHttpServletRequest();request.setSession(session);
            request.setContent(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(Map.of("question",question)));
            var answer=service.answer(request); assertThat(answer.answerType()).isNotEqualTo(QuestionModels.AnswerType.UNANSWERABLE);
            if (question.contains("팀")) {
                assertThat(answer.structuredFacts()).extracting(e -> e.extensionNo()).containsExactly("2101","2102","2103","2104");
                assertThat(answer.structuredFacts()).allMatch(e -> e.companyEmail() == null);
            } else if (question.contains("이메일")) assertThat(answer.answer()).isEqualTo("emp002@bans.example");
            else if (question.contains("전화번호")) assertThat(answer.answer()).isEqualTo("내선 2102");
            else if (question.contains("누구")) assertThat(answer.answer()).isEqualTo("가상재무01");
            if(question.equals("가상인사02 연락처 알려줘")){
                assertThat(answer.answerType()).isEqualTo(QuestionModels.AnswerType.STRUCTURED);
                assertThat(answer.structuredFacts()).singleElement().satisfies(person -> {
                    assertThat(person.employeeId()).isEqualTo("EMP-002");
                    assertThat(person.companyEmail()).isEqualTo("emp002@bans.example");
                });
            }
        }
        // HTTP login, multi-connection revoke races, live Gemini and independent audit commit are separate pending ITs.
    }
    @Test @Transactional void modelSelectedReadIntentUsesOracleDirectoryAndDocumentAcl() throws Exception {
        jdbc.update("UPDATE employee_account SET account_status='ACTIVE' WHERE employee_id=(SELECT employee_id FROM employee WHERE employee_code='EMP-002')");
        QuestionPlannerProvider planner=new QuestionPlannerProvider(){
            public ChatProvider.Result chat(egovframework.example.auth.domain.SessionActor actor,ChatProvider.SyntheticPrompt prompt){throw new AssertionError();}
            public ChatProvider.Result plan(egovframework.example.auth.domain.SessionActor actor,QuestionPlanPrompt prompt){
                return new ChatProvider.Result(prompt.question().contains("연차")
                        ?"{\"kind\":\"DOCUMENT\",\"query\":\"휴가 신청\"}"
                        :"{\"kind\":\"CONTACT\",\"query\":\"EMP-002\"}",false);
            }
        };
        var service=new AiQuestionService(sessions,new QuestionPolicy(),organization,documents,planner,
                event->{assertThat(audit.insert(event)).isEqualTo(1);},Clock.systemUTC());
        for(String question:List.of("002번 연락처 알려줘","연차 신청 절차를 자세히 알려줘")){
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new UsernamePasswordAuthenticationToken(new AuthenticatedEmployee("EMP-002",accounts.find("EMP-002").orElseThrow().credentialsVersion()),null,List.of()));
            SecurityContextHolder.setContext(context);var session=new MockHttpSession();
            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
            var request=new MockHttpServletRequest();request.setSession(session);
            request.setContent(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(Map.of("question",question)));
            var answer=service.answer(request);
            if(question.contains("연차")) assertThat(answer.answerType()).isEqualTo(QuestionModels.AnswerType.DOCUMENT);
            else assertThat(answer.structuredFacts()).singleElement().extracting(
                    egovframework.example.organization.dto.DirectoryModels.EmployeeView::employeeId).isEqualTo("EMP-002");
        }
    }
}
