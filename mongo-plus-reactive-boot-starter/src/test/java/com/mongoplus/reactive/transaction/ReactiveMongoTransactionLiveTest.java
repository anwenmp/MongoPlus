package com.mongoplus.reactive.transaction;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.event.CommandSucceededEvent;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.annotation.ReactiveMongoTransactional;
import com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfiguration;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.bson.BsonDocument;
import org.bson.Document;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.*;

/** 对照原生驱动验证经 Spring 代理调用的服务方法及跨 Bean 嵌套调用。 */
public class ReactiveMongoTransactionLiveTest implements CommandListener {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private final String database = "mp_reactive_aop_" + UUID.randomUUID().toString().replace("-", "");
    private final List<BsonDocument> commands = new CopyOnWriteArrayList<>();
    private final Sinks.Empty<Void> aborted = Sinks.empty();
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private volatile boolean committed;
    private MongoClient client;
    private Service service;

    @Before
    public void setUp() {
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        Assume.assumeTrue(uri != null && !uri.isBlank());
        client = MongoClients.create(MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .addCommandListener(this).build());
        var db = client.getDatabase(database);
        Flux.concat(db.createCollection("actual"), db.createCollection("reference")).blockLast(TIMEOUT);
        context.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("test", Map.of("mongo-plus.reactive.database", database)));
        context.getBeanFactory().registerSingleton("externalClient", client);
        context.register(ReactiveMongoTransactionTest.Enabled.class, ReactiveMongoPlusAutoConfiguration.class,
                Service.class, EntriesImpl.class);
        context.refresh();
        service = context.getBean(Service.class);
    }

    @After
    public void tearDown() {
        try (MongoClient connection = client) {
            try {
                context.close();
            } finally {
                if (connection != null) {
                    Mono.from(connection.getDatabase(database).drop()).block(TIMEOUT);
                }
            }
        }
    }

    @Test
    public void monoRunsPerSubscriptionWithSubscriberContextAndCommitsBeforeDelivery() {
        Mono<Integer> work = service.pair();
        assertEquals(0, service.calls());
        assertTrue(commands.isEmpty());
        for (int id : List.of(1, 3)) {
            committed = false;
            Integer result = work.contextWrite(ctx -> ctx.put("id", id))
                    .doOnNext(value -> assertTrue(committed)).block(TIMEOUT);
            assertEquals(Integer.valueOf(id + 1), result);
            verifyAgainstDriver(true, id, id + 1);
        }
        assertEquals(2, service.calls());
    }

    @Test
    public void rollsBackOnPublisherErrorOrSynchronousExceptionFromNestedMethod() {
        for (boolean synchronous : List.of(false, true)) {
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> service.reject(synchronous).block(TIMEOUT));
            assertEquals("rejected", failure.getMessage());
            verifyAgainstDriver(false, 5);
        }
    }

    @Test
    public void fluxCommitsOnlyOnCompletionAndAbortsOnEarlyCancellation() {
        Flux<Integer> work = service.stream();
        assertEquals(List.of(6), work.take(1).collectList().block(TIMEOUT));
        aborted.asMono().block(TIMEOUT);
        verifyAgainstDriver(false, 6);
        assertEquals(List.of(6, 7), work.collectList().block(TIMEOUT));
        verifyAgainstDriver(true, 6, 7);
    }

    private void verifyAgainstDriver(boolean commit, int... ids) {
        try (var session = Mono.from(client.startSession()).block(TIMEOUT)) {
            session.startTransaction();
            var reference = client.getDatabase(database).getCollection("reference");
            for (int id : ids) {
                Mono.from(reference.insertOne(session, new Document("_id", id))).block(TIMEOUT);
            }
            Mono.from(commit ? session.commitTransaction() : session.abortTransaction()).block(TIMEOUT);
        }
        int size = ids.length + 1;
        assertEquals(2 * size, commands.size());
        for (int offset : List.of(0, size)) {
            BsonDocument first = commands.get(offset);
            assertTrue(first.getBoolean("startTransaction").getValue());
            for (int index = 0; index < size; index++) {
                BsonDocument command = commands.get(offset + index);
                assertEquals(first.getDocument("lsid"), command.getDocument("lsid"));
                assertEquals(first.getInt64("txnNumber"), command.getInt64("txnNumber"));
                assertFalse(command.getBoolean("autocommit").getValue());
                assertEquals(index == 0, command.containsKey("startTransaction"));
                if (index < ids.length) {
                    assertEquals(database, command.getString("$db").getValue());
                    assertEquals(offset == 0 ? "actual" : "reference", command.getString("insert").getValue());
                    assertEquals(commands.get(index).getArray("documents"), command.getArray("documents"));
                } else {
                    assertTrue(command.containsKey(commit ? "commitTransaction" : "abortTransaction"));
                }
            }
        }
        assertEquals(read("reference"), read("actual"));
        commands.clear();
    }

    private List<Document> read(String collection) {
        return Flux.from(client.getDatabase(database).getCollection(collection).find()
                .sort(new Document("_id", 1))).collectList().block(TIMEOUT);
    }

    @Override
    public void commandStarted(CommandStartedEvent event) {
        if (List.of("insert", "commitTransaction", "abortTransaction").contains(event.getCommandName())) {
            commands.add(event.getCommand().clone());
        }
    }

    @Override
    public void commandSucceeded(CommandSucceededEvent event) {
        if ("abortTransaction".equals(event.getCommandName())) {
            aborted.tryEmitEmpty();
        } else if ("commitTransaction".equals(event.getCommandName())) {
            committed = true;
        }
    }

    static class Service {
        private final Entries entries;
        private int calls;

        Service(Entries entries) {
            this.entries = entries;
        }

        public int calls() {
            return calls;
        }

        @ReactiveMongoTransactional
        public Mono<Integer> pair() {
            calls++;
            return Mono.deferContextual(ctx -> entries.insert(ctx.get("id")))
                    .publishOn(Schedulers.parallel())
                    .then(Mono.deferContextual(ctx -> entries.insert(ctx.<Integer>get("id") + 1)));
        }

        @ReactiveMongoTransactional
        public Mono<Integer> reject(boolean synchronous) {
            return entries.insert(5).then(entries.reject(synchronous));
        }

        @ReactiveMongoTransactional
        public Flux<Integer> stream() {
            return Flux.range(6, 2).concatMap(entries::insert);
        }
    }

    interface Entries {
        @ReactiveMongoTransactional
        Mono<Integer> insert(int id);

        @ReactiveMongoTransactional
        Mono<Integer> reject(boolean synchronous);
    }

    static class EntriesImpl implements Entries {
        private final ReactiveMongoMapper<Document> mapper;

        EntriesImpl(ReactiveMongoPlus mongo) {
            mapper = mongo.mapper(Document.class, "actual");
        }

        @Override
        public Mono<Integer> insert(int id) {
            return mapper.save(new Document("_id", id)).thenReturn(id);
        }

        @Override
        public Mono<Integer> reject(boolean synchronous) {
            var failure = new IllegalArgumentException("rejected");
            if (synchronous) {
                throw failure;
            }
            return Mono.error(failure);
        }
    }
}
