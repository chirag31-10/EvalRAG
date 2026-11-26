package com.evalrag.eval.repository;

import com.evalrag.eval.model.EvalRunResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface EvalRunResultRepository extends JpaRepository<EvalRunResult, UUID> {
    List<EvalRunResult> findAllByRunId(UUID runId);
}
