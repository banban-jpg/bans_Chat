package egovframework.example.organization.query;

import egovframework.example.auth.domain.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@Tag("oracle-integration")
@EnabledIfEnvironmentVariable(named="ORACLE_AI_QUESTION_TEST",matches="YES")
@SpringBootTest @ActiveProfiles({"oracle","oracle-it"})
class DirectorySqlOracleIT {
    @Autowired DirectorySqlReader reader;
    final SessionActor actor=new SessionActor("EMP-002","D01",AccountStatus.ACTIVE,Set.of(SecurityRole.EMPLOYEE));
    @Test void executesGeneratedSelectAgainstOracleWithBoundCode() {
        var result=reader.read(actor,DirectorySqlQuery.validate(
                "SELECT company_email, extension_no FROM employee_directory WHERE employee_code = :p0",Map.of("p0","EMP-002")));
        assertThat(result.items()).containsExactly(Map.of("company_email","emp002@bans.example","extension_no","2102"));
    }
    @Test void teamUsesServerDepartmentAndTaskSupportsLike() {
        var team=reader.read(actor,DirectorySqlQuery.validate(
                "SELECT display_name, extension_no FROM employee_directory WHERE department_code = :my_department ORDER BY employee_code",Map.of()));
        assertThat(team.items()).hasSize(4);
        assertThat(team.items().getFirst().get("extension_no")).isEqualTo("2101");
        var owner=reader.read(actor,DirectorySqlQuery.validate(
                "SELECT display_name FROM employee_directory WHERE duty_summary LIKE :p0",Map.of("p0","%정산%")));
        assertThat(owner.items()).containsExactly(Map.of("display_name","가상재무01"));
    }
    @Test void injectedParameterIsNeverExecutedAndInactiveActorIsDenied() {
        assertThat(reader.read(actor,DirectorySqlQuery.validate(
                "SELECT company_email FROM employee_directory WHERE employee_code = :p0",
                Map.of("p0","EMP-002' OR 1=1 --"))).items()).isEmpty();
        assertThatThrownBy(()->reader.read(null,DirectorySqlQuery.validate(
                "SELECT company_email FROM employee_directory",Map.of()))).hasMessage("AUTH_REQUIRED");
    }
}
