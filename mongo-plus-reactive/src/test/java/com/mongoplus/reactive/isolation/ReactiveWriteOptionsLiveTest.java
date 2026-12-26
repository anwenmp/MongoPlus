package com.mongoplus.reactive.isolation;

import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.bson.BsonDocument;
import org.bson.Document;
import org.junit.Test;
import reactor.core.publisher.Mono;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** 验证以 Document 提供索引提示时，普通写入的其他选项及调用方的参数不变。 */
public class ReactiveWriteOptionsLiveTest extends AbstractReactivePolicyLiveTest {

    @Test
    public void documentHintWorksForUpsertReplaceAndDelete() {
        seed(new Document("_id", "other"));
        try (ReactiveMongoPlus mongo = facade()) {
            ReactiveMongoMapper<Document> mapper = mongo.mapper(Document.class, COLLECTION);
            Document filter = id("a");
            Document patch = new Document("$set", new Document("value", 1));
            BsonDocument hint = bson(BY_ID);
            UpdateOptions update = new UpdateOptions().hint(BY_ID).collation(SIMPLE).upsert(true);
            assertTrue(mapper.updateById(new Document("_id", "a").append("value", 1), update).block(TIMEOUT));
            assertNotNull(Mono.from(reference.updateOne(filter, patch, new UpdateOptions()
                    .hint(hint).collation(SIMPLE).upsert(true))).block(TIMEOUT).getUpsertedId());
            BsonDocument upsert = assertUpdate(next("update"), filter, patch, false);
            assertEquals(hint, upsert.get("hint"));
            assertTrue(upsert.getBoolean("upsert").getValue());
            assertSame(BY_ID, update.getHint());
            assertContents();

            Document replacement = new Document("_id", "a").append("label", "done");
            ReplaceOptions replace = new ReplaceOptions().hint(BY_ID).collation(SIMPLE).upsert(true);
            assertTrue(mapper.replace(new QueryWrapper<Document>().eq("_id", "a"), replacement, replace).block(TIMEOUT));
            assertEquals(1L, Mono.from(reference.replaceOne(filter, replacement, new ReplaceOptions()
                    .hint(hint).collation(SIMPLE).upsert(true))).block(TIMEOUT).getModifiedCount());
            BsonDocument replaced = assertUpdate(next("update"), filter, replacement, false);
            assertEquals(hint, replaced.get("hint"));
            assertTrue(replaced.getBoolean("upsert").getValue());
            assertSame(BY_ID, replace.getHint());
            assertContents();

            DeleteOptions delete = new DeleteOptions().hint(BY_ID).collation(SIMPLE);
            assertTrue(mapper.removeById("a", delete).block(TIMEOUT));
            assertEquals(1L, Mono.from(reference.deleteOne(filter, new DeleteOptions()
                    .hint(hint).collation(SIMPLE))).block(TIMEOUT).getDeletedCount());
            BsonDocument removed = next("delete").getArray("deletes").get(0).asDocument();
            assertSimple(removed);
            assertEquals(hint, removed.get("hint"));
            assertEquals(bson(filter), removed.get("q"));
            assertEquals(1, removed.getNumber("limit").intValue());
            assertSame(BY_ID, delete.getHint());
            assertContents();
        }
    }
}
