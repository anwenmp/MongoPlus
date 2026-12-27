package com.mongoplus.regression;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.UpdateManyModel;
import com.mongoplus.config.Configuration;
import com.mongoplus.enums.ExecuteMethodEnum;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.DynamicCollectionNameInterceptor;
import com.mongoplus.interceptor.business.OptimisticLockerInterceptor;
import com.mongoplus.model.MutablePair;
import com.mongoplus.model.Retry;
import com.mongoplus.model.UpdateRetryResult;
import com.mongoplus.registry.MongoEntityMappingRegistry;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.*;
import static org.junit.jupiter.api.Assertions.*;

/** Retry the same write against a stale version, and replay its expected filters on a separate collection. */
class ContainerExtraRetryLiveIT extends Live {
    private static final Class<OptimisticLockerInterceptor> LOCK=OptimisticLockerInterceptor.class;
    private static final Class<Retry.RetryBuilder> POLICY=Retry.RetryBuilder.class;

    enum Mode { SINGLE, MANY, BULK }

    @TestFactory List<DynamicTest> writes() {
        return List.of(
                test("retryLastUpdate",api(POLICY,"onSuccess",Consumer.class),()->attempt("last",Mode.SINGLE,false,true,2,1)),
                test("retryLastMany",api(UpdateRetryResult.class,"getUpdateResult"),()->attempt("many",Mode.MANY,false,true,2,1)),
                test("retryLastBulk",api(UpdateRetryResult.class,"getBulkWriteResult"),()->attempt("batch",Mode.BULK,false,true,2,1)),
                test("retryAsync",api(POLICY,"asyncRetry",Boolean.class),()->attempt("worker",Mode.SINGLE,true,false,4,3)),
                test("retryVersionStep",api(POLICY,"autoVersionNum",Integer.class),()->attempt("steps",Mode.BULK,false,false,4,3)),
                test("retryExhausted",api(POLICY,"fallback",BiFunction.class),()->attempt("exhausted",Mode.SINGLE,false,true,6,2)),
                test("retryExhaustedBulk",api(POLICY,"maxRetryNum",Integer.class),()->attempt("bulk",Mode.BULK,true,true,6,2)),
                test("rejectMissingAndStale",api(LOCK,"intercept",Invocation.class),this::reject),
                test("orderedRoute",api(DynamicCollectionNameInterceptor.class,"order"),this::route));
    }

    private MongoCollection<Document> versioned(String suffix) throws Exception {
        var target=create(name+"_"+suffix);
        String key=target.getNamespace().getFullName();
        var registry=MongoEntityMappingRegistry.getInstance();
        registry.setMappingRelation(key,FeatureLiveIT.Item.class);
        assertEquals(FeatureLiveIT.Item.class,registry.getMappingResource(key));
        return target;
    }

    private void restore(OptimisticLockerInterceptor interceptor,MongoCollection<Document> target) {
        AdvancedInterceptorChain.getInterceptors().remove(interceptor);
        MongoEntityMappingRegistry.getInstance().removeMappingRelation(target.getNamespace().getFullName());
    }

    private static Document match(int revision) {
        return new Document("_id","stale").append("revision",revision);
    }

    private static Document update() {
        return new Document("$set",new Document("value","after")).append("$inc",new Document("revision",3));
    }

