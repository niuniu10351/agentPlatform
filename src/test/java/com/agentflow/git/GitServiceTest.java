package com.agentflow.git;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitServiceTest {

    private final GitService git = new GitService();

    @Test
    void shouldInitCommitBranchTagDiffAndLog(@TempDir Path tmp) throws Exception {
        Path repo = tmp.resolve("repo");
        git.initRepository(repo, "main");
        assertTrue(git.isRepository(repo));

        Files.writeString(repo.resolve("README.md"), "# demo\n");
        CommitInfo first = git.commitAll(repo, "init", "AgentFlow", "agentflow@local");
        assertNotNull(first);
        assertTrue(first.shortId().length() >= 7);
        assertEquals("main", git.currentBranch(repo));

        // 工作区干净时不应产生空提交
        assertNull(git.commitAll(repo, "noop", "AgentFlow", "agentflow@local"));

        // 创建并切换到运行分支，再提交一个阶段产物
        git.createAndCheckoutBranch(repo, "agentflow/run-1");
        assertEquals("agentflow/run-1", git.currentBranch(repo));
        Files.writeString(repo.resolve("a.txt"), "hello\n");
        CommitInfo second = git.commitAll(repo, "add a", "AgentFlow", "agentflow@local");
        assertNotNull(second);

        List<CommitInfo> log = git.log(repo, "refs/heads/agentflow/run-1", 10);
        assertEquals(2, log.size());
        assertEquals("add a", log.get(0).message());
        assertTrue(log.get(1).message().startsWith("init"));

        String diff = git.diff(repo, "HEAD~1", "HEAD");
        assertTrue(diff.contains("a.txt"));
        assertTrue(diff.contains("hello"));

        git.tag(repo, "v0.1.0", "release", "AgentFlow", "agentflow@local");

        // 切回 main 并在其上新建另一个分支
        git.checkout(repo, "main");
        assertEquals(1, git.log(repo, "refs/heads/main", 10).size());
        git.createAndCheckoutBranch(repo, "agentflow/run-2");
        assertEquals("agentflow/run-2", git.currentBranch(repo));
    }

    @Test
    void shouldPushToLocalBareRemote(@TempDir Path tmp) throws Exception {
        Path bare = tmp.resolve("remote.git");
        git.initRepository(bare, "main");

        Path repo = tmp.resolve("work");
        git.initRepository(repo, "main");
        Files.writeString(repo.resolve("README.md"), "# demo\n");
        git.commitAll(repo, "init", "AgentFlow", "agentflow@local");

        String result = git.push(repo, bare.toAbsolutePath().toString(), null);
        assertTrue(result.contains("refs/heads/main"));
    }
}
