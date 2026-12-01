package egovframework.example.ai.question;

import egovframework.example.ai.tool.ToolRunBudget;
import egovframework.example.common.exception.ApiException;
import java.time.*;
import org.springframework.http.HttpStatus;

/** Bounded single turn. SQL mode allows two provider calls within a 25-second total deadline. */
final class QuestionExecution {
    private final Clock clock;
    private final Instant started;
    private int stages, tools, providerCalls;
    private final boolean sqlMode;
    QuestionExecution(Clock clock, Instant started) { this(clock, started, false); }
    QuestionExecution(Clock clock, Instant started, boolean sqlMode) {
        this.clock = clock; this.started = started; this.sqlMode = sqlMode;
    }
    void stage() {
        if (sqlMode) {
            if (Duration.between(started, clock.instant()).compareTo(Duration.ofSeconds(25)) >= 0) throw limited();
        } else ToolRunBudget.checkTime(started, clock);
        if (++stages > (sqlMode ? 12 : 8)) throw limited();
    }
    void tool() { stage(); if (++tools > 4) throw limited(); }
    void provider() { stage(); if (++providerCalls > (sqlMode ? 2 : 1)) throw limited(); }
    Duration remaining() {
        stage();
        var remaining = Duration.between(clock.instant(), started.plusSeconds(sqlMode ? 25 : 10));
        return remaining.compareTo(Duration.ofSeconds(10)) > 0 ? Duration.ofSeconds(10) : remaining;
    }
    int toolCalls() { return Math.min(tools, 4); }
    int providerCalls() { return Math.min(providerCalls, 2); }
    private ApiException limited() { return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_ORCHESTRATION_LIMIT", "AI orchestration limit reached."); }
}
