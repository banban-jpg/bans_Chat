package egovframework.example.ai.question;

import egovframework.example.organization.dto.DirectoryModels.EmployeeView;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;

/** Empty projection retains the original general contact card. */
enum DirectoryFields {
    NAME, EMAIL, EXTENSION;

    static boolean mobileRequested(String question) {
        return question.contains("휴대전화") || question.contains("휴대폰") || question.contains("핸드폰");
    }

    static Set<DirectoryFields> requested(QuestionPolicy.Intent intent) {
        String text = intent.canonicalQuestion().replace(" ", "").replace(intent.query().replace(" ", ""), "");
        var fields = EnumSet.noneOf(DirectoryFields.class);
        if (text.contains("이름") || text.contains("성명") || text.contains("누구")) fields.add(NAME);
        if (text.contains("메일")) fields.add(EMAIL);
        if (text.contains("내선") || text.contains("전화번호")) fields.add(EXTENSION);
        if (intent.kind() == QuestionPolicy.Kind.TEAM && fields.isEmpty()) {
            fields.add(NAME);
            if (text.contains("연락처")) {
                fields.add(EMAIL);
                fields.add(EXTENSION);
            }
        }
        return fields;
    }

    static EmployeeView project(EmployeeView employee, Set<DirectoryFields> fields) {
        if (fields.isEmpty()) return employee;
        return new EmployeeView(null, fields.contains(NAME) ? employee.displayName() : null,
                null, null, fields.contains(EMAIL) ? employee.companyEmail() : null,
                fields.contains(EXTENSION) ? employee.extensionNo() : null);
    }

    static String describe(EmployeeView fact) {
        var parts = new ArrayList<String>();
        if (fact.displayName() != null) parts.add(fact.displayName());
        if (fact.departmentCode() != null) parts.add(fact.departmentCode());
        if (fact.companyEmail() != null) parts.add(fact.companyEmail());
        if (fact.extensionNo() != null) parts.add("내선 " + fact.extensionNo());
        return String.join(" · ", parts);
    }
}
