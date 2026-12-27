package com.mongoplus.regression;

import com.mongoplus.conditions.query.QueryWrapper;
import org.bson.Document;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Compare a real Driver read with the corresponding MongoPlus query. */
abstract class MappingExtraBase extends Live {
    Document stored(String id, Object value) {
        var expected=new Document("_id",id).append("value",value);
        raw.insertOne(new Document(expected));
        return readStored(id);
    }

    Document readStored(String id) {
        int before=commands.size();
        var rows=mapper.list(new QueryWrapper<Row>().eq("_id",id),Document.class);
        var command=commands.get(before);
        assertEquals(name,command.get("find"));
        assertEquals(Document.parse("{_id:{$eq:'"+id+"'}}"),command.get("filter"));
        var expected=raw.find(new Document("_id",id)).into(new ArrayList<>());
        assertEquals(expected,rows);
        assertEquals(1,rows.size());
        return rows.get(0);
    }

    static List<Method> declared(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).filter(m->java.lang.reflect.Modifier.isPublic(m.getModifiers())
                && !m.isBridge() && !m.isSynthetic()).sorted(Comparator.comparing(Live::key)).toList();
    }

    void called(Class<?> owner,String op,Class<?>... types) { cover(api(owner,op,types)); }
}
