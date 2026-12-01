package egovframework.example.organization.query;

import java.util.*;
import java.util.regex.Pattern;
import egovframework.example.common.exception.ApiException;
import org.springframework.http.HttpStatus;

/** Complete SELECT grammar. Anything outside it is rejected before JDBC. */
public final class DirectorySqlQuery {
    public static final List<String> COLUMNS = List.of("employee_code", "display_name", "department_code",
            "department_name", "job_title", "company_email", "extension_no", "duty_summary");
    private static final String COLUMN = "(?:" + String.join("|", COLUMNS) + ")";
    private static final String CONDITION = COLUMN + " (?:=|LIKE) :(?:p[0-9]|my_department)";
    private static final Pattern SELECT = Pattern.compile("SELECT " + COLUMN + "(?: *, *" + COLUMN + ")*"
            + " FROM employee_directory(?: WHERE " + CONDITION + "(?: (?:AND|OR) " + CONDITION + ")*)?"
            + "(?: ORDER BY " + COLUMN + "(?: ASC| DESC)?(?: *, *" + COLUMN + "(?: ASC| DESC)?)*)?",
            Pattern.CASE_INSENSITIVE);
    private final String sql;
    private final Map<String, String> parameters;
    private DirectorySqlQuery(String sql, Map<String, String> parameters) {
        this.sql = sql;
        this.parameters = Map.copyOf(parameters);
    }
    public static DirectorySqlQuery validate(String sql, Map<String, String> parameters) {
        if (sql == null || sql.length() > 2000 || parameters == null || parameters.size() > 10) throw denied();
        String normalized = sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (!SELECT.matcher(normalized).matches()) throw denied();
        var names = new HashSet<String>();
        var matcher = Pattern.compile(":([a-z_0-9]+)").matcher(normalized);
        while (matcher.find()) names.add(matcher.group(1));
        names.remove("my_department");
        if (!names.equals(parameters.keySet())) throw denied();
        for (var entry : parameters.entrySet()) {
            String value = entry.getValue();
            if (!entry.getKey().matches("p[0-9]") || value == null || value.isBlank() || value.length() > 100
                    || value.chars().anyMatch(Character::isISOControl)) throw denied();
        }
        String[] selected = normalized.substring(7, normalized.indexOf(" from ")).split("\\s*,\\s*");
        if (Arrays.stream(selected).distinct().count() != selected.length) throw denied();
        return new DirectorySqlQuery(normalized, parameters);
    }
    public String sql() { return sql; }
    public Map<String, String> parameters() { return parameters; }
    @Override public String toString() { return "DirectorySqlQuery[redacted]"; }
    private static ApiException denied() {
        return new ApiException(HttpStatus.BAD_REQUEST, "AI_SQL_REJECTED", "조회 SQL을 검증할 수 없습니다.");
    }
}
