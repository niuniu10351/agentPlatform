package com.agentflow.service;

import com.agentflow.domain.LogLevel;
import com.agentflow.domain.RunLog;
import com.agentflow.domain.StageCode;
import com.agentflow.repository.RunLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * 流水线运行日志：写入失败不影响主流程。
 */
@Service
public class RunLogService {

    private static final Logger log = LoggerFactory.getLogger(RunLogService.class);
    private static final int MAX_MESSAGE_LENGTH = 8000;

    private final RunLogRepository runLogRepository;

    public RunLogService(RunLogRepository runLogRepository) {
        this.runLogRepository = runLogRepository;
    }

    public void log(Long runId, StageCode stage, LogLevel level, String message) {
        try {
            RunLog entry = new RunLog();
            entry.setRunId(runId);
            entry.setStageCode(stage);
            entry.setLevel(level == null ? LogLevel.INFO : level);
            String msg = message == null ? "" : message;
            entry.setMessage(msg.length() > MAX_MESSAGE_LENGTH ? msg.substring(0, MAX_MESSAGE_LENGTH) + "..." : msg);
            entry.setCreatedAt(Instant.now());
            runLogRepository.save(entry);
        } catch (Exception e) {
            log.warn("写入运行日志失败 runId={}: {}", runId, e.getMessage());
        }
    }

    public List<RunLog> listAfter(Long runId, long afterId) {
        return runLogRepository.findByRunIdAndIdGreaterThanOrderByIdAsc(runId, afterId);
    }
}
