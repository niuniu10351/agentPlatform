package com.agentflow.agent;

import com.agentflow.domain.Artifact;
import com.agentflow.domain.StageCode;
import com.agentflow.repository.ArtifactRepository;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组装上游阶段产出文本（作为当前阶段 Agent 的输入上下文）。
 * 每个阶段有字符预算，超出部分截断；同一路径多次返工只取最新版本。
 */
@Component
public class ContextAssembler {

    private final ArtifactRepository artifactRepository;

    private static final Map<StageCode, Integer> BUDGETS = Map.of(
            StageCode.REQUIREMENT_ANALYSIS, 8000,
            StageCode.ARCHITECTURE_DESIGN, 12000,
            StageCode.DETAILED_DESIGN, 12000,
            StageCode.IMPLEMENTATION, 20000,
            StageCode.TESTING, 8000,
            StageCode.DEPLOYMENT, 6000);

    public ContextAssembler(ArtifactRepository artifactRepository) {
        this.artifactRepository = artifactRepository;
    }

    public Map<StageCode, String> assemble(Long runId, StageCode currentStage) {
        List<Artifact> all = artifactRepository.findByRunIdOrderByIdAsc(runId);

        // 按阶段分组，同路径取最新产物（id 升序遍历，后者覆盖前者）
        Map<StageCode, LinkedHashMap<String, Artifact>> grouped = new EnumMap<>(StageCode.class);
        for (Artifact artifact : all) {
            if (artifact.getStageCode() == null || artifact.getStageCode().order() >= currentStage.order()) {
                continue;
            }
            grouped.computeIfAbsent(artifact.getStageCode(), k -> new LinkedHashMap<>())
                    .put(artifact.getPath(), artifact);
        }

        Map<StageCode, String> result = new EnumMap<>(StageCode.class);
        for (Map.Entry<StageCode, LinkedHashMap<String, Artifact>> entry : grouped.entrySet()) {
            int budget = BUDGETS.getOrDefault(entry.getKey(), 8000);
            StringBuilder sb = new StringBuilder();
            for (Artifact artifact : entry.getValue().values()) {
                int remaining = budget - sb.length();
                if (remaining <= 200) {
                    break;
                }
                String content = artifact.getContent() == null ? "" : artifact.getContent();
                sb.append("### 文件: ").append(artifact.getPath()).append('\n');
                sb.append("```\n");
                int limit = remaining - 120;
                if (content.length() > limit) {
                    sb.append(content, 0, Math.max(0, limit))
                            .append("\n... [内容已截断，原文件共 ").append(content.length()).append(" 字符] ...\n");
                } else {
                    sb.append(content).append('\n');
                }
                sb.append("```\n\n");
            }
            if (sb.length() > 0) {
                result.put(entry.getKey(), sb.toString().trim());
            }
        }
        return result;
    }
}
