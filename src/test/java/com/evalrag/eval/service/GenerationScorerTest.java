package com.evalrag.eval.service;

import com.evalrag.answer.model.AnswerResponse;
import com.evalrag.answer.service.GroundedAnswerService;
import com.evalrag.eval.model.QueryType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GenerationScorerTest {

    private final GroundedAnswerService answers = mock(GroundedAnswerService.class);
    private final ChatModel judge = mock(ChatModel.class);
    private final GenerationScorer scorer = new GenerationScorer(answers, judge, new ObjectMapper(), 6000);

    @Test
    void distinguishesUnsupportedAnswerFromRefusal() {
        var citation = new AnswerResponse.Citation(1, UUID.randomUUID(), UUID.randomUUID(), null, "Evidence.");
        when(answers.generate("question", List.of())).thenReturn(
                new AnswerResponse("A claim. [1]", List.of(citation), false));
        reply("""
                {"grounded":false}
                """);

        var trial = scorer.score("question", QueryType.CONCEPTUAL, List.of());

        assertThat(trial.refused()).isFalse();
        assertThat(trial.grounded()).isFalse();
    }

    @Test
    void scoresOutOfScopeRefusalWithoutAJudgeCall() {
        when(answers.generate("question", List.of())).thenReturn(AnswerResponse.insufficientEvidence());

        var trial = scorer.score("question", QueryType.OUT_OF_SCOPE, List.of());

        assertThat(trial.expectedRefusal()).isTrue();
        assertThat(trial.refused()).isTrue();
        assertThat(trial.grounded()).isNull();
        verifyNoInteractions(judge);
    }

    @Test
    void rejectsMalformedJudgeOutput() {
        when(answers.generate("question", List.of())).thenReturn(new AnswerResponse("Answer", List.of(), false));
        reply("""
                {"grounded":"true"}
                """);

        assertThatThrownBy(() -> scorer.score("question", QueryType.EXACT_MATCH, List.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void reportsRefusalRatesAndGroundednessWithSeparateDenominators() {
        var summary = RetrievalEvaluationRunner.summarizeGeneration(List.of(
                new GenerationScorer.Trial("grounded", false, false, true),
                new GenerationScorer.Trial("false refusal", true, false, null),
                new GenerationScorer.Trial("correct refusal", true, true, null),
                new GenerationScorer.Trial("incorrect answer", false, true, null)));

        assertThat(summary.sampledQueries()).isEqualTo(4);
        assertThat(summary.judgedAnswers()).isEqualTo(1);
        assertThat(summary.groundedness()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(summary.outOfScopeRefusalRate()).isEqualByComparingTo("0.5");
        assertThat(summary.answerableFalseRefusalRate()).isEqualByComparingTo("0.5");
    }

    private void reply(String raw) {
        when(judge.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(raw)))));
    }
}
