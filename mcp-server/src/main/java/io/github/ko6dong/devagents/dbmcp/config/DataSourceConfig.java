package io.github.ko6dong.devagents.dbmcp.config;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import io.github.ko6dong.devagents.dbmcp.dialect.DbDialect;
import io.github.ko6dong.devagents.dbmcp.dialect.PostgresDialect;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * DataSource 는 spring.datasource.* 가 아니라 가드를 통과한 환경변수로만 만든다.
 * (SPRING_DATASOURCE_URL 같은 다른 경로로 가드를 우회하지 못하게 하기 위함)
 */
@Configuration(proxyBeanMethods = false)
public class DataSourceConfig {

    @Bean
    DbSettings dbSettings() {
        DbSettings settings = DbSettings.fromEnv(System.getenv());
        DevDbGuard.check(settings); // main 에서도 검사하지만 한 번 더 확인한다.
        return settings;
    }

    @Bean(destroyMethod = "close")
    DataSource dataSource(DbSettings settings) {
        // 기본 생성자 + setter: 풀은 첫 요청 때 연결한다 (DB 가 꺼져 있어도 MCP 서버는 뜬다).
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName("dev-agents-db");
        ds.setJdbcUrl(settings.url());
        ds.setUsername(settings.user());
        ds.setPassword(settings.password());
        ds.setReadOnly(true);
        ds.setAutoCommit(false);
        ds.setMaximumPoolSize(2);
        ds.setMinimumIdle(0);
        ds.setConnectionTimeout(5000);
        ds.setConnectionInitSql("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY");
        ds.addDataSourceProperty("ApplicationName", "dev-agents-db-mcp");
        ds.addDataSourceProperty("connectTimeout", "5");
        ds.addDataSourceProperty("readOnly", "true");
        // 확장 쿼리 프로토콜: 한 Parse 메시지에 여러 명령이 들어 있으면 서버가 거부한다 (SingleStatement 참고).
        // URL 의 preferQueryMode 는 DevDbGuard 가 거부하고, 실행 직전에도 다시 확인한다.
        ds.addDataSourceProperty("preferQueryMode", "extended");
        return ds;
    }

    @Bean
    DbDialect dbDialect(DbSettings settings) {
        if (settings.url().toLowerCase().startsWith("jdbc:postgresql:")) {
            return new PostgresDialect();
        }
        // Oracle 등은 DbDialect 구현을 추가해 여기서 고른다.
        throw new IllegalStateException("지원하지 않는 DB 입니다: " + settings.url());
    }
}
