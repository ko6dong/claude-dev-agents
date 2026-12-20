package io.github.ko6dong.devagents.dbmcp;

import io.github.ko6dong.devagents.dbmcp.config.DbSettings;
import io.github.ko6dong.devagents.dbmcp.config.DevDbGuard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 개발 DB 스키마·실행계획 조회용 MCP 서버 (stdio).
 * stdout 은 MCP 프로토콜 전용이므로 여기서 아무것도 stdout 에 쓰지 않는다. 오류는 stderr 로.
 */
@SpringBootApplication
public class DbMcpApplication {

    public static void main(String[] args) {
        try {
            DevDbGuard.check(DbSettings.fromEnv(System.getenv()));
        } catch (DevDbGuard.GuardException e) {
            System.err.println("[dev-agents-db-mcp] 시작 거부: " + e.getMessage());
            System.exit(2);
            return;
        }
        SpringApplication.run(DbMcpApplication.class, args);
    }
}
