package com.mongoplus.regression;

import com.mongodb.client.model.CollationStrength;
import com.mongoplus.aggregate.*;
import org.bson.*;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OptionsLiveIT extends Live {
    @TestFactory List<DynamicTest> options() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var m : methods(AggregateOptions.class,"allowDiskUse batchSize collation comment maxTimeMS hint let"))
            tests.add(test(key(m),m,()->run(m)));
        tests.add(test("await",api(AggregateOptions.class,"maxAwaitTimeMS",long.class),this::await));
        tests.add(test("bypass",api(AggregateOptions.class,"bypassDocumentValidation",boolean.class),this::bypass));
        return tests;
    }

    void await() {
        var hello = db.runCommand(new Document("hello",1));
        Assumptions.assumeTrue(hello.containsKey("setName") || "isdbgrid".equals(hello.get("msg")),
                "NOT_RUN change stream topology");
        try (var probe = raw.watch().cursor()) {
            assertNotNull(probe);
        } catch (com.mongodb.MongoCommandException ex) {
            if (!Set.of(13,20,40573,8000).contains(ex.getCode())) throw ex;
            Assumptions.abort("NOT_RUN change stream probe code "+ex.getCode());
        }
        var source = createStreamSource();
        var agg = new AggregateWrapper().custom(new Document("$changeStream",new Document())).maxAwaitTimeMS(800);
        var stream = source.aggregate(agg.getAggregateConditionList());
        com.mongoplus.toolkit.AggregateUtil.aggregateOptions(stream,agg.getAggregateOptions());
        reset();
        try (var cursor = stream.cursor()) {
            assertEquals(List.of(new Document("$changeStream",new Document())),wire("aggregate").get("pipeline"));
            source.insertOne(new Document("_id","event").append("score",9));
            Document change = null;
            for (int n=0;n<8 && change==null;n++) change = cursor.tryNext();
            assertNotNull(change);
            var more = commands.stream().filter(c->c.containsKey("getMore")).findFirst().orElseThrow();
            assertEquals(800,((Number)more.get("maxTimeMS")).intValue());
            var event = change.get("fullDocument",Document.class);
            assertEquals(source.find().first(),event);
            assertEquals(new Document("_id","event").append("score",9),event);
            cover(api(Aggregate.class,"getAggregateConditionList"));
            cover(api(Aggregate.class,"getAggregateOptions"));
            cover(api(LambdaAggregateWrapper.class,"getAggregateOptions"));
            cover(api(LambdaAggregateWrapper.class,"getAggregateConditionList"));
            cover(api(LambdaAggregateWrapper.class,"maxAwaitTimeMS",long.class));
        }
    }

    private com.mongodb.client.MongoCollection<Document> createStreamSource() {
        try { return create(name+"_stream"); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    void bypass() throws Exception {
        var dest = create(name+"_sink");
        var agg = new AggregateWrapper().bypassDocumentValidation(true).merge(dest.getNamespace().getCollectionName());
        assertTrue(agg.isSkip());
        assertTrue(mapper.list(agg,Document.class).isEmpty());
        var sent = wire("aggregate");
        assertEquals(true,sent.get("bypassDocumentValidation"));
        assertEquals(1,sent.getList("pipeline",Document.class).size());
        var sort = new Document("_id",1);
        assertEquals(raw.find().sort(sort).into(new ArrayList<>()),dest.find().sort(sort).into(new ArrayList<>()));
        cover(api(Aggregate.class,"isSkip"));
        cover(api(LambdaAggregateWrapper.class,"isSkip"));
        cover(api(LambdaAggregateWrapper.class,"bypassDocumentValidation",boolean.class));
    }

    void run(Method m) throws Throwable {
        String op = m.getName();
        boolean string = m.getParameterTypes()[0]==String.class;
        Object value = switch (op) {
            case "allowDiskUse" -> true;
            case "batchSize" -> 2;
            case "maxTimeMS" -> 10000L;
            case "collation" -> CollationStrength.SECONDARY;
            case "comment" -> string?"release":new BsonString("release");
            case "hint" -> string?"_id_":new Document("_id",1);
            case "let" -> new Document("factor",2);
            default -> throw new IllegalArgumentException(op);
        };
        var agg = new AggregateWrapper().sortAsc("_id");
        if (op.equals("collation")) {
            var filter = new Document("tag","BLUE");
            var nativeCollation = com.mongodb.client.model.Collation.builder().locale("en")
                    .collationStrength(CollationStrength.SECONDARY).build();
            var oracle = raw.aggregate(List.of(new Document("$sort",new Document("_id",1)),new Document("$match",filter))).collation(nativeCollation)
                    .into(new ArrayList<>());
            assertEquals(2,oracle.size());
            reset();
            invoke(m,agg,List.of(value));
            var found = mapper.list(agg.match(filter),Document.class);
            var sent = wire("aggregate");
            assertEquals(2,sent.get("collation",Document.class).get("strength"));
            assertEquals(List.of(new Document("$sort",new Document("_id",1)),new Document("$match",filter)), sent.get("pipeline"));
            assertEquals(oracle,found);
            return;
        }
        invoke(m,agg,List.of(value));
        var actual = mapper.list(agg,Document.class);
        var sent = wire("aggregate");
        var pipeline = List.of(new Document("$sort",new Document("_id",1)));
        assertEquals(pipeline,sent.get("pipeline"));
        assertEquals(agg.getAggregateCondition(),agg.getAggregateCondition(0));
        cover(api(Aggregate.class,"getAggregateCondition"));
        cover(api(Aggregate.class,"getAggregateCondition",int.class));
        var reference = raw.aggregate(pipeline).into(new ArrayList<>());
        assertEquals(reference,actual);
        switch(op) {
            case "batchSize" -> {
                assertEquals(2,sent.get("cursor",Document.class).get("batchSize"));
                assertTrue(success.contains("getMore"));
            }

            case "comment" -> assertEquals("release",sent.get("comment"));
            case "maxTimeMS" -> assertEquals(10000,((Number)sent.get(op)).intValue());
            default -> assertEquals(value,sent.get(op));
        }
    }
}
