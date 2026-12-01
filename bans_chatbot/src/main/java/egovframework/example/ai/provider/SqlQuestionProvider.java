package egovframework.example.ai.provider;

import egovframework.example.ai.question.QuestionPlanPrompt;
import egovframework.example.ai.question.SqlAnswerPrompt;
import egovframework.example.auth.domain.SessionActor;

public interface SqlQuestionProvider extends QuestionPlannerProvider {
    Result writeSql(SessionActor actor, QuestionPlanPrompt prompt);
    Result compose(SessionActor actor, SqlAnswerPrompt prompt);
}
