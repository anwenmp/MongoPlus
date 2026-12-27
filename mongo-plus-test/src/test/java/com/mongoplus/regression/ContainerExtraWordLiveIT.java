package com.mongoplus.regression;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.SensitiveWord;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.domain.SensitiveWordException;
import com.mongoplus.enums.SensitiveType;
import com.mongoplus.handler.LoadExtraWord;
import com.mongoplus.handler.SensitiveWordFieldHandler;
import com.mongoplus.handlers.FieldHandlerChain;
import com.mongoplus.interceptor.*;
import com.mongoplus.manager.SensitiveWordManager;
import com.mongoplus.mapping.FieldInformation;
import com.mongoplus.mapping.TypeInformation;
import com.mongoplus.model.MutablePair;
import com.mongoplus.property.SensitiveWordConfigurationProperty;
import com.mongoplus.property.SensitiveWordProperty;
import com.mongoplus.registry.HandlerRegistry;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ContainerExtraWordLiveIT extends Live {
    private static final String DENY = "mongoplusforbiddenword";
    private static final String ALLOW = "mongoplusallowedword";
    private static final String GOOD = "accepted";

    @CollectionName("mp_it_placeholder")
    public static class Entry {
        @ID public String id;
        @SensitiveWord public String message;
        public String unchecked;
    }

    @Override void seed() {}

    @TestFactory List<DynamicTest> policies() {
        var tests = new ArrayList<DynamicTest>();
        for (Method m : methods(SensitiveWordInterceptor.class,"executeSave executeUpdate executeBulkWrite"))
            tests.add(test(key(m),m,()->policy(false,()->write(m))));
        for (Method m : methods(SensitiveWordFieldHandler.class,"handler"))
            tests.add(test(key(m),m,()->policy(true,()->field(m))));
        var manager = api(SensitiveWordManager.class,"handler", FieldInformation.class);
        tests.add(test("managerField",manager,()->policy(true,()->field(manager))));
        for (var m:methods(SensitiveWordProperty.class,"sensitiveWordBs"))
            tests.add(test(key(m),m,()->dictionary(m)));
        var defaults=api(LoadExtraWord.class,"deny");
        tests.add(test("defaults",defaults,()->{
            var source=new LoadExtraWord(){};
            var denied=source.deny();
            var allowed=source.allow();
            assertNotNull(allowed);
            assertFalse(denied.isEmpty());
            cover(api(LoadExtraWord.class,"allow"));
            cleanRows();
            var config = new SensitiveWordProperty();
            config.setSensitiveType(SensitiveType.GLOBAL);
            var previous=List.copyOf(InterceptorChain.getInterceptors());
            try {
                var words=new SensitiveWordManager(config);
                var token=denied.stream().filter(w->!allowed.contains(w) && w.length()>2)
                        .filter(w->words.sensitiveWordBs().findFirst(w)!=null).findFirst().orElseThrow();
                assertThrows(SensitiveWordException.class,()->mapper.save(row("blocked",token)));
                assertEquals(0,raw.countDocuments());
                verifyAccepted(GOOD);
            } finally { restore(previous); }
        }));
        return tests;
    }

    private void cleanRows() {
        assertTrue(owned.contains(raw.getNamespace().getCollectionName()));
        raw.deleteMany(new Document());
        reset();
    }

    private void restore(List<Interceptor> previous) {
        InterceptorChain.getInterceptors().clear();
        InterceptorChain.addInterceptors(previous);
    }

    private void dictionary(Method method) throws Exception {
        cleanRows();
        var chain=List.copyOf(InterceptorChain.getInterceptors());
        var source=new LoadExtraWord(){
            public List<String> deny(){ return List.of(ALLOW,DENY); }
            public List<String> allow(){ return List.of(ALLOW); }
        };
        try {
            var config=new SensitiveWordProperty();
            config.setSensitiveType(SensitiveType.GLOBAL);
            config.setDynamicLoadWord(source);
            var words=new SensitiveWordManager(method.getParameterCount()==0 ? config.sensitiveWordBs() :
                    SensitiveWordProperty.sensitiveWordBs(config,source),config);
            assertSame(words,HandlerRegistry.get(SensitiveWordManager.class));
            assertThrows(SensitiveWordException.class,()->mapper.save(row("blocked",DENY)));
            assertEquals(0,raw.countDocuments());
            verifyAccepted(ALLOW);
            if (method.getParameterCount()==0)
                cover(api(SensitiveWordProperty.class,"setDynamicLoadWord",LoadExtraWord.class));
        } finally {restore(chain);}
    }

    private void verifyAccepted(String token) {
        var accepted=row("accepted",token);
        assertTrue(mapper.save(accepted));
        wire("insert");
        assertEquals(List.of(ReadLiveIT.document(accepted)),raw.find().into(new ArrayList<>()));
    }

    private SensitiveWordManager current;
    private void policy(boolean local,Check c) throws Throwable {
        cleanRows();
        var previous=List.copyOf(InterceptorChain.getInterceptors());
        var fields=FieldHandlerChain.getInstance();
        var snapshot=List.copyOf(fields);
        try {
            var config=new SensitiveWordProperty();
            config.setSensitiveType(local ? SensitiveType.LOCAL : SensitiveType.GLOBAL);
            if (current==null) {
                current=new SensitiveWordManager(config);
                current.addWordBlacklist(DENY);
                restore(previous);
                fields.clear();
                fields.addAll(snapshot);
            }
            HandlerRegistry.register(SensitiveWordManager.class,current);
            assertSame(current,HandlerRegistry.get(SensitiveWordManager.class));
            fields.removeIf(SensitiveWordFieldHandler.class::isInstance);
            InterceptorChain.getInterceptors().removeIf(SensitiveWordInterceptor.class::isInstance);
            if (local) config.initSensitiveType();
            else SensitiveWordProperty.initSensitiveType(config);
            c.run();
            cover(api(HandlerRegistry.class,"register",Class.class,Object.class));
            cover(api(HandlerRegistry.class,"get",Class.class));
            cover(local ? api(SensitiveWordProperty.class,"initSensitiveType") :
                    api(SensitiveWordProperty.class,"initSensitiveType",SensitiveWordConfigurationProperty.class));
        } finally {
            fields.clear();
            fields.addAll(snapshot);
            restore(previous);
        }
    }

    private void field(Method method) {
        var rows=bind(Entry.class);
        var entry=new Entry();
        entry.id="word";
        entry.message=DENY;
        entry.unchecked=DENY;
        var field=TypeInformation.of(entry).getField("message");
        var handler=FieldHandlerChain.getInstance().stream().filter(SensitiveWordFieldHandler.class::isInstance)
                .map(SensitiveWordFieldHandler.class::cast).findFirst().orElseThrow();
        assertEquals(Integer.MIN_VALUE,handler.order());
        var problem=assertThrows(SensitiveWordException.class,()->{
            if (method.getDeclaringClass()==SensitiveWordManager.class) current.handler(field);
            else if(method.getParameterCount()==1) handler.handler(field);
            else handler.handler(field,DENY);
        });
        assertEquals("message",problem.getFieldName());
        assertTrue(problem.getSensitiveWords().contains(DENY));
        assertThrows(SensitiveWordException.class,()->rows.save(entry));
        assertEquals(0,raw.countDocuments());
        entry.message=GOOD;
        assertTrue(rows.save(entry));
        wire("insert");
        assertEquals(new Document("_id",entry.id).append("message",GOOD).append("unchecked",DENY),raw.find().first());
        cover(api(SensitiveWordFieldHandler.class,"order"));
    }

    private Row row(String id,String text) {
        Row r=CrudLiveIT.row(id,7);
        r.tag=text;
        return r;
    }

    private void write(Method m) {
        var interceptor=InterceptorChain.getInterceptors().stream()
                .filter(SensitiveWordInterceptor.class::isInstance).map(SensitiveWordInterceptor.class::cast)
                .findFirst().orElseThrow();
        boolean list=m.getParameterTypes()[0]==List.class;
        String op=m.getName();
        boolean update=op.equals("executeUpdate");
        if (update) {
            raw.insertOne(ReadLiveIT.document(row("a","before")));
            if(list) raw.insertOne(ReadLiveIT.document(row("b","before")));
            reset();
        }
        var order=new Document("_id",1);
        var before=raw.find().sort(order).into(new ArrayList<>());
        assertThrows(SensitiveWordException.class,()->apply(interceptor,list,op,DENY));
        assertThrows(SensitiveWordException.class,()->apply(null,list,op,DENY));
        assertEquals(before,raw.find().sort(order).into(new ArrayList<>()));
        assertFalse(success.contains("insert")||success.contains("update"));
        apply(interceptor,list,op,GOOD);
        wire(update?"update":"insert");
        List<Document> expected=new ArrayList<>();
        expected.add(ReadLiveIT.document(row("a",GOOD)));
        if (list) expected.add(ReadLiveIT.document(row("b",GOOD)));
        assertEquals(expected,raw.find().sort(order).into(new ArrayList<>()));
    }

    private void apply(SensitiveWordInterceptor interceptor,boolean list,String op,String value) {
        var first=row("a",list?GOOD:value);
        var second=row("b",value);
        var a=ReadLiveIT.document(first);
        var b=ReadLiveIT.document(second);
        if (op.equals("executeBulkWrite")) {
            var models=List.<WriteModel<Document>>of(new InsertOneModel<>(a),new InsertOneModel<>(b));
            if (interceptor!=null) assertSame(models,interceptor.executeBulkWrite(models,raw));
            base.bulkWrite(models,Row.class);
        } else if (op.equals("executeSave")) {
            if (list) {
                var docs=List.of(a,b);
                if (interceptor!=null) assertSame(docs,interceptor.executeSave(docs,raw));
                assertTrue(mapper.saveBatch(List.of(first,second)));
            } else {
                if (interceptor!=null) assertSame(a,interceptor.executeSave(a,raw));
                assertTrue(mapper.save(first));
            }
        } else {
            var one=new MutablePair<Bson,Bson>(new Document("_id","a"),new Document("$set",new Document("tag",first.tag)));
            var two=new MutablePair<Bson,Bson>(new Document("_id","b"),new Document("$set",new Document("tag",second.tag)));
            if (list) {
                var pairs=List.of(one,two);
                if (interceptor!=null) assertSame(pairs,interceptor.executeUpdate(pairs,raw));
                assertTrue(mapper.updateBatchByIds(List.of(first,second)));
            } else {
                if (interceptor!=null) assertSame(one,interceptor.executeUpdate(one,raw));
                assertTrue(mapper.update(new UpdateWrapper<Row>().eq("_id","a").set("tag",value)));
            }
        }
    }
}
