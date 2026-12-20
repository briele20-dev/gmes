package pur.transfer;

import java.sql.Connection;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * H2 는 MERGE ... USING (SELECT ? AS 컬럼 FROM DUAL) 의 ? 타입을 추론하지 못한다 (Oracle 은 문제없음).
 * 운영 SQL 을 바꾸지 않으려고 테스트에서만 ? 에 문자열 타입을 붙인다.
 */
@Component
@Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
public class H2ParamTypeInterceptor implements Interceptor {

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        BoundSql boundSql = ((StatementHandler) invocation.getTarget()).getBoundSql();
        String sql = boundSql.getSql();
        if (sql.contains("SELECT ? AS ")) {
            ReflectionTestUtils.setField(boundSql, "sql", sql.replace("SELECT ? AS ", "SELECT CAST(? AS VARCHAR(100)) AS "));
        }
        return invocation.proceed();
    }
}
