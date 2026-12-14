package com.agentflow.repository;

import com.agentflow.domain.ApprovalRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ApprovalRecordRepository extends JpaRepository<ApprovalRecord, Long> {

    List<ApprovalRecord> findByRunIdOrderByIdAsc(Long runId);
}
