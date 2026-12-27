package com.mongoplus.regression;

import com.mongoplus.conditions.update.UpdateWrapper;
import org.bson.Document;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Store a transformation through MongoPlus, then verify BSON type, value and unchanged rows. */
abstract class Derived extends Live {
    void persist(Object actual,Object expected){
        assertEquals(expected,actual);
        raw.updateOne(new Document("_id","r1"),new Document("$unset",new Document("derived",1)));
        assertTrue(mapper.update(new UpdateWrapper<Row>().eq("_id","r1")
                .updateCustom(new Document("$set",new Document("derived",actual)))));
        var cmd=commands.stream().filter(c->name.equals(c.get("update"))).reduce((a,b)->b).orElseThrow();
        assertEquals(expected,cmd.getList("updates",Document.class).get(0).get("u",Document.class)
                .get("$set",Document.class).get("derived"));
        var docs=data();
        docs.get(0).put("derived",expected);
        assertEquals(docs,raw.find().sort(new Document("_id",1)).into(new ArrayList<>()));
    }
}
