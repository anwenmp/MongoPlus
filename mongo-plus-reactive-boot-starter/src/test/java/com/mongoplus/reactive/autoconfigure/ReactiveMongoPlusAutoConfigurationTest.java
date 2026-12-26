package com.mongoplus.reactive.autoconfigure;

import com.mongodb.reactivestreams.client.MongoClient;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.MongoMapperScan;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.annotation.ReactiveMongoMapperScan;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import com.mongoplus.reactive.sample.reactive.OrderMapper;
import org.junit.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;

import static org.junit.Assert.*;

public class ReactiveMongoPlusAutoConfigurationTest {

    static final String DATABASE = "mongo-plus.reactive.database";
    static final String URI = "mongo-plus.reactive.uri";
    private static final String PACKAGE = "com.mongoplus.reactive.autoconfigure";
    private static final String SAMPLES = "com.mongoplus.reactive.sample";

    @Test
    public void noSettingsLeavesOtherClientsAlone() {
        try (var context = context(Map.of())) {
            context.register(ReactiveMongoPlusAutoConfiguration.class);
            context.getBeanFactory().registerSingleton("anotherClient", stub(MongoClient.class));
            context.refresh();
            assertTrue(context.getBeansOfType(ReactiveMongoPlus.class).isEmpty());
            assertTrue(context.getBeansOfType(ReactiveMongoClientFactory.class).isEmpty());
            assertTrue(context.getBeansOfType(ReactiveEntityMapper.class).isEmpty());
        }
    }

    @Test
    public void disabledSkipsBothAutoConfigurationAndScanning() {
        try (var context = context(Map.of("mongo-plus.reactive.enabled", "false", URI, "invalid"))) {
            context.register(Scan.class, ReactiveMongoPlusAutoConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(ReactiveMongoPlus.class).isEmpty());
            assertTrue(context.getBeansOfType(MongoClient.class).isEmpty());
            assertTrue(context.getBeansOfType(Orders.class).isEmpty());
            assertNotNull(context.getBean(Scan.class));
        }
    }

    @Test
    public void bootDiscoversStarterAndRespectsSuppliedClientAndExplicitDatabase() {
        // 同时加载 Boot 自带的响应式 Mongo 自动配置，确保不会另建连接池。
        try (var context = context(Map.of(URI, "invalid", DATABASE, "orders"))) {
            MongoClient client = stub(MongoClient.class);
            context.getBeanFactory().registerSingleton("externalClient", client);
            context.register(Application.class);
            context.refresh();
            assertSame(client, context.getBean(MongoClient.class));
            assertEquals("orders", context.getBean(ReactiveMongoPlusProperties.class).resolveDatabase());
            assertNotNull(context.getBean(ReactiveMongoPlus.class));
            assertTrue(context.getBeansOfType(com.mongodb.client.MongoClient.class).isEmpty());
            assertTrue(context.getBeansOfType(SyncOrders.class).isEmpty());
            Orders orders = context.getBean(Orders.class);
            assertSame(orders, context.getBean(Orders.class));
            assertEquals("ready", orders.status().block(Duration.ofSeconds(2)));
        }
    }

    @Test
    public void clientAndUriWithoutDatabaseFailClearly() {
        try (var context = context(Map.of(URI, "mongodb://localhost"))) {
            context.getBeanFactory().registerSingleton("externalClient", stub(MongoClient.class));
            context.register(ReactiveMongoPlusAutoConfiguration.class);
            BeanCreationException error = assertThrows(BeanCreationException.class, context::refresh);
            assertTrue(error.getMostSpecificCause().getMessage().contains(DATABASE));
        }
    }

    @Test
    public void factoryAndMappingBeansCanBeReplacedWithoutConnectionSettings() {
        try (var factory = new ReactiveMongoClientFactory(stub(MongoClient.class), "external")) {
            try (var context = context(Map.of())) {
                ReactiveEntityMapper mapper = new ReactiveEntityMapper();
                context.getBeanFactory().registerSingleton("externalFactory", factory);
                context.getBeanFactory().registerSingleton("externalMapper", mapper);
                context.register(ReactiveMongoPlusAutoConfiguration.class);
                context.refresh();
                assertSame(factory, context.getBean(ReactiveMongoClientFactory.class));
                assertSame(mapper, context.getBean(ReactiveEntityMapper.class));
                assertTrue(context.getBeansOfType(MongoClient.class).isEmpty());
                assertNotNull(context.getBean(ReactiveMongoPlus.class));
            }
            assertEquals(Boolean.TRUE, factory.execute(connection -> Mono.just(true)).blockFirst(Duration.ofSeconds(2)));
        }
    }