    private void attempt(String suffix,Mode mode,boolean async,boolean process,int current,int max) throws Exception {
        boolean bulk=mode==Mode.BULK;
        boolean multi=mode!=Mode.SINGLE;
        var target=versioned(suffix);
        var lock=new OptimisticLockerInterceptor();
        try {
            var reference=create(name+"_"+suffix+"_reference");
            var initial=match(current).append("value","before");
            target.insertOne(new Document(initial));
            reference.insertOne(new Document(initial));
            var caller=Thread.currentThread();
            var order=new ArrayList<String>();
            var observations=new ArrayList<UpdateRetryResult>();
            var thread=new ArrayList<Thread>();
            var start=new AtomicLong();
            var finish=new AtomicLong();
            var policy=Retry.builder()
                    .maxRetryNum(max).retryInterval(3L).autoVersionNum(2).asyncRetry(async).processIntercept(process)
                    .hitRetry(r->{order.add("hit"); observations.add(r);})
                    .onFailure(r->{
                        thread.add(Thread.currentThread());
                        order.add("failed"); observations.add(r); start.set(System.nanoTime());
                    })
                    .onSuccess(r->{finish.set(System.nanoTime()); order.add("success"); observations.add(r);})
                    .fallback((r,invocation)->{
                        finish.set(System.nanoTime());
                        assertEquals(target.getNamespace(),invocation.getCollection().getNamespace());
                        order.add("fallback"); observations.add(r);
                        return r.getResult();
                    }).build();
            lock.setAutoInc(3);
            lock.enableRetry(policy);
            AdvancedInterceptorChain.addInterceptor(lock);
            var execute=Configuration.getExecutorFactory().getExecute();
            Bson filter=new Document("_id","stale");
            Bson changes=new Document("$set",new Document("revision",0).append("value","after"));
            Object result=switch(mode) {
                case BULK -> execute.executeBulkWrite(List.of(new UpdateManyModel<>(filter,changes)),null,target);
                case MANY -> execute.executeUpdate(List.of(MutablePair.of(filter,changes)),null,target);
                case SINGLE -> execute.executeUpdateOne(MutablePair.of(filter,changes),null,target);
            };

            int retries=Math.min(current/2,max);
            boolean updated=2*retries==current;
            var sent=commands.stream().filter(c->c.containsKey("update")).toList();
            wire("update");
            assertEquals(retries+1,sent.size());
            for(int i=0;i<sent.size();i++) {
                var c=sent.get(i);
                assertEquals(target.getNamespace().getCollectionName(),c.getString("update"));
                var writes=c.getList("updates",Document.class);
                assertEquals(1,writes.size());
                assertEquals(match(2*i),writes.get(0).get("q"));
                assertEquals(update(),writes.get(0).get("u"));
                assertEquals(multi,writes.get(0).getBoolean("multi",false));
                long count=multi ? reference.updateMany(match(2*i),update()).getModifiedCount()
                        : reference.updateOne(match(2*i),update()).getModifiedCount();
                assertEquals(updated && i==retries?1L:0L,count);
                var reply=results.get(commands.indexOf(c));
                assertEquals(count,reply.get("nModified",Number.class).longValue());
            }
            var expected=updated?match(current+3).append("value","after"):initial;
            assertEquals(List.of(expected),target.find().into(new ArrayList<>()));
            assertEquals(reference.find().into(new ArrayList<>()),target.find().into(new ArrayList<>()));
            List<String> events=new ArrayList<>(List.of("hit"));
            events.addAll(Collections.nCopies(retries,"failed"));
            events.add(updated?"success":"fallback");
            assertEquals(events,order);
            assertTrue(thread.stream().allMatch(t->(t!=caller)==async));
            assertTrue(finish.get()-start.get()>=3_000_000L);
            for(int i=0;i<observations.size();i++) {
                var observed=observations.get(i);
                assertSame(policy,observed.getRetry());
                assertEquals(process,observed.getRetry().getProcessIntercept());
                assertEquals(i,observed.getCurrentRetryNum());
                assertEquals(bulk,observed.isBulkWriteResult());
                assertEquals(!bulk,observed.isUpdateResult());
                assertSame(observed.getResult(),bulk?observed.getBulkWriteResult():observed.getUpdateResult());
                assertEquals(updated && i==retries+1?1:0,observed.getModifiedCount());
                var args=observed.getArgs();
                assertEquals(target.getNamespace(),((MongoCollection<?>)args[args.length-1]).getNamespace());
            }
            assertSame(result,observations.get(observations.size()-1).getResult());
            cover(api(LOCK,"intercept",Invocation.class));
            cover(api(LOCK,"executor",Invocation.class,boolean.class));
            cover(api(LOCK,"enableRetry",Retry.class));
            cover(api(Retry.class,"builder"));
            cover(api(POLICY,"build"));
            cover(api(POLICY,"maxRetryNum",Integer.class));
            cover(api(POLICY,"autoVersionNum",Integer.class));
            cover(api(POLICY,"retryInterval",Long.class));
            cover(api(POLICY,"asyncRetry",Boolean.class));
            cover(api(POLICY,"processIntercept",Boolean.class));
            cover(api(POLICY,"hitRetry",Consumer.class));
            cover(api(POLICY,"onFailure",Consumer.class));
            if(updated) cover(api(POLICY,"onSuccess",Consumer.class));
            else cover(api(POLICY,"fallback",BiFunction.class));
            cover(api(UpdateRetryResult.class,"isBulkWriteResult"));
            cover(api(UpdateRetryResult.class,"isUpdateResult"));
            cover(api(UpdateRetryResult.class,bulk?"getBulkWriteResult":"getUpdateResult"));
            cover(api(UpdateRetryResult.class,"getModifiedCount"));
        } finally {restore(lock,target);}
    }

