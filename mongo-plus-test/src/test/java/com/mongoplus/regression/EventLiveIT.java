package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.aware.MongoAwareUtils;
import com.mongoplus.aware.impl.NamespaceAware;
import com.mongoplus.cache.global.*;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.config.Configuration;
import com.mongoplus.context.MongoTransactionStatus;
import com.mongoplus.listener.*;
import com.mongoplus.listener.business.BlockAttackInnerListener;
import com.mongoplus.logic.LogicNamespaceAware;
import com.mongoplus.manager.MongoTransactionalManager;
import com.mongoplus.model.command.*;
import com.mongoplus.toolkit.*;
import com.mongoplus.domain.MongoPlusException;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class EventLiveIT extends Mutation {
    @TestFactory List<DynamicTest> events(){
        return List.of(
                test("callbacks",api(ListenerCache.class,"sorted"),this::callbacks),
                test("namespaces",api(MongoAwareUtils.class,"listHandlers",Class.class),this::namespace),
                test("rollbackOnly",api(MongoTransactionStatus.class,"setRollbackOnly"),this::rollbackOnly),
                test("filter",api(ParseCommand.class,"getBsonCommand"),this::filter),
                test("blockUpdate",api(BlockAttackInnerListener.class,"commandStarted",CommandStarted.class),()->block(false)),
                test("blockDelete",api(BlockAttackInnerListener.class,"commandStarted",CommandStarted.class),()->block(true))
        );
    }

    void callbacks() {
        prepare(data());
        var sequence=new ArrayList<String>();
        var shell=new ArrayList<String>();
        class Observer implements Listener {
            final int priority;
            Observer(int n){priority=n;}
            public int getOrder(){return priority;}
            public void commandStarted(CommandStarted event){
                sequence.add(priority+"-start");
                if("find".equals(event.getCommandName()))shell.add(MongoCommandBuildUtils.buildCommand(event.getCommandStartedEvent()));
            }
            public void commandSucceeded(CommandSucceeded event){sequence.add(priority+"-success");}
            public void commandFailed(CommandFailed event){sequence.add(priority+"-failure");}
        }
        var first=new Observer(-11);var last=new Observer(11);
        var before=List.copyOf(ListenerCache.listeners);
        try{
            ListenerCache.listeners.add(last); ListenerCache.listeners.add(first);ListenerCache.sorted();
            assertEquals(1,mapper.getById("r1").score);
            assertEquals(List.of("-11-start","11-start","-11-success","11-success"),sequence);
            assertTrue(shell.get(0).contains(name)&&shell.get(0).contains("r1"));
            sequence.clear();
            var bad=new com.mongoplus.aggregate.AggregateWrapper().custom(new Document("$invalidStageForTest",new Document()));
            var error=assertThrows(com.mongodb.MongoCommandException.class,()->mapper.list(bad,Document.class));
            assertEquals(List.of("-11-start","11-start","-11-failure","11-failure"),sequence);
            assertEquals(40324,error.getCode());
            assertEquals(data(),raw.find().into(new ArrayList<>()));
            for(var type:List.of(BaseListener.class,MongoPlusListener.class,Listener.class))
                for(var m:methods(type,"commandStarted commandSucceeded commandFailed"))cover(m);
            cover(api(Listener.class,"getOrder"));
            cover(api(MongoCommandBuildUtils.class,"buildCommand",com.mongodb.event.CommandStartedEvent.class));
            for(var pair:List.of(List.of("addRandomLog","getRandomLog"),List.of("addRandomThreadLog","getRandomThreadLog"))){
                var add=api(IkunRandomUtil.class,pair.get(0),String.class);
                var get=api(IkunRandomUtil.class,pair.get(1));
                String token=shell.get(0);
                add.invoke(null,token);
                boolean seen=false;
                for(int n=0;n<2000&&!seen;n++)seen=token.equals(get.invoke(null));
                assertTrue(seen);
                cover(add);cover(get);
            }
        }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
        finally{ListenerCache.listeners.clear();ListenerCache.listeners.addAll(before);}
    }
    void namespace(){
        prepare(data());
        var handler=new LogicNamespaceAware();
        AwareHandlerCache.putAware(handler);
        var handlers=MongoAwareUtils.listHandlers(NamespaceAware.class);
        assertTrue(handlers.contains(handler));
        var ns=NamespaceAware.NamespaceBuild.builder().collectionName(name).dataBase(db.getName()).entityClass(Row.class).build();
        handlers.forEach(h->h.nameSpaceAware(ns));
        assertEquals(Row.class,com.mongoplus.registry.MongoEntityMappingRegistry.getInstance().getMappingResource(raw.getNamespace().getFullName()));
        assertEquals(raw.find().into(new ArrayList<>()),mapper.list(Document.class));
    }
    void filter(){
        prepare(data());
        var parsed=new ParseCommand();
        parsed.setCommand(new Document("score",2));
        var result=mapper.list(new QueryWrapper<Row>().custom(parsed.getBsonCommand()),Document.class);
        assertEquals(List.of(data().get(1)),result);
        var stages=List.of(new Document("$match",parsed.getBsonCommand()));
        parsed.setCommand(stages);
        var actual=mapper.list(new com.mongoplus.aggregate.AggregateWrapper().custom(parsed.getBsonListCommand().get(0)),Document.class);
        assertEquals(stages,wire("aggregate").get("pipeline"));
        assertEquals(raw.aggregate(stages).into(new ArrayList<>()),actual);
        cover(api(ParseCommand.class,"getBsonListCommand"));
    }
    void rollbackOnly(){
        var hello=db.runCommand(new Document("hello",1));
        Assumptions.assumeTrue(hello.containsKey("setName")||"isdbgrid".equals(hello.get("msg")),"NOT_RUN transaction topology");
        prepare(data());
        var status=MongoTransactionalManager.getTransactionStatus(MongoTransactionalManager.getTransaction(),null);
        MongoTransactionalManager.startTransaction(status);
        try{
            assertFalse(status.readyCommit());
            status.incrementReference();status.decrementReference();
            assertFalse(status.readyCommit());
            assertTrue(mapper.save(CrudLiveIT.row("lost",7)));
            assertEquals(7,mapper.getById("lost").score);
            status.setRollbackOnly();
            assertTrue(status.isRollbackOnly());
            assertThrows(MongoPlusException.class,()->MongoTransactionalManager.commitTransaction(status));
            assertTrue(success.contains("abortTransaction"));
            status.clearReference();
            assertTrue(status.readyCommit());
        }finally{MongoTransactionalManager.closeSession(status);}
        compare();
        for(var m:methods(MongoTransactionStatus.class,"incrementReference decrementReference clearReference readyCommit isRollbackOnly"))cover(m);
    }

    void block(boolean remove){
        prepare(data());
        var before=List.copyOf(ListenerCache.listeners);
        try{
            Configuration.builder().blockAttackInner();
            assertTrue(owned.contains(name));
            var q=new UpdateWrapper<Row>().eq("_id","r1").set("score",11);
            assertTrue(mapper.update(q));
            control.updateOne(new Document("_id","r1"),Document.parse("{$set:{score:11}}"));
            int prior=commands.size();
            assertEquals(prior,results.size());
            int successes=success.size();
            if(remove){
                assertThrows(com.mongoplus.domain.MongoPlusInterceptorException.class,()->base.getExecute().executeRemove(new BasicDBObject(),null,raw));
            }else{
                assertThrows(com.mongoplus.domain.MongoPlusInterceptorException.class,()->base.getExecute().executeUpdate(List.of(
                    new com.mongoplus.model.MutablePair<>(new BasicDBObject(),Document.parse("{$set:{score:99}}"))),null,raw));
            }
            assertEquals(successes,success.size(),"Rejected write must not succeed");
            assertEquals(prior+1,commands.size());
            String op=remove?"delete":"update";
            Document attempt=commands.get(prior);
            assertEquals(name,attempt.getString(op));
            assertEquals(new Document(),attempt.getList(op+"s",Document.class).get(0).get("q"));
            var evidence=new Document("operation",attempt)
                    .append("exception",com.mongoplus.domain.MongoPlusInterceptorException.class.getSimpleName());
            // Driver versions differ on emitting CommandFailed when a started listener aborts.
            if (results.size()==prior+1) {
                assertTrue(results.get(prior).containsKey("error"));
                evidence.append("failureEvent",results.remove(prior));
            }
            assertEquals(prior,results.size());
            blocked.add(evidence);
            commands.remove(prior);
            compare();
        }finally{ListenerCache.listeners.clear();ListenerCache.listeners.addAll(before);}
    }
}
