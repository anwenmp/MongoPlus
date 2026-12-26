package com.mongoplus.reactive.isolation;

import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.UpdateResult;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionLogic;
import com.mongoplus.annotation.collection.Version;
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.Document;
import org.junit.Assume;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor.tenant;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** 实体注解、租户和用户查询同时生效时，核对实发命令与原生写入后的全部 BSON。 */
public class ReactiveEntityPolicyLiveTest extends AbstractReactivePolicyLiveTest {

    private static final String STATE = "row_state";
    private static final String VERSION = "revision";
    private static final String ACTIVE = "OPEN";
    private static final String DELETED = "DELETED";
    private static final String OWNER = "red";
    private static final String ID = "a";
    private static final int WRITERS = 6;

    private ReactiveMongoMapper<Item> mapper() {
        return scoped.mapper(Item.class, COLLECTION);
    }

    private static Document row(String id, String tenant, String state, String title, long version) {
        return new Document("_id", id).append(TENANT, tenant).append(STATE, state)
                .append("title", title).append(VERSION, version);
    }

    private static Document visible(Document filter) {
        return and(required(STATE, ACTIVE), required(TENANT, OWNER), filter);
    }

    @Test
    public void saveInitializesPhysicalFieldsAndReadExcludesOtherTenantsAndDeletedRows() {
        seed(row("b", OWNER, DELETED, "deleted", 3), row("c", "blue", ACTIVE, "foreign", 0));
        ReactiveMongoMapper<Item> mapper = mapper();
        Item item = new Item("new", null);
        Mono<Boolean> write = mapper.save(item).contextWrite(tenant(OWNER));
        assertNull(item.state);
        assertNull(item.version);
        assertTrue(commands.isEmpty());
        assertTrue(write.block(TIMEOUT));
        assertEquals(ACTIVE, item.state);
        assertEquals(Long.valueOf(0), item.version);
        Document expected = row(ID, OWNER, ACTIVE, "new", 0);
        Mono.from(reference.insertOne(expected)).block(TIMEOUT);
        assertEquals(Collections.singletonList(bson(expected)), next("insert").getArray("documents"));
        assertContents();

        Document filter = visible(new Document());
        assertEquals(all(reference.find(filter)), all(mapper.list().map(Item::document).contextWrite(tenant(OWNER))));
        BsonDocument find = next("find");
        assertSimple(find);
        assertFilter(filter, find.getDocument("filter"));
        assertContents();
    }

    private static boolean supportsDeleteOption(String getter) {
        try {
            DeleteOptions.class.getMethod(getter);
            return true;
        } catch (NoSuchMethodException legacy) {
            return false;
        }
    }

    @Test
    public void logicalDeletePreservesOptionsAndDoesNotTouchAlreadyDeletedRows() {
        seed(row(ID, OWNER, ACTIVE, "first", 4), row("b", OWNER, ACTIVE, "second", 8),
                row("c", OWNER, DELETED, "deleted", 1), row("d", "blue", ACTIVE, "foreign", 2));
        ReactiveMongoMapper<Item> mapper = mapper();
        BsonDocument comment = new BsonDocument("operation", new BsonString("archive"));
        Document variables = new Document("actor", "admin");
        Document patch = new Document("$set", new Document(STATE, DELETED));
        Document byId = visible(id(ID));
        boolean hasComment = supportsDeleteOption("getComment");
        boolean hasLet = supportsDeleteOption("getLet");
        DeleteOptions one = new DeleteOptions().hint(BY_ID);
        // 旧版驱动的原生 updateOne 需要在执行前把 Document 提示编码为等价 BSON。
        UpdateOptions nativeOne = new UpdateOptions().collation(SIMPLE).hint(bson(BY_ID));
        if (hasComment) {
            one.comment(comment);
            nativeOne.comment(comment);
        }
        if (hasLet) {
            one.let(variables);
            nativeOne.let(variables);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean changed = mapper.removeById(ID, one).contextWrite(tenant(OWNER)).block(TIMEOUT);
            assertEquals(attempt == 0, changed);
            assertEquals(Mono.from(reference.updateOne(byId, patch, nativeOne)).block(TIMEOUT).getModifiedCount() > 0,
                    changed);
            BsonDocument command = next("update");
            assertEquals(hasComment ? comment : null, command.get("comment"));
            assertEquals(hasLet ? bson(variables) : null, command.get("let"));
            assertEquals(bson(BY_ID), assertUpdate(command, byId, patch, false).get("hint"));
            assertNull(one.getCollation());
            assertContents();
        }
        assertNull(mapper.getById(ID).contextWrite(tenant(OWNER)).block(TIMEOUT));
        assertNull(Mono.from(reference.find(byId)).block(TIMEOUT));
        assertFilter(byId, next("find").getDocument("filter"));

        Document allVisible = visible(new Document());
        DeleteOptions many = new DeleteOptions().hintString("_id_").collation(SIMPLE);
        UpdateOptions nativeMany = new UpdateOptions().collation(SIMPLE).hintString("_id_");
        if (hasComment) {
            many.comment("batch");
            nativeMany.comment("batch");
        }
        long count = mapper.removeCount(new QueryWrapper<>(), many).contextWrite(tenant(OWNER)).block(TIMEOUT);
        assertEquals(1L, count);
        assertEquals(Mono.from(reference.updateMany(allVisible, patch, nativeMany)).block(TIMEOUT).getModifiedCount(),
                count);
        BsonDocument command = next("update");
        assertEquals(hasComment ? new BsonString("batch") : null, command.get("comment"));
        assertFalse(command.containsKey("let"));
        assertEquals(new BsonString("_id_"), assertUpdate(command, allVisible, patch, true).get("hint"));
        assertContents();
    }

