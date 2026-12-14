package com.agentflow.repository;

import com.agentflow.domain.StageExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StageExecutionRepository extends JpaRepository<StageExecution, Long> {

    List<StageExecution> findByRunIdOrderByOrderIndexAsc(Long runId);
}
