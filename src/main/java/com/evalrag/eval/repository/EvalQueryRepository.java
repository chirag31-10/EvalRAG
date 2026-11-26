package com.evalrag.eval.repository;

import com.evalrag.eval.model.EvalQuery;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface EvalQueryRepository extends JpaRepository<EvalQuery, UUID> {
    List<EvalQuery> findAllByDatasetId(UUID datasetId);
}
