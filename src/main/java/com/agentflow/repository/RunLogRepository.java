package com.agentflow.repository;

import com.agentflow.domain.RunLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RunLogRepository extends JpaRepository<RunLog, Long> {

    List<RunLog> findByRunIdAndIdGreaterThanOrderByIdAsc(Long runId, Long afterId);

    List<RunLog> findByRunIdOrderByIdAsc(Long runId);
}
