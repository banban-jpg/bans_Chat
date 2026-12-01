package egovframework.example.organization.query;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class DirectorySqlQueryTest {
    @Test void acceptsGeneratedSelectWithBoundFiltersAndOrdering() {
        var query = DirectorySqlQuery.validate("SELECT display_name, extension_no FROM employee_directory "
                + "WHERE department_code = :my_department AND duty_summary LIKE :p0 ORDER BY employee_code", Map.of("p0","%정산%"));
        assertThat(query.sql()).contains("where department_code = :my_department");
        assertThat(query.toString()).doesNotContain("정산", "SELECT");
    }

    @Test void rejectsAnySyntaxOutsideTheCompleteReadGrammar() {
        for (String sql : new String[]{"DELETE FROM employee_directory", "SELECT * FROM employee_directory",
                "SELECT password_hash FROM employee_account",
                "SELECT company_email FROM employee_directory UNION SELECT password_hash FROM employee_account",
                "SELECT company_email FROM employee_directory; DELETE FROM employee",
                "SELECT company_email FROM employee_directory FOR UPDATE",
                "SELECT company_email FROM employee_directory WHERE employee_code = :p0 OR 1=1",
                "SELECT company_email FROM employee_directory@remote",
                "SELECT dbms_lock.sleep(10) FROM employee_directory",
                "SELECT company_email FROM employee_directory --comment",
                "SELECT company_email FROM employee_directory /*comment*/",
                "SELECT company_email FROM employee_directory WHERE employee_code = 'EMP-002'"}) {
            assertThatThrownBy(() -> DirectorySqlQuery.validate(sql, Map.of())).hasMessageContaining("SQL");
        }
        assertThatThrownBy(() -> DirectorySqlQuery.validate(
                "SELECT company_email FROM employee_directory WHERE employee_code = :p0",Map.of())).hasMessageContaining("SQL");
        assertThatThrownBy(() -> DirectorySqlQuery.validate(
                "SELECT company_email FROM employee_directory",Map.of("my_department","D03"))).hasMessageContaining("SQL");
    }

    @Test void injectionInsideAParameterRemainsData() {
        var query = DirectorySqlQuery.validate("SELECT extension_no FROM employee_directory WHERE employee_code = :p0",
                Map.of("p0","EMP-002' OR 1=1 --"));
        assertThat(query.sql()).doesNotContain("1=1");
        assertThat(query.parameters().get("p0")).contains("1=1");
    }
}
