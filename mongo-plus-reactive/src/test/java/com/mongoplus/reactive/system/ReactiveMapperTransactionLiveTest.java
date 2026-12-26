package com.mongoplus.reactive.system;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.event.CommandSucceededEvent;
import com.mongodb.reactivestreams.client.ClientSession;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import org.bson.BsonDocument;
import org.bson.Document;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** 用独立客户端对照 Mapper 的命令、事务内可见结果及事务结束后的完整数据。 */
public class ReactiveMapperTransactionLiveTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String PREFIX = "mp_reactive_system_";
    private static final String REPORTS = "reports";
    private static final String ITEMS = "items";
    private final String suffix = UUID.randomUUID().toString().replace("-", "");
    private final String primary = PREFIX + "main_" + suffix;
    private final String secondary = PREFIX + "reports_" + suffix;
    private final String archive = PREFIX + "archive_" + suffix;
    private final List<BsonDocument> mainCommands = new CopyOnWriteArrayList<>();
    private final List<BsonDocument> reportCommands = new CopyOnWriteArrayList<>();
    private final List<BsonDocument> nativeCommands = new CopyOnWriteArrayList<>();
    private final Sinks.Empty<Void> aborted = Sinks.empty();
    private MongoClient main;
    private MongoClient reports;
    private MongoClient observer;
    private ReactiveMongoPlus mongo;
    private ReactiveMongoMapper<Item> mapper;

    @Before
    public void setUp() {
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        Assume.assumeTrue(uri != null && !uri.trim().isEmpty());
        main = client(uri, mainCommands);
        reports = client(uri, reportCommands);
        observer = client(uri, nativeCommands);
        ReactiveEntityMapper mapping = new ReactiveEntityMapper() {
            @Override
            public String databaseName(Class<?> type) {
                String name = super.databaseName(type);
                // 注解参数必须是常量。验证真实注解值后只追加本次测试的随机后缀。
                if (type == ArchivedItem.class) {
                    assertEquals(PREFIX + "archive_", name);
                    return name + suffix;
                }
                return name;
            }
        };
        mongo = new ReactiveMongoPlus(new ReactiveMongoClientFactory(main, primary)
                .register(REPORTS, reports, secondary), mapping, Collections.emptyList());
        mapper = mongo.mapper(Item.class);
    }

    private MongoClient client(String uri, List<BsonDocument> commands) {
        return MongoClients.create(MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .addCommandListener(new CommandListener() {
                    @Override
                    public void commandStarted(CommandStartedEvent event) {
                        if (event.getDatabaseName().startsWith(PREFIX)
                                || event.getCommandName().endsWith("Transaction")) {
                            commands.add(event.getCommand().clone());
                        }
                    }

                    @Override
                    public void commandSucceeded(CommandSucceededEvent event) {
                        if (commands == mainCommands && "abortTransaction".equals(event.getCommandName())) {
                            aborted.tryEmitEmpty();
                        }
                    }
                }).build());
    }

    @After
    @SuppressWarnings("try")
    public void tearDown() {
        try (MongoClient first = main; MongoClient second = reports; MongoClient reader = observer;
             ReactiveMongoPlus facade = mongo) {
            if (reader != null) {
                Flux.fromIterable(Arrays.asList(primary, secondary, archive))
                        .concatMapDelayError(db -> reader.getDatabase(db).drop()).then().block(TIMEOUT);
            }
        }
    }

    @Test
    public void sameFluxResolvesEachSubscriptionAndStaticAnnotationsSelectClientAndDatabase() {
        Mono.from(items(primary).insertOne(row("a", 1)))
                .then(Mono.from(items(secondary).insertOne(row("a", 2))))
                .then(Mono.from(items(archive).insertOne(row("a", 3)))).block(TIMEOUT);
        Flux<Document> read = mapper.listByIds(Collections.singleton("a")).map(Item::document)
                .subscribeOn(Schedulers.parallel());
        Flux<Document> annotated = mongo.mapper(ArchivedItem.class).list(new QueryWrapper<>(), Document.class);
        assertTrue(mainCommands.isEmpty() && reportCommands.isEmpty());
        List<Document> expected = all(items(primary).find());
        List<Document> other = all(items(secondary).find());
        StepVerifier.create(Mono.zip(read.collectList(), mongo.withDataSource(REPORTS, read).collectList()))
                .assertNext(pair -> {
                    assertEquals(expected, pair.getT1());
                    assertEquals(other, pair.getT2());
                }).expectComplete().verify(TIMEOUT);
        assertEquals(all(items(archive).find()), all(mongo.withDataSource("master", annotated)));
        assertEquals(expected, all(read));
        assertEquals(Arrays.asList(primary, primary), databases(mainCommands));
        assertEquals(Arrays.asList(secondary, archive), databases(reportCommands));
    }

    private static List<String> databases(List<BsonDocument> commands) {
        return commands.stream().map(command -> {
            assertEquals(ITEMS, command.getString("find").getValue());
            return command.getString("$db").getValue();
        }).collect(Collectors.toList());
    }

    @Test
    public void everyStatementIncludingPageAndCursorUsesTheCommittingSession() {
        verifyMixedTransaction(true);
    }

    @Test
    public void lateBusinessFailureRollsBackAllStatementTypesAndPreservesTheCause() {
        verifyMixedTransaction(false);
    }

    private void verifyMixedTransaction(boolean commit) {
        MongoCollection<Document> reference = observer.getDatabase(secondary).getCollection("reference");
        List<Document> initial = Arrays.asList(row("a", 1), row("b", 2));
        Mono.from(items(secondary).insertMany(initial)).then(Mono.from(reference.insertMany(initial))).block(TIMEOUT);
        nativeCommands.clear();
        List<Object> expected = nativeTransaction(reference, commit);
        RuntimeException failure = new RuntimeException("after all statements");
        Mono<List<Object>> work = Flux.<Object>concat(
                mapper.save(new Item("x", 3)).publishOn(Schedulers.parallel()),
                mapper.saveBatch(Arrays.asList(new Item("y", 4), new Item("z", 10), new Item("w", 10))),
                mapper.updateById(new Item("a", 4)),
                mapper.lambdaUpdate().gte(Item::getPoints, 4).inc(Item::getPoints, 1).update(),
                mapper.replace(new QueryWrapper<Item>().eq(Item::getId, "y"), new Item("y", 8)),
                mapper.removeById("b"),
                mapper.removeCount(new QueryWrapper<Item>().gte(Item::getPoints, 10), new DeleteOptions()),
                mapper.distinct(Item::getPoints, Integer.class).sort().collectList(),
                mapper.find(ordered(), Document.class, 0, 0, 1).collectList(),
                mapper.page(ordered(), 2, 2, Document.class)
                        .map(page -> Arrays.asList(page.getTotalSize(), page.getContentData())),
                mapper.list(new AggregateWrapper().match(new QueryWrapper<Item>().gte(Item::getPoints, 5))
                        .sortAsc(Item::getPoints), Document.class).collectList())
                .collectList().doOnNext(results -> assertEquals(expected, results));
        Mono<List<Object>> run = mongo.withDataSource(REPORTS, mongo.inTransaction(
                commit ? work : work.then(Mono.<List<Object>>error(failure))));
        if (commit) {
            StepVerifier.create(run).expectNext(expected).expectComplete().verify(TIMEOUT);
        } else {
            StepVerifier.create(run).expectErrorSatisfies(error -> assertSame(failure, error)).verify(TIMEOUT);
        }
        assertTrue(mainCommands.isEmpty());
        assertTrue(reportCommands.stream().anyMatch(command -> command.containsKey("getMore")));
        assertTransaction(reportCommands, secondary, commit);
        assertEquals(nativeCommands.size(), reportCommands.size());
        for (int i = 0; i < nativeCommands.size(); i++) {
            BsonDocument actual = reportCommands.get(i);
            BsonDocument control = nativeCommands.get(i);
            assertEquals(control.getFirstKey(), actual.getFirstKey());
            for (String key : Arrays.asList("documents", "updates", "deletes", "key", "query", "filter",
                    "batchSize", "sort", "skip", "limit", "pipeline")) {
                assertEquals("command " + i + " " + key, control.get(key), actual.get(key));
            }
        }
        Document order = new Document("_id", 1);
        assertEquals(all(reference.find().sort(order)), all(items(secondary).find().sort(order)));
    }

    private List<Object> nativeTransaction(MongoCollection<Document> reference, boolean commit) {
        Document order = new Document("points", 1);
        Document high = new Document("points", new Document("$gte", 10));
        List<Document> pipeline = Arrays.asList(
                new Document("$match", new Document("points", new Document("$gte", 5))),
                new Document("$sort", order));
        try (ClientSession session = Mono.from(observer.startSession()).block(TIMEOUT)) {
            session.startTransaction();
            List<Object> results = Arrays.asList(
                    Mono.from(reference.insertOne(session, row("x", 3))).block(TIMEOUT).wasAcknowledged(),
                    Mono.from(reference.insertMany(session, Arrays.asList(row("y", 4), row("z", 10), row("w", 10))))
                            .block(TIMEOUT).wasAcknowledged(),
                    Mono.from(reference.updateOne(session, byId("a"), new Document("$set", new Document("points", 4))))
                            .block(TIMEOUT).getModifiedCount() == 1,
                    Mono.from(reference.updateMany(session, new Document("points", new Document("$gte", 4)),
                            new Document("$inc", new Document("points", 1)))).block(TIMEOUT).getModifiedCount() == 4,
                    Mono.from(reference.replaceOne(session, byId("y"), row("y", 8)))
                            .block(TIMEOUT).getModifiedCount() == 1,
                    Mono.from(reference.deleteOne(session, byId("b"))).block(TIMEOUT).getDeletedCount() == 1,
                    Mono.from(reference.deleteMany(session, high)).block(TIMEOUT).getDeletedCount(),
                    all(Flux.from(reference.distinct(session, "points", new Document(), Integer.class)).sort()),
                    all(reference.find(session, new Document()).sort(order).batchSize(1)),
                    Arrays.asList(Mono.from(reference.countDocuments(session)).block(TIMEOUT),
                            all(reference.find(session, new Document()).sort(order).skip(2).limit(2))),
                    all(reference.aggregate(session, pipeline)));
            Mono.from(commit ? session.commitTransaction() : session.abortTransaction()).block(TIMEOUT);
            return results;
        }
    }

    @Test
    public void cancellingAfterReadingOwnInsertAbortsBeforeItBecomesVisible() {
        Mono.from(observer.getDatabase(primary).createCollection(ITEMS)).block(TIMEOUT);
        Flux<Document> work = mapper.save(new Item("x", 1)).thenMany(mapper.getById("x").map(Item::document))
                .concatWith(Flux.never());
        StepVerifier.create(mongo.inTransaction(work)).expectNext(row("x", 1)).thenCancel().verify(TIMEOUT);
        aborted.asMono().block(TIMEOUT);
        assertTransaction(mainCommands, primary, false);
        assertEquals(3, mainCommands.size());
        assertTrue(all(items(primary).find()).isEmpty());
    }

    @Test
    public void evenCaughtAnnotationSourceSwitchForcesRollbackWithoutSendingSecondCommand() {
        Mono.from(observer.getDatabase(primary).createCollection(ITEMS)).block(TIMEOUT);
        Mono<Long> other = mongo.mapper(ArchivedItem.class).count().onErrorReturn(IllegalStateException.class, -1L);
        Mono<Long> work = mapper.save(new Item("x", 1)).publishOn(Schedulers.parallel()).then(other);
        StepVerifier.create(mongo.inTransaction(work)).expectErrorSatisfies(error -> {
            assertTrue(error instanceof IllegalStateException);
            assertTrue(error.getCause() instanceof IllegalStateException);
        }).verify(TIMEOUT);
        assertTransaction(mainCommands, primary, false);
        assertEquals(2, mainCommands.size());
        assertTrue(reportCommands.isEmpty());
        assertTrue(all(items(primary).find()).isEmpty());
    }

    private static void assertTransaction(List<BsonDocument> commands, String database, boolean commit) {
        BsonDocument first = commands.get(0);
        assertTrue(first.getBoolean("startTransaction").getValue());
        for (int i = 0; i < commands.size(); i++) {
            BsonDocument command = commands.get(i);
            assertEquals(first.getDocument("lsid"), command.getDocument("lsid"));
            assertEquals(first.getInt64("txnNumber"), command.getInt64("txnNumber"));
            assertFalse(command.getBoolean("autocommit").getValue());
            assertEquals(i == 0, command.containsKey("startTransaction"));
            if (i + 1 == commands.size()) {
                assertEquals(commit ? "commitTransaction" : "abortTransaction", command.getFirstKey());
            } else {
                String key = command.getFirstKey();
                assertEquals(database, command.getString("$db").getValue());
                assertEquals(ITEMS, command.getString("getMore".equals(key) ? "collection" : key).getValue());
            }
        }
    }

    private MongoCollection<Document> items(String database) {
        return observer.getDatabase(database).getCollection(ITEMS);
    }

    private static QueryWrapper<Item> ordered() {
        return new QueryWrapper<Item>().orderByAsc(Item::getPoints);
    }

    private static Document byId(String id) {
        return new Document("_id", new Document("$eq", id));
    }

    private static Document row(String id, int points) {
        return new Document("_id", id).append("points", points);
    }

    private static <T> List<T> all(Publisher<T> source) {
        return Flux.from(source).collectList().block(TIMEOUT);
    }

    @MongoDs(REPORTS)
    @CollectionName(value = ITEMS, database = PREFIX + "archive_")
    public static class ArchivedItem extends Item {
    }

    @CollectionName(ITEMS)
    public static class Item {
        @ID
        private String id;
        private Integer points;

        public Item() {
        }

        Item(String id, int points) {
            this.id = id;
            this.points = points;
        }

        public String getId() {
            return id;
        }

        public Integer getPoints() {
            return points;
        }

        Document document() {
            return row(id, points);
        }
    }
}
