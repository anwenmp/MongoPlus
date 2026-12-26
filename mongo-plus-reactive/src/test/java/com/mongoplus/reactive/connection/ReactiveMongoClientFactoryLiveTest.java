package com.mongoplus.reactive.connection;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.event.CommandSucceededEvent;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongodb.reactivestreams.client.MongoDatabase;
import org.bson.BsonDocument;
import org.bson.Document;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 使用 mongoplus.reactive.test.uri 指定的测试副本集，对比工厂和原生驱动的事务命令以及独立客户端读取的完整结果。
 *
 * @author anwen
 */
public class ReactiveMongoClientFactoryLiveTest {

    private static final String ROUTE = "reports";
    private static final String ACTUAL = "actual";
    private static final String NATIVE = "reference";
    private final String database = "mp_reactive_tx_" + UUID.randomUUID().toString().replace("-", "");
    private final String defaultDatabase = database + "_default";
    private final List<BsonDocument> commands = new CopyOnWriteArrayList<>();
    private final Sinks.Empty<Void> aborted = Sinks.empty();
    private ReactiveMongoClientFactory factory;
    private MongoClient client;
    private MongoClient observer;

    @Before
    public void setUp() {
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        Assume.assumeTrue(uri != null && !uri.trim().isEmpty());
        MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(uri))
                .addCommandListener(new TransactionListener()).build();
        client = MongoClients.create(settings);
        observer = MongoClients.create(uri);
        factory = new ReactiveMongoClientFactory(client, defaultDatabase).register(ROUTE, client, database);
        StepVerifier.create(Flux.concat(observer.getDatabase(database).createCollection(ACTUAL),
                observer.getDatabase(database).createCollection(NATIVE))).verifyComplete();
    }

    @After
    public void tearDown() {
        try {
            if (observer != null) {
                StepVerifier.create(Flux.concat(observer.getDatabase(database).drop(),
                        observer.getDatabase(defaultDatabase).drop())).verifyComplete();
            }
        } finally {
            if (factory != null) {
                factory.close();
            }
            if (client != null) {
                client.close();
            }
            if (observer != null) {
                observer.close();
            }
        }
    }

    @Test
    public void commitsOnceAcrossThreadChangeAndNestedCall() {
        Mono<String> work = insert(1).then(read(ACTUAL).doOnNext(rows -> assertTrue(rows.isEmpty())))
                .publishOn(Schedulers.parallel()).then(factory.inTransaction(insert(2))).thenReturn("ok");
        StepVerifier.create(factory.withDataSource(ROUTE, factory.inTransaction(work)))
                .expectNext("ok").verifyComplete();
        verifyAgainstDriver(true, 1, 2);
    }

    @Test
    public void rollsBackCaughtNestedFailure() {
        Mono<Void> inner = factory.inTransaction(insert(2).then(Mono.<Void>error(new IllegalArgumentException())))
                .onErrorComplete(IllegalArgumentException.class);
        StepVerifier.create(factory.withDataSource(ROUTE, factory.inTransaction(insert(1).then(inner))))
                .verifyError(IllegalStateException.class);
        verifyAgainstDriver(false, 1, 2);
    }

    @Test
    public void rollsBackWhenDownstreamTakesOnlyTheFirstResult() {
        Flux<Integer> work = insert(3).thenMany(Flux.just(3).concatWith(Flux.never()));
        StepVerifier.create(factory.withDataSource(ROUTE, factory.inTransaction(work)).take(1))
                .expectNext(3).verifyComplete();
        StepVerifier.create(aborted.asMono()).expectComplete().verify(Duration.ofSeconds(10));
        verifyAgainstDriver(false, 3);
    }

    @Test
    public void rejectsCrossSourceWriteAndAbortsFirstWrite() {
        Mono<Void> work = insert(4).then(factory.withDataSource("master", insert(5)));
        StepVerifier.create(factory.withDataSource(ROUTE, factory.inTransaction(work)))
                .verifyError(IllegalStateException.class);
        verifyAgainstDriver(false, 4);
    }

    @Test
    public void closesOnlyTheClientCreatedByTheFactory() {
        AtomicReference<MongoDatabase> handle = new AtomicReference<>();
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        try (ReactiveMongoClientFactory owned = ReactiveMongoClientFactory.create(uri, database)) {
            StepVerifier.create(owned.execute(connection -> {
                handle.set(connection.getDatabase());
                return handle.get().getCollection(ACTUAL).countDocuments();
            })).expectNext(0L).verifyComplete();
        }
        StepVerifier.create(Mono.defer(() -> Mono.from(handle.get().getCollection(ACTUAL).countDocuments())))
                .verifyError(IllegalStateException.class);
        factory.close();
        StepVerifier.create(client.getDatabase(database).getCollection(ACTUAL).countDocuments())
                .expectNext(0L).verifyComplete();
    }

    private Mono<Void> insert(int id) {
        return factory.execute(connection -> {
            assertEquals(ROUTE, connection.getDataSource());
            assertEquals(database, connection.getDatabase().getName());
            assertNotNull(connection.getSession());
            return connection.getDatabase().getCollection(ACTUAL)
                    .insertOne(connection.getSession(), new Document("_id", id));
        }).then();
    }

    private Mono<List<Document>> read(String collection) {
        return Flux.from(observer.getDatabase(database).getCollection(collection).find()
                .sort(new Document("_id", 1))).collectList();
    }

    private void verifyAgainstDriver(boolean commit, Integer... ids) {
        MongoCollection<Document> collection = client.getDatabase(database).getCollection(NATIVE);
        StepVerifier.create(Mono.from(client.startSession()).flatMap(session -> {
            session.startTransaction();
            return Flux.fromArray(ids).concatMap(id -> collection.insertOne(session, new Document("_id", id)))
                    .then(Mono.defer(() -> Mono.from(commit
                            ? session.commitTransaction() : session.abortTransaction())))
                    .doOnTerminate(session::close);
        })).verifyComplete();

        List<Document> expected = commit ? Arrays.stream(ids).map(id -> new Document("_id", id))
                .collect(Collectors.toList()) : new ArrayList<>();
        StepVerifier.create(read(ACTUAL)).expectNext(expected).verifyComplete();
        StepVerifier.create(read(NATIVE)).expectNext(expected).verifyComplete();
        StepVerifier.create(factory.execute(connection -> {
            assertNull(connection.getSession());
            assertEquals(defaultDatabase, connection.getDatabase().getName());
            assertEquals(database, connection.getDatabase(database).getName());
            return connection.getDatabase().getCollection(ACTUAL).find();
        })).verifyComplete();

        int size = ids.length + 1;
        assertEquals(2 * size, commands.size());
        assertTransaction(commands.subList(0, size), ACTUAL, commit, ids);
        assertTransaction(commands.subList(size, size * 2), NATIVE, commit, ids);
    }

    private void assertTransaction(List<BsonDocument> batch, String collection, boolean commit, Integer[] ids) {
        BsonDocument first = batch.get(0);
        assertTrue(first.getBoolean("startTransaction").getValue());
        for (int i = 0; i < batch.size(); i++) {
            BsonDocument command = batch.get(i);
            assertEquals(first.getDocument("lsid"), command.getDocument("lsid"));
            assertEquals(first.getInt64("txnNumber"), command.getInt64("txnNumber"));
            assertFalse(command.getBoolean("autocommit").getValue());
            assertEquals(i == 0, command.containsKey("startTransaction"));
            if (i < ids.length) {
                assertEquals(database, command.getString("$db").getValue());
                assertEquals(collection, command.getString("insert").getValue());
                assertEquals(1, command.getArray("documents").size());
                assertEquals(ids[i].intValue(), command.getArray("documents").get(0).asDocument()
                        .getInt32("_id").getValue());
            } else {
                assertTrue(command.containsKey(commit ? "commitTransaction" : "abortTransaction"));
            }
        }
    }

    private final class TransactionListener implements CommandListener {
        @Override
        public void commandStarted(CommandStartedEvent event) {
            String name = event.getCommandName();
            if ("insert".equals(name) || "commitTransaction".equals(name) || "abortTransaction".equals(name)) {
                commands.add(event.getCommand().clone());
            }
        }

        @Override
        public void commandSucceeded(CommandSucceededEvent event) {
            if ("abortTransaction".equals(event.getCommandName())) {
                aborted.tryEmitEmpty();
            }
        }
    }
}
