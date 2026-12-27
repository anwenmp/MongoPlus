package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongoplus.interceptor.Interceptor;
import com.mongoplus.model.MutablePair;
import com.mongoplus.strategy.executor.MethodExecutorStrategy;
import com.mongoplus.strategy.executor.impl.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraStrategyLiveIT extends Mutation {
    @TestFactory List<DynamicTest> strategies() {
        var tests=new ArrayList<DynamicTest>();
        for (MethodExecutorStrategy strategy:List.of(new QueryExecutorStrategy(),new AggregateExecutorStrategy(),
                new DistinctExecutorStrategy(),new CountExecutorStrategy(),new EstimatedDocumentCountStrategy(),
                new UpdateExecutorStrategy(),new UpdateOneExecutorStrategy(),new SaveExecutorStrategy(),
                new SaveOneExecutorStrategy(),new BulkWriteExecutorStrategy(),new RemoveExecutorStrategy(),
                new RemoveOneExecutorStrategy(),new FindOneAndRemoveExecutorStrategy(),new ReplaceExecutorStrategy(),
                new FindOneAndReplaceExecutorStrategy())) {
            var type=strategy.getClass();
            tests.add(test(type.getSimpleName(),api(type,"method"),()->run(strategy)));
        }
        return tests;
    }

    @SuppressWarnings("unchecked")
    void run(MethodExecutorStrategy strategy) {
        prepare(data());
        var execute=base.getExecute();
        var filter=new BasicDBObject("_id","r2");
        var updated=new Document("_id","r2").append("score",22);
        var inserted=new Document("_id","r5").append("score",5);
        var update=new Document("$inc",new Document("score",9));
        var pair=new MutablePair<Bson,Bson>(filter,update);
        var op=strategy.method();
        String kind=strategy.getClass().getSimpleName();
        var trace=new ArrayList<String>();
        Interceptor chain=new Interceptor(){
            public void executeEstimatedDocumentCount(MongoCollection<Document> c){trace.add(c.getNamespace().getCollectionName());}
            public Bson executeRemoveOne(Bson q,MongoCollection<Document> c){trace.add("one");return q;}
            public Bson executeRemove(Bson q,MongoCollection<Document> c){trace.add("multi");return q;}
        };
        Object[] args=switch (op) {
            case QUERY -> new Object[]{filter,null,null,raw};
            case AGGREGATE -> new Object[]{List.of(new Document("$match",new Document("_id","r2"))),raw};
            case COUNT -> new Object[]{filter,new CountOptions(),raw};
            case ESTIMATED_DOCUMENT_COUNT -> new Object[]{raw};
            case DISTINCT -> new Object[]{"tag",filter,raw};
            case BULK_WRITE -> new Object[]{List.of(new InsertOneModel<Document>(inserted)),raw};
            case SAVE -> new Object[]{strategy instanceof SaveOneExecutorStrategy?inserted:List.of(inserted),raw};
            case REMOVE,FIND_ONE_AND_REMOVE -> new Object[]{filter,raw};
            case REPLACE,FIND_ONE_AND_REPLACE -> new Object[]{filter,updated,raw};
            case UPDATE -> new Object[]{strategy instanceof UpdateOneExecutorStrategy?pair:List.of(pair),raw};
            default -> throw new AssertionError(op);
        };
        strategy.invoke(chain,args);
        Class<?> c=MongoCollection.class;
        var method=switch (op) {
            case QUERY -> api(Interceptor.class,"executeQuery",Bson.class,BasicDBObject.class,BasicDBObject.class,c);
            case AGGREGATE -> api(Interceptor.class,"executeAggregates",List.class,c);
            case COUNT -> api(Interceptor.class,"executeCount",BasicDBObject.class,CountOptions.class,c);
            case ESTIMATED_DOCUMENT_COUNT -> api(Interceptor.class,"executeEstimatedDocumentCount",c);
            case DISTINCT -> api(Interceptor.class,"executeDistinct",String.class,Bson.class,c);
            case BULK_WRITE -> api(Interceptor.class,"executeBulkWrite",List.class,c);
            case SAVE -> api(Interceptor.class,"executeSave",strategy instanceof SaveOneExecutorStrategy?Document.class:List.class,c);
            case REMOVE,FIND_ONE_AND_REMOVE -> api(Interceptor.class,strategy instanceof RemoveOneExecutorStrategy?"executeRemoveOne":"executeRemove",Bson.class,c);
            case REPLACE,FIND_ONE_AND_REPLACE -> api(Interceptor.class,
                    strategy instanceof FindOneAndReplaceExecutorStrategy?"executeFindOneAndReplace":"executeReplace",Bson.class,Document.class,c);
            case UPDATE -> api(Interceptor.class,"executeUpdate",strategy instanceof UpdateOneExecutorStrategy?MutablePair.class:List.class,c);
            default -> throw new AssertionError(op);
        };
        switch (op) {
            case QUERY -> {
                var result=execute.executeQuery((Bson)args[0],(BasicDBObject)args[1],(BasicDBObject)args[2],Document.class,raw);
                var actual=result.into(new ArrayList<>());
                assertEquals(control.find(filter).into(new ArrayList<>()),actual);
                wire("find");
            }
            case AGGREGATE -> {
                var result=execute.executeAggregate((List<Bson>)args[0],Document.class,raw);
                var actual=result.into(new ArrayList<>());
                assertEquals(control.find(filter).into(new ArrayList<>()),actual);
                assertEquals(List.of(new Document("$match",new Document("_id","r2"))),wire("aggregate").get("pipeline"));
            }
            case DISTINCT -> {
                var result=execute.executeDistinct((String)args[0],(Bson)args[1],String.class,raw);
                var actual=result.into(new ArrayList<>());
                assertEquals(control.distinct("tag",filter,String.class).into(new ArrayList<>()),actual);
                wire("distinct");
            }
            case COUNT -> assertEquals(control.countDocuments(filter),execute.executeCount((BasicDBObject)args[0],(CountOptions)args[1],raw));
            case ESTIMATED_DOCUMENT_COUNT -> {
                assertEquals(List.of(name),trace);
                assertEquals(control.countDocuments(),execute.estimatedDocumentCount(raw));
            }
            case BULK_WRITE -> {
                execute.executeBulkWrite((List<WriteModel<Document>>)args[0],new BulkWriteOptions(),raw);
                control.insertOne(inserted);
                wire("insert");
            }
            case SAVE -> {
                if (strategy instanceof SaveOneExecutorStrategy) execute.executeSaveOne((Document)args[0],new InsertOneOptions(),raw);
                else execute.executeSave((List<Document>)args[0],new InsertManyOptions(),raw);
                control.insertOne(inserted);
                wire("insert");
            }
            case REMOVE,FIND_ONE_AND_REMOVE -> {
                if (strategy instanceof RemoveOneExecutorStrategy) {
                    assertEquals(List.of("one"),trace);
                    execute.executeRemoveOne((Bson)args[0],new DeleteOptions(),raw);
                } else if (strategy instanceof FindOneAndRemoveExecutorStrategy)
                    assertEquals(data().get(1),execute.executeFindOneAndRemove((Bson)args[0],new FindOneAndDeleteOptions(),raw));
                else execute.executeRemove((Bson)args[0],new DeleteOptions(),raw);
                control.deleteOne(filter);
                wire(kind.startsWith("Find")?"findAndModify":"delete");
            }
            case REPLACE,FIND_ONE_AND_REPLACE -> {
                if (strategy instanceof FindOneAndReplaceExecutorStrategy)
                    assertEquals(data().get(1),execute.executeFindOneAndReplace((Bson)args[0],(Document)args[1],new FindOneAndReplaceOptions(),raw));
                else execute.executeReplace((Bson)args[0],(Document)args[1],new ReplaceOptions(),raw);
                control.replaceOne(filter,updated);
                wire(kind.startsWith("Find")?"findAndModify":"update");
            }
            case UPDATE -> {
                if (strategy instanceof UpdateOneExecutorStrategy)
                    execute.executeUpdateOne((MutablePair<Bson,Bson>)args[0],new UpdateOptions(),raw);
                else execute.executeUpdate((List<MutablePair<Bson,Bson>>)args[0],new UpdateOptions(),raw);
                control.updateOne(filter,update);
                wire("update");
            }
            default -> throw new AssertionError(op);
        }
        compare();
        cover(method);
        cover(api(strategy.getClass(),"invoke",Interceptor.class,Object[].class));
        cover(api(MethodExecutorStrategy.class,"invoke",Interceptor.class,Object[].class));
        cover(api(MethodExecutorStrategy.class,"method"));
    }
}
