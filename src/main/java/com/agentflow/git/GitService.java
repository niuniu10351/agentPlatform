package com.agentflow.git;

import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.PushCommand;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.NoHeadException;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.treewalk.AbstractTreeIterator;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 基于 JGit 的 git 操作封装：平台用它管理每个项目的代码仓库与每个阶段产物的提交。
 */
@Service
public class GitService {

    private static final Logger log = LoggerFactory.getLogger(GitService.class);

    /** 初始化空仓库（含默认分支与本地提交身份） */
    public void initRepository(Path dir, String defaultBranch) {
        try {
            Files.createDirectories(dir);
            try (Git git = Git.init().setDirectory(dir.toFile()).setInitialBranch(defaultBranch).call()) {
                configureIdentity(git.getRepository(), "AgentFlow", "agentflow@local");
            }
        } catch (Exception e) {
            throw new GitException("初始化 git 仓库失败: " + e.getMessage(), e);
        }
    }

    /** 克隆远程仓库到 dir（可选 token，用于私有仓库） */
    public void cloneRepository(Path dir, String remoteUrl, String token) {
        try {
            Files.createDirectories(dir);
            CloneCommand cmd = Git.cloneRepository()
                    .setURI(remoteUrl)
                    .setDirectory(dir.toFile())
                    .setCloneAllBranches(true)
                    .setTimeout(120);
            if (token != null && !token.isBlank()) {
                cmd.setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", token));
            }
            try (Git git = cmd.call()) {
                configureIdentity(git.getRepository(), "AgentFlow", "agentflow@local");
            }
        } catch (Exception e) {
            throw new GitException("克隆远程仓库失败: " + rootMessage(e), e);
        }
    }

    public boolean isRepository(Path dir) {
        return dir != null && Files.exists(dir.resolve(".git"));
    }

    public String currentBranch(Path dir) {
        try (Git git = Git.open(dir.toFile())) {
            return git.getRepository().getBranch();
        } catch (IOException e) {
            throw new GitException("读取当前分支失败: " + e.getMessage(), e);
        }
    }

    /** 切换到指定的本地分支/引用 */
    public void checkout(Path dir, String ref) {
        try (Git git = Git.open(dir.toFile())) {
            git.checkout().setName(ref).call();
        } catch (Exception e) {
            throw new GitException("切换分支失败（" + ref + "）: " + e.getMessage(), e);
        }
    }

    /** 切换到指定分支，不存在则从当前 HEAD 创建 */
    public void createAndCheckoutBranch(Path dir, String branchName) {
        try (Git git = Git.open(dir.toFile())) {
            Repository repo = git.getRepository();
            if (repo.findRef("refs/heads/" + branchName) != null) {
                git.checkout().setName(branchName).call();
            } else {
                git.checkout().setCreateBranch(true).setName(branchName).setStartPoint("HEAD").call();
            }
        } catch (Exception e) {
            throw new GitException("切换/创建分支失败: " + e.getMessage(), e);
        }
    }

    /**
     * 暂存全部变更并提交；工作区干净时返回 null。
     */
    public CommitInfo commitAll(Path dir, String message, String authorName, String authorEmail) {
        try (Git git = Git.open(dir.toFile())) {
            if (git.status().call().isClean()) {
                log.debug("working tree clean, skip commit in {}", dir);
                return null;
            }
            git.add().addFilepattern(".").call();
            // 处理删除的文件
            git.add().addFilepattern(".").setUpdate(true).call();
            PersonIdent ident = new PersonIdent(authorName, authorEmail);
            RevCommit commit = git.commit()
                    .setMessage(message)
                    .setAuthor(ident)
                    .setCommitter(ident)
                    .setSign(false)
                    .call();
            return new CommitInfo(
                    commit.getId().getName(),
                    commit.abbreviate(7).name(),
                    commit.getFullMessage(),
                    authorName,
                    commit.getCommitTime() * 1000L);
        } catch (Exception e) {
            throw new GitException("git 提交失败: " + e.getMessage(), e);
        }
    }

