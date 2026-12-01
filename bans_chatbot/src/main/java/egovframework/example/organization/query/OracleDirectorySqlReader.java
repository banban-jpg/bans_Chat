package egovframework.example.organization.query;

import egovframework.example.auth.domain.SessionActor;
import egovframework.example.common.exception.ApiException;
import egovframework.example.organization.fixture.SyntheticOrganizationFixture;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;

/** Execute model SQL over a server-scoped relation containing unchanged synthetic records only. */
@Repository
@Profile("oracle")
public class OracleDirectorySqlReader implements DirectorySqlReader {
    private final DataSource dataSource;
    public OracleDirectorySqlReader(DataSource dataSource) { this.dataSource = dataSource; }

    @Override public Rows read(SessionActor actor, DirectorySqlQuery query) {
        if (actor == null || !actor.activeEmployee())
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "로그인이 필요합니다.");
        var parameters = new MapSqlParameterSource();
        query.parameters().forEach(parameters::addValue);
        parameters.addValue("my_department", actor.departmentCode());
        var predicates = new ArrayList<String>();
        int index = 0;
        for (var employee : SyntheticOrganizationFixture.employees()) {
            String prefix = "fixture" + index++ + "_";
            var department = SyntheticOrganizationFixture.departments().stream()
                    .filter(d -> d.departmentCode().equals(employee.departmentCode())).findFirst().orElseThrow();
            String[] columns = {"e.employee_code", "e.display_name", "d.department_code", "d.department_name",
                    "e.job_title", "e.company_email", "e.extension_no", "e.duty_summary"};
            String[] values = {employee.employeeId(), employee.displayName(), employee.departmentCode(), department.departmentName(),
                    employee.jobTitle(), employee.companyEmail(), employee.extensionNo(), employee.dutySummary()};
            var matches = new ArrayList<String>();
            for (int i = 0; i < columns.length; i++) {
                String name = prefix + i;
                matches.add(columns[i] + " = :" + name);
                parameters.addValue(name, values[i]);
            }
            predicates.add("(" + String.join(" AND ", matches) + ")");
        }
        String source = "SELECT e.employee_code, e.display_name, d.department_code, d.department_name, "
                + "e.job_title, e.company_email, e.extension_no, e.duty_summary "
                + "FROM employee e JOIN department d ON d.department_id=e.department_id "
                + "WHERE e.employment_status <> 'DEPARTED' AND d.active_yn='Y' AND (" + String.join(" OR ", predicates) + ")";
        String statement = "WITH employee_directory AS (" + source + ") SELECT * FROM (" + query.sql() + ") WHERE ROWNUM <= 51";
        var parsed = NamedParameterUtils.parseSqlStatement(statement);
        String jdbcSql = NamedParameterUtils.substituteNamedParameters(parsed, parameters);
        Object[] values = NamedParameterUtils.buildValueArray(parsed, parameters, null);
        try (var connection = dataSource.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (var readOnly = connection.createStatement()) { readOnly.execute("SET TRANSACTION READ ONLY"); }
                try (var prepared = connection.prepareStatement(jdbcSql)) {
                    prepared.setQueryTimeout(3);
                    prepared.setMaxRows(51);
                    for (int i = 0; i < values.length; i++) prepared.setString(i + 1, (String) values[i]);
                    try (var result = prepared.executeQuery()) {
                        var rows = new ArrayList<Map<String, String>>();
                        var metadata = result.getMetaData();
                        while (result.next()) {
                            var row = new LinkedHashMap<String, String>();
                            for (int i = 1; i <= metadata.getColumnCount(); i++)
                                row.put(metadata.getColumnLabel(i).toLowerCase(Locale.ROOT), result.getString(i));
                            rows.add(row);
                        }
                        return new Rows(rows.stream().limit(50).toList(), rows.size() > 50);
                    }
                }
            } finally {
                connection.rollback();
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException ignored) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_SQL_UNAVAILABLE", "직원 조회를 완료하지 못했습니다.");
        }
    }
}
