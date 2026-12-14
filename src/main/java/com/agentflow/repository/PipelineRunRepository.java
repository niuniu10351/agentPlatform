package com.agentflow.repository;

import com.agentflow.domain.PipelineRun;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PipelineRunRepository extends JpaRepository<PipelineRun, Long> {

    List<PipelineRun> findByProjectIdOrderByIdDesc(Long projectId);

    List<PipelineRun> findAllByOrderByIdDesc();
}
