package com.mongoplus.regression;

import com.mongodb.client.MongoCollection;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.cache.global.*;
import com.mongoplus.config.Configuration;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.domain.SensitiveWordException;
import com.mongoplus.enums.*;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.handlers.*;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.*;
import com.mongoplus.listener.Listener;
import com.mongoplus.manager.*;
import com.mongoplus.model.*;
import com.mongoplus.model.command.CommandStarted;
import com.mongoplus.property.SensitiveWordProperty;
import org.bson.*;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FeatureLiveIT extends Live {
    @CollectionName("mp_it_placeholder")
    public static class Item {
        @ID public String id;
        @Version public Integer revision;
        @CollectionLogic(delType=LogicDataType.INTEGER) public Integer deleted;
        @CollectionField("external_name") public String label;
        @CollectionField(fill=FieldFill.INSERT_UPDATE) public String audit;
        public Instant moment;
        public String getLabel() { return label; }
        public String getAudit() { return audit; }
    }

    @Override void seed() {}

    @TestFactory List<DynamicTest> features() {
        return List.of(
                feature("mapping",api(Configuration.class,"metaObjectHandler",MetaObjectHandler.class),this::mapping),
                feature("lock",api(AdvancedInterceptorChain.class,"addInterceptor",AdvancedInterceptor.class),this::lock),
                feature("logic",api(Configuration.class,"logic",LogicProperty.class),this::logic),
                feature("tenant",api(Configuration.class,"tenantHandler",TenantHandler.class),this::tenant),
                feature("routing",api(Configuration.class,"dynamicCollectionName",DynamicCollectionNameInterceptor.class),this::routing),
                feature("datasource",api(DataSourceManager.class,"changeDataSource",String.class),this::datasource),
                feature("listener",api(Listener.class,"commandStarted",CommandStarted.class),this::listener),
                feature("sensitive",api(SensitiveWordManager.class,"addWordBlacklist",String[].class),this::sensitive));
    }

    DynamicTest feature(String id,Method api,Check check) {
        return test(id,api,()->{
            var original = name;
            var collection = raw;
            var chain = List.copyOf(InterceptorChain.getInterceptors());
            var advanced = List.copyOf(AdvancedInterceptorChain.getInterceptors());
            var handler = HandlerCache.metaObjectHandler;
            var logic = LogicManager.logicProperty;
            var open = LogicManager.open;
            try {
                name += "_"+id;
                raw = create(name);
                reset();
                check.run();
            } finally {
                name = original;
                raw = collection;
                HandlerCache.metaObjectHandler = handler;
                LogicManager.open = open;
                LogicManager.logicProperty = logic;
                LogicManager.logicDeleteResultHashMap.remove(Item.class);
                InterceptorChain.getInterceptors().clear();
                InterceptorChain.addInterceptors(chain);
                AdvancedInterceptorChain.getInterceptors().clear();
                AdvancedInterceptorChain.addInterceptors(advanced);
            }
        });
    }

    void mapping() throws Exception {
        var items = bind(Item.class);
        Configuration.builder().metaObjectHandler(new MetaObjectHandler() {
            public void insertFill(AutoFillMetaObject meta) { meta.forceFillValue(Item::getAudit,"inserted"); }
            public void updateFill(AutoFillMetaObject meta) { meta.forceFillValue(Item::getAudit,"updated"); }
        });
        var item = new Item();
        item.label = "中文";
        item.moment = Instant.parse("2025-01-02T03:04:05.123Z");
        assertTrue(items.save(item));
        wire("insert");
        assertTrue(ObjectId.isValid(item.id));
        var doc = raw.find(new Document("_id",new ObjectId(item.id))).first();
        assertNotNull(doc);
        assertEquals("中文",doc.get("external_name"));
        assertFalse(doc.containsKey("label"));
        assertEquals("inserted",doc.get("audit"));
        assertEquals(Date.from(item.moment),doc.get("moment"));
        item.label = "changed";
        assertTrue(items.updateById(item));
        wire("update");
        assertEquals("updated",raw.find().first().get("audit"));
        var back = items.one(new QueryWrapper<Item>().eq(Item::getLabel,"changed"));
        assertEquals(item.id,back.id);
        assertEquals(item.moment,back.moment);
        assertEquals(item.label,back.label);
        assertEquals("external_name", Item.class.getField("label").getAnnotation(CollectionField.class).value());
        assertEquals(FieldFill.INSERT_UPDATE, Item.class.getField("audit").getAnnotation(CollectionField.class).fill());
        var id = Item.class.getField("id").getAnnotation(ID.class);
        assertEquals(IdTypeEnum.OBJECT_ID,id.type());
        assertFalse(id.saveField());
        assertFalse(doc.containsKey("id"));
        cover(api(ID.class,"type"));
        cover(api(ID.class,"saveField"));
        cover(api(CollectionField.class,"value"));
        cover(api(CollectionField.class,"fill"));
    }

    void lock() {
        var items = bind(Item.class);
        AdvancedInterceptorChain.addInterceptor(new OptimisticLockerInterceptor());
        var item = new Item();
        item.id = "versioned";
        items.save(item);
        assertEquals(0,raw.find().first().get("revision"));
        var a = items.getById(item.id);
        var b = items.getById(item.id);
        a.label = "winner";
        b.label = "stale";
        assertTrue(items.updateById(a));
        assertFalse(items.updateById(b));
        assertTrue(wire("update").getList("updates",Document.class).get(0).get("q",Document.class).containsKey("revision"));
        assertEquals(new Document("_id",item.id).append("external_name","winner").append("revision",1),raw.find().first());
    }

    void logic() {
        var items = bind(Item.class);
        var policy = new LogicProperty();
        policy.setOpen(true);
        policy.setAutoFill(true);
        Configuration.builder().logic(policy).setLogicFiled(Item.class);
        var item = new Item();
        item.id = "logical";
        items.save(item);
        assertEquals(0,raw.find().first().get("deleted"));
        assertEquals(1,items.count());
        assertTrue(items.removeById(item.id));
        wire("update");
        assertFalse(success.contains("delete"));
        assertEquals(new Document("_id",item.id).append("deleted",1),raw.find().first());
        assertTrue(items.list().isEmpty());
        assertEquals(1,LogicManager.withoutLogic(()->items.list()).size());
        cover(api(LogicManager.class,"withoutLogic",java.util.function.Supplier.class));
        cover(api(Configuration.class,"setLogicFiled",Class[].class));
    }

    void tenant() {
        var rows = bind(Row.class);
        raw.insertOne(new Document("_id","foreign").append("tenant_id","B").append("score",1));
        Configuration.builder().tenantHandler(()->new BsonString("A"));
        assertTrue(rows.save(CrudLiveIT.row("mine",1)));
        assertEquals("A",raw.find(new Document("_id","mine")).first().get("tenant_id"));
        assertTrue(rows.update(new UpdateWrapper<Row>().eq(Row::getScore,1).inc(Row::getScore,2)));
        assertTrue(wire("update").toJson().contains("tenant_id"));
        assertEquals(1,raw.find(new Document("_id","foreign")).first().get("score"));
        assertEquals(3,raw.find(new Document("_id","mine")).first().get("score"));
        assertEquals(List.of("mine"),rows.list().stream().map(Row::getId).toList());
        assertEquals(1,rows.count());
        cover(api(TenantInterceptor.class,"executeCount",com.mongodb.BasicDBObject.class,
                com.mongodb.client.model.CountOptions.class,MongoCollection.class));
        assertEquals(1,rows.count(new QueryWrapper<Row>().gte(Row::getScore,1)));
        assertEquals(1,raw.countDocuments(new Document("tenant_id","A")));
    }

    void routing() throws Exception {
        var target = create(name+"_target");
        var rows = bind(Row.class);
        var order = new ArrayList<String>();
        InterceptorChain.addInterceptor(new Interceptor() {
            public int order() { return 1; }
            public void beforeExecute(ExecuteMethodEnum op,Object[] args,MongoCollection<Document> c) {
                order.add(c.getNamespace().getCollectionName());
            }
        });
        Configuration.builder().dynamicCollectionName(new DynamicCollectionNameInterceptor((op,args,ns)->{
            order.add("redirect");
            return target.getNamespace().getCollectionName();
        },base.getMongoPlusClient()));
        assertTrue(rows.save(CrudLiveIT.row("moved",7)));
        assertEquals(List.of(name,"redirect"),order);
        assertEquals(target.getNamespace().getCollectionName(),wire("insert").get("insert"));
        assertEquals(0,raw.countDocuments());
        assertEquals(ReadLiveIT.document(CrudLiveIT.row("moved",7)),target.find().first());
    }

    void listener() {
        var rows = bind(Row.class);
        rows.save(CrudLiveIT.row("events",4));
        assertEquals(List.of("insert"),success);
        assertEquals(raw.find().first(),wire("insert").getList("documents",Document.class).get(0));
        assertEquals(List.of("insert","find"),success);
    }

    void datasource() {
        var factory = MongoClientFactory.getInstance();
        var manager = new DataSourceManager(base.getMongoPlusClient(),factory);
        var config = new BaseProperty();
        config.setHost((String)settings.get("host"));
        config.setDatabase(db.getName());
        config.setUsername((String)settings.get("username"));
        config.setPassword(settings.get("password").toString());
        config.setSrv((Boolean)settings.get("srv"));
        config.setSsl((Boolean)settings.get("ssl"));
        config.setConnectTimeoutMS((Integer)settings.get("connect-timeout-ms"));
        config.setServerSelectionTimeoutMS((Integer)settings.get("server-selection-timeout-ms"));
        config.setZlibCompressionLevel((Integer)settings.get("zlib-compression-level"));
        config.setCompressors((String)settings.get("compressors"));
        String source = name+"_second";
        var rows = bind(Row.class);
        rows.save(CrudLiveIT.row("primary",1));
        String first = clusters.get(0);
        manager.appendTempDataSource(source,config,false);
        try {
            manager.changeDataSource(source);
            assertEquals(source,manager.currentDataSourceName());
            awaitReady(factory.getMongoClient(source).getDatabase(db.getName()));
            int beforeSecondary=clusters.size();
            assertTrue(rows.save(CrudLiveIT.row("secondary",2)));
            assertNotEquals(first,clusters.get(beforeSecondary));
            cover(api(DataSourceManager.class,"appendTempDataSource",String.class,BaseProperty.class,boolean.class));
            cover(api(DataSourceManager.class,"currentDataSourceName"));
            manager.clearDataSource();
            assertEquals(2,rows.getById("secondary").score);
            assertEquals(first,clusters.get(beforeSecondary+1));
            cover(api(DataSourceManager.class,"clearDataSource"));
            assertEquals(2,raw.countDocuments());
        } finally {
            manager.clearDataSource();
            factory.getMongoClientMap().remove(source).close();
            DataSourceNameCache.getBasePropertyMap().remove(source);
            base.getMongoPlusClient().getCollectionManagers().remove(source);
        }
    }

    void sensitive() throws Exception {
        var rows = bind(Row.class);
        var options = new SensitiveWordProperty();
        options.setSensitiveType(SensitiveType.GLOBAL);
        var words = new SensitiveWordManager(options);
        assertEquals(SensitiveType.GLOBAL,words.getSensitiveType());
        cover(api(SensitiveWordManager.class,"getSensitiveType"));
        words.addWordBlacklist("mpforbiddenword");
        var row = CrudLiveIT.row("moderated",1);
        row.tag = "mpforbiddenword";
        assertThrows(SensitiveWordException.class,()->rows.save(row));
        assertEquals(0,raw.countDocuments());
        assertThrows(SensitiveWordException.class,()->words.handler(row.tag));
        assertThrows(SensitiveWordException.class,()->words.handler("tag",row.tag));
        assertEquals(row.tag,words.sensitiveWordBs().findFirst(row.tag));
        String masked=words.replace(row.tag);
        assertFalse(masked.contains(row.tag));
        var redacted = CrudLiveIT.row("redacted",2);
        redacted.tag=masked;
        assertTrue(rows.save(redacted));
        assertEquals(masked,raw.find(new Document("_id","redacted")).first().get("tag"));
        cover(api(SensitiveWordManager.class,"handler",String.class));
        cover(api(SensitiveWordManager.class,"handler",String.class,String.class));
        cover(api(SensitiveWordManager.class,"sensitiveWordBs"));
        cover(api(SensitiveWordManager.class,"replace",String.class));
        words.removeSensitiveWord("mpforbiddenword");
        cover(api(SensitiveWordManager.class,"removeSensitiveWord",String[].class));
        assertTrue(rows.save(row));
        wire("insert");
        assertEquals(ReadLiveIT.document(row),raw.find(new Document("_id",row.id)).first());
        for (var param:List.of(String[].class,Collection.class,java.nio.file.Path.class)) {
            String token="forbiddentesttoken";
            var file=java.nio.file.Files.createTempFile(dir,"words-",".txt");
            try {
                java.nio.file.Files.writeString(file,token);
                Object arg=param==String[].class?new String[]{token}:param==Collection.class?List.of(token):file;
                var entry = CrudLiveIT.row(param.getSimpleName(),3);
                entry.tag=token;
                var type=SensitiveWordManager.class;
                var add=api(type,param==java.nio.file.Path.class?"addWordBlackList":"addWordBlacklist",param);
                add.invoke(words,arg);
                assertThrows(SensitiveWordException.class,()->rows.save(entry));
                assertNull(raw.find(new Document("_id",entry.id)).first());
                var allow=api(type,"addSensitiveWordAllow",param);
                allow.invoke(words,arg);
                assertTrue(rows.save(entry));
                assertEquals(ReadLiveIT.document(entry),raw.find(new Document("_id",entry.id)).first());
                var forbid=api(type,"removeSensitiveWordAllow",param);
                forbid.invoke(words,arg);
                entry.id+="Again";
                assertThrows(SensitiveWordException.class,()->rows.save(entry));
                assertNull(raw.find(new Document("_id",entry.id)).first());
                var remove=api(type,"removeSensitiveWord",param);
                remove.invoke(words,arg);
                assertTrue(rows.save(entry));
                assertEquals(ReadLiveIT.document(entry),raw.find(new Document("_id",entry.id)).first());
                for (var m:List.of(add,allow,forbid,remove)) cover(m);
            } finally { java.nio.file.Files.deleteIfExists(file); }
        }
    }
}
