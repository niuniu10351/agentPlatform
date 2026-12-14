package com.agentflow.repository;

import com.agentflow.domain.CiBuild;
import com.agentflow.domain.CiBuildStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CiBuildRepository extends JpaRepository<CiBuild, Long> {

    List<CiBuild> findByRunIdOrderByIdDesc(Long runId);

    Optional<CiBuild> findFirstByRunIdOrderByIdDesc(Long runId);

    Optional<CiBuild> findFirstByRunIdAndStatusOrderByIdDesc(Long runId, CiBuildStatus status);
}
