package egovframework.example.ai.question;

import com.fasterxml.jackson.annotation.JsonIgnore;
import egovframework.example.organization.query.DirectorySqlReader.Rows;
import java.time.Duration;

/** Transient capability minted after an authorized synthetic SQL read. */
public final class SqlAnswerPrompt {
    private final String question;
    private final Rows rows;
    private final Duration timeout;
    private final String status;
    SqlAnswerPrompt(String question, Rows rows, String status, Duration timeout) {
        this.question = question; this.rows = rows; this.status = status; this.timeout = timeout;
    }
    @JsonIgnore public String status() { return status; }
    @JsonIgnore public String question() { return question; }
    @JsonIgnore public Rows rows() { return rows; }
    @JsonIgnore public Duration timeout() { return timeout; }
    @Override public String toString() { return "SqlAnswerPrompt[redacted]"; }
}
