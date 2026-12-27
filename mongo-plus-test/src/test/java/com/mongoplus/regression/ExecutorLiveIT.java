package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import com.mongodb.client.result.*;
import com.mongoplus.execute.*;
import com.mongoplus.model.MutablePair;
import com.mongoplus.manager.*;
import com.mongoplus.transactional.MongoTransactionalOperate;
import com.mongoplus.registry.MongoPlusRegistry;
import com.mongoplus.context.*;
import com.mongoplus.cache.global.DataSourceNameCache;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExecutorLiveIT extends Mutation {
    final ExecutorFactory executors=new ExecutorFactory();

    @TestFactory List<DynamicTest> operations(){
        var tests=new ArrayList<DynamicTest>();
        for (var m: Execute.class.getDeclaredMethods()) for(boolean session:List.of(false,true)) {
            tests.add(test((session?"session.":"direct.")+key(m),m,()->{
                if(session){
                    Assumptions.assumeTrue(db.runCommand(new Document("hello",1)).containsKey("logicalSessionTimeoutMinutes"),"NOT_RUN sessions");
                    try(var s=base.getMongoPlusClient().getMongoClient().startSession()){
                        run(m,executors.getSessionExecute(s));
                        cover(api(ExecutorFactory.class,"getSessionExecute",ClientSession.class));
                    }
                }else{
                    run(m,executors.getDefaultExecute());
                    cover(api(ExecutorFactory.class,"getDefaultExecute"));
                }
            }));
        }
        return tests;
    }

    @SuppressWarnings("unchecked")
    void run(Method m,Execute executor) throws Throwable {
        String op=m.getName();
        prepare(data());
        var args=new ArrayList<Object>();
        boolean drop=op.startsWith("doDrop"),ddl=op.startsWith("do");
        var filter=new Document("_id","r2");
        var change=Document.parse("{$inc:{score:20}}");
        var row=new Document("_id","r5").append("score",5);
        var keys=new Document("score",1);
        var sort=new BasicDBObject("_id",1);
        var replacement=new Document("tag","replaced");
        if(ddl){
            assertTrue(owned.contains(name));
            assertEquals(List.of("_id_"),raw.listIndexes().map(d->d.getString("name")).into(new ArrayList<>()));
            if(drop||op.equals("doListIndexes")) raw.createIndex(keys);
            reset();
        }
        try {
            for(Class<?> t:m.getParameterTypes()){
                if(t==MongoCollection.class) args.add(raw);
                else if(t==Document.class) args.add(op.equals("executeSaveOne")?row:replacement);
                else if(t==String.class) args.add(ddl?"score_1":"tag");
                else if(t==Class.class) args.add(op.equals("executeDistinct")?String.class:Document.class);
                else if(t==Bson.class) args.add(ddl?keys:filter);
                else if(t==BasicDBObject.class) args.add(op.equals("executeCount")?new BasicDBObject("_id","r2"):args.size()==1?null:sort);
                else if(t==MutablePair.class)args.add(MutablePair.of(filter,change));
                else if(t==List.class)args.add(switch(op){
                    case "executeSave" -> List.of(row);
                    case "executeAggregate" -> List.of(new Document("$match",filter));
                    case "executeUpdate" -> List.of(MutablePair.of(filter,change));
                    case "executeBulkWrite" -> List.of(new UpdateOneModel<>(filter,change));
                    case "doCreateIndexes" -> List.of(new IndexModel(keys));
                    default -> throw new AssertionError(op);
                });
                else args.add(t.getConstructor().newInstance());
            }
            Object out=invoke(m,executor,args);
            if(ddl){
                wire(drop?"dropIndexes":op.equals("doListIndexes")?"listIndexes":"createIndexes");
                var indexes=raw.listIndexes().into(new ArrayList<>());
                assertEquals(drop?1:2,indexes.size());
                if(!drop)assertTrue(indexes.stream().anyMatch(i->keys.equals(i.get("key"))));
                if(op.equals("doListIndexes"))assertEquals(indexes,out);
                if(op.startsWith("doCreate"))assertEquals(op.endsWith("Indexes")?List.of("score_1"):"score_1",out);
            }else switch(op){
                case "executeSave","executeSaveOne" -> {wire("insert");control.insertOne(row);}
                case "executeUpdate","executeUpdateOne","executeBulkWrite" -> {
                    wire("update");control.updateOne(filter,change);
                    if(out instanceof UpdateResult u)assertEquals(1,u.getModifiedCount());
                }
                case "executeRemove","executeRemoveOne","executeFindOneAndRemove" -> {
                    wire(op.contains("Find")?"findAndModify":"delete");assertEquals(data().get(1),control.findOneAndDelete(filter));
                    if(op.contains("Find"))assertEquals(data().get(1),out);
                }
                case "executeReplace","executeFindOneAndReplace" -> {
                    wire(op.contains("Find")?"findAndModify":"update");
                    var old=control.findOneAndReplace(filter,replacement);
                    if(op.contains("Find"))assertEquals(old,out);
                }
                case "executeCount","estimatedDocumentCount" -> {
                    assertTrue(success.contains("count")||success.contains("aggregate"));
                    assertEquals(control.countDocuments(op.equals("executeCount")?filter:new Document()),out);
                }
                case "executeQuery","executeAggregate","executeDistinct" -> {
                    var actual=((MongoIterable<?>)out).into(new ArrayList<>());
                    boolean distinct=op.equals("executeDistinct");
                    var cmd=wire(distinct?"distinct":op.equals("executeQuery")?"find":"aggregate");
                    if(op.equals("executeAggregate"))assertEquals(List.of(new Document("$match",filter)),cmd.get("pipeline"));
                    assertEquals(distinct?List.of("blue"):control.find(filter).into(new ArrayList<>()),actual);
                }
                default -> fail(op);
            }
            compare();
        } finally {
            if(ddl && raw.listIndexes().into(new ArrayList<>()).stream().anyMatch(i->"score_1".equals(i.get("name"))))raw.dropIndex("score_1");
        }
    }

    @TestFactory List<DynamicTest> manualTransactions(){
        var tests=new ArrayList<DynamicTest>();
        for(var m:methods(MongoTransactionalOperate.class,"commitAndCloseTransaction rollbackAndCloseTransaction commitTransaction rollbackTransaction")){
            tests.add(test(key(m),m,()->{
                var hello=db.runCommand(new Document("hello",1));
                Assumptions.assumeTrue(hello.containsKey("setName")||"isdbgrid".equals(hello.get("msg")),"NOT_RUN transaction topology");
                prepare(data());
                var type=MongoTransactionalOperate.class;
                MongoPlusRegistry.register(MongoPlusClient.class,base.getMongoPlusClient());
                boolean close=m.getName().contains("Close"),commit=m.getName().startsWith("commit");
                ClientSession s;
                if(close){
                    s=MongoTransactionalOperate.startTransaction(DataSourceNameCache.getDataSource());
                    cover(api(type,"startTransaction",String.class));
                } else {
                    s=MongoTransactionalOperate.createTransaction();
                    MongoTransactionalOperate.startTransaction(s);
                    cover(api(type,"createTransaction"));cover(api(type,"startTransaction",ClientSession.class));
                }
                var status=new MongoTransactionStatus(s);
                try {
                    MongoTransactionContext.setTransactionStatus(status);
                    assertSame(s,MongoTransactionContext.getClientSessionContext());
                    var e=executors.getSessionExecute();
                    e.executeSaveOne(new Document("_id","session"),null,raw);
                    assertEquals(true,wire("insert").get("startTransaction"));
                    assertEquals(5,executors.getOriginalExecute().executeCount(null,null,raw));
                    assertEquals(5,executors.getExecute().executeCount(null,null,raw));
                    assertEquals(4,raw.countDocuments());
                    invoke(m,null,List.of(s));
                    if(!close)MongoTransactionalOperate.closeTransaction(s);
                    assertTrue(success.contains(commit?"commitTransaction":"abortTransaction"));
                    if(commit)control.insertOne(new Document("_id","session"));
                    compare();
                    if(!close)cover(api(type,"closeTransaction",ClientSession.class));
                    for(var op:List.of("getOriginalExecute","getSessionExecute","getExecute"))cover(api(ExecutorFactory.class,op));
                    cover(api(MongoTransactionContext.class,"setTransactionStatus",MongoTransactionStatus.class));
                    cover(api(MongoTransactionContext.class,"getClientSessionContext"));
                }finally{
                    MongoTransactionContext.clear();
                    s.close();
                }
                assertNull(MongoTransactionContext.getClientSessionContext());
                cover(api(MongoTransactionContext.class,"clear"));
            }));
        }
        return tests;
    }
}
