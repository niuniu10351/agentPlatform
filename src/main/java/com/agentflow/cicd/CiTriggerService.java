package com.agentflow.cicd;

import com.agentflow.domain.CiBuild;
import com.agentflow.domain.CiBuildStatus;
import com.agentflow.domain.CiType;
import com.agentflow.domain.PipelineRun;
import com.agentflow.domain.Project;
import com.agentflow.repository.CiBuildRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 远程 CI 触发：把当前运行的分支/引用提交给 GitHub Actions、GitLab CI 或 Jenkins。
 *
 * <p>项目 ciConfig 为 JSON：
 * <ul>
 *   <li>GITHUB_ACTIONS: {"owner":"xx","repo":"yy","workflow":"ci.yml","ref":"main","token":"ghp_..."}</li>
 *   <li>GITLAB_CI: {"baseUrl":"https://gitlab.com","projectId":"123","ref":"main","token":"glptt-..."}</li>
 *   <li>JENKINS: {"jobUrl":"https://jenkins.example.com/job/demo","token":"..."}</li>
 * </ul>
 */
@Service
public class CiTriggerService {

    private final CiBuildRepository ciBuildRepository;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public CiTriggerService(CiBuildRepository ciBuildRepository, ObjectMapper objectMapper) {
        this.ciBuildRepository = ciBuildRepository;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(30_000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public CiBuild trigger(PipelineRun run, Project project) {
        if (project.getCiType() == null || project.getCiType() == CiType.NONE) {
            throw new IllegalStateException("项目未配置远程 CI 类型（ciType），请先更新项目设置");
        }
        if (project.getCiConfig() == null || project.getCiConfig().isBlank()) {
            throw new IllegalStateException("项目未配置 ciConfig（JSON 触发参数）");
        }
        JsonNode cfg;
        try {
            cfg = objectMapper.readTree(project.getCiConfig());
        } catch (Exception e) {
            throw new IllegalArgumentException("ciConfig 不是合法 JSON: " + e.getMessage());
        }

        CiBuild build = new CiBuild();
        build.setRunId(run.getId());
        build.setProjectId(project.getId());
        build.setTrigger(project.getCiType().name());
        build.setStatus(CiBuildStatus.RUNNING);
        build.setStartedAt(Instant.now());
        build.setCommand(describe(project.getCiType(), cfg));
        build = ciBuildRepository.save(build);

        try {
            String message = switch (project.getCiType()) {
                case GITHUB_ACTIONS -> dispatchGithub(cfg, run, project);
                case GITLAB_CI -> triggerGitlab(cfg, run);
                case JENKINS -> triggerJenkins(cfg);
                default -> throw new IllegalStateException("不支持的 CI 类型: " + project.getCiType());
            };
            build.setStatus(CiBuildStatus.SUCCESS);
            build.setExitCode(0);
            build.setOutput(message);
        } catch (RestClientResponseException e) {
            build.setStatus(CiBuildStatus.FAILED);
            build.setExitCode(e.getStatusCode().value());
            build.setOutput("远程 CI 返回错误 HTTP " + e.getStatusCode().value() + ": "
                    + truncate(e.getResponseBodyAsString(), 2000));
        } catch (Exception e) {
            build.setStatus(CiBuildStatus.FAILED);
            build.setOutput("触发远程 CI 失败: " + e.getMessage());
        }
        build.setFinishedAt(Instant.now());
        return ciBuildRepository.save(build);
    }

    private String dispatchGithub(JsonNode cfg, PipelineRun run, Project project) {
        String owner = required(cfg, "owner");
        String repo = required(cfg, "repo");
        String workflow = cfg.path("workflow").asText("ci.yml");
        String ref = cfg.path("ref").asText(project.getDefaultBranch());
        String token = required(cfg, "token");

        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("run_id", String.valueOf(run.getId()));
        inputs.put("branch", run.getBranch() == null ? "" : run.getBranch());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ref", ref);
        body.put("inputs", inputs);

        ResponseEntity<Void> resp = restClient.post()
                .uri("https://api.github.com/repos/{owner}/{repo}/actions/workflows/{workflow}/dispatches",
                        owner, repo, workflow)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
        return "GitHub Actions workflow_dispatch 已提交: " + owner + "/" + repo + " " + workflow + "@" + ref
                + "（HTTP " + resp.getStatusCode().value() + "）";
    }

    private String triggerGitlab(JsonNode cfg, PipelineRun run) {
        String baseUrl = cfg.path("baseUrl").asText("https://gitlab.com");
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String projectId = required(cfg, "projectId");
        String ref = cfg.path("ref").asText("main");
        String token = required(cfg, "token");
        String uri = baseUrl + "/api/v4/projects/" + encode(projectId) + "/trigger/pipeline?token="
                + encode(token) + "&ref=" + encode(ref);
        ResponseEntity<String> resp = restClient.post().uri(uri).retrieve().toEntity(String.class);
        return "GitLab pipeline 已触发（ref=" + ref + "）: " + truncate(resp.getBody(), 1000);
    }

    private String triggerJenkins(JsonNode cfg) {
        String jobUrl = required(cfg, "jobUrl");
        String token = cfg.path("token").asText("");
        String url = jobUrl;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.endsWith("/build")) {
            url = url + "/build";
        }
        if (!token.isBlank()) {
            url = url + "?token=" + encode(token);
        }
        ResponseEntity<String> resp = restClient.post().uri(url).retrieve().toEntity(String.class);
        return "Jenkins 构建已触发（HTTP " + resp.getStatusCode().value() + "）";
    }

    private static String describe(CiType type, JsonNode cfg) {
        return switch (type) {
            case GITHUB_ACTIONS -> "POST actions/workflows/" + cfg.path("workflow").asText("ci.yml")
                    + "/dispatches @" + cfg.path("ref").asText("main");
            case GITLAB_CI -> "POST /api/v4/projects/" + cfg.path("projectId").asText("?") + "/trigger/pipeline @"
                    + cfg.path("ref").asText("main");
            case JENKINS -> "POST " + cfg.path("jobUrl").asText("?") + "/build";
            default -> type.name();
        };
    }

    private static String required(JsonNode cfg, String field) {
        String v = cfg.path(field).asText("");
        if (v.isBlank()) {
            throw new IllegalStateException("ciConfig 缺少必填字段: " + field);
        }
        return v;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
