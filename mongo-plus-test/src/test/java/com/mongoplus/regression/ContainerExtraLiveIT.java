package com.mongoplus.regression;

import com.mongodb.client.MongoClient;
import com.mongoplus.conditions.query.QueryWrapper;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ContainerExtraLiveIT extends Live {
    @TestFactory List<DynamicTest> adapters() throws Exception {
        if ("solon".equals(System.getProperty("live.profile"))) return new ContainerExtraSolon(this).cases();
        return new ContainerExtraBoot(this).cases();
    }

    void query(MongoClient client,String database,String field) {
        assertEquals(db.getName(),database);
        assertEquals("score",field);
        var actual=mapper.list(new QueryWrapper<Row>().eq(field,3),Document.class);
        assertTrue(wire("find").containsKey("filter"));
        var expected=client.getDatabase(database).getCollection(name)
                .find(new Document("score",3)).into(new ArrayList<>());
        assertEquals(List.of(data().get(2)),expected);
        assertEquals(expected,actual);
    }

    void query() { query(base.getMongoPlusClient().getMongoClient(),db.getName(),"score"); }
}
