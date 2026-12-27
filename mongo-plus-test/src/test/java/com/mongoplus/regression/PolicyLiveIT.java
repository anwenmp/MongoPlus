package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongoplus.aware.impl.NamespaceAware;
import com.mongoplus.config.Configuration;
import com.mongoplus.handlers.TenantHandler;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.*;
import com.mongoplus.logic.*;
import com.mongoplus.manager.*;
import com.mongoplus.model.*;
import com.mongoplus.registry.MongoEntityMappingRegistry;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.handlers.condition.BuildCondition;
import org.bson.*;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PolicyLiveIT extends Mutation {
    final TenantHandler tenant=()->new BsonString("A");
    final Class<?> type=FeatureLiveIT.Item.class;
    final MongoEntityMappingRegistry registry=MongoEntityMappingRegistry.getInstance();

    void setup(){
        var policy=new LogicProperty();
        policy.setOpen(true);
        policy.setAutoFill(true);
        Configuration.builder().logic(policy).setLogicFiled(policy,type);
        registry.clearMappingRelations();
        var ns=NamespaceAware.NamespaceBuild.builder().dataBase(db.getName()).collectionName(name).entityClass(type).build();
        new LogicNamespaceAware().nameSpaceAware(ns);
        assertEquals(type,LogicDeleteHandler.getBeanClass(raw));
        assertFalse(LogicDeleteHandler.close(raw));
    }

    @TestFactory List<DynamicTest> filters(){
        var tests=new ArrayList<DynamicTest>();
        for(var interceptor:List.of(new TenantInterceptor(tenant),new CollectionLogiceInterceptor(),new LogicAutoFillInterceptor())){
            for(var m:interceptor.getClass().getDeclaredMethods()){
                if(Modifier.isPublic(m.getModifiers())&&m.getName().startsWith("execute")&&!m.isSynthetic())
                    tests.add(test(key(m),m,()->run(interceptor,m)));
            }
        }
        return tests;
    }

    @SuppressWarnings("unchecked")
    void run(Interceptor obj,Method m)throws Throwable {
        boolean tenantMode=obj instanceof TenantInterceptor,fill=obj instanceof LogicAutoFillInterceptor;
        String field=tenantMode?"tenant_id":"deleted";
        Object visible=tenantMode?"A":0,hidden=tenantMode?"B":1;
        var good=new Document("_id","a").append(field,visible);
        var bad=new Document("_id","b").append(field,hidden);
        prepare(List.of(bad,good));
        setup();
        var filter=fill?new Document("_id","a"):new Document();
        var target=new Document(field,visible);
        var change=Document.parse("{$set:{changed:10}}");
        var row=new Document("_id","c");
        var pair=MutablePair.<Bson,Bson>of(filter,change);
        var expected=new Document("changed",2);
        var op=m.getName();
        var multi=m.getParameterTypes()[0]==List.class;
        List<Object> args=switch(op){
            case "executeSave" -> List.of(multi?List.of(row):row,raw);
            case "executeUpdate" -> List.of(multi?List.of(pair):pair,raw);
            case "executeReplace","executeFindOneAndReplace" -> List.of(filter,new Document(expected),raw);
            case "executeRemove","executeRemoveOne" -> List.of(filter,raw);
            case "executeQuery" -> Arrays.asList(filter,null,null,raw);
            case "executeCount" -> List.of(new BasicDBObject(),new CountOptions(),raw);
            case "executeDistinct" -> List.of("_id",filter,raw);
            case "executeAggregates" -> List.of(List.of(new Document("$match",filter)),raw);
            case "executeBulkWrite" -> List.of(List.of(fill?new InsertOneModel<>(row):new UpdateManyModel<>(filter,change)),raw);
            default -> throw new AssertionError(op);
        };
        var result=invoke(m,obj,args);
        // The interceptor already ran above. Avoid applying it twice.
        var exec=Configuration.getExecutorFactory().getOriginalExecute();
        switch(op){
            case "executeQuery" -> {
                assertEquals(List.of(good),exec.executeQuery(((QueryParam)result).getQuery(),null,null,Document.class,raw).into(new ArrayList<>()));
                assertTrue(wire("find").get("filter",Document.class).containsKey(field));
            }
            case "executeCount" -> {
                assertEquals(1,exec.executeCount((BasicDBObject)((MutablePair<?,?>)result).getLeft(),new CountOptions(),raw));
                assertTrue(success.contains("aggregate"));
            }
            case "executeDistinct" -> {
                assertEquals(List.of("a"),exec.executeDistinct("_id",(Bson)result,String.class,raw).into(new ArrayList<>()));
                wire("distinct");
            }
            case "executeAggregates" -> {
                var found=exec.executeAggregate((List<Bson>)result,Document.class,raw).into(new ArrayList<>());
                var stages=List.of(new Document("$match",new Document(field,new Document("$eq",visible))));
                assertEquals(stages,wire("aggregate").get("pipeline"));
                assertEquals(control.aggregate(stages).into(new ArrayList<>()),found);
                assertEquals(List.of(good),found);
            }
            case "executeRemove","executeRemoveOne" -> {
                if(op.equals("executeRemove"))exec.executeRemove((Bson)result,null,raw);
                else exec.executeRemoveOne((Bson)result,null,raw);
                control.deleteOne(target);wire("delete");
            }
            case "executeUpdate" -> {
                var modified=(MutablePair<Bson,Bson>)(multi?((List<?>)result).get(0):result);
                if(multi)exec.executeUpdate(List.of(modified),null,raw);
                else exec.executeUpdateOne(modified,null,raw);
                control.updateMany(target,change);wire("update");
            }
            case "executeBulkWrite" -> {
                exec.executeBulkWrite((List<WriteModel<Document>>)result,null,raw);
                if(fill)control.insertOne(new Document("_id","c").append(field,visible));else control.updateMany(target,change);
                wire(fill?"insert":"update");
            }
            case "executeSave" -> {
                if(multi)exec.executeSave((List<Document>)result,null,raw);
                else exec.executeSaveOne((Document)result,null,raw);
                control.insertOne(new Document("_id","c").append(field,visible));wire("insert");
            }
            case "executeReplace","executeFindOneAndReplace" -> {
                var replaced=(MutablePair<Bson,Document>)result;
                if(fill||tenantMode)expected.append(field,visible);
                if(op.equals("executeReplace"))exec.executeReplace(replaced.getLeft(),replaced.getRight(),null,raw);
                else assertEquals(good,exec.executeFindOneAndReplace(replaced.getLeft(),replaced.getRight(),null,raw));
                control.replaceOne(target,expected);wire(op.equals("executeReplace")?"update":"findAndModify");
            }
        }
        compare();
    }

    long verifiedCount(Bson filter) {
        var rows=Configuration.getExecutorFactory().getOriginalExecute()
                .executeQuery(filter,null,null,Document.class,raw).into(new ArrayList<>());
        assertEquals(raw.find(filter).into(new ArrayList<>()),rows);
        return rows.size();
    }

    @TestFactory List<DynamicTest> scopes(){
        return List.of(test("logicScope",api(LogicManager.class,"withoutLogic",Runnable.class),()->{
            prepare(List.of(new Document("_id","a").append("deleted",0),new Document("_id","b").append("deleted",1)));
            setup();
            var l=LogicDeleteHandler.class;
            assertNotNull(LogicDeleteHandler.getLogicDeletedResult(type));
            assertFalse(LogicDeleteHandler.close());
            assertEquals(1,verifiedCount(LogicDeleteHandler.doBsonLogicDel(null,type)));
            var parts=LogicDeleteHandler.doWrapperLogicDel(type);
            assertEquals(1,verifiedCount(BuildCondition.condition().queryCondition(parts)));
            var q=new QueryWrapper<FeatureLiveIT.Item>().eq("_id","b");
            assertEquals(0,verifiedCount(BuildCondition.condition().queryCondition(LogicDeleteHandler.doWrapperLogicDel(q,FeatureLiveIT.Item.class))));
            var interceptor=new CollectionLogiceInterceptor();
            LogicManager.withoutLogic(()->{
                assertTrue(LogicManager.isIgnoreLogic());
                assertEquals(2,verifiedCount(interceptor.executeRemove(new Document(),raw)));
            });
            assertEquals(1,verifiedCount(interceptor.executeRemove(new Document(),raw)));
            LogicManager.ignoreLogicCondition();
            assertEquals(2,verifiedCount(interceptor.executeRemove(new Document(),raw)));
            LogicManager.restoreLogicCondition();
            assertFalse(LogicManager.isIgnoreLogic());
            for(var op:List.of("ignoreLogicCondition","restoreLogicCondition","isIgnoreLogic"))cover(api(LogicManager.class,op));
            for(var method:methods(l,"getBeanClass close doBsonLogicDel doWrapperLogicDel getLogicDeletedResult"))cover(method);
            cover(api(Configuration.class,"setLogicFiled",LogicProperty.class,Class[].class));
            var full=raw.getNamespace().getFullName();
            registry.removeMappingRelation(full);
            assertNull(registry.getMappingResource(full));
            registry.setMappingRelation(full,type);
            assertEquals(type,registry.getMappingResource(full));
            registry.clearMappingRelations();
            assertNull(registry.getMappingResource(full));
            for(var m:methods(MongoEntityMappingRegistry.class,"getMappingResource setMappingRelation clearMappingRelations removeMappingRelation"))cover(m);
            for(var m:methods(NamespaceAware.NamespaceBuild.class,"builder dataBase collectionName entityClass build"))cover(m);
            cover(api(LogicNamespaceAware.class,"nameSpaceAware",NamespaceAware.Namespace.class));
            cover(api(NamespaceAware.class,"nameSpaceAware",NamespaceAware.Namespace.class));
        }),test("tenantScope",api(TenantManager.class,"withoutTenant",Runnable.class),()->{
            prepare(List.of(new Document("_id","a").append("tenant_id","A"),new Document("_id","b").append("tenant_id","B")));
            var t=new TenantInterceptor(tenant);
            java.util.function.Supplier<Long> count=()->verifiedCount(t.executeRemove(new Document(),raw));
            assertEquals(1,count.get());
            TenantManager.withoutTenant(()->{assertEquals(2,count.get());});
            assertEquals(2,TenantManager.withoutTenant(count));
            TenantManager.ignoreTenantCondition();
            assertEquals(true,TenantManager.getIgnoreTenant());
            assertTrue(TenantManager.isTenantIgnored(raw));
            assertTrue(TenantManager.isTenantIgnored(raw,tenant));
            assertEquals(2,count.get());
            TenantManager.restoreTenantCondition();
            assertEquals(1,count.get());
            for(var method:methods(TenantManager.class,"withoutTenant getIgnoreTenant isTenantIgnored ignoreTenantCondition restoreTenantCondition"))cover(method);
        }));
    }
}
