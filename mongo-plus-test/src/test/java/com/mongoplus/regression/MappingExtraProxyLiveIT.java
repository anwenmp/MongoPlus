package com.mongoplus.regression;

import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.config.Configuration;
import com.mongoplus.enums.ExecuteMethodEnum;
import com.mongoplus.enums.LogicDataType;
import com.mongoplus.execute.*;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.LogicRemoveInterceptor;
import com.mongoplus.logic.LogicRemove;
import com.mongoplus.manager.LogicManager;
import com.mongoplus.mapper.*;
import com.mongoplus.model.LogicProperty;
import com.mongoplus.proxy.*;
import com.mongoplus.support.AdvancedFunction;
import com.mongoplus.support.BoolFunction;
import com.mongoplus.support.ThrowableSupplier;
import com.mongoplus.toolkit.ExceptionUtil;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.function.*;
import java.lang.reflect.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraProxyLiveIT extends MappingExtraBase {
    public interface Entries extends MongoMapper<Row> {
        default List<Document> marked() { return list(new QueryWrapper<Row>().eq(Row::getTag,"blue"),Document.class); }
    }

    @CollectionName("mp_it_placeholder")
    public static class Logical {
        @ID public String id;
        @CollectionLogic(delType=LogicDataType.INTEGER) public Integer deleted;
        public String category;
    }

    @TestFactory List<DynamicTest> proxies() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(test("mapper",api(MapperProxy.class,"wrap",BaseMapper.class,Class.class),this::proxyMapper));
        tests.add(test("executor",api(ExecutorProxy.class,"wrap",Execute.class),this::executor));
        for (boolean stop:List.of(true,false))
            tests.add(test(stop?"discontinue":"proceed",api(Invocation.class,stop?"discontinue":"proceed"),()->advanced(stop)));
        tests.add(test("exception",api(ExceptionUtil.class,"unwrapThrowable",Throwable.class),this::exception));
        for (boolean single:List.of(true,false))
            for (boolean options:List.of(true,false))
                tests.add(test("logic-"+single+"-"+options,api(LogicRemove.class,"logic",Invocation.class,MongoCollection.class),
                        ()->logic(single,options)));
        return tests;
    }
    void proxyMapper() {
        var target=(Entries)MapperProxy.wrap(base,Entries.class);
        assertEquals(raw.getNamespace(),target.getCollection().getNamespace());
        var result=target.marked();
        assertEquals(Document.parse("{tag:{$eq:'blue'}}"),wire("find").get("filter"));
        assertEquals(raw.find(new Document("tag","blue")).into(new ArrayList<>()),result);
        assertEquals(result,target.marked());
        assertEquals(Row.class,target.getGenericityClass());
        called(MapperProxy.class,"invoke",Object.class,Method.class,Object[].class);
    }

    void executor() {
        var before=new ArrayList<>(InterceptorChain.getInterceptors());
        var trace=new ArrayList<String>();
        class Trace implements Interceptor {
            final int rank;
            Trace(int rank){this.rank=rank;}
            public int order(){return rank;}
            public void beforeExecute(ExecuteMethodEnum op,Object[] args,MongoCollection<Document> collection){
                assertEquals(raw.getNamespace(),collection.getNamespace());
                assertEquals(ExecuteMethodEnum.QUERY,op);
                trace.add("start"+rank);
            }
            public void afterExecute(ExecuteMethodEnum op,Object[] args,Object result,MongoCollection<Document> collection) {
                assertNotNull(result);
                trace.add("end"+rank);
            }
        }
        try {
            var first=new Trace(1);
            var second=new Trace(2);
            InterceptorChain.addInterceptor(second);
            InterceptorChain.addInterceptors(List.of(first));
            InterceptorChain.sorted();
            assertSame(first,InterceptorChain.getInterceptor(i->i==first));
            var proxy=ExecutorProxy.wrap(new ExecutorFactory().getOriginalExecute());
            var query=new Document("score",2);
            var rows=proxy.executeQuery(query,null,null,Document.class,raw).into(new ArrayList<>());
            assertEquals(List.of("start1","start2","end1","end2"),trace);
            assertEquals(query,wire("find").get("filter"));
            assertEquals(raw.find(query).into(new ArrayList<>()),rows);
            called(ExecutorProxy.class,"invoke",Object.class,Method.class,Object[].class);
            called(Interceptor.class,"beforeExecute",ExecuteMethodEnum.class,Object[].class,MongoCollection.class);
            called(Interceptor.class,"afterExecute",ExecuteMethodEnum.class,Object[].class,Object.class,MongoCollection.class);
            called(Interceptor.class,"order");
            called(InterceptorChain.class,"addInterceptor",Interceptor.class);
            called(InterceptorChain.class,"addInterceptors",List.class);
            called(InterceptorChain.class,"sorted");
            called(InterceptorChain.class,"getInterceptor",Predicate.class);
        } finally {
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(before);
        }
    }

    void advanced(boolean stop) throws Throwable {
        var before=new ArrayList<>(AdvancedInterceptorChain.getInterceptors());
        var hits=new ArrayList<Integer>();
        AdvancedInterceptor last=invocation->{hits.add(2);return invocation.proceed();};
        BoolFunction filter=(proxy,target,method,args)->method.getName().equals("executeQuery")
                && args[args.length-1]==raw&&Proxy.isProxyClass(proxy.getClass())&&target instanceof Execute;
        AdvancedInterceptor first=new AdvancedInterceptor() {
            public int order(){return 0;}
            public AdvancedFunction activate(){
                return inv->filter.get(inv.getProxy(),inv.getTarget(),inv.getMethod(),inv.getArgs());
            }
            public Object intercept(Invocation invocation) throws Throwable {
                assertEquals(ExecuteMethodEnum.QUERY,invocation.getExecuteMethod());
                assertEquals(raw.getNamespace(),invocation.getCollection().getNamespace());
                hits.add(1);
                return stop?invocation.discontinue():invocation.proceed();
            }
        };
        try {
            AdvancedInterceptorChain.addInterceptors(List.of(first,last));
            AdvancedInterceptorChain.sorted();
            assertSame(first,AdvancedInterceptorChain.getInterceptor(i->i==first));
            var execute=AdvancedInterceptorChain.wrap(new ExecutorFactory().getOriginalExecute());
            var filterDoc=new Document("score",3);
            var rows=execute.executeQuery(filterDoc,null,null,Document.class,raw).into(new ArrayList<>());
            assertEquals(stop?List.of(1):List.of(1,2),hits);
            assertEquals(filterDoc,wire("find").get("filter"));
            assertEquals(raw.find(filterDoc).into(new ArrayList<>()),rows);
            called(AdvancedInterceptorChain.class,"addInterceptors",List.class);
            called(AdvancedInterceptorChain.class,"sorted");
            called(AdvancedInterceptorChain.class,"getInterceptor",Predicate.class);
            called(AdvancedInterceptorChain.class,"wrap",Execute.class);
            called(AdvancedInterceptor.class,"order");
            called(AdvancedInterceptor.class,"intercept",Invocation.class);
            called(AdvancedInterceptor.class,"activate");
            called(AdvancedFunction.class,"get",Invocation.class);
            called(BoolFunction.class,"get",Object.class,Object.class,Method.class,Object[].class);
            called(AdvancedProxy.class,"invoke",Object.class,Method.class,Object[].class);
        } finally {
            AdvancedInterceptorChain.getInterceptors().clear();
            AdvancedInterceptorChain.addInterceptors(before);
        }
    }

    void exception() {
        var prior=raw.find(new Document("_id","r1")).first();
        var execute=ExecutorProxy.wrap(new ExecutorFactory().getOriginalExecute());
        ThrowableSupplier<Object> duplicate=()->execute.executeSaveOne(new Document("_id","r1"),new InsertOneOptions(),raw);
        var error=assertThrows(MongoWriteException.class,duplicate::get);
        assertEquals(11000,error.getError().getCode());
        var wrapped=new InvocationTargetException(new UndeclaredThrowableException(error));
        assertSame(error,ExceptionUtil.unwrapThrowable(wrapped));
        assertSame(error,assertThrows(MongoWriteException.class,()->ExceptionUtil.rethrow(error)));
        assertEquals(prior,raw.find(new Document("_id","r1")).first());
        assertEquals(data().get(0),ReadLiveIT.document(mapper.getById("r1")));
        called(ThrowableSupplier.class,"get");
        called(ExceptionUtil.class,"rethrow",Throwable.class);
    }

    void logic(boolean one,boolean options) throws Exception {
        var source=name;
        var original=raw;
        var chain=List.copyOf(InterceptorChain.getInterceptors());
        var advanced=List.copyOf(AdvancedInterceptorChain.getInterceptors());
        var oldLogic=LogicManager.logicProperty;
        var oldOpen=LogicManager.open;
        try {
            name+="_logic_"+one+"_"+options;
            raw=create(name);
            var policy=new LogicProperty();
            policy.setOpen(true);
            policy.setAutoFill(true);
            Configuration.builder().logic(policy).setLogicFiled(Logical.class);
            var entries=bind(Logical.class);
            String token="logical-"+one+"-"+options;
            for (int i=0;i<2;i++){
                var item=new Logical();
                item.id=token+i;
                item.category=token;
                assertTrue(entries.save(item));
            }
            var filter=new Document("category",token);
            assertEquals(2,raw.countDocuments(new Document(filter).append("deleted",0)));
            var opt=options?new DeleteOptions().collation(Collation.builder().locale("en").build()):null;
            var control=create(name+"_oracle");
            control.insertMany(raw.find(filter).into(new ArrayList<>()));
            var result=one?base.getExecute().executeRemoveOne(filter,opt,entries.getCollection())
                    :base.getExecute().executeRemove(filter,opt,entries.getCollection());
            assertTrue(result.wasAcknowledged());
            assertEquals(one?1L:2L,result.getDeletedCount());
            assertEquals(2,raw.countDocuments(filter));
            assertEquals(one?1:2,raw.countDocuments(new Document(filter).append("deleted",1)));
            var operation=wire("update").getList("updates",Document.class).get(0);
            assertEquals(!one,operation.get("multi",false));
            if (options) assertEquals("en",operation.get("collation",Document.class).get("locale"));
            assertFalse(success.contains("delete"));
            var nativeOptions=new UpdateOptions();
            if (options) nativeOptions.collation(opt.getCollation());
            var nativeUpdate=Updates.set("deleted",1);
            if (one) control.updateOne(filter,nativeUpdate,nativeOptions);
            else control.updateMany(filter,nativeUpdate,nativeOptions);
            assertEquals(control.find().sort(Sorts.ascending("_id")).into(new ArrayList<>()),
                    raw.find().sort(Sorts.ascending("_id")).into(new ArrayList<>()));
            called(LogicRemoveInterceptor.class,"intercept",Invocation.class);
            called(LogicRemoveInterceptor.class,"activate");
            called(LogicRemoveInterceptor.class,"order");
        } finally {
            raw=original;
            name=source;
            LogicManager.open=oldOpen;
            LogicManager.logicProperty=oldLogic;
            LogicManager.logicDeleteResultHashMap.remove(Logical.class);
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(chain);
            AdvancedInterceptorChain.getInterceptors().clear();
            AdvancedInterceptorChain.addInterceptors(advanced);
        }
    }
}