    @Test
    public void logicalDeletePropagatesLetWithoutComment() {
        Assume.assumeTrue("驱动没有 DeleteOptions.let", supportsDeleteOption("getLet"));
        seed(row(ID, OWNER, ACTIVE, "first", 4), row("b", "blue", ACTIVE, "second", 8));
        Document variables = new Document("ticket", 13L);
        Document patch = new Document("$set", new Document(STATE, DELETED));
        Document filter = visible(new Document());
        long count = mapper().removeCount(new QueryWrapper<>(), new DeleteOptions().let(variables))
                .contextWrite(tenant(OWNER)).block(TIMEOUT);
        assertEquals(Mono.from(reference.updateMany(filter, patch, new UpdateOptions().let(variables)))
                .block(TIMEOUT).getModifiedCount(), count);
        BsonDocument command = next("update");
        assertFalse(command.containsKey("comment"));
        assertEquals(bson(variables), command.get("let"));
        assertUpdate(command, filter, patch, true);
        assertContents();
    }

    @Test
    public void ignoringLogicAndOmittingInterceptorsAllowsExplicitPhysicalDeleteAll() {
        seed(row(ID, OWNER, ACTIVE, "first", 4), row("b", "blue", DELETED, "second", 8));
        try (ReactiveMongoPlus unscoped = facade()) {
            ReactiveMongoMapper<ArchivedItem> mapper = unscoped.mapper(ArchivedItem.class, COLLECTION);
            long count = mapper.removeCount(new QueryWrapper<>(), new DeleteOptions()).block(TIMEOUT);
            assertEquals(2L, count);
            assertEquals(Mono.from(reference.deleteMany(new Document())).block(TIMEOUT).getDeletedCount(), count);
            BsonDocument deletion = next("delete").getArray("deletes").get(0).asDocument();
            assertEquals(new BsonDocument(), deletion.get("q"));
            assertEquals(0, deletion.getNumber("limit").intValue());
            assertContents();
        }
    }

    @Test
    public void tenantCannotShareThePhysicalLogicOrVersionColumn() {
        seed(row(ID, OWNER, ACTIVE, "original", 0));
        // 即使本次约束的值恰好相同，删除或版本递增仍会改变文档所属租户。
        try (ReactiveMongoPlus wrongState = facade(new ReactiveTenantInterceptor(STATE));
             ReactiveMongoPlus wrongVersion = facade(new ReactiveTenantInterceptor(VERSION))) {
            rejected(wrongState.mapper(Item.class, COLLECTION).removeById(ID).contextWrite(tenant(ACTIVE)),
                    IllegalArgumentException.class);
            rejected(wrongVersion.mapper(Item.class, COLLECTION).updateById(new Item("changed", 0L))
                    .contextWrite(tenant(0L)), IllegalArgumentException.class);
        }
        assertContents();
    }

    @Test
    public void concurrentUpdatesAndReplacementsOnlyAdvanceTheWinningEntity() {
        seed(row(ID, OWNER, ACTIVE, "original", 0), row("b", OWNER, DELETED, "deleted", 0),
                row("c", "blue", ACTIVE, "foreign", 0));
        ReactiveMongoMapper<Item> mapper = mapper();
        for (int round = 0; round < 4; round++) {
            race(mapper, round, round % 2 != 0);
        }
    }

