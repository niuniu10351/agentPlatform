package com.agentflow.cicd;

/**
 * 外部命令执行结果。
 */
public record CommandResult(int exitCode, String output, long durationMs, boolean timedOut, String command) {

    public boolean success() {
        return !timedOut && exitCode == 0;
    }
}
