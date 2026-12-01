package egovframework.example.ai.question;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Duration;

/** One transient question for intent selection. No account claims, database rows or chat history. */
public final class QuestionPlanPrompt {
    private final String question;
    private final Duration timeout;

    public QuestionPlanPrompt(String question, Duration timeout) {
        if (question == null || question.isBlank() || question.codePointCount(0, question.length()) > QuestionPolicy.MAX_QUESTION
                || question.chars().anyMatch(Character::isISOControl) || timeout == null || timeout.isNegative()
                || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(10)) > 0) throw QuestionPolicy.invalid();
        if (!QuestionPolicy.approvedForPlanner(question)) throw QuestionPolicy.invalid();
        this.question = question;
        this.timeout = timeout;
    }

    @JsonIgnore public String question() { return question; }
    @JsonIgnore public Duration timeout() { return timeout; }
    @Override public String toString() { return "QuestionPlanPrompt[text=<redacted>]"; }
}
