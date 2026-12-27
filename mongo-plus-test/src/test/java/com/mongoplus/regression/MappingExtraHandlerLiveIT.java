package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.MongoNamespace;
import com.mongodb.MongoCommandException;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.annotation.collection.DBRef;
import com.mongoplus.annotation.comm.Desensitization;
import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.cache.global.*;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.enums.*;
import com.mongoplus.handlers.*;
import com.mongoplus.handlers.auto.*;
import com.mongoplus.handlers.collection.*;
import com.mongoplus.handlers.condition.*;
import com.mongoplus.handlers.field.*;
import com.mongoplus.handlers.read.*;
import com.mongoplus.handlers.write.MultipleWriteHandler;
import com.mongoplus.interceptor.InterceptorChain;
import com.mongoplus.interceptor.business.TenantInterceptor;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapping.*;
import com.mongoplus.model.AutoFillMetaObject;
import com.mongoplus.registry.MongoPlusRegistry;
import com.mongoplus.support.ThrowableSupplier;
import org.bson.*;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraHandlerLiveIT extends MappingExtraBase {
    @CollectionName("mp_it_placeholder")
    public static class Reference {
        @ID public String id;
        @DBRef public Row related;
        public Row getRelated(){return related;}
    }
    @CollectionName("mp_it_placeholder")
    public static class Custom {
        @ID public String id;
        @CollectionField(typeHandler=Prefix.class) public String text;
        @CollectionField(isObjectId=true) public String owner;
        @CollectionField(fill=FieldFill.INSERT_UPDATE) public String audit;
        public String getOwner(){return owner;}
        public String getAudit(){return audit;}
    }
    public static class Prefix implements TypeHandler<String> {
        public Object setParameter(String name,String obj){return obj==null?null:name+"-"+obj;}
        public String getResult(Object value){return value.toString().substring(5);}
    }
    @CollectionName("mp_it_placeholder")
    public static class Bound {
        @ID public String id;
        @FieldBind(type="code",target="label") public String code;
        @CollectionField(exist=false) public String label;
        @Desensitization(startInclude=1,endExclude=3,desensitizationHandler=Mask.class) public String secret;
    }
    public static class Mask implements DesensitizationHandler {
        public String desensitized(Field field,Object value,int start,int end,DesensitizationTypeEnum type) {
            assertEquals("secret",field.getName());
            return value.toString().substring(0,start)+"**"+value.toString().substring(end);
        }
    }
    @TestFactory List<DynamicTest> chain() {
        var tests=new ArrayList<DynamicTest>();
        for (var method:declared(FieldHandlerChain.class)) {
            if (method.getName().equals("getInstance")) continue;
            tests.add(test(key(method),method,()->{
                var chain=FieldHandlerChain.getInstance();
                var before=List.copyOf(chain);
                try {
                    FieldHandler h=fi->fi.getName().equals("tag")?"marked":null;
                    var args=new ArrayList<Object>();
                    for (var t:method.getParameterTypes()) {
                        if (t==int.class) args.add(chain.size()-1);
                        else if (t==Collection.class) args.add(List.of(h));
                        else if (t==UnaryOperator.class) args.add((UnaryOperator<FieldHandler>)old->old==before.get(0)?h:old);
                        else args.add(h);
                    }
                    invoke(method,chain,args);
                    assertTrue(chain.contains(h));
                    assertEquals(chain.stream().map(FieldHandler::order).sorted().toList(),chain.stream().map(FieldHandler::order).toList());
                    var row=CrudLiveIT.row("chain-"+UUID.randomUUID(),3);
                    var fi=TypeInformation.of(row).getField("tag");
                    assertTrue(h.activate().apply(fi));
                    assertEquals("marked",h.handler(fi));
                    assertEquals("marked",h.handler(fi,"another"));
                    assertTrue(mapper.save(row));
                    assertEquals("marked",wire("insert").getList("documents",Document.class).get(0).getString("tag"));
                    assertEquals("marked",readStored(row.id).get("tag"));
                    called(FieldHandler.class,"activate");
                    called(FieldHandler.class,"handler",FieldInformation.class);
                    called(FieldHandler.class,"handler",FieldInformation.class,Object.class);
                    called(FieldHandler.class,"order");
                    called(FieldHandlerChain.class,"getInstance");
                } finally { chain.clear(); chain.addAll(before); }
            }));
        }
        return tests;
    }

    @TestFactory List<DynamicTest> handlers() {
        return List.of(
            test("afterConditions",api(ConditionHandler.class,"afterQueryCondition",ConditionMetaObject.class,BasicDBObject.class),this::afterConditions),
            test("reference",api(DBRefHandler.class,"read",FieldInformation.class,Object.class,MongoConverter.class),this::reference),
            test("type",api(TypeHandler.class,"getResult",Object.class),this::type),
            test("identifier",api(IdGenerateHandler.class,"generateId",IdTypeEnum.class,TypeInformation.class),this::identifier),
            test("fill",api(MetaObjectHandler.class,"insertFill",AutoFillMetaObject.class),this::fill),
            test("read",api(ReadHandler.class,"read",FieldInformation.class,Object.class),this::read),
            test("namespace",api(AnnotationOperate.class,"getCollectionName",Class.class),this::namespace),
            test("tenant",api(TenantHandler.class,"getTenantId"),this::tenant),
            test("transaction",api(TransactionHandler.class,"transaction",ThrowableSupplier.class,MongoTransactional.class),this::transaction)
        );
    }

    void afterConditions() {
        var observed=new ArrayList<Document>();
        var listener=new ConditionHandler(){
            @Override public void afterQueryCondition(ConditionMetaObject meta,BasicDBObject bson) {
                observed.add(Document.parse(bson.toJson()));
            }
            @Override public void afterUpdateCondition(ConditionMetaObject meta,BasicDBObject bson) {
                observed.add(Document.parse(bson.toJson()));
            }
        };
        HandlerCache.conditionHandlerList.add(listener);
        try {
            var change=new UpdateWrapper<Row>().eq("_id","r3").inc(Row::getScore,6);
            assertTrue(mapper.update(change));
            var operation=wire("update").getList("updates",Document.class).get(0);
            assertTrue(observed.contains(operation.get("q")));
            assertTrue(observed.contains(operation.get("u",Document.class).get("$inc")));
            assertEquals(9,raw.find(new Document("_id","r3")).first().get("score"));
            called(ConditionHandler.class,"afterUpdateCondition",ConditionMetaObject.class,BasicDBObject.class);
        } finally {
            HandlerCache.conditionHandlerList.remove(listener);
            raw.updateOne(new Document("_id","r3"),Document.parse("{$set:{score:3}}"));
        }
    }

    void reference() throws Exception {
        MongoPlusRegistry.register(MongoPlusClient.class,base.getMongoPlusClient());
        var ref=new Reference();
        ref.id="ref";
        ref.related=mapper.getById("r2");
        var f=TypeInformation.of(ref).getField("related");
        var handler=new DBRefHandler();
        assertTrue(handler.activate().apply(f));
        assertTrue(handler.discontinue().apply(null));
        assertEquals(Integer.MAX_VALUE,handler.order());
        var expected=new com.mongodb.DBRef(name,"r2");
        assertEquals(expected,handler.getDBRef(Row.class,f.getAnnotation(DBRef.class),"r2"));
        assertEquals(expected,handler.handler(f));
        assertEquals(expected,handler.handler(f,ref.related));
        var refs=bind(Reference.class);
        assertTrue(refs.save(ref));
        var stored=raw.find(new Document("_id","ref")).first();
        assertEquals(expected,stored.get("related"));
        var restored=(Row)handler.read(f,stored.get("related"),base.getMongoConverter());
        assertEquals(data().get(1),ReadLiveIT.document(restored));
        assertEquals(data().get(1),ReadLiveIT.document(refs.getById(ref.id).related));
        var condition=new QueryWrapper<Reference>().eq(Reference::getRelated,"r2").getConditionMetaObjects().get(0);
        var filter=new BasicDBObject();
        handler.beforeQueryCondition(condition,filter);
        assertEquals(expected,filter.get("related"));
        assertEquals(stored,raw.find(filter).first());
        called(DBRefHandler.class,"activate");
        called(DBRefHandler.class,"beforeQueryCondition",ConditionMetaObject.class,BasicDBObject.class);
        called(DBRefHandler.class,"discontinue");
        called(DBRefHandler.class,"getDBRef",Class.class,DBRef.class,Object.class);
        called(DBRefHandler.class,"handler",FieldInformation.class);
        called(DBRefHandler.class,"handler",FieldInformation.class,Object.class);
        called(DBRefHandler.class,"order");
        called(DBRefHandler.class,"read",FieldInformation.class,Object.class,MongoConverter.class);
    }

    void type() {
        var row=new Custom();
        row.id="custom";
        row.text="payload";
        var f=TypeInformation.of(row).getField("text");
        var h=new TypeHandlerFieldHandler();
        assertTrue(h.activate().apply(f));
        assertEquals("text-payload",h.handler(f));
        assertEquals("text-data",h.handler(f,"data"));
        var entries=bind(Custom.class);
        assertTrue(entries.save(row));
        assertEquals("text-payload",raw.find(new Document("_id",row.id)).first().get("text"));
        assertEquals("payload",entries.getById(row.id).text);
        called(TypeHandlerFieldHandler.class,"activate");
        called(TypeHandlerFieldHandler.class,"handler",FieldInformation.class);
        called(TypeHandlerFieldHandler.class,"handler",FieldInformation.class,Object.class);
        called(TypeHandler.class,"setParameter",String.class,Object.class);
    }

    void identifier() {
        var entries=bind(Custom.class);
        var row=new Custom();
        ObjectId owner=(ObjectId)HandlerCache.idGenerateHandler.generateId(IdTypeEnum.OBJECT_ID,TypeInformation.of(row));
        row.owner=owner.toHexString();
        row.id="object";
        assertTrue(entries.save(row));
        assertEquals(owner,raw.find(new Document("_id",row.id)).first().get("owner"));
        var handler=new ObjectIdHandler();
        var condition=new QueryWrapper<Custom>().eq(Custom::getOwner,row.owner).getConditionMetaObjects().get(0);
        var newId=new ObjectId();
        var update=new UpdateWrapper<Custom>().set(Custom::getOwner,newId.toHexString()).getUpdateCompareList().get(0);
        handler.beforeQueryCondition(condition,new BasicDBObject());
        handler.beforeUpdateCondition(update,new BasicDBObject());
        assertEquals(owner,condition.getValue());
        assertEquals(newId,update.getValue());
        handler.handler(condition);
        assertEquals(owner,condition.getValue());
        assertTrue(entries.update(new UpdateWrapper<Custom>().eq(Custom::getOwner,row.owner).set(Custom::getOwner,newId.toHexString())));
        var sent=wire("update").getList("updates",Document.class).get(0);
        assertEquals(newId,sent.get("u",Document.class).get("$set",Document.class).get("owner"));
        assertEquals(newId,raw.find(new Document("_id",row.id)).first().get("owner"));
        called(ObjectIdHandler.class,"handler",ConditionMetaObject.class);
        for (String op:List.of("beforeUpdateCondition","beforeQueryCondition")) {
            called(ObjectIdHandler.class,op,ConditionMetaObject.class,BasicDBObject.class);
            called(ConditionHandler.class,op,ConditionMetaObject.class,BasicDBObject.class);
        }
    }

    void fill() {
        var previous=HandlerCache.metaObjectHandler;
        try {
            HandlerCache.metaObjectHandler=new MetaObjectHandler(){
                public void insertFill(AutoFillMetaObject fields){ fields.forceFillValue(Custom::getAudit,"on-insert"); }
                public void updateFill(AutoFillMetaObject fields){ fields.forceFillValue(Custom::getAudit,"on-update"); }
            };
            var row=new Custom();
            row.id="filled";
            var entries=bind(Custom.class);
            assertTrue(entries.save(row));
            assertEquals("on-insert",raw.find(new Document("_id",row.id)).first().get("audit"));
            assertTrue(entries.updateById(row));
            assertEquals("on-update",raw.find(new Document("_id",row.id)).first().get("audit"));
            var doc=new Document();
            AutoFillHandler fill=new DefaultAutoFillHandler();
            fill.handle(doc,TypeInformation.of(row),FieldFill.UPDATE,base.getMongoConverter());
            assertEquals(entries.getById(row.id).audit,doc.getString("audit"));
            called(MetaObjectHandler.class,"updateFill",AutoFillMetaObject.class);
            for (var t:List.of(AutoFillHandler.class,AbstractAutoFillHandler.class))
                called(t,"handle",Document.class,TypeInformation.class,FieldFill.class,MongoConverter.class);
        } finally { HandlerCache.metaObjectHandler=previous; }
    }

    void read() {
        var row=new Bound();
        row.id="bound";
        row.secret="ABCD";
        row.code="a";
        var entries=bind(Bound.class);
        assertTrue(entries.save(row));
        var doc=raw.find(new Document("_id",row.id)).first();
        assertFalse(doc.containsKey("label"));
        assertEquals("ABCD",doc.getString("secret"));
        var field=TypeInformation.of(row).getField("code");
        var bind=new FieldBindHandler((anno,source,target)->target.setValue("decoded-"+source));
        var mask=new DesensitizationHandlerApply();
        assertEquals(1,mask.order());
        assertEquals("A**D",mask.read(TypeInformation.of(row).getField("secret"),doc.get("secret")));
        assertTrue(bind.activate().apply(field));
        assertEquals("a",bind.read(field,doc.get("code")));
        assertEquals("decoded-a",row.label);
        ReadHandler read=new ReadHandler(){};
        assertTrue(read.activate().apply(field));
        assertFalse(read.discontinue().apply(row));
        assertEquals(Integer.MAX_VALUE,read.order());
        assertEquals(doc,read.getExtraValue(doc));
        assertEquals("a",read.read(field,doc.get("code")));
        assertEquals("a",read.read(field,doc.get("code"),base.getMongoConverter()));
        HandlerCache.addReadHandler(bind);
        try {
            var fromDb=entries.getById(row.id);
            assertEquals("decoded-a",fromDb.label);
            assertEquals("A**D",fromDb.secret);
        } finally { HandlerCache.getReadHandler().remove(bind); }
        called(DataBindHandler.class,"setMetaObject",FieldBind.class,Object.class,FieldInformation.class);
        called(DesensitizationHandler.class,"desensitized",Field.class,Object.class,int.class,int.class,DesensitizationTypeEnum.class);
        called(ReadHandler.class,"activate");
        called(ReadHandler.class,"discontinue");
        called(ReadHandler.class,"getExtraValue",Object.class);
        called(ReadHandler.class,"order");
        called(ReadHandler.class,"read",FieldInformation.class,Object.class);
        called(ReadHandler.class,"read",FieldInformation.class,Object.class,MongoConverter.class);
        called(DesensitizationHandlerApply.class,"order");
        called(DesensitizationHandlerApply.class,"read",FieldInformation.class,Object.class);
        called(FieldBindHandler.class,"activate");
        called(FieldBindHandler.class,"read",FieldInformation.class,Object.class);
    }

    static class RouteKey {}
    void namespace() {
        AnnotationHandler previous=AnnotationOperate.getAnnotationHandler();
        try {
            var client=base.getMongoPlusClient();
            var ns=raw.getNamespace();
            DataSourceHandler ds=key->DataSourceNameCache.getDataSource();
            String dsName=ds.getDataSource("primary");
            CollectionNameHandler routing=(op,args,namespace)->namespace.getCollectionName();
            var target=routing.dynamicCollectionName(ExecuteMethodEnum.QUERY,new Object[0],ns);
            assertEquals(name,target);
            var annotation=Row.class.getAnnotation(CollectionName.class);
            AnnotationOperate.setAnnotationHandler(previous);
            assertEquals(name,AnnotationOperate.getCollectionInfo(annotation,CollectionName::value));
            assertEquals(name,AnnotationOperate.getCollectionName(Row.class));
            assertEquals("",AnnotationOperate.getDatabase(Row.class));
            assertEquals("mp_it_placeholder",new AnnotationOperate().getProperty(annotation,CollectionName::value));
            AnnotationOperate.setCollectionNameConvertEnum(CollectionNameConvertEnum.CLASS_NAME);
            String token=AnnotationOperate.getCollectionName(RouteKey.class);
            assertEquals("RouteKey",token);
            var policy=new MultipleWriteHandler(client){};
            policy.addMultipleWriteStrategy(MultipleWrite.SAVE,List.of(dsName));
            assertNull(policy.multipleWrite(dsName,ns));
            var route=policy.getMultipleWrite(MultipleWrite.SAVE,ns);
            assertEquals(List.of(dsName),route);
            var dest=client.getCollection(route.get(0),db.getName(),target);
            assertEquals(ns,dest.getNamespace());
            dest.insertOne(new Document("_id","routed").append("tag",token));
            assertEquals(token,mapper.getById("routed").tag);
            wire("insert");
            called(CollectionNameHandler.class,"dynamicCollectionName",ExecuteMethodEnum.class,Object[].class,MongoNamespace.class);
            called(DataSourceHandler.class,"getDataSource",String.class);
            called(AnnotationHandler.class,"getProperty",Object.class,Function.class);
            called(AnnotationOperate.class,"getAnnotationHandler");
            called(AnnotationOperate.class,"getCollectionInfo",CollectionName.class,Function.class);
            called(AnnotationOperate.class,"getCollectionName",Class.class);
            called(AnnotationOperate.class,"getDatabase",Class.class);
            called(AnnotationOperate.class,"setAnnotationHandler",AnnotationHandler.class);
            called(AnnotationOperate.class,"setCollectionNameConvertEnum",CollectionNameConvertEnum.class);
            called(MultipleWriteHandler.class,"addMultipleWriteStrategy",MultipleWrite.class,List.class);
            called(MultipleWriteHandler.class,"getMultipleWrite",MultipleWrite.class,MongoNamespace.class);
            called(MultipleWriteHandler.class,"multipleWrite",String.class,MongoNamespace.class);
        } finally {
            AnnotationOperate.setCollectionNameConvertEnum(CollectionNameConvertEnum.ALL_CHAR_LOWERCASE);
            AnnotationOperate.setAnnotationHandler(previous);
        }
    }

    void tenant() {
        var previous=List.copyOf(InterceptorChain.getInterceptors());
        TenantHandler tenant=()->new BsonString("A");
        try {
            assertFalse(tenant.ignoreCollection(name));
            assertFalse(tenant.ignoreDatabase(db.getName()));
            assertFalse(tenant.ignoreDataSource(DataSourceNameCache.getDataSource()));
            String key=tenant.getTenantIdColumn();
            assertFalse(tenant.ignoreInsert(List.of("tag"),key));
            assertTrue(tenant.ignoreInsert(List.of(key),key));
            InterceptorChain.addInterceptor(new TenantInterceptor(tenant));
            assertTrue(mapper.save(CrudLiveIT.row("tenant",6)));
            assertEquals(tenant.getTenantId().asString().getValue(),raw.find(new Document("_id","tenant")).first().get(key));
            assertEquals(1,mapper.count());
            called(TenantHandler.class,"getTenantId");
            called(TenantHandler.class,"getTenantIdColumn");
            called(TenantHandler.class,"ignoreCollection",String.class);
            called(TenantHandler.class,"ignoreDataSource",String.class);
            called(TenantHandler.class,"ignoreDatabase",String.class);
            called(TenantHandler.class,"ignoreInsert",List.class,String.class);
        } finally {
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(previous);
        }
    }

    @MongoTransactional(rollbackFor=IllegalStateException.class)
    public void policy(){}
    void transaction() throws Throwable {
        var hello=db.runCommand(new Document("hello",1));
        Assumptions.assumeTrue(hello.containsKey("logicalSessionTimeoutMinutes") && (hello.containsKey("setName") ||
                "isdbgrid".equals(hello.get("msg"))),"NOT_RUN unsupported transaction topology");
        try (var session=base.getMongoPlusClient().getMongoClient().startSession()) {
            session.startTransaction();
            try {assertNotNull(raw.find(session).first());}
            finally { session.abortTransaction(); }
        } catch (MongoCommandException ex) {
            if (!Set.of(13,20,263,303).contains(ex.getCode())) throw ex;
            Assumptions.abort("NOT_RUN transaction probe code "+ex.getCode());
        }
        reset();
        var policy=getClass().getMethod("policy").getAnnotation(MongoTransactional.class);
        var handler=new TransactionHandler();
        var commit=handler.transaction(()->mapper.save(CrudLiveIT.row("committed",7)),policy);
        assertEquals(true,commit);
        assertEquals(true,wire("insert").get("startTransaction"));
        assertEquals(7,raw.find(new Document("_id","committed")).first().get("score"));
        assertThrows(IllegalStateException.class,()->handler.transaction(()->{
            assertTrue(mapper.save(CrudLiveIT.row("aborted",8)));
            throw new IllegalStateException("rollback");
        },policy));
        assertNull(raw.find(new Document("_id","aborted")).first());
        assertTrue(success.contains("abortTransaction"));
        assertTrue(success.contains("commitTransaction"));
    }
}
