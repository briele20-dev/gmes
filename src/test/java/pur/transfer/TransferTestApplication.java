package pur.transfer;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;

import org.apache.ibatis.binding.MapperMethod.ParamMap;
import org.apache.ibatis.session.SqlSession;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.PropertySource;

/**
 * 테스트 전용 실행 구성 (운영의 메인 클래스와 SqlSession 구성은 실제 프로젝트 쪽에 있다).
 * 운영 설정 파일(transfer-if.properties)을 읽고, 다른 값은 src/test/resources/application.properties 로 덮어쓴다.
 */
@SpringBootApplication
@PropertySource(value = "classpath:config/transfer-if.properties", encoding = "UTF-8")
public class TransferTestApplication {

    /**
     * 실제 프로젝트의 SqlSession 처럼 파라미터를 p(요청 파라미터) / g(공통 정보)로 감싼다.
     * ParamMap 은 없는 키를 읽으면 예외를 내므로, 매퍼에서 p. 를 빠뜨린 파라미터도 테스트에서 드러난다.
     */
    @Bean
    @Primary
    public SqlSession wrappedSqlSession(final SqlSessionTemplate template) {
        return (SqlSession) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {SqlSession.class},
                new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        Object[] wrapped = args;
                        if (args != null && args.length >= 2 && args[0] instanceof String) {
                            ParamMap<Object> param = new ParamMap<Object>();
                            param.put("p", args[1]);
                            param.put("g", new HashMap<String, Object>());
                            wrapped = args.clone();
                            wrapped[1] = param;
                        }
                        try {
                            return method.invoke(template, wrapped);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
                });
    }
}
