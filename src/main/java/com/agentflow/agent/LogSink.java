package com.agentflow.agent;

import com.agentflow.domain.LogLevel;

/**
 * 阶段执行期间的日志出口（由编排引擎注入，落到运行日志表）。
 */
@FunctionalInterface
public interface LogSink {

    void accept(LogLevel level, String message);
}
