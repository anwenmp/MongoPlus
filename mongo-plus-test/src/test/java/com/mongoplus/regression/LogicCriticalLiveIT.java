package com.mongoplus.regression;

import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongodb.client.result.DeleteResult;
import com.mongoplus.config.Configuration;
import com.mongoplus.execute.Execute;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.LogicRemoveInterceptor;
import com.mongoplus.logic.LogicRemove;
import com.mongoplus.manager.LogicManager;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.model.LogicProperty;
import com.mongoplus.regression.MappingExtraProxyLiveIT.Logical;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LogicCriticalLiveIT extends Mutation {
    enum Case { MULTIPLE, NO_MATCH, REPEATED, PRIOR_DELETE, COLLATION, HINT, HINT_STRING,
                COMMENT_ONLY, LET_ONLY, COMBINED, INVALID_HINT }

    @TestFactory List<DynamicTest> removal() {
        var tests=new ArrayList<DynamicTest>();
        for (boolean single : List.of(true,false)) {
            var method=api(Execute.class,single?"executeRemoveOne":"executeRemove",
                    Bson.class,DeleteOptions.class,MongoCollection.class);
            for (Case scenario : Case.values()) {
                tests.add(test((single?"one-":"many-")+scenario,method,()->check(single,scenario)));
            }
        }
        return tests;
    }

    void check(boolean single,Case scenario) throws Exception {
        var before=List.copyOf(InterceptorChain.getInterceptors());
        var advanced=List.copyOf(AdvancedInterceptorChain.getInterceptors());
        var oldProperty=LogicManager.logicProperty;
        var oldOpen=LogicManager.open;
        var prior=LogicManager.logicDeleteResultHashMap.get(Logical.class);
        var original=raw;
        var source=name;
        try {
            name+="_"+(single?"one_":"many_")+scenario.name().toLowerCase(Locale.ROOT);
            raw=create(name);
            var policy=new LogicProperty();
            policy.setAutoFill(true);
            policy.setOpen(true);
            Configuration.builder().logic(policy).setLogicFiled(Logical.class);
            var entries=bind(Logical.class);
            prepare(List.of(row("a","red",1),row("b","blue",0),row("c","blue",0),
                    row("d","blue",1),row("e","green",0)));
            compare();
            exercise(entries,single,scenario);
            cover(api(LogicRemoveInterceptor.class,"intercept",Invocation.class));
            cover(api(LogicRemove.class,"logic",Invocation.class,MongoCollection.class));
        } finally {
            raw=original;
            name=source;
            LogicManager.open=oldOpen;
            LogicManager.logicProperty=oldProperty;
            if (prior==null) LogicManager.logicDeleteResultHashMap.remove(Logical.class);
            else LogicManager.logicDeleteResultHashMap.put(Logical.class,prior);
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(before);
            AdvancedInterceptorChain.getInterceptors().clear();
            AdvancedInterceptorChain.addInterceptors(advanced);
        }
    }

    static Document row(String id,String color,int deleted) {
        return new Document("_id",id).append("category",color).append("deleted",deleted);
    }

    void exercise(MongoMapper<Logical> entries,boolean single,Case scenario) {
        boolean let=scenario==Case.LET_ONLY || scenario==Case.COMBINED;
        boolean comment=scenario==Case.COMMENT_ONLY || scenario==Case.COMBINED;
        boolean collation=scenario==Case.COLLATION || scenario==Case.COMBINED;
        if (let || comment) {
            int wireVersion=db.runCommand(new Document("hello",1)).getInteger("maxWireVersion");
            Assumptions.assumeTrue(wireVersion>=(let?13:9),"NOT_RUN server lacks update "+scenario);
        }
        String category=collation?"BLUE":"blue";
        var query=switch (scenario) {
            case NO_MATCH -> new Document("category","missing");
            case REPEATED -> new Document("_id","b");
            case PRIOR_DELETE -> new Document("_id","d");
            case LET_ONLY,COMBINED -> Document.parse("{$expr:{$eq:['$category','$$target']}}");
            default -> new Document("category",category);
        };
        var predicate=new Document(query).append("deleted",0);
        var update=new Document("$set",new Document("deleted",1));
        var delete=new DeleteOptions();
        var nativeOptions=new UpdateOptions();
        if (collation) {
            var col=Collation.builder().locale("en").collationStrength(CollationStrength.SECONDARY).build();
            delete.collation(col);
            nativeOptions.collation(col);
        }
        if (scenario==Case.HINT || scenario==Case.COMBINED) {
            delete.hint(new Document("_id",1));
            nativeOptions.hint(new Document("_id",1));
        }
        if (scenario==Case.HINT_STRING || scenario==Case.INVALID_HINT) {
            String hint=scenario==Case.INVALID_HINT?"missing_index":"_id_";
            delete.hintString(hint);
            nativeOptions.hintString(hint);
        }
        if (comment) {
            delete.comment("critical-"+scenario);
            nativeOptions.comment("critical-"+scenario);
        }
        if (let) {
            delete.let(new Document("target",category));
            nativeOptions.let(new Document("target",category));
        }
        var collection=entries.getCollection();
        int attempts=scenario==Case.REPEATED?2:1;
        for (int i=0;i<attempts;i++) {
            var options=scenario==Case.MULTIPLE?null:delete;
            int start=commands.size();
            if (scenario==Case.INVALID_HINT) {
                var actual=assertThrows(MongoException.class,()->remove(single,collection,query,options));
                var expected=assertThrows(MongoException.class,()->nativeUpdate(single,predicate,update,nativeOptions));
                assertEquals(expected.getCode(),actual.getCode());
            } else {
                var result=remove(single,collection,query,options);
                assertTrue(result.wasAcknowledged());
                long n=nativeUpdate(single,predicate,update,nativeOptions);
                assertEquals(switch (scenario) {
                    case NO_MATCH,PRIOR_DELETE -> 0L;
                    case REPEATED -> i==0?1L:0L;
                    default -> single?1L:2L;
                },n);
                assertEquals(n,result.getDeletedCount());
            }
            compare();
            assertEquals(5,raw.countDocuments());
            assertEquals(1,raw.countDocuments(row("e","green",0)));
            assertEquals(1,raw.countDocuments(row("d","blue",1)));
            assertEquals(raw.countDocuments(new Document("deleted",0)),entries.count());
            assertEquals(5L,LogicManager.withoutLogic(()->entries.count()).longValue());
            assertFalse(LogicManager.isIgnoreLogic());
            var writes=commands.subList(start,commands.size()).stream().filter(c->c.containsKey("update")).toList();
            assertEquals(2,writes.size());
            var sent=writes.get(0);
            var oracle=writes.get(1);
            assertEquals(name,sent.get("update"));
            assertEquals(control.getNamespace().getCollectionName(),oracle.get("update"));
            assertEquals(oracle.get("updates"),sent.get("updates"));
            var item=sent.getList("updates",Document.class).get(0);
            assertEquals(predicate,item.get("q"));
            assertEquals(update,item.get("u"));
            assertEquals(!single,item.get("multi",false));
            assertEquals(oracle.get("comment"),sent.get("comment"));
            assertEquals(oracle.get("let"),sent.get("let"));
            if (comment) assertEquals("critical-"+scenario,sent.get("comment"));
            if (let) assertEquals(new Document("target",category),sent.get("let"));
            assertFalse(success.contains("delete"));
        }
    }

    DeleteResult remove(boolean one,MongoCollection<Document> collection,Document query,DeleteOptions options) {
        var execute=base.getExecute();
        return one?execute.executeRemoveOne(new Document(query),options,collection)
                :execute.executeRemove(new Document(query),options,collection);
    }

    long nativeUpdate(boolean one,Document predicate,Document update,UpdateOptions options) {
        return (one?control.updateOne(predicate,update,options)
                :control.updateMany(predicate,update,options)).getModifiedCount();
    }
}
