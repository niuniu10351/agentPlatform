package com.agentflow;

import com.agentflow.domain.CiType;
import com.agentflow.domain.Project;
import com.agentflow.git.CommitInfo;
import com.agentflow.git.GitService;
import com.agentflow.pipeline.PipelineService;
import com.agentflow.service.ProjectService;
import com.agentflow.web.Dtos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class PipelineFlowIntegrationTest {

    /** 内存数据库每次启动都会重置自增 id，因此每次测试运行使用独立的工作区根目录，避免复用上次残留的 git 仓库 */
    private static final String WORKSPACE_ID = UUID.randomUUID().toString().substring(0, 8);

    @DynamicPropertySource
    static void workspaceRoot(DynamicPropertyRegistry registry) {
        registry.add("agentflow.workspace-root", () -> "target/test-workspaces/" + WORKSPACE_ID);
    }

    @Autowired
    private ProjectService projectService;
    @Autowired
    private PipelineService pipelineService;
    @Autowired
    private GitService gitService;

    @Test
    void fullPipelineWithNoApprovalShouldCompleteAndCommitEachStage() throws Exception {
        String name = "flow-" + UUID.randomUUID().toString().substring(0, 8);
        Project project = projectService.create(name, "integration test", "Java 17", null, null, CiType.NONE, null);
        Path workspace = projectService.workspaceOf(project);
        assertTrue(Files.exists(workspace.resolve(".git")));

        Dtos.RunDetailDto created = pipelineService.createRun(project.getId(),
                new Dtos.CreateRunRequest("任务管理服务", "实现一个简单的任务管理服务", "NONE"));
        assertNotNull(created.branch());
        assertTrue(created.branch().startsWith("agentflow/run-"));

        Dtos.RunDetailDto done = await(15000, () -> pipelineService.getRunDetail(created.id()),
                r -> r.status().equals("COMPLETED") || r.status().equals("FAILED"));
        assertEquals("COMPLETED", done.status(), "运行失败: " + done.errorMessage());

        // 六个阶段全部成功，且都是第一次执行成功
        assertEquals(6, done.stages().size());
        assertTrue(done.stages().stream().allMatch(s -> s.status().equals("SUCCEEDED")));
        assertTrue(done.stages().stream().allMatch(s -> s.attempt() == 1));
        assertTrue(done.stages().stream().allMatch(s -> s.commitId() != null && !s.commitId().isBlank()));

        // 关键产物文件写入工作区
        assertTrue(Files.exists(workspace.resolve("docs/01-requirements.md")));
        assertTrue(Files.exists(workspace.resolve("docs/02-architecture.md")));
        assertTrue(Files.exists(workspace.resolve("docs/03-detailed-design.md")));
        assertTrue(Files.exists(workspace.resolve("pom.xml")));
        assertTrue(Files.exists(workspace.resolve("src/main/java/com/example/taskflow/TaskService.java")));
        assertTrue(Files.exists(workspace.resolve("src/test/java/com/example/taskflow/TaskServiceTest.java")));
        assertTrue(Files.exists(workspace.resolve("Dockerfile")));
        assertTrue(Files.exists(workspace.resolve(".github/workflows/ci.yml")));
        assertTrue(Files.exists(workspace.resolve("docs/06-deployment.md")));

        // git：运行分支 + 初始化提交 + 6 个阶段提交
        assertEquals(created.branch(), gitService.currentBranch(workspace));
        List<CommitInfo> commits = gitService.log(workspace, "refs/heads/" + created.branch(), 20);
        assertEquals(7, commits.size());
        assertTrue(commits.get(0).message().contains("[agentflow][DEPLOYMENT]"));
        assertTrue(commits.get(5).message().contains("[agentflow][REQUIREMENT_ANALYSIS]"));

        // 产物快照与日志
        assertTrue(done.artifacts().size() >= 10, "artifacts: " + done.artifacts().size());
        List<Dtos.LogDto> logs = pipelineService.listLogs(created.id(), 0);
        assertTrue(logs.stream().anyMatch(l -> l.message().contains("流水线全部阶段完成")));

        // 通过接口读取产物内容 & 工作区文件
        Dtos.ArtifactDto reqArtifact = done.artifacts().stream()
                .filter(a -> a.path().equals("docs/01-requirements.md")).findFirst().orElseThrow();
        Dtos.ArtifactContentDto content = pipelineService.getArtifactContent(reqArtifact.id());
        assertTrue(content.content().contains("需求规格"));
        assertTrue(pipelineService.readWorkspaceFile(created.id(), "docs/01-requirements.md").content().contains("需求规格"));
        assertTrue(pipelineService.listWorkspaceFiles(created.id()).stream().anyMatch(f -> f.path().equals("Dockerfile")));
    }

    @Test
    void approvalGateShouldPauseRejectReworkAndComplete() throws Exception {
        String name = "gate-" + UUID.randomUUID().toString().substring(0, 8);
        Project project = projectService.create(name, "approval test", "Java 17", null, null, CiType.NONE, null);

        Dtos.RunDetailDto created = pipelineService.createRun(project.getId(),
                new Dtos.CreateRunRequest(null, "实现一个任务管理服务", "KEY_GATES"));
        long runId = created.id();

        // 1. 第一个审批门：架构设计完成后暂停
        Dtos.RunDetailDto gate1 = await(15000, () -> pipelineService.getRunDetail(runId),
                r -> r.status().equals("WAITING_APPROVAL") || r.status().equals("FAILED"));
        assertEquals("WAITING_APPROVAL", gate1.status(), "运行失败: " + gate1.errorMessage());
        assertNotNull(gate1.pendingApproval());
        assertEquals("ARCHITECTURE_DESIGN", gate1.pendingApproval().stageCode());
        assertEquals("DETAILED_DESIGN", gate1.pendingApproval().nextStage());
        assertEquals(2, gate1.stages().stream().filter(s -> s.status().equals("SUCCEEDED")).count());

        // 2. 打回重做：带修改意见 → 架构设计第 2 次执行后再次到达审批门
        pipelineService.reject(runId, "请补充安全设计章节");
        Dtos.RunDetailDto gate1Again = await(15000, () -> pipelineService.getRunDetail(runId),
                r -> (r.status().equals("WAITING_APPROVAL")
                        && r.stages().stream().anyMatch(s -> s.stageCode().equals("ARCHITECTURE_DESIGN")
                        && s.attempt() == 2 && s.status().equals("SUCCEEDED")))
                        || r.status().equals("FAILED"));
        assertEquals("WAITING_APPROVAL", gate1Again.status(), "运行失败: " + gate1Again.errorMessage());
        Dtos.StageDto arch = gate1Again.stages().stream()
                .filter(s -> s.stageCode().equals("ARCHITECTURE_DESIGN")).findFirst().orElseThrow();
        assertEquals(2, arch.attempt());
        assertTrue(gate1Again.approvals().stream()
                .anyMatch(a -> a.decision().equals("REJECTED") && a.comment().contains("安全设计")));

        // 3. 通过 → 详细设计、编码实现 → 第二个审批门（编码实现后）
        pipelineService.approve(runId, "架构 OK");
        Dtos.RunDetailDto gate2 = await(15000, () -> pipelineService.getRunDetail(runId),
                r -> (r.status().equals("WAITING_APPROVAL") && r.pendingApproval() != null
                        && r.pendingApproval().stageCode().equals("IMPLEMENTATION"))
                        || r.status().equals("FAILED"));
        assertEquals("WAITING_APPROVAL", gate2.status(), "运行失败: " + gate2.errorMessage());
        assertEquals("TESTING", gate2.pendingApproval().nextStage());
        assertTrue(gate2.approvals().stream().anyMatch(a -> a.decision().equals("APPROVED")));

        // 4. 通过 → 测试验证 → 第三个审批门（进入部署前）
        pipelineService.approve(runId, null);
        Dtos.RunDetailDto gate3 = await(15000, () -> pipelineService.getRunDetail(runId),
                r -> (r.status().equals("WAITING_APPROVAL") && r.pendingApproval() != null
                        && r.pendingApproval().stageCode().equals("TESTING"))
                        || r.status().equals("FAILED"));
        assertEquals("WAITING_APPROVAL", gate3.status(), "运行失败: " + gate3.errorMessage());
        assertEquals("DEPLOYMENT", gate3.pendingApproval().nextStage());

        // 5. 通过 → 部署上线 → 全部完成
        pipelineService.approve(runId, "部署 OK");
        Dtos.RunDetailDto done = await(15000, () -> pipelineService.getRunDetail(runId),
                r -> r.status().equals("COMPLETED") || r.status().equals("FAILED"));
        assertEquals("COMPLETED", done.status(), "运行失败: " + done.errorMessage());
        assertTrue(done.stages().stream().allMatch(s -> s.status().equals("SUCCEEDED")));
        assertEquals(3, done.approvals().stream().filter(a -> a.decision().equals("APPROVED")).count());
        assertEquals(1, done.approvals().stream().filter(a -> a.decision().equals("REJECTED")).count());
    }

    @Test
    void projectTechStackConstraintShouldBeOptional() {
        // 方案 A：技术栈约束是可选的——留空则保存为 null（由架构设计阶段自主选型）
        String name = "nostack-" + UUID.randomUUID().toString().substring(0, 8);
        Project empty = projectService.create(name, "no tech stack", "", null, null, CiType.NONE, null);
        assertNull(empty.getTechStack(), "未指定技术栈约束时应保存为空");

        // 填写时去除首尾空白后保存（多选拼接后的值原样保存）
        String name2 = "stack-" + UUID.randomUUID().toString().substring(0, 8);
        Project withStack = projectService.create(name2, "with tech stack", " Spring Boot 3, MySQL 8 ", null, null, CiType.NONE, null);
        assertEquals("Spring Boot 3, MySQL 8", withStack.getTechStack());
    }

    private <T> T await(long timeoutMs, Supplier<T> supplier, Predicate<T> done) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        T last = null;
        while (System.currentTimeMillis() < deadline) {
            last = supplier.get();
            if (last != null && done.test(last)) {
                return last;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("等待条件超时，最后状态: " + last);
    }
}
