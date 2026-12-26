package com.mongoplus.reactive.isolation;

import com.mongodb.MongoException;
import com.mongodb.client.model.Collation;
import com.mongodb.client.model.CollationStrength;
import com.mongodb.client.model.CreateCollectionOptions;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.Assume;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor.tenant;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ReactiveTenantInterceptorLiveTest extends AbstractReactivePolicyLiveTest {

    private static final Collation INSENSITIVE = Collation.builder().locale("en")
            .collationStrength(CollationStrength.SECONDARY).build();

    private ReactiveMongoMapper<Document> mapper() {
        return scoped.mapper(Document.class, COLLECTION);
    }

    private static Document row(String id, Object tenant) {
        return new Document("_id", id).append(TENANT, tenant);
    }

    private void seedAmbiguousTenants() {
        Mono.from(observer.getDatabase(database).createCollection(COLLECTION,
                new CreateCollectionOptions().collation(INSENSITIVE))).block(TIMEOUT);
        seed(row("a", "red"), row("b", "RED"), row("c", Arrays.asList("red", "blue")),
                row("d", "blue"), new Document("_id", "e"));
    }

    private static Document red(Document filter) {
        return and(required(TENANT, "red"), filter);
    }

    @Test
    public void tenantIdentityRemainsExactForFindCountAndDistinct() {
        seedAmbiguousTenants();
        ReactiveMongoMapper<Document> mapper = mapper();
        Document filter = red(new Document());
        List<Document> expected = all(reference.find(filter));
        assertEquals(Collections.singletonList(row("a", "red")), expected);
        List<Document> rows = all(mapper.list().contextWrite(tenant("red")));
        BsonDocument sent = next("find");
        assertEquals(sent.toJson(), expected, rows);
        assertSimple(sent);
        assertEquals(bson(filter), sent.get("filter"));

        assertEquals(Mono.from(reference.countDocuments(filter)).block(TIMEOUT),
                mapper.count().contextWrite(tenant("red")).block(TIMEOUT));
        assertPipeline(Arrays.asList(new Document("$match", filter),
                new Document("$group", new Document("_id", 1).append("n", new Document("$sum", 1)))));
        assertEquals(all(reference.distinct("_id", filter, String.class)),
                all(mapper.distinct("_id", new QueryWrapper<>(), String.class).contextWrite(tenant("red"))));
        BsonDocument distinct = next("distinct");
        assertSimple(distinct);
        assertEquals(bson(filter), distinct.get("query"));
        assertEquals("_id", distinct.getString("key").getValue());
        assertContents();
    }

    @Test
    public void concurrentSubscribersUseOnlyTheirOwnContext() {
        seed(row("a", "red"), row("b", "blue"));
        List<String> ids = Arrays.asList("a", "b");
        Flux<Document> read = mapper().listByIds(ids);
        Document byIds = new Document("_id", new Document("$in", ids));
        Document red = red(byIds);
        Document blue = and(required(TENANT, "blue"), byIds);
        List<Document> expectedRed = all(reference.find(red));
        List<Document> expectedBlue = all(reference.find(blue));
        int pairs = 12;
        List<List<Document>> results = all(Flux.range(0, pairs * 2).flatMapSequential(index ->
                read.subscribeOn(Schedulers.parallel()).contextWrite(tenant(index % 2 == 0 ? "red" : "blue"))
                        .collectList(), 6));
        int reds = 0;
        assertEquals(pairs * 2, results.size());
        for (int i = 0; i < results.size(); i++) {
            assertEquals(i % 2 == 0 ? expectedRed : expectedBlue, results.get(i));
            // 请求的实际发送顺序与结果交付顺序无关。
            BsonDocument sent = next("find");
            assertSimple(sent);
            if (bson(red).equals(sent.get("filter"))) {
                reds++;
            } else {
                assertEquals(bson(blue), sent.get("filter"));
            }
        }
        assertEquals(pairs, reds);
        rejected(read, IllegalStateException.class);
        assertContents();
    }

    @Test
    public void conflictingCallerPredicateCannotOverrideTenant() {
        seed(row("a", "red"), row("b", "blue"));
        Document filter = red(new Document(TENANT, new Document("$eq", "blue")));
        List<Document> rows = all(mapper().lambdaQuery().eq(TENANT, "blue").list().contextWrite(tenant("red")));
        assertEquals(all(reference.find(filter)), rows);
        assertTrue(rows.isEmpty());
        BsonDocument sent = next("find");
        assertSimple(sent);
        assertEquals(bson(filter), sent.get("filter"));
        assertContents();
    }

    @Test
    public void insertsFillTheTenantAndRejectTheWholeBatchOnConflict() {
        ReactiveMongoMapper<Document> mapper = mapper();
        Document first = row("a", "red");
        assertTrue(mapper.save(new Document("_id", "a")).contextWrite(tenant("red")).block(TIMEOUT));
        Mono.from(reference.insertOne(first)).block(TIMEOUT);
        assertEquals(Collections.singletonList(bson(first)), next("insert").getArray("documents"));

        List<Document> rows = Arrays.asList(row("b", "red"), row("c", "red"));
        assertTrue(mapper.saveBatch(Arrays.asList(new Document("_id", "b"), rows.get(1)))
                .contextWrite(tenant("red")).block(TIMEOUT));
        Mono.from(reference.insertMany(rows)).block(TIMEOUT);
        assertEquals(bson(new Document("docs", rows)).get("docs"), next("insert").get("documents"));
        rejected(mapper.saveBatch(Arrays.asList(new Document("_id", "d"), row("e", "blue")))
                .contextWrite(tenant("red")), IllegalArgumentException.class);
        assertContents();
    }

    @Test
    public void updateReplaceAndPhysicalDeleteUseExactTenantEvenWithEmptyFilter() {
        seedAmbiguousTenants();
        ReactiveMongoMapper<Document> mapper = mapper();
        Document filter = red(new Document());
        Document patch = new Document("$set", new Document("label", "fresh"));
        long changed = Mono.from(reference.updateMany(filter, patch)).block(TIMEOUT).getModifiedCount();
        assertEquals(1L, changed);
        assertEquals(changed, mapper.updateMany(new UpdateWrapper<Document>().set("label", "fresh"),
                new UpdateOptions()).contextWrite(tenant("red")).block(TIMEOUT).getModifiedCount());
        assertUpdate(next("update"), filter, patch, true);
        assertContents();

        Document replacement = row("a", "red").append("title", "new");
        assertTrue(mapper.replace(new QueryWrapper<>(), new Document("_id", "a").append("title", "new"))
                .contextWrite(tenant("red")).block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.replaceOne(filter, replacement)).block(TIMEOUT).getModifiedCount());
        assertUpdate(next("update"), filter, replacement, false);
        assertContents();

        assertFalse(mapper.removeById("b").contextWrite(tenant("red")).block(TIMEOUT));
        assertEquals(0L, Mono.from(reference.deleteOne(red(id("b")))).block(TIMEOUT).getDeletedCount());
        assertDelete(red(id("b")), 1);
        assertEquals(Long.valueOf(Mono.from(reference.deleteMany(filter)).block(TIMEOUT).getDeletedCount()),
                mapper.removeCount(new QueryWrapper<>(), new DeleteOptions()).contextWrite(tenant("red")).block(TIMEOUT));
        assertDelete(filter, 0);
        assertContents();
    }

    @Test
    public void scopedUpdateAndReplaceKeepDriverSortAndDoNotMutateOptions() throws Exception {
        // 旧版驱动无 sort 方法，避免测试代码直接链接到较新的驱动版本。
        try {
            UpdateOptions.class.getMethod("sort", Bson.class);
            ReplaceOptions.class.getMethod("sort", Bson.class);
        } catch (NoSuchMethodException unsupported) {
            Assume.assumeNoException(unsupported);
        }
        seed(row("a", "red"), row("b", "red"), row("c", "blue"));
        Document filter = red(new Document());
        Document sort = new Document("_id", -1);
        Document patch = new Document("$set", new Document("title", "first"));
        UpdateOptions update = sorted(new UpdateOptions(), sort);
        Mono<Boolean> nativeUpdate = Mono.from(reference.updateOne(filter, patch,
                sorted(new UpdateOptions(), sort).collation(SIMPLE))).map(r -> r.getModifiedCount() == 1);
        Mono<Boolean> scopedUpdate = mapper().updateFirst(new UpdateWrapper<Document>().set("title", "first"),
                update).contextWrite(tenant("red")).map(r -> r.getModifiedCount() == 1);
        assertSortedWrite(nativeUpdate, scopedUpdate, filter, patch, sort);
        assertNull(update.getCollation());

        ReplaceOptions replace = sorted(new ReplaceOptions(), sort);
        Document replacement = new Document("title", "last").append(TENANT, "red");
        Mono<Boolean> nativeReplace = Mono.from(reference.replaceOne(filter, replacement,
                sorted(new ReplaceOptions(), sort).collation(SIMPLE))).map(r -> r.getModifiedCount() == 1);
        Mono<Boolean> scopedReplace = mapper().replace(new QueryWrapper<>(), new Document("title", "last"),
                replace).contextWrite(tenant("red"));
        assertSortedWrite(nativeReplace, scopedReplace, filter, replacement, sort);
        assertNull(replace.getCollation());
    }

    private static <O> O sorted(O options, Document sort) throws Exception {
        options.getClass().getMethod("sort", Bson.class).invoke(options, sort);
        return options;
    }

    private void assertSortedWrite(Mono<Boolean> nativeWrite, Mono<Boolean> scopedWrite,
                                   Document filter, Document patch, Document sort) {
        boolean supportsSort;
        try {
            assertEquals(Boolean.TRUE, nativeWrite.block(TIMEOUT));
            supportsSort = true;
        } catch (MongoException unsupported) {
            // MongoDB 7 拒绝 updates[].sort。此时 Mapper 需保留服务端错误。
            assertEquals(40415, unsupported.getCode());
            supportsSort = false;
        }
        if (supportsSort) {
            assertEquals(Boolean.TRUE, scopedWrite.block(TIMEOUT));
            assertEquals("b", Mono.from(actual.find(new Document("title",
                    patch.containsKey("$set") ? "first" : "last"))).block(TIMEOUT).getString("_id"));
        } else {
            StepVerifier.create(scopedWrite).expectErrorMatches(e ->
                    e instanceof MongoException && ((MongoException) e).getCode() == 40415).verify(TIMEOUT);
        }
        assertEquals(bson(sort), assertUpdate(next("update"), filter, patch, false).get("sort"));
        assertContents();
    }

    private void assertDelete(Document filter, int limit) {
        BsonDocument delete = next("delete").getArray("deletes").get(0).asDocument();
        assertSimple(delete);
        assertEquals(bson(filter), delete.get("q"));
        assertEquals(limit, delete.getNumber("limit").intValue());
    }

    @Test
    public void invalidTenantAndProtectedFieldWritesFailBeforeSendingCommands() {
        seed(row("a", "red").append("other", "blue"));
        ReactiveMongoMapper<Document> mapper = mapper();
        rejected(mapper.list(), IllegalStateException.class);
        rejected(mapper.save(row("b", "red")), IllegalStateException.class);
        rejected(mapper.count().contextWrite(tenant("  ")), IllegalStateException.class);
        rejected(mapper.list().contextWrite(tenant(new Document("$ne", "red"))), IllegalStateException.class);
        rejected(mapper.save(row("b", "blue")).contextWrite(tenant("red")), IllegalArgumentException.class);
        Document forged = row("a", "blue").append("label", "changed");
        rejected(mapper.updateById(forged).contextWrite(tenant("red")), IllegalArgumentException.class);
        rejected(mapper.replace(new QueryWrapper<>(), forged).contextWrite(tenant("red")), IllegalArgumentException.class);
        for (Document change : Arrays.asList(new Document("$set", new Document(TENANT, "blue")),
                new Document("$unset", new Document(TENANT, "")),
                new Document("$rename", new Document("other", TENANT)),
                new Document("$set", new Document(TENANT + ".value", "blue")))) {
            rejected(mapper.update(new UpdateWrapper<Document>().updateCustom(change))
                    .contextWrite(tenant("red")), IllegalArgumentException.class);
        }
        rejected(mapper.update(new UpdateWrapper<Document>().set("value", 1), new UpdateOptions().upsert(true))
                .contextWrite(tenant("red")), UnsupportedOperationException.class);
        rejected(mapper.replace(new QueryWrapper<>(), row("a", "red"), new ReplaceOptions().upsert(true))
                .contextWrite(tenant("red")), UnsupportedOperationException.class);
        rejected(mapper.removeById("a", new DeleteOptions().collation(INSENSITIVE))
                .contextWrite(tenant("red")), UnsupportedOperationException.class);
        assertContents();
    }

    @Test
    public void ordinaryRenameRemainsAllowedWithinTheTenant() {
        seed(row("a", "red").append("old", 1), row("b", "blue").append("old", 2));
        Document rename = new Document("$rename", new Document("old", "new"));
        Document filter = red(new Document());
        assertTrue(mapper().update(new UpdateWrapper<Document>().updateCustom(rename))
                .contextWrite(tenant("red")).block(TIMEOUT));
        assertEquals(1L, Mono.from(reference.updateMany(filter, rename)).block(TIMEOUT).getModifiedCount());
        assertUpdate(next("update"), filter, rename, true);
        assertContents();
    }

    @Test
    public void contextResolverAndCustomInterceptorAppendWithoutOverwriting() {
        seed(row("a", "red").append("level", 1), row("b", "red").append("level", 2),
                row("c", "blue").append("level", 2));
        ReactiveInterceptor access = (operation, context) -> {
            assertEquals(ReactiveOperation.Kind.FIND, operation.getKind());
            assertEquals(database, operation.getDatabase());
            assertEquals(COLLECTION, operation.getCollection());
            assertEquals(Document.class, operation.getEntityType());
            assertEquals("red", operation.getRequiredFields().get(TENANT));
            operation.and(new Document("level", new Document("$gte", context.get("minimum"))));
        };
        ReactiveInterceptor customTenant = new ReactiveTenantInterceptor(TENANT, context -> context.get("account"));
        try (ReactiveMongoPlus custom = facade(customTenant, access)) {
            Document filter = and(required(TENANT, "red"), new Document("level", new Document("$gte", 2)),
                    new Document());
            Flux<Document> read = custom.mapper(Document.class, COLLECTION).list()
                    .contextWrite(context -> context.put("account", "red").put("minimum", 2));
            assertEquals(all(reference.find(filter)), all(read));
            BsonDocument sent = next("find");
            assertSimple(sent);
            assertEquals(bson(filter), sent.get("filter"));
        }
        try (ReactiveMongoPlus conflict = facade(customTenant, (op, context) -> op.requireField(TENANT, "blue"))) {
            rejected(conflict.mapper(Document.class, COLLECTION).list().contextWrite(ctx -> ctx.put("account", "red")),
                    IllegalArgumentException.class);
        }
        assertContents();
    }

    @Test
    public void aggregateScopesInputBeforeSortingAndFaceting() {
        seedAmbiguousTenants();
        Document sort = new Document("$sort", new Document("_id", -1));
        Document facet = new Document("$facet", new Document("rows", Collections.singletonList(new Document("$limit", 2)))
                .append("summary", Collections.singletonList(new Document("$count", "total"))));
        AggregateWrapper pipeline = new AggregateWrapper().custom(sort).custom(facet);
        Flux<Document> rows = mapper().list(pipeline, Document.class);
        for (String name : Arrays.asList("red", "RED")) {
            List<Document> expected = Arrays.asList(new Document("$match", required(TENANT, name)), sort, facet);
            List<Document> nativeRows = all(reference.aggregate(expected));
            assertEquals(nativeRows, all(rows.contextWrite(tenant(name))));
            assertPipeline(expected);
        }
        assertContents();
    }

    @Test
    public void restrictedAggregateRejectsExternalSourcesAndWritesBeforeDispatch() {
        seed(row("a", "red"), row("b", "blue"));
        String other = "other_items";
        Mono.from(observer.getDatabase(database).getCollection(other).insertOne(row("c", "blue"))).block(TIMEOUT);
        Document lookup = new Document("$lookup", new Document("from", other)
                .append("pipeline", Collections.emptyList()).append("as", "others"));
        // 对照原生管道。仅在其开头插入租户条件，仍会通过 $lookup 读入另一集合的文档。
        List<Document> leaked = all(reference.aggregate(Arrays.asList(
                new Document("$match", required(TENANT, "red")), lookup)));
        assertEquals(Collections.singletonList(row("a", "red")
                .append("others", Collections.singletonList(row("c", "blue")))), leaked);
        Document nested = new Document("$facet", new Document("joined", Collections.singletonList(lookup)));
        for (Document stage : Arrays.asList(lookup, nested, new Document("$unionWith", other),
                new Document("$out", "archive"), new Document("$merge", "archive"))) {
            rejected(mapper().list(new AggregateWrapper().custom(stage), Document.class)
                    .contextWrite(tenant("red")), UnsupportedOperationException.class);
        }
        assertContents();
    }
}
