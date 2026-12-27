package com.mongoplus.regression;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

abstract class Mutation extends Live {
    MongoCollection<Document> control;
    @Override void seed() {}
    @BeforeAll void twin() throws Exception { control = create(name+"_native"); }

    void prepare(List<Document> rows) {
        for (var collection : List.of(raw,control)) {
            assertTrue(owned.contains(collection.getNamespace().getCollectionName()));
            collection.deleteMany(new Document());
            collection.insertMany(rows);
        }
        reset();
    }

    void compare() {
        var sort = new Document("_id",1);
        var expected = control.find().sort(sort).into(new ArrayList<>());
        var actual = raw.find().sort(sort).into(new ArrayList<>());
        assertEquals(expected,actual);
    }
}
