package com.evalrag.eval.repository;

import com.evalrag.eval.model.EvalDataset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface EvalDatasetRepository extends JpaRepository<EvalDataset, UUID> {
    Optional<EvalDataset> findByName(String name);
}