    @Test
    public void suppliedFacadeKeepsItsOwnFactoryAndExplicitMapperWins() {
        try (var factory = new ReactiveMongoClientFactory(stub(MongoClient.class), "external");
             var context = context(Map.of(URI, "invalid"))) {
            ReactiveMongoPlus facade = new ReactiveMongoPlus(factory);
            Orders mapper = stub(Orders.class);
            context.getBeanFactory().registerSingleton("customFacade", facade);
            context.getBeanFactory().registerSingleton("customMapper", mapper);
            context.register(Scan.class, ReactiveMongoPlusAutoConfiguration.class);
            context.refresh();
            assertSame(facade, context.getBean(ReactiveMongoPlus.class));
            assertSame(mapper, context.getBean(Orders.class));
            assertTrue(context.getBeansOfType(ReactiveMongoClientFactory.class).isEmpty());
            assertTrue(context.getBeansOfType(MongoClient.class).isEmpty());
        }
    }

    @Test
    public void overlappingPackagesAndSyncScannerRegisterEachMapperOnce() {
        try (var context = context(Map.of(URI, "mongodb://localhost/fromUri", "mapper.package", PACKAGE))) {
            context.getBeanFactory().registerSingleton("externalClient", stub(MongoClient.class));
            context.getBeanFactory().registerSingleton("syncMapper", stub(BaseMapper.class));
            context.register(Scan.class, BothScanners.class, ReactiveMongoPlusAutoConfiguration.class);
            context.refresh();
            assertEquals("fromUri", context.getBean(ReactiveMongoPlusProperties.class).resolveDatabase());
            assertNotNull(context.getBean(SyncOrders.class));
            assertNotNull(context.getBean(Orders.class));
            assertEquals(1, context.getBeansOfType(MongoMapper.class).size());
            assertEquals(1, context.getBeansOfType(ReactiveMongoMapper.class).size());
        }
    }

    @Test
    public void sameSimpleNamesAreIndependentInEitherScanOrder() {
        verifySameNames(SyncScan.class, ReactiveScan.class);
        verifySameNames(ReactiveScan.class, SyncScan.class);
    }

    private void verifySameNames(Class<?> first, Class<?> second) {
        try (var context = context(Map.of(DATABASE, "orders"))) {
            context.setAllowBeanDefinitionOverriding(false);
            context.getBeanFactory().registerSingleton("externalClient", stub(MongoClient.class));
            context.getBeanFactory().registerSingleton("syncMapper", stub(BaseMapper.class));
            context.register(first, second, ReactiveMongoPlusAutoConfiguration.class);
            context.refresh();
            assertSame(context.getBean(com.mongoplus.reactive.sample.sync.OrderMapper.class),
                    context.getBean("orderMapper"));
            assertSame(context.getBean(OrderMapper.class), context.getBean(OrderMapper.class.getName()));
            assertEquals(1, context.getBeansOfType(MongoMapper.class).size());
            assertEquals(1, context.getBeansOfType(ReactiveMongoMapper.class).size());
        }
    }

    static AnnotationConfigApplicationContext context(Map<String, Object> settings) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
        return context;
    }

    /** 离线测试禁止网络操作，也不允许框架关闭外部传入的客户端。 */
    private static <T> T stub(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "toString" -> type.getName();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new AssertionError("意外调用 " + method);
                }));
    }

    @Configuration(proxyBeanMethods = false)
    @ReactiveMongoMapperScan
    static class Scan {
    }

    @Configuration(proxyBeanMethods = false)
    @MongoMapperScan(PACKAGE)
    @ReactiveMongoMapperScan("${mapper.package}")
    static class BothScanners {
    }

    @Configuration(proxyBeanMethods = false)
    @MongoMapperScan(SAMPLES)
    static class SyncScan {
    }

    @Configuration(proxyBeanMethods = false)
    @ReactiveMongoMapperScan(basePackages = SAMPLES)
    static class ReactiveScan {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration",
            "org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration"
    })
    @ReactiveMongoMapperScan(basePackageClasses = Orders.class)
    static class Application {
    }

    public interface SyncOrders extends MongoMapper<Order> {
    }

    public interface GenericMapper<T> extends ReactiveMongoMapper<T> {
    }

    public interface Orders extends GenericMapper<Order> {

        default Mono<String> status() {
            return Mono.just("ready");
        }

        default Flux<Order> byState(String state) {
            return list(new QueryWrapper<Order>().eq(Order::getState, state));
        }
    }

    @CollectionName("orders")
    public static class Order {

        @ID
        private String id;
        @CollectionField("state_code")
        private String state;

        public String getId() {
            return id;
        }

        public String getState() {
            return state;
        }
    }
}
