package com.agentflow.git;

/**
 * git 提交信息（用于接口返回）。
 */
public record CommitInfo(String id, String shortId, String message, String author, long timestamp) {
}
