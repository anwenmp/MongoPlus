package com.mongoplus.regression;

import com.mongodb.client.model.*;
import com.mongoplus.index.*;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.repository.IRepository;
import com.mongoplus.service.impl.ServiceImpl;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class IndexLiveIT extends Live {
    @TestFactory List<DynamicTest> indexes() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var api : List.of(BaseMapper.class,IRepository.class))
        for (var m : methods(api,"createIndex createIndexes listIndexes dropIndex dropIndexes"))
            tests.add(test(key(m),m,()->run(m)));
        return tests;
    }

    void run(Method m) throws Throwable {
        var keys = new Document("score",1);
        String op = m.getName();
        boolean create = op.startsWith("create");
        boolean drop = op.startsWith("drop");
        assertTrue(owned.contains(name));
        assertEquals(List.of("_id_"),names());
        if (!create) raw.createIndex(keys);
        reset();
        try {
            var args = new ArrayList<Object>();
            if (m.getDeclaringClass()==SuperIndex.class) args.add(db.getName());
            boolean repository = m.getDeclaringClass()==IRepository.class;
            if (m.getDeclaringClass()!=BaseIndex.class && !repository) args.add(name);
            var types = Arrays.asList(m.getParameterTypes());
            for (var t : types.subList(args.size(),types.size())) {
                if (t==Bson.class) args.add(keys);
                else if (t==String.class) args.add("score_1");
                else if (t==Class.class) args.add(Row.class);
                else if (t==List.class) args.add(List.of(new IndexModel(keys),new IndexModel(new Document("tag",-1))));
                else if (t==IndexOptions.class) args.add(new IndexOptions().unique(true));
                else args.add(t.getConstructor().newInstance());
            }
            var service = new ServiceImpl<Row>();
            service.setBaseMapper(base);
            service.setClazz(Row.class);
            var result = invoke(m,repository?service:base,args);
            wire(create?"createIndexes":drop?"dropIndexes":"listIndexes");
            var indices = raw.listIndexes().into(new ArrayList<>());
            if (drop) assertEquals(List.of("_id_"),names());
            else {
                var score = indices.stream().filter(d->"score_1".equals(d.get("name"))).findFirst().orElseThrow();
                assertEquals(keys,score.get("key"));
                if (types.contains(IndexOptions.class)) assertEquals(true,score.get("unique"));
                if (!create) assertEquals(indices,result);
                else if (op.equals("createIndexes")) {
                    assertEquals(List.of("score_1","tag_-1"),result);
                    assertTrue(indices.stream().anyMatch(d->new Document("tag",-1).equals(d.get("key"))));
                } else assertEquals("score_1",result);
            }
        } finally {
            for (String index : names()) if (Set.of("score_1","tag_-1").contains(index)) raw.dropIndex(index);
        }
    }

    List<String> names() {
        return raw.listIndexes().map(d->d.getString("name")).into(new ArrayList<>());
    }
}
