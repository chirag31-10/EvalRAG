package com.evalrag.eval.repository;

import com.evalrag.eval.model.EvalRun;
import com.evalrag.eval.model.RetrievalStrategy;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface EvalRunRepository extends JpaRepository<EvalRun, UUID> {

    List<EvalRun> findAllByComparisonIdAndDatasetIdAndTopK(UUID comparisonId, UUID datasetId, int topK);

    /** Returns runs for a dataset ordered by recency — used by the regression gate. */
    List<EvalRun> findAllByDatasetIdAndStrategyOrderByRunAtDesc(
            UUID datasetId, RetrievalStrategy strategy, Pageable pageable);

    List<EvalRun> findAllByDatasetIdOrderByRunAtDesc(UUID datasetId, Pageable pageable);
}
