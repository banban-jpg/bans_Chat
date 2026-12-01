package egovframework.example.ai.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import egovframework.example.ai.provider.*;
import egovframework.example.audit.repository.InMemoryAiQuestionAudit;
import egovframework.example.auth.repository.InMemoryAccountRepository;
import egovframework.example.organization.repository.InMemoryOrganizationRepository;
import egovframework.example.organization.query.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles({"test","fixture-test"})
class AiSqlQuestionMockMvcTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired InMemoryAccountRepository accounts;
    @Autowired InMemoryOrganizationRepository directory;
    @Autowired InMemoryAiQuestionAudit audit;
    @Autowired PasswordEncoder passwords;
    @MockitoBean(extraInterfaces=SqlQuestionProvider.class) ChatProvider provider;
    @MockitoBean DirectorySqlReader reader;
    static final String SQL = "SELECT company_email FROM employee_directory WHERE employee_code = :p0";
    @BeforeEach void setup() {
        directory.resetForTest(); accounts.resetForTest(); audit.resetForTest();
        when(((SqlQuestionProvider) provider).writeSql(any(),any())).thenReturn(new ChatProvider.Result(
                "{\"mode\":\"ONE\",\"sql\":\""+SQL+"\",\"parameters\":[{\"name\":\"p0\",\"value\":\"EMP-002\"}],\"documentQuery\":\"\"}",false));
        when(reader.read(any(),any())).thenReturn(new DirectorySqlReader.Rows(
                List.of(Map.of("company_email","emp002@bans.example")),false));
        when(((SqlQuestionProvider) provider).compose(any(),any())).thenReturn(new ChatProvider.Result(
                "{\"answer\":\"해당 직원의 회사 이메일은 emp002@bans.example입니다.\"}",false));
    }
    MockHttpSession login() throws Exception {
        String password=UUID.randomUUID()+"Aa1!";
        accounts.provisionForTest("EMP-002",passwords.encode(password));
        return (MockHttpSession)mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("employeeCode","EMP-002","password",password))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    org.springframework.test.web.servlet.ResultActions ask() throws Exception {
        return mvc.perform(post("/api/ai/questions").session(login()).with(csrf()).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("question","emp002 이멜 알려줘"))));
    }
    @Test void actualApiRunsModelSqlThenSendsResultToModelAndReturnsItsAnswer() throws Exception {
        when(((SqlQuestionProvider) provider).compose(any(),any())).thenAnswer(call -> {
            egovframework.example.ai.question.SqlAnswerPrompt prompt=call.getArgument(1);
            assertThat(prompt.rows().items()).containsExactly(Map.of("company_email","emp002@bans.example"));
            assertThat(prompt.status()).isEqualTo("FOUND");
            return new ChatProvider.Result("{\"answer\":\"조회한 회사 이메일은 emp002@bans.example입니다.\"}",false);
        });
        ask().andExpect(status().isOk()).andExpect(jsonPath("$.data.answer").value("조회한 회사 이메일은 emp002@bans.example입니다."))
                .andExpect(jsonPath("$.data.structuredFacts[0].companyEmail").value("emp002@bans.example"))
                .andExpect(jsonPath("$.data.structuredFacts[0].extensionNo").doesNotExist());
        verify(reader,times(2)).read(any(),argThat(q -> q.sql().equals(SQL.toLowerCase(Locale.ROOT))
                &&q.parameters().get("p0").equals("EMP-002")));
        var order=inOrder(provider,reader);
        order.verify((SqlQuestionProvider) provider).writeSql(any(),any());order.verify(reader).read(any(),any());
        order.verify((SqlQuestionProvider) provider).compose(any(),any());order.verify(reader).read(any(),any());
        assertThat(audit.eventsForTest()).singleElement().satisfies(event->assertThat(event.providerCalls()).isEqualTo(2));
    }
    @Test void rejectsUnsafeGeneratedSqlBeforeExecutingOrComposing() throws Exception {
        when(((SqlQuestionProvider) provider).writeSql(any(),any())).thenReturn(new ChatProvider.Result(
                "{\"mode\":\"ONE\",\"sql\":\"DELETE FROM employee\",\"parameters\":[],\"documentQuery\":\"\"}",false));
        ask().andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("AI_SQL_REJECTED"));
        verifyNoInteractions(reader);verify((SqlQuestionProvider) provider,never()).compose(any(),any());
    }
    @Test void rejectsInventedContactValues() throws Exception {
        when(((SqlQuestionProvider) provider).compose(any(),any())).thenReturn(new ChatProvider.Result("{\"answer\":\"내선 9999\"}",false));
        ask().andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AI_SQL_RESPONSE_INVALID"));
    }
    @Test void discardsAnswerWhenDataChangesDuringComposition() throws Exception {
        var calls=new AtomicInteger();
        when(reader.read(any(),any())).thenAnswer(call->calls.incrementAndGet()==1
                ? new DirectorySqlReader.Rows(List.of(Map.of("company_email","emp002@bans.example")),false)
                : new DirectorySqlReader.Rows(List.of(),false));
        ask().andExpect(status().isOk()).andExpect(jsonPath("$.data.answerType").value("UNANSWERABLE"))
                .andExpect(jsonPath("$.data.structuredFacts.length()").value(0));
    }
}