    private void race(ReactiveMongoMapper<Item> mapper, long revision, boolean replace) {
        List<Item> attempts = new ArrayList<>(WRITERS);
        for (int index = 0; index < WRITERS; index++) {
            attempts.add(new Item("attempt-" + revision + "-" + index, revision));
        }
        List<Boolean> results = all(Flux.fromIterable(attempts).flatMapSequential(item -> {
            Mono<Boolean> write = replace ? mapper.replace(new QueryWrapper<Item>().eq("_id", ID), item)
                    : mapper.updateById(item);
            return write.subscribeOn(Schedulers.parallel()).contextWrite(tenant(OWNER));
        }, WRITERS));
        assertEquals(WRITERS, results.size());
        assertEquals(1, Collections.frequency(results, true));
        Item winner = attempts.get(results.indexOf(true));
        Document filter = visible(and(id(ID), new Document(VERSION, revision)));
        List<BsonDocument> expectedChanges = new ArrayList<>(WRITERS);
        for (Item item : attempts) {
            assertEquals(Long.valueOf(item == winner ? revision + 1 : revision), item.version);
            expectedChanges.add(bson(change(item.title, revision + 1, replace)));
        }
        for (int index = 0; index < WRITERS; index++) {
            BsonDocument command = next("update");
            BsonDocument update = command.getArray("updates").get(0).asDocument();
            assertSimple(update);
            assertFilter(filter, update.getDocument("q"));
            assertTrue(command.toJson(), expectedChanges.remove(update.get("u")));
        }

        // 原生集合以实际胜者优先的顺序重放。相同旧版本的其余写入必须全部未命中。
        List<Item> replay = new ArrayList<>(attempts);
        replay.remove(winner);
        replay.add(0, winner);
        for (Item item : replay) {
            Document change = change(item.title, revision + 1, replace);
            UpdateResult result = replace ? Mono.from(reference.replaceOne(filter, change)).block(TIMEOUT)
                    : Mono.from(reference.updateOne(filter, change)).block(TIMEOUT);
            assertEquals(item == winner ? 1 : 0, result.getModifiedCount());
        }
        assertContents();
    }

    private static Document change(String title, long next, boolean replace) {
        return replace ? row(ID, OWNER, ACTIVE, title, next)
                : new Document("$set", new Document("title", title).append(VERSION, next));
    }

    @Test
    public void staleHiddenAndInvalidVersionWritesNeverAdvanceTheEntity() {
        seed(row(ID, OWNER, ACTIVE, "current", 5), row("b", OWNER, DELETED, "deleted", 5),
                row("c", "blue", ACTIVE, "foreign", 5));
        ReactiveMongoMapper<Item> mapper = mapper();
        for (String key : Arrays.asList(ID, "b", "c")) {
            long revision = ID.equals(key) ? 4 : 5;
            Item item = new Item("changed", revision);
            item.id = key;
            Document filter = visible(and(id(key), new Document(VERSION, revision)));
            Document patch = change(item.title, revision + 1, false);
            assertFalse(mapper.updateById(item).contextWrite(tenant(OWNER)).block(TIMEOUT));
            assertEquals(0L, Mono.from(reference.updateOne(filter, patch)).block(TIMEOUT).getModifiedCount());
            assertUpdate(next("update"), filter, patch, false);
            assertEquals(Long.valueOf(revision), item.version);
        }
        Item item = new Item("changed", 5L);
        rejected(mapper.updateById(new Item("bad", null)).contextWrite(tenant(OWNER)), IllegalArgumentException.class);
        rejected(mapper.updateById(new Item("bad", Long.MAX_VALUE)).contextWrite(tenant(OWNER)),
                ArithmeticException.class);
        rejected(mapper.updateById(item, new UpdateOptions().upsert(true)).contextWrite(tenant(OWNER)),
                UnsupportedOperationException.class);
        rejected(mapper.replace(new QueryWrapper<>(), item, new ReplaceOptions().upsert(true))
                .contextWrite(tenant(OWNER)), UnsupportedOperationException.class);
        rejected(mapper.update(new UpdateWrapper<Item>().set("title", "changed")).contextWrite(tenant(OWNER)),
                UnsupportedOperationException.class);
        assertEquals(Long.valueOf(5), item.version);
        assertContents();
    }

    public static class Item {
        @ID
        String id;
        @CollectionField(TENANT)
        String account;
        @CollectionLogic(value = ACTIVE, delval = DELETED)
        @CollectionField(STATE)
        String state;
        @Version
        @CollectionField(VERSION)
        Long version;
        String title;

        public Item() {
        }

        Item(String title, Long version) {
            this.id = ID;
            this.title = title;
            this.version = version;
        }

        Document document() {
            return row(id, account, state, title, version);
        }
    }

    @IgnoreLogic
    public static class ArchivedItem extends Item {
    }
}
