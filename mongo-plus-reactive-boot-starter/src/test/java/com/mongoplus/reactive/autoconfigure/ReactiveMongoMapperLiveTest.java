package com.mongoplus.reactive.autoconfigure;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.Application;
import com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.Orders;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.Assume;
import org.junit.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.DATABASE;
import static com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.URI;
import static com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.context;
import static org.junit.Assert.*;

/** 使用独立随机库，对照原生命令验证默认方法、字段映射及拦截器顺序。 */
public class ReactiveMongoMapperLiveTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Test
    public void defaultMethodQueriesWithTheSuppliedClient() {
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        Assume.assumeTrue(uri != null && !uri.isBlank());
        String database = "mp_reactive_boot_" + UUID.randomUUID().toString().replace("-", "");
        List<BsonDocument> commands = new CopyOnWriteArrayList<>();
        MongoClientSettings settings = MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .addCommandListener(new CommandListener() {
                    @Override
                    public void commandStarted(CommandStartedEvent event) {
                        if (database.equals(event.getDatabaseName()) && "find".equals(event.getCommandName())) {
                            commands.add(event.getCommand().clone());
                        }
                    }
                }).build();
        try (MongoClient client = MongoClients.create(settings)) {
            var db = client.getDatabase(database);
            try {
                seedWithSpringManagedClient(uri, database);
                List<String> actual;
                try (var context = context(Map.of(DATABASE, database))) {
                    context.getBeanFactory().registerSingleton("externalClient", client);
                    context.register(Application.class, Interceptors.class);
                    context.refresh();
                    assertSame(client, context.getBean(MongoClient.class));
                    var calls = context.getBean(Interceptors.class).calls;
                    var orders = context.getBean(Orders.class).byState("paid");
                    assertTrue(commands.isEmpty());
                    assertTrue(calls.isEmpty());
                    actual = orders.map(order -> order.getId() + "/" + order.getState())
                            .sort().collectList().block(TIMEOUT);
                    assertEquals(List.of("first", "last"), calls);
                    assertEquals(1, commands.size());
                }
                // 关闭上下文后复用调用方持有的客户端，独立执行原生查询。
                Document filter = new Document("state_code", new Document("$eq", "paid"));
                var expected = Flux.from(db.getCollection("orders").find(filter))
                        .map(row -> row.getObjectId("_id").toHexString() + "/" + row.getString("state_code"))
                        .sort().collectList().block(TIMEOUT);
                assertEquals(2, expected.size());
                assertEquals(expected, actual);
                assertEquals(2, commands.size());
                assertEquals("orders", commands.get(0).getString("find").getValue());
                assertEquals(commands.get(1).getDocument("filter"), commands.get(0).getDocument("filter"));
            } finally {
                Mono.from(db.drop()).block(TIMEOUT);
            }
        }
    }

    private static void seedWithSpringManagedClient(String uri, String database) {
        try (var context = context(Map.of(URI, uri, DATABASE, database))) {
            context.register(Application.class);
            context.refresh();
            MongoClient client = context.getBean(MongoClient.class);
            assertSame(client, context.getBean("mongoPlusReactiveClient"));
            assertTrue(context.getBeansOfType(com.mongodb.client.MongoClient.class).isEmpty());
            Mono.from(client.getDatabase(database).getCollection("orders").insertMany(List.of(
                    new Document("_id", new ObjectId()).append("state_code", "paid"),
                    new Document("_id", new ObjectId()).append("state_code", "pending"),
                    new Document("_id", new ObjectId()).append("state_code", "paid")
            ))).block(TIMEOUT);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Interceptors {

        private final List<String> calls = new CopyOnWriteArrayList<>();

        @Bean
        @Order(2)
        ReactiveInterceptor last() {
            return (operation, context) -> calls.add("last");
        }

        @Bean
        @Order(1)
        ReactiveInterceptor first() {
            return (operation, context) -> calls.add("first");
        }
    }
}
