package egovframework.example.ai.question;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import egovframework.example.ai.provider.*;
import egovframework.example.ai.tool.ToolRunBudget;
import egovframework.example.audit.domain.AiQuestionEvent;
import egovframework.example.audit.repository.AiQuestionAudit;
import egovframework.example.auth.service.CurrentSessionService;
import egovframework.example.common.exception.ApiException;
import egovframework.example.common.response.RequestIdFilter;
import egovframework.example.document.dto.DocumentModels.SourceFragment;
import egovframework.example.document.service.DocumentSearchService;
import egovframework.example.organization.dto.DirectoryModels.*;
import egovframework.example.organization.service.OrganizationService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import static egovframework.example.ai.question.QuestionModels.*;

/** Bounded single turn. Live directory questions use model SQL and composition under server identity/ACL. */
@Service
public class AiQuestionService {
    private static final String NO_ANSWER = "확인 가능한 권한 내 근거가 없어 답변할 수 없습니다.";
    private final CurrentSessionService sessions;
    private final QuestionPolicy policy;
    private final OrganizationService organization;
    private final DocumentSearchService documents;
    private final ChatProvider provider;
    private final AiQuestionAudit audit;
    private final Clock clock;
    private final OutboundDisclosurePolicy disclosure;
    private SqlQuestionService sqlQuestions;
    private final ObjectMapper drafts = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(512).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public AiQuestionService(CurrentSessionService sessions, QuestionPolicy policy, OrganizationService organization,
                             DocumentSearchService documents, ChatProvider provider, AiQuestionAudit audit, Clock clock) {
        this.sessions = sessions; this.policy = policy; this.organization = organization; this.documents = documents;
        this.provider = provider; this.audit = audit; this.clock = clock;
        this.disclosure = new OutboundDisclosurePolicy(documents);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public AiQuestionService(CurrentSessionService sessions, QuestionPolicy policy, OrganizationService organization,
                             DocumentSearchService documents, ChatProvider provider, AiQuestionAudit audit, Clock clock,
                             SqlQuestionService sqlQuestions) {
        this(sessions, policy, organization, documents, provider, audit, clock);
        this.sqlQuestions = sqlQuestions;
    }
    public boolean geminiEnabled() { return provider instanceof GeminiProvider; }
    private static final class Trace {
        String actor;
        AiQuestionEvent.Model model = AiQuestionEvent.Model.NONE;
        AiQuestionEvent.Outcome outcome = AiQuestionEvent.Outcome.SUCCESS;
        AiQuestionEvent.AnswerKind kind = AiQuestionEvent.AnswerKind.NONE;
        QuestionExecution execution;
    }
    public Answer answer(HttpServletRequest request) {
        var trace = new Trace(); long startNanos = System.nanoTime();
        ToolRunBudget budget = null; boolean acquired = false;
        try {
            trace.actor = sessions.requireCurrent(request).employeeId();
            budget = ToolRunBudget.of(request.getSession(false)); var started = budget.begin(clock); acquired = true;
            boolean sqlMode = provider instanceof SqlQuestionProvider && sqlQuestions != null && sqlQuestions.available();
            var execution = new QuestionExecution(clock, started, sqlMode); trace.execution = execution; execution.stage();
            String input;
            try { input = policy.parse(request.getInputStream().readNBytes(QuestionPolicy.MAX_BYTES + 1)); }
            catch (java.io.IOException discarded) { throw QuestionPolicy.invalid(); }
            Answer result;
            String requestId = RequestIdFilter.from(request);
            if (sqlMode && QuestionPolicy.approvedForPlanner(input)) {
                trace.model = provider instanceof GeminiProvider ? AiQuestionEvent.Model.GEMINI_FLASH_LITE : AiQuestionEvent.Model.MOCK;
                result = sqlQuestions.answer(request, input, (SqlQuestionProvider) provider, execution, requestId,
                        query -> plannedDocument(request, query, execution, requestId));
            } else if (provider instanceof QuestionPlannerProvider planner && QuestionPolicy.approvedForPlanner(input)
                    && !DirectoryFields.mobileRequested(input)) {
                result = planned(request, input, planner, execution, trace, requestId);
            } else {
                var reviewed = policy.review(input);
                if (reviewed.isEmpty()) {
                    trace.outcome = AiQuestionEvent.Outcome.DENIED; result = unavailable(requestId, execution);
                } else if (reviewed.get().kind() == QuestionPolicy.Kind.DOCUMENT) {
                    result = document(request, reviewed.get(), execution, trace, requestId);
                } else result = structured(request, reviewed.get(), execution, requestId);
            }
            trace.kind = AiQuestionEvent.AnswerKind.valueOf(result.answerType().name());
            return result;
        } catch (ApiException safe) {
            trace.outcome = safe.code().startsWith("AI_UPSTREAM") || safe.code().equals("AI_TIMEOUT")
                    || safe.status().is5xxServerError() ? AiQuestionEvent.Outcome.ERROR : AiQuestionEvent.Outcome.DENIED;
            throw safe;
        } catch (Exception discarded) {
            trace.outcome = AiQuestionEvent.Outcome.ERROR;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "AI request unavailable.");
        } finally {
            if (acquired) budget.finish();
            int millis = (int) Math.min(60000, Math.max(0, (System.nanoTime() - startNanos) / 1_000_000));
            try {
                audit.record(new AiQuestionEvent(trace.actor, trace.model, trace.kind, trace.outcome,
                        trace.execution == null ? 0 : trace.execution.toolCalls(),
                        trace.execution == null ? 0 : trace.execution.providerCalls(), millis));
            } catch (RuntimeException discarded) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_AUDIT_UNAVAILABLE", "AI audit unavailable.");
            }
        }
    }
    private record Plan(QuestionPolicy.Kind kind, String query, Set<DirectoryFields> fields) { }

    private Plan parsePlan(String text) {
        if (text == null || text.getBytes(StandardCharsets.UTF_8).length > 2048) return null;
        try {
            var node = drafts.readTree(text);
            if (node == null || !node.isObject() || node.size() != (node.has("fields") ? 3 : 2) || !node.path("kind").isTextual()
                    || !node.path("query").isTextual()) return null;
            String kind = node.path("kind").textValue(), query = node.path("query").textValue().strip();
            var fields = EnumSet.noneOf(DirectoryFields.class);
            if (node.has("fields")) {
                if (!node.get("fields").isArray()) return null;
                for (var field : node.get("fields"))
                    if (!field.isTextual() || !fields.add(DirectoryFields.valueOf(field.textValue()))) return null;
            }
            if ("UNANSWERABLE".equals(kind)) return query.isEmpty() ? new Plan(null, "", fields) : null;
            if (query.isEmpty() || query.codePointCount(0, query.length()) > 100
                    || query.chars().anyMatch(Character::isISOControl)) return null;
            var selected = QuestionPolicy.Kind.valueOf(kind);
            if (selected == QuestionPolicy.Kind.CONTACT) {
                query = query.replace(" ", "");
                if (query.matches("[0-9]{3,10}")) query = "EMP-" + query;
                else if (query.matches("(?i)EMP-?[0-9]{3,10}")) query = "EMP-" + query.replaceFirst("(?i)EMP-?", "");
                if (!query.matches("EMP-[0-9]{3,10}|[\\p{L}\\p{N}]{2,30}")) return null;
            } else if (selected == QuestionPolicy.Kind.DOCUMENT) {
                // Search the canonical title phrase rather than a conversational variant.
                if ((query.contains("연차") || query.contains("휴가")) && query.contains("신청"))
                    query = "휴가 신청";
            }
            return new Plan(selected, query, fields);
        } catch (Exception discarded) { return null; }
    }

    private Answer planned(HttpServletRequest request, String question, QuestionPlannerProvider planner, QuestionExecution execution, Trace trace, String id) {
        var prompt = new QuestionPlanPrompt(question, execution.remaining());
        trace.model = provider instanceof GeminiProvider ? AiQuestionEvent.Model.GEMINI_FLASH_LITE : AiQuestionEvent.Model.MOCK;
        execution.provider();
        var draft = planner.plan(sessions.requireCurrent(request), prompt);
        var plan = parsePlan(draft == null ? null : draft.text());
        if (draft == null || draft.mock() || plan == null || plan.kind() == null) {
            trace.outcome = AiQuestionEvent.Outcome.DENIED;
            return unavailable(id, execution);
        }
        var intent = new QuestionPolicy.Intent(plan.kind(), question, plan.query());
        return plan.kind() == QuestionPolicy.Kind.DOCUMENT
                ? plannedDocument(request, plan.query(), execution, id)
                : structured(request, intent, execution, id, plan.fields());
    }

    private Answer plannedDocument(HttpServletRequest request, String query, QuestionExecution execution, String id) {
        var first = authorizedSource(request, query, execution);
        if (first == null) return unavailable(id, execution);
        var current = authorizedSource(request, query, execution);
        sessions.requireCurrent(request); execution.stage();
        if (current == null || current.documentId() != first.documentId() || current.versionId() != first.versionId()
                || current.fragmentId() != first.fragmentId() || !excerpt(current).equals(excerpt(first))) {
            return new Answer(NO_ANSWER, AnswerType.UNANSWERABLE, List.of(), List.of(), id);
        }
        String url = "/api/documents/" + current.documentId() + "/versions/" + current.versionId() + "/fragments/" + current.fragmentId();
        return new Answer("확인된 문서 내용: " + excerpt(current), AnswerType.DOCUMENT, List.of(),
                List.of(new Source(current.documentId(), current.versionId(), current.fragmentId(), current.title(), url)), id);
    }

    private SourceFragment authorizedSource(HttpServletRequest request, String query, QuestionExecution execution) {
        execution.tool(); var hits = documents.search(sessions.requireCurrent(request), query, 0, 5);
        if (hits.hasMore() || hits.items().size() != 1) return null;
        var hit = hits.items().getFirst(); execution.tool();
        try { return documents.source(sessions.requireCurrent(request), hit.documentId(), hit.versionId(), hit.fragmentId()); }
        catch (ApiException denied) { if (denied.status() == HttpStatus.NOT_FOUND) return null; throw denied; }
    }
    private Answer structured(HttpServletRequest request, QuestionPolicy.Intent intent, QuestionExecution execution, String id) {
        return structured(request, intent, execution, id, DirectoryFields.requested(intent));
    }

    private Answer structured(HttpServletRequest request, QuestionPolicy.Intent intent, QuestionExecution execution,
                              String id, Set<DirectoryFields> fields) {
        if (DirectoryFields.mobileRequested(intent.canonicalQuestion()))
            return guidance("직원 디렉터리에서 조회 가능한 연락 정보는 회사 이메일과 내선입니다.", id);
        var first = people(request, intent, execution);
        if (first.total() == 0) return guidance("조회할 수 있는 직원 중에서 일치하는 결과를 찾지 못했습니다.", id);
        boolean team = intent.kind() == QuestionPolicy.Kind.TEAM;
        var current = people(request, intent, execution);
        sessions.requireCurrent(request);
        execution.stage();
        if (!first.equals(current)) return guidance(NO_ANSWER, id);
        if (!team && current.total() > 1) return guidance("여러 직원이 일치합니다. 원하시는 직원의 사번으로 다시 질문해 주세요.", id);
        var facts = current.items().stream().map(row -> DirectoryFields.project(row, fields)).toList();
        var lines = facts.stream().map(DirectoryFields::describe).toList();
        String answer = String.join("\n", lines);
        if (team && current.total() > facts.size()) answer += "\n총 " + current.total() + "명 중 처음 " + facts.size() + "명입니다.";
        return new Answer(answer, AnswerType.STRUCTURED, facts, List.of(), id);
    }

    private Answer guidance(String message, String id) {
        return new Answer(message, AnswerType.UNANSWERABLE, List.of(), List.of(), id);
    }

    private Page people(HttpServletRequest request, QuestionPolicy.Intent intent, QuestionExecution execution) {
        var actor = sessions.requireCurrent(request);
        execution.tool();
        String target = intent.query();
        if (intent.kind() == QuestionPolicy.Kind.CONTACT && target.matches("EMP-[0-9]{3,10}")) {
            var person = organization.findByCode(actor, target);
            return person == null ? new Page(List.of(), 0, 0, 1) : new Page(List.of(person), 1, 0, 1);
        }
        String department = "";
        if (intent.kind() == QuestionPolicy.Kind.TEAM) {
            if (target.equals("우리팀")) department = actor.departmentCode();
            else {
                execution.tool();
                String key = QuestionPolicy.departmentKey(target);
                var matches = organization.departments(actor).stream().filter(d -> d.departmentCode().equals(target)
                        || QuestionPolicy.departmentKey(d.departmentName()).equals(key)).toList();
                if (matches.size() != 1) return new Page(List.of(), 0, 0, 100);
                department = matches.getFirst().departmentCode();
            }
            if (department == null || department.isBlank()) return new Page(List.of(), 0, 0, 100);
        }
        boolean contact = intent.kind() == QuestionPolicy.Kind.CONTACT;
        var search = new Search(contact ? target : "", department,
                intent.kind() == QuestionPolicy.Kind.TASK_OWNER ? target : "", 0,
                intent.kind() == QuestionPolicy.Kind.TEAM ? 100 : 2, "employeeId", contact);
        return organization.search(actor, search);
    }
    private Answer document(HttpServletRequest request, QuestionPolicy.Intent intent, QuestionExecution execution, Trace trace, String id) {
        var first = uniqueSource(request, intent, execution);
        if (first == null) return unavailable(id, execution);
        String excerpt = excerpt(first);
        var prompt = new GroundedPrompt(intent, excerpt, execution.remaining());
        if (provider instanceof MockGeminiProvider) trace.model = AiQuestionEvent.Model.MOCK;
        else if (provider instanceof GeminiProvider) trace.model = AiQuestionEvent.Model.GEMINI_FLASH_LITE;
        else throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "AI request unavailable.");
        execution.provider();
        var draft = provider.grounded(sessions.requireCurrent(request), prompt);
        if (draft == null || draft.mock() != (provider instanceof MockGeminiProvider) || !validQuote(draft.text(), prompt)) {
            trace.outcome = AiQuestionEvent.Outcome.DENIED; return unavailable(id, execution);
        }
        var current = uniqueSource(request, intent, execution);
        sessions.requireCurrent(request); execution.stage();
        if (current == null || current.documentId() != first.documentId() || current.versionId() != first.versionId()
                || current.fragmentId() != first.fragmentId() || !excerpt(current).equals(excerpt)) {
            return new Answer(NO_ANSWER, AnswerType.UNANSWERABLE, List.of(), List.of(), id);
        }
        String url = "/api/documents/" + current.documentId() + "/versions/" + current.versionId() + "/fragments/" + current.fragmentId();
        return new Answer("확인된 가상 문서 내용: " + excerpt, AnswerType.DOCUMENT, List.of(),
                List.of(new Source(current.documentId(), current.versionId(), current.fragmentId(), current.title(), url)), id);
    }
    private SourceFragment uniqueSource(HttpServletRequest request, QuestionPolicy.Intent intent, QuestionExecution execution) {
        execution.tool(); var hits = documents.search(sessions.requireCurrent(request), intent.query(), 0, 5);
        // Ambiguous or conflicting candidates are not resolved by a model's guess.
        if (hits.hasMore() || hits.items().size() != 1) return null;
        var hit = hits.items().getFirst(); execution.tool();
        try { return disclosure.requireAllowed(sessions.requireCurrent(request), intent, hit.documentId(), hit.versionId(), hit.fragmentId()); }
        catch (ApiException denied) { if (denied.status() == HttpStatus.NOT_FOUND) return null; throw denied; }
    }
    private String excerpt(SourceFragment source) {
        String body = source.content(); return body.substring(0, body.offsetByCodePoints(0, Math.min(GroundedPrompt.MAX_EXCERPT, body.codePointCount(0, body.length()))));
    }
    private boolean validQuote(String draft, GroundedPrompt prompt) {
        if (draft == null || draft.getBytes(StandardCharsets.UTF_8).length > 4096) return false;
        try {
            var node = drafts.readTree(draft);
            return node != null && node.isObject() && node.size() == 2 && node.path("evidenceId").isTextual()
                    && node.path("quote").isTextual() && "S1".equals(node.path("evidenceId").textValue())
                    && prompt.excerpt().equals(node.path("quote").textValue());
        } catch (Exception discarded) { return false; }
    }
    private Answer unavailable(String id, QuestionExecution execution) {
        execution.stage(); return new Answer(NO_ANSWER, AnswerType.UNANSWERABLE, List.of(), List.of(), id);
    }
}
