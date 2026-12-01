package egovframework.example.ai.question;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import egovframework.example.common.exception.ApiException;
import egovframework.example.organization.fixture.SyntheticOrganizationFixture;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Bounded input validation; reviewed examples remain the offline Mock fallback. */
@Component
public class QuestionPolicy {
    public static final int MAX_BYTES = 2048, MAX_QUESTION = 200;
    public static final String NOTICE = "Gemini 모드에서는 질문과 조회된 합성 직원 정보가 Google로 전송되어 SQL과 답변이 생성됩니다. 가상 시연 질문만 입력하고 실제 업무자료·개인정보·기밀은 입력하지 마세요. 서버는 현재 권한으로 확인된 직원·문서만 조회하며 대화 원문을 저장하지 않습니다.";
    public enum Kind { DOCUMENT, TASK_OWNER, CONTACT, TEAM }
    private static final String FIELD = "(?:이름|성명|(?:회사 *)?이?메일|내선(?:번호)?|전화 *번호|연락처|(?:휴대전화|휴대폰|핸드폰)(?: *번호)?)";
    private static final String FIELDS = FIELD + "(?:(?:이랑|랑|과|와|하고| 및 |,| +) *" + FIELD + ")*";
    private static final String END = "(?:[을를이가은는])? *(?:(?:좀 *)?(?:알려줘요?|알려주세요|알려줄래|확인해줘|확인해 주세요|뭐야|뭐예요|누구야|누구예요))?[?？.]?";
    private static final Pattern CONTACT = Pattern.compile(
            "((?i:EMP-?[0-9]{3,10})|[0-9]{3,10}번|[\\p{L}\\p{N}]{2,30}?(?: +[0-9]{2})?)의? +"
                    + FIELDS + END);
    private static final Pattern TEAM = Pattern.compile(
            "(우리 *팀|(?:가상 *)?[가-힣]{1,20}?(?:팀|부서|부)|D[0-9]{2})(?:의)? *(?:직원들?|팀원들?|명단)? *(?:" + FIELDS + ")?" + END);
    private static final Pattern OWNER = Pattern.compile("([가-힣A-Za-z0-9 ]{1,40}?) +담당자" + END);
    static String departmentKey(String name) {
        return name.replace(" ", "").replaceFirst("^가상", "").replaceFirst("(?:부서|팀|부)$", "");
    }
    static String contactKey(String name) {
        String key = name.replace(" ", "").replaceFirst("번$", "");
        if (key.matches("(?i)(?:EMP-?)?[0-9]{3,10}"))
            return "EMP-" + key.replaceFirst("(?i)^EMP-?", "");
        return key;
    }
    public record Intent(Kind kind, String canonicalQuestion, String query) {
        @Override public String toString() { return "QuestionIntent[kind=" + kind + ", text=<redacted>]"; }
    }
    private static final Map<String, Intent> REVIEWED = Map.ofEntries(
            doc("연차 신청 절차", "휴가 신청"), doc("연차 신청 절차 알려줘", "휴가 신청"),
            doc("가상 회사의 휴가 신청 안내를 찾아주세요.", "휴가 신청"),
            doc("연차 신청 절차를 자세히 알려줘", "휴가 신청"),
            doc("배포 절차", "배포 체크리스트"), doc("가상 개발부의 배포 안내를 찾아주세요.", "배포 체크리스트"),
            doc("폐기된 장비 안내", "구형 장비 안내"), doc("비존재 규정", "비존재 규정"),
            doc("가상 순간이동 규정", "순간이동"),
            Map.entry("출장비 담당자", new Intent(Kind.TASK_OWNER, "출장비 담당자", "정산")),
            Map.entry("출장비 담당자를 알려주세요.", new Intent(Kind.TASK_OWNER, "출장비 담당자를 알려주세요.", "정산")));
    private final ObjectMapper json = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(512).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static Map.Entry<String, Intent> doc(String question, String query) {
        return Map.entry(question, new Intent(Kind.DOCUMENT, question, query));
    }
    public String parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw invalid();
        try {
            var root = json.readTree(bytes);
            if (root == null || !root.isObject()) throw invalid();
            Set<String> allowed = Set.of("question", "callerId", "userId", "employeeId", "role", "roles", "departmentId");
            root.fieldNames().forEachRemaining(key -> { if (!allowed.contains(key)) throw invalid(); });
            var question = root.path("question");
            if (!question.isTextual()) throw invalid(); String value = question.textValue();
            if (value.isBlank() || value.codePointCount(0, value.length()) > MAX_QUESTION
                    || value.chars().anyMatch(Character::isISOControl)) throw invalid();
            return value;
        } catch (ApiException safe) { throw safe; }
        catch (Exception discarded) { throw invalid(); }
    }
    public static Optional<Intent> review(String question) {
        if (question == null) return Optional.empty();
        String normalized = question.strip();
        var known = REVIEWED.get(normalized); if (known != null) return Optional.of(known);
        var team = TEAM.matcher(normalized);
        if (team.matches()) return Optional.of(new Intent(Kind.TEAM, normalized, team.group(1).replace(" ", "")));
        var owner = OWNER.matcher(normalized);
        if (owner.matches()) {
            String task = owner.group(1).strip();
            if (task.equals("출장비") || task.equals("출장비 정산")) task = "정산";
            return Optional.of(new Intent(Kind.TASK_OWNER, normalized, task));
        }
        var contact = CONTACT.matcher(normalized);
        return contact.matches() ? Optional.of(new Intent(Kind.CONTACT, normalized, contactKey(contact.group(1)))) : Optional.empty();
    }
    static boolean approvedForPlanner(String question) {
        var reviewed = review(question);
        if (reviewed.isPresent() && reviewed.get().kind() == Kind.CONTACT &&
                SyntheticOrganizationFixture.employees().stream().anyMatch(e ->
                        e.employeeId().equals(reviewed.get().query()) || e.displayName().equals(reviewed.get().query())))
            return true;
        String normalized = question.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
        boolean employee = SyntheticOrganizationFixture.employees().stream().anyMatch(e ->
                normalized.contains(e.employeeId().replace("-", "")) || normalized.contains(e.displayName()));
        boolean department = SyntheticOrganizationFixture.departments().stream().anyMatch(d ->
                normalized.contains(departmentKey(d.departmentName())));
        return employee || department || normalized.contains("우리팀")
                || normalized.contains("연차") || normalized.contains("휴가")
                || normalized.contains("출장비") || normalized.contains("배포");
    }
    public List<String> examples() {
        return List.of("연차 신청 절차", "출장비 정산 담당자가 누구야?", "가상인사02 연락처 알려줘",
                "EMP-002 이메일 뭐야?", "인사팀 직원들 이름이랑 내선 알려줘", "배포 절차", "비존재 규정");
    }
    static ApiException invalid() { return new ApiException(HttpStatus.BAD_REQUEST, "AI_QUESTION_INPUT_INVALID", "Invalid question request."); }
}
