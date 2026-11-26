package com.evalrag.answer.controller;

import com.evalrag.answer.model.AnswerResponse;
import com.evalrag.answer.service.GroundedAnswerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AnswerController {

    private final GroundedAnswerService answers;

    public AnswerController(GroundedAnswerService answers) {
        this.answers = answers;
    }

    @PostMapping("/api/v1/answer")
    public AnswerResponse answer(@Valid @RequestBody AnswerRequest request) {
        return answers.answer(request.query().strip(), request.topK() == null ? 5 : request.topK());
    }

    public record AnswerRequest(@NotBlank @Size(max = 1_000) String query,
                                @Min(1) @Max(20) Integer topK) {}
}
