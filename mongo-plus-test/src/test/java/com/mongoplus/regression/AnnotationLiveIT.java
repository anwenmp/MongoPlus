package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongodb.ReadPreference;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.annotation.comm.*;
import com.mongoplus.annotation.transactional.*;
import com.mongoplus.cache.global.*;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.config.Configuration;
import com.mongoplus.encryptor.Encryptor;
import com.mongoplus.enums.*;
import com.mongoplus.handlers.*;
import com.mongoplus.handlers.collection.AnnotationHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.handlers.read.FieldBindHandler;
import com.mongoplus.interceptor.*;
import com.mongoplus.manager.*;
import com.mongoplus.model.LogicProperty;
import com.mongoplus.model.AutoFillMetaObject;
import com.mongoplus.model.LogicDeleteResult;
import com.mongoplus.registry.MongoPlusRegistry;
import com.mongoplus.support.ThrowableSupplier;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;

import javax.crypto.Cipher;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AnnotationLiveIT extends Live {
    enum Stage {
        ACTIVE(42), CLOSED(59);
        @EnumValue(valueStore=true) final int number;
        Stage(int number){this.number=number;}
    }
    public static class Label implements TypeHandler<String> {
        public Object setParameter(String field,String value) { return "saved:"+value; }
        public String getResult(Object value) { return value.toString().substring("saved:".length()); }
    }
    @CollectionName(value="mp_it_placeholder",database="current")
    public static class Mapped {
        @ID public String id;
        @CollectionField(exist=false) public String ignored;
        @CollectionField(ignoreNull=false) public String retained;
        @CollectionField(ignoreNull=true) public String skipped;
        @CollectionField(isObjectId=true) public String owner;
        @CollectionField(typeHandler=Label.class) public String label;
        public Stage stage;
    }

    @CollectionName("mp_it_placeholder") public static class Extra {
        @ID public String id;
        @FieldBind(type="area",target="region") public String code;
        public String region;
        @ExtraFields(mapType=TreeMap.class,ignoredFields="internal",underlineToCamel=true)
        public Map<String,Object> more;
    }

    @CollectionName("mp_it_placeholder") public static class Target {
        @ID public String id;
        public String tag;
    }
    @CollectionName("mp_it_placeholder") public static class Reference {
        @ID public String id;
        @DBRef(db="",autoConvertObjectId=true) public Target linked;
    }

    @CollectionName("mp_it_placeholder") public static class Soft {
        @ID public String id;
        @CollectionLogic(value="7",delval="9",delType=LogicDataType.INTEGER) public Integer hidden;
    }

    public static class Mask implements DesensitizationHandler {
        public String desensitized(Field field,Object value,int start,int end,DesensitizationTypeEnum type) {
            assertEquals(DesensitizationTypeEnum.CUSTOM,type);
            assertEquals("mask",field.getName());
            String text=value.toString();
            return text.substring(0,start)+"#".repeat(end-start)+text.substring(end);
        }
    }

    // The annotation strings select this JVM's ephemeral key pair. No secret material is persisted.
    public static class LocalCipher implements Encryptor {
        static final KeyPair pair;
        static {
            try {
                var generator=KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                pair=generator.generateKeyPair();
            } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
        }
        public String encrypt(String value,String key,String publicKey) throws Exception {
            assertEquals("local",key);
            assertEquals("mp-public",publicKey);
            Cipher enc=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            enc.init(Cipher.ENCRYPT_MODE,pair.getPublic());
            return Base64.getEncoder().encodeToString(enc.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        }
        public String decrypt(String value,String key,String privateKey) throws Exception {
            assertEquals("local",key);
            assertEquals("mp-private",privateKey);
            Cipher dec=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            dec.init(Cipher.DECRYPT_MODE,pair.getPrivate());
            return new String(dec.doFinal(Base64.getDecoder().decode(value)),StandardCharsets.UTF_8);
        }
    }

    @CollectionName("mp_it_placeholder") public static class Protected {
        @ID public String id;
        @Desensitization(desensitizationHandler=Mask.class,startInclude=1,endExclude=4) public String mask;
        @FieldEncrypt(algorithm=AlgorithmEnum.BASE64,findDecrypt=false) public String encoded;
        @FieldEncrypt(algorithm=AlgorithmEnum.RSA,key="local",publicKey="mp-public",privateKey="mp-private",encryptor=LocalCipher.class)
        public String secret;
    }

    @TestFactory List<DynamicTest> mappings() {
        return List.of(
            test("mapped",api(CollectionName.class,"database"),this::mapped),
            test("extra",api(ExtraFields.class,"ignoredFields"),this::extra),
            test("reference",api(DBRef.class,"autoConvertObjectId"),this::reference),
            test("privacy",api(FieldEncrypt.class,"algorithm"),this::privacy),
            test("logical",api(CollectionLogic.class,"delType"),this::logic),
            test("queryOperator",api(QueryOperatorEnum.class,"getQueryOperator",String.class),this::operators),
            test("aggregateOption",api(AggregateOptionsEnum.class,"getByOptions",String.class),this::aggregate),
            test("onRollback",api(MongoTransactional.class,"rollbackFor"),()->transaction(false)),
            test("onCommit",api(MongoTransactional.class,"noRollbackFor"),()->transaction(true)),
            test("preference",api(MongoReadPreference.class,"maxStaleness"),this::preference));
    }

    void mark(Class<?> type,String fields) {
        for (var field:fields.split(" ")) cover(api(type,field));
    }

    void mapped() {
        var original=AnnotationOperate.getAnnotationHandler();
        AnnotationOperate.setAnnotationHandler(new AnnotationHandler(){
            @Override @SuppressWarnings("unchecked")
            public <T,R> R getProperty(T obj, Function<? super T,? extends R> fn) {
                R v=original.getProperty(obj,fn);
                return "current".equals(v)?(R)db.getName():v;
            }
        });
        try {
            assertEquals(name,AnnotationOperate.getCollectionName(Mapped.class));
            assertEquals(db.getName(),AnnotationOperate.getDatabase(Mapped.class));
            var items=bind(Mapped.class);
            var value=new Mapped();
            value.id="mapped";
            value.ignored="ignored";
            value.label="label";
            value.owner=new ObjectId().toHexString();
            value.stage=Stage.CLOSED;
            assertTrue(items.save(value));
            var expected=new Document("_id","mapped").append("owner",new ObjectId(value.owner))
                    .append("label","saved:label").append("retained",null).append("stage",59);
            assertEquals(expected,wire("insert").getList("documents",Document.class).get(0));
            assertEquals(expected,raw.find(new Document("_id","mapped")).first());
            var back=items.getById("mapped");
            assertEquals(value.label,back.label);
            assertEquals(value.owner,back.owner);
            assertEquals(Stage.CLOSED,back.stage);
            assertNull(back.ignored);
            mark(CollectionField.class,"ignoreNull typeHandler exist isObjectId");
            mark(CollectionName.class,"value");
            mark(EnumValue.class,"valueStore");
            cover(api(AnnotationOperate.class,"getCollectionName",Class.class));
            cover(api(AnnotationOperate.class,"getDatabase",Class.class));
        } finally { AnnotationOperate.setAnnotationHandler(original); }
    }

    void extra() {
        var data=new Document("_id","extra").append("code","03").append("internal",4).append("city_code",22);
        raw.insertOne(data);
        var handler=new FieldBindHandler((bind,source,target)->{
            assertEquals("area",bind.type());
            assertEquals("region",target.getName());
            target.setValue(bind.type()+":"+source);
        });
        HandlerCache.addReadHandler(handler);
        try {
            var back=bind(Extra.class).getById("extra");
            assertEquals("area:03",back.region);
            assertEquals(TreeMap.class,back.more.getClass());
            assertEquals(Map.of("cityCode",22),back.more);
            assertEquals(data,raw.find(new Document("_id","extra")).first());
            wire("find");
            mark(ExtraFields.class,"mapType underlineToCamel");
            mark(FieldBind.class,"type target");
            cover(api(HandlerCache.class,"addReadHandler",ReadHandler.class));
        } finally { HandlerCache.getReadHandler().remove(handler); }
    }

    void reference() {
        var old=PropertyCache.autoConvertObjectId;
        var original=AnnotationOperate.getAnnotationHandler();
        try {
            PropertyCache.autoConvertObjectId=false;
            MongoPlusRegistry.register(MongoPlusClient.class,base.getMongoPlusClient());
            // A null database at the target allows DBRef.db to choose the default database.
            AnnotationOperate.setAnnotationHandler(new AnnotationHandler(){
                @Override public <T,R> R getProperty(T obj, Function<? super T,? extends R> fn) {
                    R v=original.getProperty(obj,fn);
                    return "".equals(v)?null:v;
                }
            });
            var value=new Target();
            ObjectId id=new ObjectId();
            value.id=id.toHexString();
            value.tag="linked";
            var doc=new Document("_id",id).append("tag",value.tag);
            raw.insertOne(doc);
            reset();
            var reference=new Reference();
            reference.id="ref";
            reference.linked=value;
            var refs=bind(Reference.class);
            assertTrue(refs.save(reference));
            var sent=wire("insert").getList("documents",Document.class).get(0).get("linked",Document.class);
            assertEquals(new Document("$ref",name).append("$id",id),sent);
            var stored=raw.find(new Document("_id","ref")).first();
            assertEquals(new com.mongodb.DBRef(name,id),stored.get("linked"));
            var actual=refs.getById("ref");
            assertEquals(doc.get("tag"),actual.linked.tag);
            assertEquals(value.id,actual.linked.id);
            mark(DBRef.class,"db");
        } finally { PropertyCache.autoConvertObjectId=old; AnnotationOperate.setAnnotationHandler(original); }
    }

    void privacy() throws Exception {
        var value=new Protected();
        value.id="privacy";
        value.mask="abcdef";
        value.encoded="visible";
        value.secret="private";
        var rows=bind(Protected.class);
        assertTrue(rows.save(value));
        var doc=raw.find(new Document("_id",value.id)).first();
        assertEquals(doc,wire("insert").getList("documents",Document.class).get(0));
        assertEquals("abcdef",doc.get("mask"));
        assertEquals("dmlzaWJsZQ==",doc.get("encoded"));
        assertNotEquals(value.secret,doc.get("secret"));
        var back=rows.getById(value.id);
        assertEquals("a###ef",back.mask);
        assertEquals("dmlzaWJsZQ==",back.encoded);
        assertEquals(value.secret,back.secret);
        mark(Desensitization.class,"type startInclude endExclude desensitizationHandler");
        mark(FieldEncrypt.class,"findDecrypt key publicKey privateKey encryptor");
    }

    void logic() throws Exception {
        String initial=name;
        var first=raw;
        var policy=new LogicProperty();
        policy.setOpen(true);
        policy.setAutoFill(true);
        var chain=List.copyOf(InterceptorChain.getInterceptors());
        var old=LogicManager.logicProperty;
        var open=LogicManager.open;
        try {
            name=initial+"_logic";
            raw=create(name);
            Configuration.builder().logic(policy).setLogicFiled(Soft.class);
            var soft=bind(Soft.class);
            var entity=new Soft();
            entity.id="soft";
            assertTrue(soft.save(entity));
            var filter=new Document("_id",entity.id);
            assertEquals(7,raw.find(filter).first().get("hidden"));
            assertTrue(soft.removeById(entity.id));
            assertEquals(9,raw.find(filter).first().get("hidden"));
            assertNull(soft.getById(entity.id));
            wire("update");
            mark(CollectionLogic.class,"value delval");
        } finally {
            name=initial;
            raw=first;
            LogicManager.open=open;
            LogicManager.logicProperty=old;
            LogicManager.logicDeleteResultHashMap.remove(Soft.class);
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(chain);
        }
    }

    void operators() {
        String token=SpecialConditionEnum.EQ.getSubCondition();
        var op=QueryOperatorEnum.getQueryOperator(token);
        assertEquals(QueryOperatorEnum.EQ,op);
        assertTrue(QueryOperatorEnum.isQueryOperator(token));
        assertNull(QueryOperatorEnum.getQueryOperator("missing"));
        var q=new QueryWrapper<Row>();
        q.addConditionMetaObject(q.getBaseCondition(token,Row::getScore,3));
        var found=mapper.list(q,Document.class);
        var filter=new Document("score",new Document(op.getOperatorValue(),3));
        assertEquals(filter,wire("find").get("filter"));
        assertEquals(raw.find(Document.parse("{score:{$eq:3}}")).into(new ArrayList<>()),found);
        assertFalse(QueryOperatorEnum.isQueryOperator(UpdateConditionEnum.INC.getSubCondition()));
        assertEquals("inc",UpdateConditionEnum.INC.getSubCondition());
        var row=CrudLiveIT.row("increment",10);
        assertTrue(mapper.save(row));
        assertTrue(mapper.update(new UpdateWrapper<Row>().eq("_id",row.id).inc(Row::getScore,20)));
        assertEquals(Document.parse("{$inc:{score:20}}"),wire("update").getList("updates",Document.class).get(0).get("u"));
        assertEquals(30,raw.find(new Document("_id",row.id)).first().get("score"));
        mark(QueryOperatorEnum.class,"getOperatorValue");
        cover(api(QueryOperatorEnum.class,"isQueryOperator",String.class));
        mark(UpdateConditionEnum.class,"getSubCondition");
        mark(SpecialConditionEnum.class,"getSubCondition");
    }

    void aggregate() {
        var events=new ArrayList<ExecuteMethodEnum>();
        var original=List.copyOf(InterceptorChain.getInterceptors());
        InterceptorChain.addInterceptor(new Interceptor(){
            public void beforeExecute(ExecuteMethodEnum op,Object[] args,com.mongodb.client.MongoCollection<Document> c) {
                events.add(op);
            }
        });
        try {
            var result=mapper.list(new AggregateWrapper().limit(1).allowDiskUse(true),Document.class);
            var sent=wire("aggregate");
            assertEquals(List.of(ExecuteMethodEnum.getMethod("executeAggregate")),events);
            assertEquals(CommandOperate.AGGREGATE,CommandOperate.getCommandOperate(sent.keySet().iterator().next()));
            assertEquals(List.of(new Document("$limit",1)),sent.get("pipeline"));
            assertEquals(true,sent.get("allowDiskUse"));
            assertEquals(AggregateOptionsEnum.ALLOW_DISK_USE,AggregateOptionsEnum.getByOptions("allowDiskUse"));
            assertNull(AggregateOptionsEnum.getByOptions("unknown"));
            assertNull(CommandOperate.getCommandOperate("unknown"));
            assertNull(ExecuteMethodEnum.getMethod("unknown"));
            assertEquals(raw.aggregate(List.of(new Document("$limit",1))).allowDiskUse(true).into(new ArrayList<>()),result);
            cover(api(CommandOperate.class,"getCommandOperate",String.class));
            cover(api(ExecuteMethodEnum.class,"getMethod",String.class));
        } finally { InterceptorChain.getInterceptors().clear(); InterceptorChain.addInterceptors(original); }
    }

    @MongoTransactional(readConcern=ReadConcernEnum.MAJORITY,writeConcern=WriteConcernEnum.MAJORITY,
            causallyConsistent=false,snapshot=false,maxCommitTimeMS=8,timeUnit=TimeUnit.SECONDS,
            rollbackFor=IllegalStateException.class,noRollbackFor=IllegalArgumentException.class,
            preference=@MongoReadPreference(preferenceEnum=ReadPreferenceEnum.PRIMARY))
    public void txPolicy() {}

    @MongoTransactional(preference=@MongoReadPreference(preferenceEnum=ReadPreferenceEnum.SECONDARY_PREFERRED,
            maxStaleness=2,timeUnit=TimeUnit.MINUTES))
    public void readPolicy() {}

    void probe() {
        var hello=db.runCommand(new Document("hello",1));
        boolean router="isdbgrid".equals(hello.get("msg"));
        assumeTrue((router || hello.containsKey("setName")) && hello.containsKey("logicalSessionTimeoutMinutes")
                && hello.getInteger("maxWireVersion",0)>=(router?8:7),"NOT_RUN transaction topology");
        try (var session=base.getMongoPlusClient().getMongoClient().startSession()) {
            session.startTransaction();
            try {assertNotNull(raw.find(session).first());}
            finally {if (session.hasActiveTransaction()) session.abortTransaction();}
        } catch (MongoCommandException ex) {
            if (!Set.of(13,20,263,303).contains(ex.getCode())) throw ex;
            assumeTrue(false,"NOT_RUN transaction probe code "+ex.getCode());
        }
        reset();
    }
    void preference() throws Exception {
        probe();
        var policy=getClass().getMethod("readPolicy").getAnnotation(MongoTransactional.class);
        try (var session=MongoTransactionalManager.getTransaction(policy)) {
            var preference=session.getOptions().getDefaultTransactionOptions().getReadPreference();
            assertEquals(ReadPreference.secondaryPreferred(2,TimeUnit.MINUTES),preference);
            var actual=base.getMongoPlusClient().getCollection(Row.class).withReadPreference(preference)
                    .find(session,new Document("_id","r2")).first();
            assertEquals(mapper.list(new QueryWrapper<Row>().eq("_id","r2"),Document.class),List.of(actual));
            wire("find");
            mark(MongoReadPreference.class,"preferenceEnum timeUnit");
            mark(MongoTransactional.class,"preference");
        }
    }

    void transaction(boolean commit) throws Throwable {
        probe();
        var policy=getClass().getMethod("txPolicy").getAnnotation(MongoTransactional.class);
        String id=commit?"kept":"undone";
        var filter=new Document("_id",id);
        ThrowableSupplier<Object> write=()->{
            var options=MongoTransactionalManager.getTransaction().getOptions();
            assertEquals(false,options.isCausallyConsistent());
            assertEquals(false,options.isSnapshot());
            assertTrue(mapper.save(CrudLiveIT.row(id,6)));
            assertNull(raw.find(filter).first());
            assertEquals("majority",wire("insert").get("readConcern",Document.class).get("level"));
            if (commit) throw new IllegalArgumentException("keep");
            throw new IllegalStateException("undo");
        };
        var exception=assertThrows(RuntimeException.class,()->new TransactionHandler().transaction(write,policy));
        assertEquals(commit?IllegalArgumentException.class:IllegalStateException.class,exception.getClass());
        assertTrue(success.contains(commit?"commitTransaction":"abortTransaction"));
        if (commit) {
            var finish=commands.stream().filter(d->d.containsKey("commitTransaction")).findFirst().orElseThrow();
            assertEquals("majority",finish.get("writeConcern",Document.class).get("w"));
            assertEquals(8000,((Number)finish.get("maxTimeMS")).intValue());
            mark(MongoTransactional.class,"writeConcern maxCommitTimeMS timeUnit");
        }
        assertEquals(commit?ReadLiveIT.document(CrudLiveIT.row(id,6)):null,raw.find(filter).first());
        mark(MongoTransactional.class,"causallyConsistent snapshot readConcern");
        cover(api(TransactionHandler.class,"transaction",ThrowableSupplier.class,MongoTransactional.class));
    }
    @CollectionName("mp_it_placeholder")
    public static class Filled {
        @ID public String id;
        @CollectionField(fill=FieldFill.INSERT_UPDATE) public String audit;
        @CollectionField(fill=FieldFill.INSERT_UPDATE) public String trace;
        public String ordinary;
        public String getAudit() { return audit; }
        public String getTrace() { return trace; }
        public String getOrdinary() { return ordinary; }
    }

    @TestFactory List<DynamicTest> fillAndDeletion() {
        var tests=new ArrayList<DynamicTest>();
        for (var m:methods(AutoFillMetaObject.class,"fillValue forceFillValue"))
            tests.add(test(key(m),m,()->fill(m)));
        tests.add(test("transferFields",api(AutoFillMetaObject.class,"getAllFillFieldAndClear",Document.class),()->{
            var metadata=new AutoFillMetaObject();
            assertTrue(metadata.isEmpty());
            metadata.skipCurrentWriteBack();
            metadata.forceFillValue("score",50);
            var fields=new Document();
            metadata.getAllFillFieldAndClear(fields);
            assertTrue(metadata.getAllFillField().isEmpty());
            assertNull(metadata.getTargetObject());
            assertEquals(new Document("score",50),fields);
            String id="transfer";
            assertTrue(mapper.save(CrudLiveIT.row(id,1)));
            var update=new UpdateWrapper<Row>().eq("_id",id).updateCustom(new Document("$set",fields));
            assertTrue(mapper.update(update));
            assertEquals(new Document("$set",fields),wire("update").getList("updates",Document.class).get(0).get("u"));
            assertEquals(50,raw.find(new Document("_id",id)).first().get("score"));
            mark(AutoFillMetaObject.class,"isEmpty skipCurrentWriteBack");
        }));
        for (var type:List.of(LogicDataType.BOOLEAN,LogicDataType.INTEGER,LogicDataType.STRING,LogicDataType.LONG))
            tests.add(test("typedLogic"+type,api(LogicDeleteResult.class,"getLogicDeleteBsonValue"),()->logicalBson(type)));
        return tests;
    }

    void fill(java.lang.reflect.Method method) {
        boolean force=method.getName().startsWith("force");
        boolean lambda=method.getParameterTypes()[0]!=String.class;
        var previous=HandlerCache.metaObjectHandler;
        var items=bind(Filled.class);
        var entity=new Filled();
        entity.id=method.getName()+lambda;
        entity.audit="initial";
        entity.ordinary="constant";
        try {
            Configuration.builder().metaObjectHandler(new MetaObjectHandler() {
                public void insertFill(AutoFillMetaObject meta) { apply(meta,"initial","insert"); }
                public void updateFill(AutoFillMetaObject meta) { apply(meta,"insert","update"); }
                void apply(AutoFillMetaObject meta,String before,String after) {
                    assertFalse(meta.isEmpty());
                    assertTrue(meta.metaObjectExist("audit"));
                    assertTrue(meta.metaObjectExist(Filled::getAudit));
                    assertFalse(meta.metaObjectExist("ordinary"));
                    assertFalse(meta.metaObjectExist(Filled::getOrdinary));
                    assertEquals(before,meta.getMetaObjectValue("audit"));
                    assertEquals(before,meta.getMetaObjectValue(Filled::getAudit));
                    if (force) {
                        if (lambda) meta.forceFillValue(Filled::getAudit,after); else meta.forceFillValue("audit",after);
                    } else {
                        if (lambda) {
                            meta.fillValue(Filled::getAudit,after);
                            meta.fillValue(Filled::getOrdinary,"forbidden");
                        } else {
                            meta.fillValue("audit",after);
                            meta.fillValue("ordinary","forbidden");
                        }
                    }
                    meta.skipCurrentWriteBack();
                    meta.forceFillValue(Filled::getTrace,"stored-"+after);
                    assertEquals(Map.of("audit",after,"trace","stored-"+after),meta.getAllFillField());
                }
            });
            var filter=new Document("_id",entity.id);
            assertTrue(items.save(entity));
            var expected=new Document("_id",entity.id).append("audit","insert").append("trace","stored-insert").append("ordinary","constant");
            assertEquals(expected,wire("insert").getList("documents",Document.class).get(0));
            assertEquals(expected,raw.find(filter).first());
            assertEquals("insert",entity.audit);
            assertNull(entity.trace);
            assertTrue(items.updateById(entity));
            wire("update");
            expected.put("trace","stored-update");
            expected.put("audit","update");
            assertEquals(expected,raw.find(filter).first());
            assertEquals("update",entity.audit);
            assertNull(entity.trace);
            for (var m:methods(AutoFillMetaObject.class,"getMetaObjectValue metaObjectExist isEmpty skipCurrentWriteBack")) cover(m);
        } finally { HandlerCache.metaObjectHandler=previous; }
    }

    void logicalBson(LogicDataType type) {
        var policy=new LogicDeleteResult();
        policy.setLogicDataType(type);
        policy.setLogicDeleteValue("1");
        policy.setLogicNotDeleteValue("0");
        org.bson.BsonValue deleted=switch(type) {
            case BOOLEAN -> org.bson.BsonBoolean.TRUE;
            case INTEGER -> new org.bson.BsonInt32(1);
            case LONG -> new org.bson.BsonInt64(1L);
            default -> new org.bson.BsonString("1");
        };
        org.bson.BsonValue active=switch(type) {
            case BOOLEAN -> org.bson.BsonBoolean.FALSE;
            case INTEGER -> new org.bson.BsonInt32(0);
            case LONG -> new org.bson.BsonInt64(0L);
            default -> new org.bson.BsonString("0");
        };
        assertEquals(deleted,policy.getLogicDeleteBsonValue());
        assertEquals(active,policy.getLogicNotDeleteBsonValue());
        assertEquals(active,policy.getLogicBsonValue(policy.getLogicNotDeleteValue()));
        assertEquals(deleted,policy.getLogicBsonValue(policy.getLogicDeleteValue()));
        var id="typed"+type;
        var filter=new Document("_id",id);
        raw.insertOne(new Document("_id",id).append("deleted",policy.getLogicNotDeleteValue()));
        var bson=raw.withDocumentClass(org.bson.BsonDocument.class);
        assertEquals(active,bson.find(filter).first().get("deleted"));
        var q=new QueryWrapper<Row>().eq("_id",id).eq("deleted",policy.getLogicNotDeleteValue());
        assertEquals(raw.find(filter).into(new ArrayList<>()),mapper.list(q,Document.class));
        var update=new UpdateWrapper<Row>().eq("_id",id).eq("deleted",policy.getLogicNotDeleteValue())
                .set("deleted",policy.getLogicDeleteValue());
        assertTrue(mapper.update(update));
        wire("update");
        assertEquals(deleted,bson.find(filter).first().get("deleted"));
        assertTrue(mapper.list(q,Document.class).isEmpty());
        mark(LogicDeleteResult.class,"getLogicDeleteValue getLogicNotDeleteValue getLogicNotDeleteBsonValue");
        cover(api(LogicDeleteResult.class,"getLogicBsonValue",Object.class));
    }
    @TestFactory List<DynamicTest> fieldMetadata() {
        var tests=new ArrayList<DynamicTest>();
        for (var method:methods(com.mongoplus.mapping.FieldInformation.class,"getValue")) {
            tests.add(test(key(method),method,()->{
                var row=CrudLiveIT.row(method.getParameterCount()==0?"bound":"explicit",2);
                assertTrue(mapper.save(row));
                var metadata=new com.mongoplus.mapping.SimpleFieldInformation<>(row,Row.class.getField("score"));
                var filter=new Document("_id",row.id);
                List<Object> args=method.getParameterCount()==0?List.of():List.of(row);
                assertEquals(raw.find(filter).first().get("score"),invoke(method,metadata,args));
                row.score=64;
                assertTrue(mapper.updateById(row));
                wire("update");
                assertEquals(64,raw.find(filter).first().get("score"));
                assertEquals(raw.find(filter).first().get("score"),invoke(method,metadata,args));
            }));
        }
        return tests;
    }
}
