package egovframework.example.ai.provider;

import egovframework.example.ai.question.QuestionPlanPrompt;
import egovframework.example.auth.domain.SessionActor;

/** A model can propose one read intent; it never receives database tools or writes SQL. */
public interface QuestionPlannerProvider extends ChatProvider {
    Result plan(SessionActor actor, QuestionPlanPrompt prompt);
}
