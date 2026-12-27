package com.mongoplus.regression;

import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndReplaceOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.UpdateManyModel;
import com.mongodb.client.result.UpdateResult;
import com.mongoplus.config.Configuration;
import com.mongoplus.interceptor.AdvancedInterceptorChain;
import com.mongoplus.interceptor.Invocation;
import com.mongoplus.interceptor.business.OptimisticLockerInterceptor;
import com.mongoplus.model.MutablePair;
import com.mongoplus.model.Retry;
import com.mongoplus.registry.MongoEntityMappingRegistry;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class LockCriticalLiveIT extends ConcurrentLive {
    private enum Kind { ONE, MANY, BULK, REPLACE, FIND_REPLACE }
    private static final String ID="account";
    private MongoCollection<Document> control;

    @Override void seed() {}

    @BeforeAll void reference() throws Exception {
        control=create(name+"_native");
    }

    @TestFactory List<DynamicTest> conflicts() {
        List<DynamicTest> cases=new ArrayList<>();
        for (Kind kind:Kind.values()) {
            cases.add(locked(kind+"_final",4,lock->retry(lock,kind,4,2,true)));
            cases.add(locked(kind+"_outside",6,lock->retry(lock,kind,6,2,false)));
        }
        cases.add(locked("zeroRetriesAccepted",0,lock->retry(lock,Kind.ONE,0,0,true)));
        cases.add(locked("zeroRetriesStale",2,lock->retry(lock,Kind.ONE,2,0,false)));
        cases.add(locked("stopAfterFirstRetry",2,lock->retry(lock,Kind.ONE,2,4,true)));
        cases.add(locked("skipUnreachableRevision",3,lock->retry(lock,Kind.ONE,3,2,false)));
        cases.add(locked("throwOnlyAfterFinalMiss",6,this::throwOnConflict));
        for(int round=0;round<3;round++) {
            int revision=round+7;
            cases.add(locked("eightContenders_"+round,revision,lock->contend(revision)));
        }
        return cases;
    }

    interface Scenario { void run(OptimisticLockerInterceptor lock) throws Exception; }

    private DynamicTest locked(String title,int revision,Scenario scenario) {
        return test(title,api(OptimisticLockerInterceptor.class,"intercept",Invocation.class),()->{
            var registry=MongoEntityMappingRegistry.getInstance();
            String key=raw.getNamespace().getFullName();
            var previous=registry.getMappingResource(key);
            var lock=new OptimisticLockerInterceptor();
            try {
                for(var c:List.of(raw,control)) {
                    assertTrue(owned.contains(c.getNamespace().getCollectionName()));
                    c.deleteMany(new Document());
                    c.insertMany(List.of(row(revision,"original"),new Document("_id","unrelated").append("revision",revision)));
                }
                registry.removeMappingRelation(key);
                registry.setMappingRelation(key,FeatureLiveIT.Item.class);
                AdvancedInterceptorChain.addInterceptor(lock);
                reset();
                scenario.run(lock);
                var order=new Document("_id",1);
                assertEquals(control.find().sort(order).into(new ArrayList<>()),raw.find().sort(order).into(new ArrayList<>()));
                cover(api(OptimisticLockerInterceptor.class,"executor",Invocation.class,boolean.class));
            } finally {
                AdvancedInterceptorChain.getInterceptors().remove(lock);
                registry.removeMappingRelation(key);
                if(previous!=null)registry.setMappingRelation(key,previous);
            }
        });
    }

    private static Document match(int revision) {
        return new Document("_id",ID).append("revision",revision);
    }

    private static Document row(int revision,String value) {
        return match(revision).append("external_name",value);
    }

    private static Document delta(String value) {
        return new Document("$set",new Document("external_name",value)).append("$inc",new Document("revision",1));
    }

    private void contend(int revision) throws Exception {
        var items=bind(FeatureLiveIT.Item.class);
        List<FeatureLiveIT.Item> snapshots=new ArrayList<>();
        for(int i=0;i<8;i++) {
            var copy=items.getById(ID);
            assertEquals(revision,copy.revision);
            assertEquals("original",copy.label);
            copy.label="writer"+i;
            snapshots.add(copy);
        }
        var won=race(snapshots.size(),i->items.updateById(snapshots.get(i)));
        assertEquals(1,Collections.frequency(won,true));
        assertEquals(7,Collections.frequency(won,false));
        var winner=snapshots.get(won.indexOf(true)).label;
        wire("update");
        Map<String,Boolean> outcomes=new HashMap<>();
        for(int i=0;i<commands.size();i++) {
            var c=commands.get(i);
            if(!name.equals(c.get("update")))continue;
            var writes=c.getList("updates",Document.class);
            assertEquals(1,writes.size());
            var write=writes.get(0);
            assertEquals(new Document("_id",new Document("$eq",ID)).append("revision",revision),write.get("q"));
            var change=write.get("u",Document.class);
            String author=change.get("$set",Document.class).getString("external_name");
            assertEquals(delta(author),change);
            var reply=results.get(i);
            assertEquals(author.equals(winner)?1:0,reply.get("nModified",Number.class).intValue());
            assertNull(outcomes.put(author,author.equals(winner)));
        }
        assertEquals(snapshots.size(),outcomes.size());
        // Replay the observed winner first. Every other writer holds the same original revision.
        assertEquals(1,control.updateOne(match(revision),delta(winner)).getModifiedCount());
        for(int i=0;i<snapshots.size();i++) {
            String author=snapshots.get(i).label;
            assertEquals(won.get(i),outcomes.get(author));
            if(!won.get(i)) assertEquals(0,control.updateOne(match(revision),delta(author)).getModifiedCount());
        }
        assertEquals(row(revision+1,winner),raw.find(new Document("_id",ID)).first());
    }

    private Object write(Kind kind) {
        var execute=Configuration.getExecutorFactory().getExecute();
        Bson filter=new Document("_id",ID);
        Bson update=new Document("$set",new Document("revision",0).append("external_name","updated"));
        return switch(kind) {
            case ONE -> execute.executeUpdateOne(MutablePair.of(filter,update),null,raw);
            case MANY -> execute.executeUpdate(List.of(MutablePair.of(filter,update)),null,raw);
            case BULK -> execute.executeBulkWrite(List.of(new UpdateManyModel<>(filter,update)),null,raw);
            case REPLACE -> execute.executeReplace(filter,row(0,"updated"),null,raw);
            case FIND_REPLACE -> execute.executeFindOneAndReplace(filter,row(0,"updated"),
                    new FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER),raw);
        };
    }

    private void retry(OptimisticLockerInterceptor lock,Kind kind,int current,int budget,boolean accepted) {
        List<String> events=new ArrayList<>();
        List<Long> ticks=new ArrayList<>();
        lock.enableRetry(Retry.builder().maxRetryNum(budget).retryInterval(5L).autoVersionNum(2)
                .onFailure(r->{events.add("miss");ticks.add(System.nanoTime());})
                .onSuccess(r->{events.add("success");ticks.add(System.nanoTime());})
                .fallback((r,invocation)->{events.add("fallback");ticks.add(System.nanoTime());return r.getResult();})
                .build());
        var actual=write(kind);
        int retries=accepted?current/2:budget;
        verifyAttempts(kind,retries,accepted);
        var expected=new ArrayList<>(Collections.nCopies(retries,"miss"));
        expected.add(accepted?"success":"fallback");
        assertEquals(expected,events);
        for(int i=1;i<ticks.size();i++) assertTrue(ticks.get(i)-ticks.get(i-1)>=5_000_000L);
        if(kind==Kind.FIND_REPLACE) assertEquals(accepted?row(current+1,"updated"):null,actual);
        else assertEquals(accepted?1:0,actual instanceof BulkWriteResult result?
                result.getModifiedCount():((UpdateResult)actual).getModifiedCount());
        assertEquals(accepted?row(current+1,"updated"):row(current,"original"),raw.find(new Document("_id",ID)).first());
        cover(api(OptimisticLockerInterceptor.class,"enableRetry",Retry.class));
    }

    private void throwOnConflict(OptimisticLockerInterceptor lock) {
        var error=new IllegalStateException("revision conflict");
        lock.setUpdateFailException(error);
        lock.enableRetry(Retry.builder().maxRetryNum(2).retryInterval(0L).autoVersionNum(2).build());
        assertSame(error,assertThrows(IllegalStateException.class,()->write(Kind.ONE)));
        verifyAttempts(Kind.ONE,2,false);
        assertEquals(row(6,"original"),raw.find(new Document("_id",ID)).first());
    }

    private void verifyAttempts(Kind kind,int retries,boolean accepted) {
        boolean atomic=kind==Kind.FIND_REPLACE;
        String op=atomic?"findAndModify":"update";
        wire(op);
        int sent=0;
        int count=commands.size();
        for(int i=0;i<count;i++) {
            var cmd=commands.get(i);
            if(!name.equals(cmd.get(op))) continue;
            var reply=results.get(i);
            int rev=2*sent;
            var filter=match(rev);
            var replacement=row(rev+1,"updated");
            boolean hit=accepted&&sent==retries;
            if(atomic) {
                assertEquals(filter,cmd.get("query"));
                assertEquals(replacement,cmd.get("update"));
                assertEquals(true,cmd.get("new"));
                var after=control.findOneAndReplace(filter,replacement,
                        new FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER));
                assertEquals(hit?replacement:null,after);
                assertEquals(after,reply.get("value"));
            } else {
                var writes=cmd.getList("updates",Document.class);
                assertEquals(1,writes.size());
                var update=writes.get(0);
                assertEquals(filter,update.get("q"));
                assertEquals(kind==Kind.REPLACE?replacement:delta("updated"),update.get("u"));
                long n=switch(kind) {
                    case REPLACE -> control.replaceOne(filter,replacement).getModifiedCount();
                    case MANY,BULK -> control.updateMany(filter,delta("updated")).getModifiedCount();
                    default -> control.updateOne(filter,delta("updated")).getModifiedCount();
                };
                assertEquals(hit?1L:0L,n);
                assertEquals(n,reply.get("nModified",Number.class).longValue());
            }
            sent++;
        }
        assertEquals(retries+1,sent);
    }
}
