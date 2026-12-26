package com.mongoplus.reactive.transaction;

import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.reactive.annotation.EnableReactiveMongoTransactions;
import com.mongoplus.reactive.annotation.ReactiveMongoTransactional;
import org.junit.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.Assert.*;

public class ReactiveMongoTransactionTest {

    @Test
    public void inactiveUnlessExplicitlyEnabled() {
        try (var context = new AnnotationConfigApplicationContext(Service.class)) {
            var service = context.getBean(Service.class);
            assertFalse(AopUtils.isAopProxy(service));
            assertTrue(service.invalid());
        }
    }

    @Test
    public void rejectsSynchronousSignaturesAndLeavesOtherMethodsUntouched() {
        try (var context = new AnnotationConfigApplicationContext(Enabled.class, Service.class)) {
            var service = context.getBean(Service.class);
            var failure = assertThrows(IllegalStateException.class, service::invalid);
            assertTrue(failure.getMessage().contains("Mono or Flux"));
            assertTrue(service.synchronous());
        }
    }

    @EnableReactiveMongoTransactions
    static class Enabled {
    }

    static class Service {
        @ReactiveMongoTransactional
        public boolean invalid() {
            return true;
        }

        @MongoTransactional
        public boolean synchronous() {
            return true;
        }
    }
}