    /** 读取提交历史（新的在前） */
    public List<CommitInfo> log(Path dir, String ref, int maxCount) {
        List<CommitInfo> result = new ArrayList<>();
        try (Git git = Git.open(dir.toFile())) {
            var logCommand = git.log().setMaxCount(Math.max(1, maxCount));
            if (ref != null && !ref.isBlank()) {
                ObjectId id = git.getRepository().resolve(ref);
                if (id == null) {
                    throw new GitException("无法解析 git 引用: " + ref);
                }
                logCommand.add(id);
            }
            Iterable<RevCommit> commits = logCommand.call();
            for (RevCommit commit : commits) {
                PersonIdent author = commit.getAuthorIdent();
                result.add(new CommitInfo(
                        commit.getId().getName(),
                        commit.abbreviate(7).name(),
                        commit.getShortMessage(),
                        author == null ? "" : author.getName(),
                        commit.getCommitTime() * 1000L));
            }
        } catch (NoHeadException e) {
            return result;
        } catch (GitAPIException | IOException e) {
            throw new GitException("读取提交历史失败: " + e.getMessage(), e);
        }
        return result;
    }

    /** 推送当前分支到远程 origin */
    public String push(Path dir, String remoteUrl, String token) {
        try (Git git = Git.open(dir.toFile())) {
            Repository repo = git.getRepository();
            StoredConfig config = repo.getConfig();
            if (remoteUrl != null && !remoteUrl.isBlank()) {
                config.setString("remote", "origin", "url", remoteUrl);
                config.save();
            }
            String url = config.getString("remote", "origin", "url");
            if (url == null || url.isBlank()) {
                throw new GitException("项目未配置远程仓库地址（remoteUrl）");
            }
            String branch = repo.getBranch();
            PushCommand cmd = git.push().setRemote("origin").add(branch).setTimeout(60);
            if (token != null && !token.isBlank()) {
                cmd.setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", token));
            }
            Iterable<PushResult> results = cmd.call();
            StringBuilder sb = new StringBuilder();
            for (PushResult r : results) {
                for (RemoteRefUpdate u : r.getRemoteUpdates()) {
                    if (u.getStatus() != RemoteRefUpdate.Status.OK && u.getStatus() != RemoteRefUpdate.Status.UP_TO_DATE) {
                        throw new GitException("推送被拒绝 " + u.getRemoteName() + ": " + u.getStatus()
                                + (u.getMessage() == null ? "" : " (" + u.getMessage() + ")"));
                    }
                    sb.append(u.getRemoteName()).append(" -> ").append(u.getStatus());
                }
            }
            return sb.length() > 0 ? sb.toString() : "pushed " + branch;
        } catch (GitException e) {
            throw e;
        } catch (Exception e) {
            throw new GitException("git push 失败: " + rootMessage(e), e);
        }
    }

    /** 打附注标签 */
    public void tag(Path dir, String tagName, String message, String authorName, String authorEmail) {
        try (Git git = Git.open(dir.toFile())) {
            git.tag()
                    .setName(tagName)
                    .setAnnotated(true)
                    .setMessage(message)
                    .setTagger(new PersonIdent(authorName, authorEmail))
                    .setForceUpdate(true)
                    .call();
        } catch (Exception e) {
            throw new GitException("打标签失败: " + e.getMessage(), e);
        }
    }

    /**
     * 返回 fromRef → toRef 的 diff 文本；fromRef 为空时与空树比较。
     */
    public String diff(Path dir, String fromRef, String toRef) {
        try (Git git = Git.open(dir.toFile());
             ByteArrayOutputStream out = new ByteArrayOutputStream();
             DiffFormatter formatter = new DiffFormatter(out)) {
            Repository repo = git.getRepository();
            formatter.setRepository(repo);
            formatter.setDetectRenames(true);
            AbstractTreeIterator oldTree = treeIterator(repo, fromRef);
            AbstractTreeIterator newTree = treeIterator(repo, toRef);
            formatter.format(oldTree, newTree);
            formatter.flush();
            return out.toString(StandardCharsets.UTF_8);
        } catch (GitException e) {
            throw e;
        } catch (Exception e) {
            throw new GitException("生成 diff 失败: " + e.getMessage(), e);
        }
    }

    private AbstractTreeIterator treeIterator(Repository repo, String ref) throws IOException {
        CanonicalTreeParser parser = new CanonicalTreeParser();
        if (ref == null || ref.isBlank()) {
            return parser; // 空树
        }
        ObjectId treeId = repo.resolve(ref + "^{tree}");
        if (treeId == null) {
            throw new GitException("无法解析 git 引用: " + ref);
        }
        try (ObjectReader reader = repo.newObjectReader()) {
            parser.reset(reader, treeId);
        }
        return parser;
    }

    private void configureIdentity(Repository repo, String name, String email) throws IOException {
        StoredConfig config = repo.getConfig();
        config.setString("user", null, "name", name);
        config.setString("user", null, "email", email);
        config.save();
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? e.getClass().getSimpleName() : cur.getMessage();
    }
}
