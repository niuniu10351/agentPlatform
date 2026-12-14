package com.agentflow.repository;

import com.agentflow.domain.Artifact;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ArtifactRepository extends JpaRepository<Artifact, Long> {

    List<Artifact> findByRunIdOrderByIdAsc(Long runId);

    List<Artifact> findByRunIdAndStageCodeOrderByIdAsc(Long runId, com.agentflow.domain.StageCode stageCode);
}