    private void reject() throws Exception {
        var target=versioned("reject");
        var lock=new OptimisticLockerInterceptor();
        try {
            var stale=new IllegalStateException("stale");
            var missing=new IllegalArgumentException("version required");
            lock.setVersionIsNullException(missing);
            lock.setUpdateFailException(stale);
            AdvancedInterceptorChain.addInterceptor(lock);
            var execute=Configuration.getExecutorFactory().getExecute();
            execute.executeSaveOne(new Document("_id","stale"),null,target);
            assertEquals(match(0),wire("insert").getList("documents",Document.class).get(0));
            var filter=new Document("_id","stale");
            assertSame(missing,assertThrows(IllegalArgumentException.class,
                    ()->execute.executeReplace(filter,new Document("value",2),null,target)));
            assertSame(stale,assertThrows(IllegalStateException.class,
                    ()->execute.executeReplace(filter,new Document("revision",7),null,target)));
            assertEquals(1,Collections.frequency(success,"update"));
            assertEquals(match(7),wire("update").getList("updates",Document.class).get(0).get("q"));
            assertEquals(List.of(match(0)),target.find().into(new ArrayList<>()));
        } finally {restore(lock,target);}
    }

    private void route() throws Exception {
        var target=create(name+"_destination");
        String destination=target.getNamespace().getCollectionName();
        var sequence=new ArrayList<String>();
        var route=new DynamicCollectionNameInterceptor((op,args,namespace)->{
            assertEquals(raw.getNamespace(),namespace);
            sequence.add("route");
            return destination;
        },base.getMongoPlusClient());
        var before=new Interceptor() {
            public int order(){return 1;}
            public void beforeExecute(ExecuteMethodEnum op,Object[] source,MongoCollection<Document> collection){
                sequence.add("before");
                assertEquals(raw.getNamespace(),collection.getNamespace());
            }
        };
        try {
            InterceptorChain.addInterceptor(route);
            InterceptorChain.addInterceptor(before);
            assertEquals(2,route.order());
            assertTrue(mapper.save(CrudLiveIT.row("routed",76)));
            assertEquals(List.of("before","route"),sequence);
            assertEquals(destination,wire("insert").getString("insert"));
            assertEquals(data(),raw.find().into(new ArrayList<>()));
            assertEquals(List.of(ReadLiveIT.document(CrudLiveIT.row("routed",76))),target.find().into(new ArrayList<>()));
            cover(api(DynamicCollectionNameInterceptor.class,"beforeExecute",ExecuteMethodEnum.class,Object[].class,MongoCollection.class));
        } finally {
            InterceptorChain.getInterceptors().remove(route);
            InterceptorChain.getInterceptors().remove(before);
        }
    }
}
