package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongodb.TransactionOptions;
import com.mongodb.ReadConcern;
import com.mongodb.client.ClientSession;
import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.context.MongoTransactionContext;
import com.mongoplus.context.MongoTransactionStatus;
import com.mongoplus.enums.ReadConcernEnum;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.index.search.MongoSearchIndex;
import com.mongoplus.annotation.index.vector.*;
import com.mongoplus.enums.SearchVectorSimilarity;
import com.mongoplus.manager.MongoTransactionalManager;
import com.mongoplus.toolkit.AutoUtil;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CapabilityLiveIT extends Live {
    @CollectionName("mp_it_placeholder")
    @MongoSearchIndex(name="words",dynamic=true)
    public static class Words { public String tag; }

    @CollectionName("mp_it_placeholder")
    @MongoVectorIndex(name="vectors",fields=@MongoVectorField(fieldName="vector",numDimensions=2,
            similarity=SearchVectorSimilarity.COSINE))
    public static class Vectors { public List<Double> vector; }

    @TestFactory List<DynamicTest> capabilities() {
        var ddl = api(AutoUtil.class,"autoCreateIndexes",Collection.class,com.mongoplus.manager.MongoPlusClient.class);
        return List.of(
                test("commit",api(MongoTransactionalManager.class,"commitTransaction"),()->transaction(true)),
                test("rollback",api(MongoTransactionalManager.class,"rollbackTransaction"),()->transaction(false)),
                test("search",ddl,()->search(false)),
                test("vector",ddl,()->search(true)));
    }

    @MongoTransactional(readConcern=ReadConcernEnum.MAJORITY, rollbackFor=IllegalStateException.class,
            noRollbackFor=IllegalArgumentException.class)
    public void policy() {}

    @TestFactory List<DynamicTest> transactionOverloads() {
        var cases = new ArrayList<DynamicTest>();
        for (var method:methods(MongoTransactionalManager.class,"startTransaction")) {
            if (method.getParameterCount()==0) continue;
            for (boolean commit:List.of(true,false)) {
                cases.add(test(key(method)+(commit?".commit":".abort"),method,()->{
                    probe();
                    reset();
                    var policy = getClass().getMethod("policy").getAnnotation(MongoTransactional.class);
                    var options = TransactionOptions.builder().readConcern(ReadConcern.MAJORITY).build();
                    var type = method.getParameterTypes()[0];
                    List<Object> args;
                    if (type==ClientSession.class) {
                        var session = MongoTransactionalManager.getTransaction(policy);
                        cover(api(MongoTransactionalManager.class,"getTransaction",MongoTransactional.class));
                        args = method.getParameterCount()==1 ? List.of(session) : List.of(session,options);
                    } else if (type==MongoTransactionStatus.class) {
                        if (commit) {
                            args=List.of(MongoTransactionalManager.getTransactionStatus(policy));
                            cover(api(MongoTransactionalManager.class,"getTransactionStatus",MongoTransactional.class));
                        } else {
                            args=List.of(MongoTransactionalManager.getTransactionStatus(
                                    MongoTransactionalManager.getTransaction(),options));
                            cover(api(MongoTransactionalManager.class,"getTransactionStatus",ClientSession.class,TransactionOptions.class));
                        }
                    } else args=List.of(type==TransactionOptions.class?options:policy);
                    invoke(method,null,args);
                    var status=MongoTransactionContext.getMongoTransactionStatus();
                    String id=UUID.randomUUID().toString();
                    var filter=new Document("_id",id);
                    try {
                        assertSame(base.getMongoPlusClient().getMongoClient(),MongoTransactionalManager.getMongoClient());
                        cover(api(MongoTransactionalManager.class,"getMongoClient"));
                        assertSame(status.getClientSession(),MongoTransactionalManager.getTransaction());
                        cover(api(MongoTransactionalManager.class,"getTransaction"));
                        assertTrue(mapper.save(CrudLiveIT.row(id,17)));
                        assertEquals(true,wire("insert").get("startTransaction"));
                        assertEquals("majority",wire("insert").get("readConcern",Document.class).get("level"));
                        assertNull(raw.find(filter).first());
                        assertEquals(17,mapper.getById(id).score);
                        if (type==MongoTransactional.class) {
                            MongoTransactionalManager.handleTransactionException(policy,commit?
                                    new IllegalArgumentException():new IllegalStateException());
                            cover(api(MongoTransactionalManager.class,"handleTransactionException",MongoTransactional.class,Throwable.class));
                        } else if (type==MongoTransactionStatus.class) {
                            assertTrue(MongoTransactionalManager.processRollback(policy,commit?
                                    IllegalArgumentException.class:IllegalStateException.class,!commit));
                            cover(api(MongoTransactionalManager.class,"processRollback",MongoTransactional.class,Class.class,boolean.class));
                        } else {
                            if (commit) MongoTransactionalManager.commitTransaction(status);
                            else MongoTransactionalManager.rollbackTransaction(status);
                            cover(api(MongoTransactionalManager.class,commit?"commitTransaction":"rollbackTransaction",MongoTransactionStatus.class));
                        }
                        assertTrue(success.contains(commit?"commitTransaction":"abortTransaction"));
                        assertTrue(status.readyClose());
                        assertEquals(commit?ReadLiveIT.document(CrudLiveIT.row(id,17)):null,raw.find(filter).first());
                        cover(api(MongoTransactionStatus.class,"getClientSession"));
                        cover(api(MongoTransactionStatus.class,"readyClose"));
                        cover(api(MongoTransactionContext.class,"getMongoTransactionStatus"));
                    } finally {
                        try { if (status.getClientSession().hasActiveTransaction()) MongoTransactionalManager.rollbackTransaction(status); }
                        finally { MongoTransactionalManager.closeSession(status); }
                    }
                    assertNull(MongoTransactionContext.getMongoTransactionStatus());
                    cover(api(MongoTransactionalManager.class,"closeSession",MongoTransactionStatus.class));
                }));
            }
        }
        return cases;
    }

    void probe() {
        var hello = db.runCommand(new Document("hello",1));
        boolean router = "isdbgrid".equals(hello.get("msg"));
        assumeTrue((router || hello.containsKey("setName")) && hello.containsKey("logicalSessionTimeoutMinutes")
                && hello.getInteger("maxWireVersion",0)>=(router?8:7),"NOT_RUN transaction topology");
        // Verify the server permits transactional access before testing the framework.
        try (var session = base.getMongoPlusClient().getMongoClient().startSession()) {
            session.startTransaction();
            try { assertNotNull(raw.find(session).first()); }
            finally { if (session.hasActiveTransaction()) session.abortTransaction(); }
        } catch (MongoCommandException ex) {
            if (!Set.of(13,20,263,303).contains(ex.getCode())) throw ex;
            assumeTrue(false,"NOT_RUN transaction probe code "+ex.getCode());
        }
    }

    void transaction(boolean commit) {
        probe();
        String id = commit ? "committed" : "aborted";
        Document filter = new Document("_id",id);
        reset();
        MongoTransactionalManager.startTransaction();
        boolean ended = false;
        try {
            assertTrue(mapper.save(CrudLiveIT.row(id,10)));
            assertEquals(true,wire("insert").get("startTransaction"));
            assertEquals(false,wire("insert").get("autocommit"));
            assertEquals(10,mapper.getById(id).score);
            assertNull(raw.find(filter).first());
            if (commit) MongoTransactionalManager.commitTransaction();
            else MongoTransactionalManager.rollbackTransaction();
            ended = true;
        } finally {
            try { if (!ended) MongoTransactionalManager.rollbackTransaction(); }
            finally { MongoTransactionalManager.closeSession(); }
        }
        cover(api(MongoTransactionalManager.class,"startTransaction"));
        cover(api(MongoTransactionalManager.class,"closeSession"));
        assertTrue(success.contains(commit ? "commitTransaction" : "abortTransaction"));
        assertEquals(commit ? ReadLiveIT.document(CrudLiveIT.row(id,10)) : null,raw.find(filter).first());
    }

    void checkSearchProjections() throws Throwable {
        var search = Document.parse("{$search:{index:'words',text:{path:'tag',query:'blue'},"
                +"count:{type:'total'},highlight:{path:'tag'}}}");
        for (var m:methods(com.mongoplus.aggregate.pipeline.Projections.class,
                "computedSearchMeta metaSearchScore metaSearchHighlights")) {
            Object field = m.getParameterTypes()[0]==String.class ? "changed" :
                    (com.mongoplus.support.SFunction<Row,Object>)Row::getChanged;
            var projection = (org.bson.conversions.Bson)invoke(m,null,List.of(field));
            var nativeProjection = switch (m.getName()) {
                case "computedSearchMeta" -> new Document("changed","$$SEARCH_META");
                case "metaSearchScore" -> Document.parse("{changed:{$meta:'searchScore'}}");
                default -> Document.parse("{changed:{$meta:'searchHighlights'}}");
            };
            var stages = List.of(search,new Document("$project",nativeProjection),Document.parse("{$sort:{_id:1}}"));
            var result = mapper.list(new AggregateWrapper().custom(search).project(projection).sortAsc("_id"),Document.class);
            assertEquals(stages,commands.get(commands.size()-1).get("pipeline"));
            var expected = raw.aggregate(stages).into(new ArrayList<>());
            assertEquals(expected,result);
            assertEquals(2,result.size());
            for (var doc:result) {
                if (m.getName().equals("computedSearchMeta"))
                    assertEquals(2,((Number)doc.get("changed",Document.class).get("count",Document.class).get("total")).intValue());
                else if (m.getName().equals("metaSearchScore")) assertTrue(((Number)doc.get("changed")).doubleValue()>0);
                else assertFalse(doc.getList("changed",Document.class).isEmpty());
            }
        }
    }

    void search(boolean vector) throws Throwable {
        String index = vector ? "vectors" : "words";
        Class<?> type = vector ? Vectors.class : Words.class;
        assertEquals(name,base.getMongoPlusClient().getCollectionName(type));
        try {
            raw.listSearchIndexes().into(new ArrayList<>());
        } catch (MongoCommandException e) {
            if (!Set.of(13,59,115,303,40324,31082,8000,6047401).contains(e.getCode())) throw e;
            assumeTrue(false,"NOT_RUN $listSearchIndexes code "+e.getCode());
        }
        if (vector) {
            raw.updateOne(new Document("_id","r1"),Document.parse("{$set:{vector:[1.0,0.0]}}"));
            raw.updateOne(new Document("_id","r3"),Document.parse("{$set:{vector:[0.0,1.0]}}"));
        }
        try {
            AutoUtil.autoCreateIndexes(List.of(type),base.getMongoPlusClient());
        } catch (MongoCommandException ex) {
            if (!Set.of(13,59,115,303).contains(ex.getCode()) &&
                    !(ex.getCode()==8000 && ex.getErrorMessage().matches("(?is).*(limit|not allowed|not supported|tier).*"))) throw ex;
            assumeTrue(false,"NOT_RUN createSearchIndexes code "+ex.getCode());
        }
        wire("createSearchIndexes");
        var stage = vector ? Document.parse("{$vectorSearch:{index:'vectors',path:'vector',queryVector:[1.0,0.0],numCandidates:10,limit:1}}")
                : Document.parse("{$search:{index:'words',text:{path:'tag',query:'blue'}}}");
        Instant end = Instant.now().plusSeconds(150);
        do {
            var state = raw.listSearchIndexes().name(index).first();
            if (state!=null && "FAILED".equals(state.getString("status"))) fail(index+" index build failed");
            if (state!=null && Boolean.TRUE.equals(state.get("queryable")) && "READY".equals(state.get("status"))) {
                var expected = raw.aggregate(List.of(stage)).into(new ArrayList<>());
                if (expected.size()==(vector?1:2)) {
                    var found = mapper.list(new AggregateWrapper().custom(stage),Document.class);
                    var byId = Comparator.comparing((Document d)->d.getString("_id"));
                    assertEquals(expected.stream().sorted(byId).toList(),found.stream().sorted(byId).toList());
                    assertEquals(vector?List.of("r1"):List.of("r2","r4"),
                        found.stream().map(d->d.getString("_id")).sorted().toList());
                    if (!vector) checkSearchProjections();
                    return;
                }
            }
            Thread.sleep(1500);
        } while (Instant.now().isBefore(end));
        fail(index+" index not ready or wrong results within 150 seconds");
    }
}
