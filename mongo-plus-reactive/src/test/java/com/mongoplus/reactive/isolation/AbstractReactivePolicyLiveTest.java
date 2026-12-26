package com.mongoplus.reactive.isolation;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.model.Collation;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** 每个用例使用独立的随机库。原生客户端负责准备数据、执行对照命令和核对完整集合。 */
abstract class AbstractReactivePolicyLiveTest {

    static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final String COLLECTION = "items";
    static final String TENANT = "tenant_id";
    static final Document BY_ID = new Document("_id", 1);
    static final Collation SIMPLE = Collation.builder().locale("simple").build();

    final String database = "mp_reactive_policy_" + UUID.randomUUID().toString().replace("-", "");
    final Queue<BsonDocument> commands = new ConcurrentLinkedQueue<>();
    private MongoClient client;
    MongoClient observer;
    MongoCollection<Document> actual;
    MongoCollection<Document> reference;
    ReactiveMongoPlus scoped;

    @Before
    public void setUp() {
        String uri = System.getProperty("mongoplus.reactive.test.uri");
        Assume.assumeTrue(uri != null && !uri.trim().isEmpty());
        client = MongoClients.create(MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(uri))
                .addCommandListener(new CommandListener() {
                    @Override
                    public void commandStarted(CommandStartedEvent event) {
                        if (database.equals(event.getDatabaseName())) {
                            commands.add(event.getCommand().clone());
                        }
                    }
                }).build());
        observer = MongoClients.create(uri);
        actual = observer.getDatabase(database).getCollection(COLLECTION);
        reference = observer.getDatabase(database).getCollection("native_items");
        scoped = facade(new ReactiveTenantInterceptor(TENANT));
    }

    ReactiveMongoPlus facade(ReactiveInterceptor... interceptors) {
        return new ReactiveMongoPlus(new ReactiveMongoClientFactory(client, database),
                new ReactiveEntityMapper(), Arrays.asList(interceptors));
    }

    @After
    public void tearDown() {
        try (MongoClient writer = client; MongoClient reader = observer; ReactiveMongoPlus facade = scoped) {
            if (reader != null) {
                Mono.from(reader.getDatabase(database).drop()).block(TIMEOUT);
            }
        }
    }

    void seed(Document... rows) {
        Mono.from(actual.insertMany(Arrays.asList(rows)))
                .then(Mono.from(reference.insertMany(Arrays.asList(rows)))).block(TIMEOUT);
    }

    static <T> List<T> all(Publisher<T> publisher) {
        return Flux.from(publisher).collectList().block(TIMEOUT);
    }

    static BsonDocument bson(Bson value) {
        return value.toBsonDocument(Document.class, MongoClientSettings.getDefaultCodecRegistry());
    }

    // 原生对照显式排除数组，避免 MongoDB 的标量等值查询匹配数组中的任意成员。
    static Document required(String field, Object value) {
        return new Document(field, new Document("$eq", value).append("$not", new Document("$type", "array")));
    }

    static Document and(Document... clauses) {
        return new Document("$and", Arrays.asList(clauses));
    }

    static Document id(String id) {
        return new Document("_id", new Document("$eq", id));
    }

    static void assertSimple(BsonDocument sent) {
        assertEquals(bson(new Document("locale", "simple")), sent.get("collation"));
    }

    // 条件来源不同，顶层 $and 的顺序没有语义。逐个移除也能发现漏项或重复条件。
    static void assertFilter(Document filter, BsonDocument actual) {
        BsonDocument expected = bson(filter);
        if (!expected.containsKey("$and")) {
            assertEquals(expected, actual);
            return;
        }
        assertEquals(expected.keySet(), actual.keySet());
        List<BsonValue> clauses = new ArrayList<>(actual.getArray("$and"));
        for (BsonValue clause : expected.getArray("$and")) {
            assertTrue("缺少条件 " + clause + "，实际为 " + actual, clauses.remove(clause));
        }
        assertTrue(clauses.toString(), clauses.isEmpty());
    }

    static BsonDocument assertUpdate(BsonDocument command, Document filter, Document change, boolean many) {
        assertEquals(1, command.getArray("updates").size());
        BsonDocument update = command.getArray("updates").get(0).asDocument();
        assertSimple(update);
        assertFilter(filter, update.getDocument("q"));
        assertEquals(bson(change), update.get("u"));
        assertEquals(many, update.getBoolean("multi", BsonBoolean.FALSE).getValue());
        return update;
    }

    void assertPipeline(List<Document> pipeline) {
        BsonDocument command = next("aggregate");
        assertSimple(command);
        assertEquals(bson(new Document("pipeline", pipeline)).get("pipeline"), command.get("pipeline"));
    }

    BsonDocument next(String name) {
        BsonDocument command = commands.poll();
        assertNotNull("缺少 " + name + " 命令", command);
        assertEquals(name, command.getFirstKey());
        assertEquals(COLLECTION, command.getString(name).getValue());
        return command;
    }

    void assertContents() {
        assertEquals(all(reference.find().sort(BY_ID)), all(actual.find().sort(BY_ID)));
        assertTrue(commands.toString(), commands.isEmpty());
    }

    void rejected(Publisher<?> operation, Class<? extends Throwable> type) {
        StepVerifier.create(operation).expectError(type).verify(TIMEOUT);
        assertTrue(commands.toString(), commands.isEmpty());
    }
}
