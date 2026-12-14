package com.agentflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * AgentFlow - 多 Agent 研发协作平台。
 *
 * <p>六个阶段的 Agent（需求分析 / 架构设计 / 详细设计 / 编码实现 / 测试验证 / 部署上线）
 * 由平台编排引擎驱动，产物写入项目对应的 git 仓库并按阶段自动提交。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AgentFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentFlowApplication.class, args);
    }
}
