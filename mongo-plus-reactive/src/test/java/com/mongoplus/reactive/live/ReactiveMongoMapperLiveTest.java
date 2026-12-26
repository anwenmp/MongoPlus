package com.mongoplus.reactive.live;

import com.mongodb.ConnectionString;
import com.mongodb.MongoBulkWriteException;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoWriteException;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.UpdateResult;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.event.CommandSucceededEvent;
import com.mongodb.reactivestreams.client.AggregatePublisher;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.aggregate.pipeline.Accumulators;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.function.FieldChain;
import com.mongoplus.model.PageParam;
import com.mongoplus.model.PageResult;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import com.mongoplus.reactive.service.ReactiveService;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 通过 mongoplus.reactive.test.uri 启用。每个用例都在独立的临时库中执行，
 * 另一个客户端负责原生命令对照和最终数据校验，避免将对照命令混入 Mapper 记录。
 */
public class ReactiveMongoMapperLiveTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String SCORES = "team_scores";
    private static final Comparator<Document> BY_ID = Comparator.comparing(row -> row.get("_id").toString());

    private final String database = "mp_reactive_live_" + UUID.randomUUID().toString().replace("-", "");
    private final Queue<BsonDocument> commands = new ConcurrentLinkedQueue<>();
    private final CompletableFuture<BsonDocument> killed = new CompletableFuture<>();
    private MongoClient client;
    private MongoClient observer;
    private MongoCollection<Document> actual;
    private MongoCollection<Document> reference;
    private ReactiveMongoPlus mongo;
    private ReactiveMongoMapper<Score> mapper;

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

                    @Override
                    public void commandSucceeded(CommandSucceededEvent event) {
                        if ("killCursors".equals(event.getCommandName())) {
                            killed.complete(event.getResponse().clone());
                        }
                    }
                }).build());
        observer = MongoClients.create(uri);
        actual = observer.getDatabase(database).getCollection(SCORES);
        reference = observer.getDatabase(database).getCollection("native_scores");
        mongo = new ReactiveMongoPlus(new ReactiveMongoClientFactory(client, database));
        mapper = mongo.mapper(Score.class);
    }

    @After
    @SuppressWarnings("try")
    public void tearDown() {
        // 即使断言或清库失败也释放两个客户端。
        try (MongoClient writer = client; MongoClient reader = observer; ReactiveMongoPlus facade = mongo) {
            if (reader != null) {
                Mono.from(reader.getDatabase(database).drop()).block(TIMEOUT);
            }
        }
    }

    @Test
    public void savedIdAliasAndBooleanPredicatesMatchNativeDocuments() {
        ReactiveMongoMapper<Aliased> aliased = mongo.mapper(Aliased.class, SCORES);
        Aliased value = new Aliased();
        value.active = true;
        assertTrue(aliased.save(value).block(TIMEOUT));
        ObjectId id = new ObjectId(value.id);
        Document row = new Document("_id", id).append("legacy", id).append("active", true);
        Mono.from(reference.insertOne(row)).block(TIMEOUT);
        assertEquals(Collections.singletonList(bson(row)), next("insert").getArray("documents"));
        assertContents();

        Document byAlias = new Document("legacy", new Document("$eq", id));
        assertEquals(all(reference.find(byAlias)), all(aliased.lambdaQuery()
                .eq(Aliased::getId, value.id).list(Document.class)));
        assertEquals(bson(byAlias), next("find").getDocument("filter"));
        assertEquals(value.id, aliased.getById(value.id).block(TIMEOUT).id);
        assertEquals(bson(new Document("_id", new Document("$eq", id))), next("find").getDocument("filter"));

        Document active = new Document("active", new Document("$eq", true));
        List<Document> expected = all(reference.find(active));
        assertEquals(Collections.singletonList(row), expected);
        assertEquals(expected, all(aliased.lambdaQuery().eq(Aliased::getActive, true).list(Document.class)));
        assertEquals(bson(active), next("find").getDocument("filter"));
        assertEquals(expected, all(aliased.lambdaQuery().eq("active", true).list(Document.class)));
        assertEquals(bson(active), next("find").getDocument("filter"));
        assertTrue(commands.isEmpty());
    }

    @Test
    public void serviceBatchesWithBoundedDemandAndStreamsAggregates() {
        ReactiveService<Score> service = new ReactiveService<>(mongo.getMapper(ScoreMapper.class));
        List<Long> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        Flux<Score> source = Flux.range(1, 5).map(i -> new Score("key" + i, "green", i))
                .doOnRequest(requests::add);
        Mono<Long> result = service.saveBatch(source, 2);
        assertTrue(requests.isEmpty());
        assertTrue(commands.isEmpty());
        StepVerifier.create(result).expectNext(5L).expectComplete().verify(TIMEOUT);
        assertTrue(requests.stream().allMatch(size -> size > 0 && size <= 2));
        List<Document> rows = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> new Score("key" + i, "green", i).document()).collect(Collectors.toList());
        for (int offset = 0; offset < rows.size(); offset += 2) {
            List<Document> batch = rows.subList(offset, Math.min(rows.size(), offset + 2));
            assertEquals(bson(new Document("rows", batch)).getArray("rows"), next("insert").getArray("documents"));
            Mono.from(reference.insertMany(batch)).block(TIMEOUT);
        }
        assertContents();
        List<Document> pipeline = Arrays.asList(new Document("$sort", new Document("points_earned", -1)),
                new Document("$limit", 2));
        List<Document> highest = all(service.lambdaAggregate().sortDesc(Score::getPoints).limit(2)
                .list(Document.class));
        assertEquals(all(reference.aggregate(pipeline)), highest);
        assertPipeline(pipeline);
        StepVerifier.create(service.saveBatch(Flux.empty(), 2)).expectNext(0L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(service.saveBatch(source, 0)).expectError(IllegalArgumentException.class).verify(TIMEOUT);
        assertTrue(commands.isEmpty());
    }

    @Test
    public void laterBatchFailureAbortsEarlierWritesInTransaction() {
        Flux<Score> rows = Flux.just(new Score("k1", "a", 1), new Score("k2", "b", 2), new Score("k1", "c", 3));
        StepVerifier.create(mongo.inTransaction(mapper.saveBatch(rows, 2)))
                .expectError(MongoBulkWriteException.class).verify(TIMEOUT);
        BsonDocument first = next("insert");
        BsonDocument second = next("insert");
        assertTrue(first.getBoolean("startTransaction").getValue());
        assertEquals(first.get("lsid"), second.get("lsid"));
        assertEquals(first.get("txnNumber"), second.get("txnNumber"));
        assertTrue(all(actual.find()).isEmpty());
    }

    @Test
    public void insertBackfillsIdOnlyOnSubscriptionAndDuplicateFails() {
        Score score = new Score(null, "red", 21);
        Mono<Boolean> save = mapper.save(score);
        assertNull(score.getId());
        assertTrue(commands.isEmpty());

        assertTrue(save.block(TIMEOUT));
        ObjectId id = new ObjectId(score.getId());
        Document row = new Document("_id", id).append("group_code", "red").append("points_earned", 21);
        Mono.from(reference.insertOne(row)).block(TIMEOUT);
        assertEquals(bson(row), next("insert").getArray("documents").get(0));
        assertContents();

        Document byId = new Document("_id", new Document("$eq", id));
        assertEquals(Mono.from(reference.find(byId)).block(TIMEOUT),
                mapper.getById(score.getId()).map(Score::document).block(TIMEOUT));
        assertEquals(bson(byId), next("find").getDocument("filter"));

        // 再次订阅同一个写入会重新执行，主键不会被重新分配。
        assertWriteError(reference.insertOne(row), 11000);
        assertWriteError(save, 11000);
        assertEquals(bson(row), next("insert").getArray("documents").get(0));
        assertEquals(id.toHexString(), score.getId());
        assertContents();
    }

    @Test
    public void unorderedBatchReportsDuplicateAndKeepsSuccessfulInserts() {
        seed(1);
        List<Score> scores = Arrays.asList(new Score("s1", "duplicate", 99), new Score("s2", "blue", 20));
        List<Document> rows = scores.stream().map(Score::document).collect(Collectors.toList());
        assertDuplicateInBatch(reference.insertMany(rows, new InsertManyOptions().ordered(false)));
        assertDuplicateInBatch(mapper.saveBatch(scores, new InsertManyOptions().ordered(false)));
        BsonDocument sent = next("insert");
        assertFalse(sent.getBoolean("ordered").getValue());
        assertEquals(bson(new Document("rows", rows)).getArray("rows"), sent.getArray("documents"));
        assertEquals(Long.valueOf(2), Mono.from(reference.countDocuments()).block(TIMEOUT));
        assertContents();
    }

    @Test
    public void batchInsertAndIdOperationsPreserveBsonTypes() {
        String hexId = new ObjectId().toHexString();
        List<Score> scores = Arrays.asList(new Score("s1", "blue", 10), new Score(hexId, "red", 20));
        List<Document> rows = scores.stream().map(Score::document).collect(Collectors.toList());
        Mono<Boolean> insert = mapper.saveBatch(scores, new InsertManyOptions().ordered(false));
        assertTrue(commands.isEmpty());
        assertTrue(insert.block(TIMEOUT));
        Mono.from(reference.insertMany(rows)).block(TIMEOUT);
        BsonDocument sent = next("insert");
        assertFalse(sent.getBoolean("ordered").getValue());
        assertEquals(bson(new Document("rows", rows)).getArray("rows"), sent.getArray("documents"));
        assertContents();

        Document filter = new Document("_id", new Document("$in",
                Arrays.asList("s1", new ObjectId(hexId), "missing")));
        List<Document> matches = all(mapper.listByIds(Arrays.asList("s1", hexId, "missing")).map(Score::document));
        // listByIds 没有排序约定，只比较成员及其完整字段。
        assertEquals(all(reference.find(filter)).stream().sorted(BY_ID).collect(Collectors.toList()),
                matches.stream().sorted(BY_ID).collect(Collectors.toList()));
        assertEquals(bson(filter), next("find").getDocument("filter"));

        Document byId = new Document("_id", new Document("$eq", new ObjectId(hexId)));
        Score changed = new Score(hexId, "blue", 30);
        Document patch = new Document("$set", new Document("group_code", "blue").append("points_earned", 30));
        assertTrue(mapper.updateById(changed).block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.updateOne(byId, patch)).block(TIMEOUT).getModifiedCount());
        assertUpdate(byId, patch, false);
        assertContents();

        assertFalse(mapper.updateById(changed).block(TIMEOUT));
        assertEquals(0L, Mono.from(reference.updateOne(byId, patch)).block(TIMEOUT).getModifiedCount());
        assertUpdate(byId, patch, false);
        assertTrue(mapper.removeById(hexId).block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.deleteOne(byId)).block(TIMEOUT).getDeletedCount());
        assertDelete(byId, 1);
        assertContents();
        assertNull(mapper.getById(hexId).block(TIMEOUT));
        assertEquals(bson(byId), next("find").getDocument("filter"));
    }

    @Test
    public void chainedWritesAndDeleteCountMatchNativeWrites() {
        seed(6);
        Document red = new Document("group_code", new Document("$eq", "red"));
        Document increment = new Document("$inc", new Document("points_earned", 5));
        Mono<Boolean> update = mapper.lambdaUpdate().eq(Score::getTeam, "red").inc(Score::getPoints, 5).update();
        assertTrue(commands.isEmpty());
        assertTrue(update.block(TIMEOUT));
        assertEquals(3L, Mono.from(reference.updateMany(red, increment)).block(TIMEOUT).getModifiedCount());
        assertUpdate(red, increment, true);
        assertContents();

        Document best = new Document("points_earned", new Document("$gte", 60));
        Document patch = new Document("$set", new Document("group_code", "gold"));
        assertTrue(mapper.lambdaUpdate().gte(Score::getPoints, 60).set(Score::getTeam, "gold")
                .updateOne().block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.updateOne(best, patch)).block(TIMEOUT).getModifiedCount());
        assertUpdate(best, patch, false);
        assertContents();

        assertTrue(mapper.lambdaUpdate().eq(Score::getTeam, "red").remove().block(TIMEOUT));
        assertEquals(3L, Mono.from(reference.deleteMany(red)).block(TIMEOUT).getDeletedCount());
        assertDelete(red, 0);
        assertContents();

        Document low = new Document("points_earned", new Document("$lt", 50));
        assertEquals(Long.valueOf(Mono.from(reference.deleteMany(low)).block(TIMEOUT).getDeletedCount()),
                mapper.removeCount(new QueryWrapper<Score>().lt(Score::getPoints, 50), new DeleteOptions())
                        .block(TIMEOUT));
        assertDelete(low, 0);
        assertContents();
    }

    @Test
    public void upsertReturnsDriverResultAndReplaceRemovesOldFields() {
        seed(2);
        Document filter = new Document("_id", new Document("$eq", "s3"));
        Document change = new Document("$set", new Document("group_code", "green").append("points_earned", 35));
        UpdateResult nativeResult = Mono.from(reference.updateOne(filter, change, new UpdateOptions().upsert(true)))
                .block(TIMEOUT);
        UpdateResult result = mapper.updateFirst(new UpdateWrapper<Score>().eq(Score::getId, "s3")
                .set(Score::getTeam, "green").set(Score::getPoints, 35), new UpdateOptions().upsert(true))
                .block(TIMEOUT);
        assertEquals(nativeResult.getMatchedCount(), result.getMatchedCount());
        assertEquals(nativeResult.getModifiedCount(), result.getModifiedCount());
        assertEquals(nativeResult.getUpsertedId(), result.getUpsertedId());
        assertTrue(assertUpdate(filter, change, false).getBoolean("upsert").getValue());
        assertContents();

        // 旧字段仅在数据库中存在，整条替换后必须消失。
        Document marker = new Document("$set", new Document("obsolete", true));
        Mono.from(actual.updateOne(filter, marker)).block(TIMEOUT);
        Mono.from(reference.updateOne(filter, marker)).block(TIMEOUT);
        Score replacement = new Score("s3", "blue", 37);
        assertTrue(mapper.replace(new QueryWrapper<Score>().eq(Score::getId, "s3"), replacement).block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.replaceOne(filter, replacement.document())).block(TIMEOUT)
                .getModifiedCount());
        assertUpdate(filter, replacement.document(), false);
        assertContents();

        // 修改不可变主键应返回与原生驱动相同的错误，旧文档也应保持不变。
        Score invalid = new Score("s4", "blue", 39);
        assertWriteError(reference.replaceOne(filter, invalid.document()), 66);
        assertWriteError(mapper.replace(new QueryWrapper<Score>().eq(Score::getId, "s3"), invalid), 66);
        assertUpdate(filter, invalid.document(), false);
        assertContents();
    }

    @Test
    public void projectedChainIsColdAndDefaultMapperMethodUsesAliases() {
        seed(6);
        Document filter = new Document("points_earned", new Document("$gte", 30));
        Document sort = new Document("points_earned", -1);
        Document projection = new Document("group_code", 1).append("_id", 0);
        ScoreMapper custom = mongo.getMapper(ScoreMapper.class);
        Flux<Document> rows = custom.leadingTeams(30);
        assertTrue(commands.isEmpty());
        assertEquals(all(reference.find(filter).sort(sort).projection(projection)), all(rows));
        BsonDocument find = next("find");
        assertEquals(bson(filter), find.getDocument("filter"));
        assertEquals(bson(sort), find.getDocument("sort"));
        assertEquals(bson(projection), find.getDocument("projection"));

        assertEquals(Mono.from(reference.find(filter).sort(sort).limit(1)).block(TIMEOUT),
                mapper.lambdaQuery().gte(Score::getPoints, 30).orderByDesc(Score::getPoints)
                        .one().map(Score::document).block(TIMEOUT));
        BsonDocument one = next("find");
        assertEquals(1, one.getNumber("limit").intValue());
        assertEquals(bson(sort), one.getDocument("sort"));
        assertEquals(bson(filter), one.getDocument("filter"));
        assertNull(mapper.lambdaQuery().gt(Score::getPoints, 60).one(Document.class).block(TIMEOUT));
        assertEquals(bson(new Document("points_earned", new Document("$gt", 60))), next("find").get("filter"));
    }

    @Test
    public void pageCountsBeforeFindAndSkipsOutOfRangeReads() {
        seed(6);
        Document filter = new Document("points_earned", new Document("$gte", 20));
        Document sort = new Document("points_earned", -1);
        long total = Mono.from(reference.countDocuments(filter)).block(TIMEOUT);
        Mono<PageResult<Score>> read = mapper.lambdaQuery().gte(Score::getPoints, 20)
                .orderByDesc(Score::getPoints).page(2, 2);
        assertTrue(commands.isEmpty());
        PageResult<Score> page = read.block(TIMEOUT);
        assertEquals(2L, page.getPageNum());
        assertEquals(2L, page.getPageSize());
        assertEquals(total, page.getTotalSize());
        assertEquals(3L, page.getTotalPages());
        assertTrue(page.isHasPreviousPage());
        assertTrue(page.isHasNextPage());
        assertEquals(all(reference.find(filter).sort(sort).skip(2).limit(2)),
                page.getContentData().stream().map(Score::document).collect(Collectors.toList()));
        assertCountPipeline(filter, false);
        BsonDocument find = next("find");
        assertEquals(bson(filter), find.getDocument("filter"));
        assertEquals(bson(sort), find.getDocument("sort"));
        assertEquals(2, find.getNumber("skip").intValue());
        assertEquals(2, find.getNumber("limit").intValue());

        PageResult<Score> pastEnd = mapper.page(new QueryWrapper<Score>().gte(Score::getPoints, 20),
                new PageParam(4, 2)).block(TIMEOUT);
        assertEquals(total, pastEnd.getTotalSize());
        assertEquals(all(reference.find(filter).skip(6).limit(2)), pastEnd.getContentData());
        assertCountPipeline(filter, false);
        assertTrue(commands.isEmpty());
    }

    @Test
    public void distinctAndCountUsePhysicalFields() {
        seed(6);
        Document filter = new Document("points_earned", new Document("$gt", 50));
        QueryWrapper<Score> query = new QueryWrapper<Score>().gt(Score::getPoints, 50);
        assertEquals(all(reference.distinct("group_code", filter, String.class)),
                all(mapper.distinct(Score::getTeam, query, String.class)));
        BsonDocument sent = next("distinct");
        assertEquals("group_code", sent.getString("key").getValue());
        assertEquals(bson(filter), sent.getDocument("query"));
        assertEquals(all(Flux.from(reference.distinct("group_code", String.class)).sort()),
                all(mapper.distinct(Score::getTeam, String.class).sort()));
        assertEquals("group_code", next("distinct").getString("key").getValue());

        long total = Mono.from(reference.countDocuments(filter)).block(TIMEOUT);
        assertEquals(total, mapper.lambdaQuery().gt(Score::getPoints, 50).count().block(TIMEOUT).longValue());
        assertCountPipeline(filter, false);
        assertEquals(total > 0, mapper.lambdaQuery().gt(Score::getPoints, 50).exists().block(TIMEOUT));
        assertCountPipeline(filter, true);
        assertFalse(mapper.lambdaQuery().gt(Score::getPoints, 60).exists().block(TIMEOUT));
        assertCountPipeline(new Document("points_earned", new Document("$gt", 60)), true);
    }

    @Test
    public void aggregateMatchesEveryStageAndAllGroupedResults() {
        seed(6);
        AggregateWrapper aggregate = new AggregateWrapper()
                .match(new QueryWrapper<Score>().gte(Score::getPoints, 20))
                .group(Score::getTeam, Accumulators.sum("total", FieldChain.of(Score::getPoints).buildOption()))
                .sort("total", -1);
        List<Document> pipeline = Arrays.asList(
                new Document("$match", new Document("points_earned", new Document("$gte", 20))),
                new Document("$group", new Document("_id", "$group_code")
                        .append("total", new Document("$sum", "$points_earned"))),
                new Document("$sort", new Document("total", -1)));
        Flux<Document> read = mapper.list(aggregate, Document.class);
        assertTrue(commands.isEmpty());
        List<Document> expected = all(reference.aggregate(pipeline));
        assertEquals(2, expected.size());
        assertEquals(expected, all(read));
        assertPipeline(pipeline);
        assertEquals(expected.get(0), mapper.one(aggregate, Document.class).block(TIMEOUT));
        assertPipeline(pipeline);
        assertContents();
    }

    @Test
    public void aggregationStringHintAndOptionsSurviveRepeatSubscriptions() {
        seed(4);
        AggregateWrapper aggregate = new AggregateWrapper().sortAsc(Score::getPoints).hint("_id_")
                .comment("scores").allowDiskUse(true).maxTimeMS(5000).batchSize(8);
        Document options = new Document(aggregate.getAggregateOptions());
        List<?> stages = new ArrayList<>(aggregate.getAggregateConditionList());
        List<Document> pipeline = Collections.singletonList(new Document("$sort", new Document("points_earned", 1)));
        Flux<Score> read = mapper.list(aggregate);
        assertTrue(commands.isEmpty());
        for (int i = 0; i < 2; i++) {
            // 两次订阅之间改变数据，验证同一个发布者会重新查询，同时保留原始管道和选项。
            if (i == 1) {
                Document extra = new Score("s5", "green", 5).document();
                Mono.from(actual.insertOne(extra)).then(Mono.from(reference.insertOne(extra))).block(TIMEOUT);
            }
            List<Document> expected = all(reference.aggregate(pipeline).hintString("_id_")
                    .comment("scores").allowDiskUse(true).maxTime(5000, TimeUnit.MILLISECONDS).batchSize(8));
            assertEquals(expected, all(read.map(Score::document)));
            BsonDocument cmd = assertPipeline(pipeline);
            assertEquals("_id_", cmd.getString("hint").getValue());
            assertEquals("scores", cmd.getString("comment").getValue());
            assertTrue(cmd.getBoolean("allowDiskUse").getValue());
            assertEquals(5000L, cmd.getNumber("maxTimeMS").longValue());
            assertEquals(8, cmd.getDocument("cursor").getNumber("batchSize").intValue());
            assertEquals(options, new Document(aggregate.getAggregateOptions()));
            assertEquals(stages, aggregate.getAggregateConditionList());
        }
    }

    @Test
    public void aggregateBsonHintAndCommentKeepTheirTypes() {
        seed(4);
        Document hint = new Document("_id", 1);
        BsonDocument comment = new BsonDocument("source", new BsonString("scores"));
        AggregateWrapper aggregate = new AggregateWrapper().sortDesc(Score::getPoints).hint(hint).comment(comment);
        List<Document> pipeline = Collections.singletonList(new Document("$sort", new Document("points_earned", -1)));
        AggregateWrapper text = new AggregateWrapper().sortDesc(Score::getPoints)
                .hint(hint).comment(new BsonString("scores"));
        assertEquals(all(reference.aggregate(pipeline).hint(hint).comment("scores")),
                all(mapper.list(text, Document.class)));
        BsonDocument stringCommand = assertPipeline(pipeline);
        assertEquals(bson(hint), stringCommand.get("hint"));
        assertEquals(new BsonString("scores"), stringCommand.get("comment"));

        try {
            AggregatePublisher.class.getMethod("comment", BsonValue.class);
        } catch (NoSuchMethodException legacy) {
            StepVerifier.create(mapper.list(aggregate, Document.class))
                    .expectError(UnsupportedOperationException.class).verify(TIMEOUT);
            assertTrue(commands.isEmpty());
            return;
        }
        assertEquals(all(reference.aggregate(pipeline).hint(hint).comment(comment)),
                all(mapper.list(aggregate, Document.class)));
        BsonDocument cmd = assertPipeline(pipeline);
        assertEquals(bson(hint), cmd.get("hint"));
        assertEquals(comment, cmd.get("comment"));
    }

    @Test
    public void cancellationClosesTheCursorAfterGetMore() throws Exception {
        seed(32);
        Document sort = new Document("points_earned", 1);
        List<Document> firstThree = all(reference.find().sort(sort).limit(3));
        Flux<Document> rows = mapper.find(new QueryWrapper<Score>().orderByAsc(Score::getPoints),
                Document.class, 0, 0, 2);
        assertTrue(commands.isEmpty());
        StepVerifier.create(rows, 0)
                .thenRequest(2).expectNext(firstThree.get(0), firstThree.get(1))
                .thenRequest(1).expectNext(firstThree.get(2))
                .thenCancel().verify(TIMEOUT);

        BsonDocument find = next("find");
        assertEquals(2, find.getNumber("batchSize").intValue());
        assertEquals(bson(sort), find.getDocument("sort"));
        BsonDocument more = next("getMore");
        assertEquals(SCORES, more.getString("collection").getValue());
        // 取消会异步清理游标，等服务端确认后再检查实际关闭的游标编号。
        BsonDocument reply = killed.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        BsonDocument kill = next("killCursors");
        assertEquals(Collections.singletonList(more.get("getMore")), kill.getArray("cursors"));
        assertEquals(kill.getArray("cursors"), reply.getArray("cursorsKilled"));
        assertContents();
    }

    @Test
    public void findKeepsLargeOffsetsAndLimitsWithoutOverflow() {
        seed(4);
        QueryWrapper<Score> query = new QueryWrapper<Score>().orderByAsc(Score::getPoints);
        Document sort = new Document("points_earned", 1);
        assertEquals(all(reference.find().sort(sort).skip(1).limit(Integer.MAX_VALUE)),
                all(mapper.find(query, Document.class, 1, Integer.MAX_VALUE, 0)));
        BsonDocument sent = next("find");
        assertEquals(1, sent.getNumber("skip").intValue());
        assertEquals(Integer.MAX_VALUE, sent.getNumber("limit").intValue());
        assertEquals(all(reference.find().sort(sort).skip(Integer.MAX_VALUE)),
                all(mapper.find(query, Document.class, Integer.MAX_VALUE, 0, 0)));
        sent = next("find");
        assertEquals(Integer.MAX_VALUE, sent.getNumber("skip").intValue());
        assertFalse(sent.containsKey("limit"));
    }

    @Test
    public void invalidInputFailsOnSubscriptionWithoutSendingCommands() {
        StepVerifier.create(mapper.page(0, 1)).expectError(IllegalArgumentException.class).verify(TIMEOUT);
        StepVerifier.create(mapper.page(Integer.MAX_VALUE, 2)).expectError(ArithmeticException.class).verify(TIMEOUT);
        for (int[] args : new int[][]{{-1, 0, 0}, {0, -1, 0}, {0, 0, -1}}) {
            StepVerifier.create(mapper.find(new QueryWrapper<>(), Score.class, args[0], args[1], args[2]))
                    .expectError(IllegalArgumentException.class).verify(TIMEOUT);
        }
        StepVerifier.create(mapper.saveBatch(Collections.emptyList()))
                .expectError(IllegalArgumentException.class).verify(TIMEOUT);
        StepVerifier.create(mapper.update(new UpdateWrapper<Score>().eq(Score::getTeam, "red")))
                .expectError(IllegalArgumentException.class).verify(TIMEOUT);
        assertTrue(commands.isEmpty());
    }

    private void seed(int count) {
        List<Document> rows = IntStream.rangeClosed(1, count)
                .mapToObj(id -> new Score("s" + id, id % 2 == 1 ? "red" : "blue", id * 10).document())
                .collect(Collectors.toList());
        Mono.from(actual.insertMany(rows)).then(Mono.from(reference.insertMany(rows))).block(TIMEOUT);
    }

    private static <T> List<T> all(Publisher<T> publisher) {
        return Flux.from(publisher).collectList().block(TIMEOUT);
    }

    private void assertContents() {
        Document sort = new Document("_id", 1);
        assertEquals(all(reference.find().sort(sort)), all(actual.find().sort(sort)));
    }

    private static void assertWriteError(Publisher<?> write, int code) {
        StepVerifier.create(write).expectErrorSatisfies(error -> {
            assertTrue(error instanceof MongoWriteException);
            assertEquals(code, ((MongoWriteException) error).getCode());
        }).verify(TIMEOUT);
    }

    private static void assertDuplicateInBatch(Publisher<?> write) {
        StepVerifier.create(write).expectErrorSatisfies(error -> {
            assertTrue(error instanceof MongoBulkWriteException);
            MongoBulkWriteException failure = (MongoBulkWriteException) error;
            assertEquals(1, failure.getWriteResult().getInsertedCount());
            assertEquals(1, failure.getWriteErrors().size());
            assertEquals(0, failure.getWriteErrors().get(0).getIndex());
            assertEquals(11000, failure.getWriteErrors().get(0).getCode());
        }).verify(TIMEOUT);
    }

    private static BsonDocument bson(Document doc) {
        return doc.toBsonDocument(Document.class, MongoClientSettings.getDefaultCodecRegistry());
    }

    private BsonDocument next(String commandName) {
        BsonDocument command = commands.poll();
        assertNotNull("未收到命令 " + commandName, command);
        assertEquals(commandName, command.getFirstKey());
        if (!"getMore".equals(commandName)) {
            assertEquals(SCORES, command.getString(commandName).getValue());
        }
        return command;
    }

    private BsonDocument assertUpdate(Document filter, Document update, boolean many) {
        BsonDocument sent = next("update").getArray("updates").get(0).asDocument();
        assertEquals(bson(filter), sent.getDocument("q"));
        assertEquals(bson(update), sent.getDocument("u"));
        assertEquals(many, sent.getBoolean("multi", BsonBoolean.FALSE).getValue());
        return sent;
    }

    private void assertDelete(Document filter, int limit) {
        BsonDocument sent = next("delete").getArray("deletes").get(0).asDocument();
        assertEquals(bson(filter), sent.getDocument("q"));
        assertEquals(limit, sent.getNumber("limit").intValue());
    }

    private void assertCountPipeline(Document filter, boolean exists) {
        Document match = new Document("$match", filter);
        Document group = new Document("$group", new Document("_id", 1).append("n", new Document("$sum", 1)));
        assertPipeline(exists ? Arrays.asList(match, new Document("$limit", 1L), group) : Arrays.asList(match, group));
    }

    private BsonDocument assertPipeline(List<Document> pipeline) {
        BsonDocument aggregate = next("aggregate");
        assertEquals(bson(new Document("pipeline", pipeline)).getArray("pipeline"), aggregate.getArray("pipeline"));
        return aggregate;
    }

    public interface ScoreMapper extends ReactiveMongoMapper<Score> {
        @SuppressWarnings("unchecked")
        default Flux<Document> leadingTeams(int minimum) {
            return lambdaQuery().gte(Score::getPoints, minimum).orderByDesc(Score::getPoints)
                    .projectDisplay(false, Score::getTeam).list(Document.class);
        }
    }

    public static class Aliased {
        @ID(saveField = true)
        @CollectionField(value = "legacy", isObjectId = true)
        private String id;
        private boolean active;

        public String getId() {
            return id;
        }

        public boolean getActive() {
            return active;
        }
    }

    @CollectionName(SCORES)
    public static class Score {
        @ID
        private String id;
        @CollectionField("group_code")
        private String team;
        @CollectionField("points_earned")
        private Integer points;

        public Score() {
        }

        Score(String id, String team, int points) {
            this.id = id;
            this.team = team;
            this.points = points;
        }

        public String getId() {
            return id;
        }

        public String getTeam() {
            return team;
        }

        public Integer getPoints() {
            return points;
        }

        // 原生对照独立构造物理字段和主键类型，不依赖框架映射器。
        Document document() {
            return new Document("_id", ObjectId.isValid(id) ? new ObjectId(id) : id)
                    .append("group_code", team).append("points_earned", points);
        }
    }
}
