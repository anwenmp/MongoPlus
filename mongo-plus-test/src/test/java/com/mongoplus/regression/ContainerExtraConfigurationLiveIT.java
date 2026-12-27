package com.mongoplus.regression;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.MongoNamespace;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.aware.Aware;
import com.mongoplus.aware.MongoAwareUtils;
import com.mongoplus.aware.impl.NamespaceAware;
import com.mongoplus.cache.codec.MongoPlusCodecCache;
import com.mongoplus.cache.global.*;
import com.mongoplus.codecs.MongoPlusCodec;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.config.Configuration;
import com.mongoplus.conn.CollectionManager;
import com.mongoplus.enums.*;
import com.mongoplus.execute.ExecutorFactory;
import com.mongoplus.execute.instance.DefaultExecute;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.handlers.IdGenerateHandler;
import com.mongoplus.handlers.collection.AnnotationHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.handlers.write.MultipleWriteHandler;
import com.mongoplus.interceptor.*;
import com.mongoplus.interceptor.business.*;
import com.mongoplus.listener.Listener;
import com.mongoplus.listener.business.BlockAttackInnerListener;
import com.mongoplus.listener.business.LogListener;
import com.mongoplus.manager.*;
import com.mongoplus.mapper.*;
import com.mongoplus.mapping.*;
import com.mongoplus.model.*;
import com.mongoplus.model.command.*;
import com.mongoplus.property.*;
import com.mongoplus.strategy.conversion.ConversionStrategy;
import com.mongoplus.toolkit.ObjectIdUtil;
import com.mongoplus.toolkit.UrlJoint;
import org.bson.*;
import org.bson.codecs.*;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;

import java.io.*;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class ContainerExtraConfigurationLiveIT extends Live {
    static Method config(String name,Class<?>... types) {
        return api(Configuration.class,name,types);
    }

    private void validate(BaseMapper mapped) {
        assertEquals(raw.getNamespace(),mapped.getMongoPlusClient().getCollection(Row.class).getNamespace());
        awaitReady(mapped.getMongoPlusClient().getMongoClient().getDatabase(db.getName()));
        var actual=mapped.list(new QueryWrapper<Row>().eq(Row::getScore,3),Row.class,Document.class);
        wire("find");
        var expected=raw.find(new Document("score",3)).into(new ArrayList<>());
        assertEquals(List.of(data().get(2)),expected);
        assertEquals(expected,actual);
    }

    private void isolated(Check check) throws Throwable {
        var clients=new LinkedHashMap<>(MongoClientFactory.getInstance().getMongoClientMap());
        var properties=new HashMap<>(DataSourceNameCache.getBasePropertyMap());
        var cached=MongoPlusClientCache.mongoPlusClient;
        var ids=HandlerCache.idGenerateHandler;
        var simple=SimpleCache.getSimpleTypeHolder();
        var prior=List.copyOf(InterceptorChain.getInterceptors());
        var advanced=List.copyOf(AdvancedInterceptorChain.getInterceptors());
        var listeners=List.copyOf(ListenerCache.listeners);
        var oldOrder=OrderCache.LOG_ORDER;
        var oldBlock=OrderCache.BLOCK_ATTACK_INNER_ORDER;
        try {
            check.run();
        } finally {
            DataSourceNameCache.clear();
            var current=MongoClientFactory.getInstance().getMongoClientMap();
            for (var client:new HashSet<>(current.values())) if (!clients.containsValue(client)) client.close();
            current.clear();
            current.putAll(clients);
            DataSourceNameCache.getBasePropertyMap().clear();
            DataSourceNameCache.getBasePropertyMap().putAll(properties);
            MongoPlusClientCache.mongoPlusClient=cached;
            HandlerCache.idGenerateHandler=ids;
            SimpleCache.setSimpleTypeHolder(simple);
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(prior);
            AdvancedInterceptorChain.getInterceptors().clear();
            AdvancedInterceptorChain.addInterceptors(advanced);
            ListenerCache.listeners=new ArrayList<>(listeners);
            OrderCache.LOG_ORDER=oldOrder;
            OrderCache.BLOCK_ATTACK_INNER_ORDER=oldBlock;
        }
    }

    DynamicTest check(Method method, Check step) {
        return test(key(method),method,()->isolated(step));
    }

    private Configuration configured() {
        return Configuration.builder().mongoClient(base.getMongoPlusClient().getMongoClient()).database(db.getName());
    }

    @TestFactory List<DynamicTest> clients() {
        var result=new ArrayList<DynamicTest>();
        for (Method m:methods(Configuration.class,"connection dataSource initMongoPlusClient getBaseMapper")) {
            result.add(check(m,()->{
                var client=base.getMongoPlusClient().getMongoClient();
                var props=base.getMongoPlusClient().getBaseProperty();
                var c=Configuration.builder();
                boolean handler=m.getParameterCount()>0;
                switch (m.getName()) {
                    case "connection" -> {
                        String u=props.getUsername(), p=props.getPassword();
                        var joint=new UrlJoint(props);
                        String url=joint.jointMongoUrl();
                        assertTrue(url.equals(joint.jointMongoUrl()),"URI builder retains previous connection state");
                        if (m.getParameterTypes()[0]==String.class) c.connection(url).database(db.getName());
                        else c.connection(props);
                        var mapped=c.getBaseMapper();
                        validate(mapped);
                        assertTrue(Objects.equals(u,props.getUsername())&&Objects.equals(p,props.getPassword()),"Credentials mutated");
                        assertSame(mapped.getMongoPlusClient(),c.getMongoPlusClient());
                        cover(api(UrlJoint.class,"jointMongoUrl"));
                    }
                    case "initMongoPlusClient" -> {
                        var plus=switch (m.getParameterCount()) {
                            case 0 -> c.mongoClient(client).database(db.getName()).initMongoPlusClient();
                            case 1 -> c.initMongoPlusClient(props);
                            default -> c.initMongoPlusClient(client,props);
                        };
                        assertEquals(db.getName(),plus.getDatabase(Row.class));
                        validate(new DefaultBaseMapperImpl(plus,new MappingMongoConverter()));
                    }
                    case "getBaseMapper" -> {
                        c.mongoClient(client).database(db.getName());
                        var defaultConverter=new MappingMongoConverter();
                        var requested=new MappingMongoConverter();
                        c.mongoConverter(defaultConverter);
                        var mapped=handler?c.getBaseMapper(requested):c.getBaseMapper();
                        assertSame(handler?requested:defaultConverter,mapped.getMongoConverter());
                        validate(mapped);
                        cover(config("builder"));
                        cover(config("mongoConverter",MongoConverter.class));
                        cover(config("database",String.class));
                        cover(config("mongoClient",MongoClient.class));
                    }
                    case "dataSource" -> {
                        String alias=name+"_route";
                        c.mongoClient(client).database(db.getName());
                        if (m.getParameterCount()==2) c.dataSource(alias,props);
                        else c.dataSource(alias,client,props);
                        var manager=c.getDataSourceManager();
                        var plus=c.getMongoPlusClient();
                        var mapped=c.getBaseMapper();
                        manager.changeDataSource(alias);
                        assertEquals(alias,manager.currentDataSourceName());
                        assertSame(plus,mapped.getMongoPlusClient());
                        assertEquals(m.getParameterCount()==3,plus.getMongoClient()==client);
                        validate(mapped);
                        manager.clearDataSource();
                        assertSame(client,plus.getMongoClient());
                        cover(config("getMongoPlusClient"));
                        cover(config("getDataSourceManager"));
                    }
                }
            }));
        }
        result.add(check(config("setOtherDataSource",Map.class),()->{
            var actual=base.getMongoPlusClient().getMongoClient();
            var config=configured();
            var original=config.getMongoPlusClient();
            var inputs=new HashMap<String,MongoClient>();
            inputs.put("master",actual);
            config.setOtherDataSource(inputs);
            assertSame(actual,MongoClientFactory.getInstance().getMongoClient());
            assertNotSame(original,config.getMongoPlusClient());
            validate(config.getBaseMapper());
        }));
        result.add(check(config("getExecutorFactory"),()->{
            var factory=Configuration.getExecutorFactory();
            var resultSet=factory.getExecute().executeQuery(new Document("score",3),null,null,Document.class,raw)
                    .into(new ArrayList<>());
            wire("find");
            assertEquals(List.of(data().get(2)),resultSet);
            assertEquals(raw.find(new Document("score",3)).into(new ArrayList<>()),resultSet);
            cover(api(ExecutorFactory.class,"getExecute"));
        }));
        result.add(check(config("codec",MongoPlusCodec[].class),this::codec));
        result.add(check(config("banner",boolean.class),this::banner));
        return result;
    }

    record Encoded(String text) {}
    static class Encoder implements MongoPlusCodec<Encoded> {
        public Class<Encoded> getEncoderClass() {return Encoded.class;}
        public Encoded decode(BsonReader r, DecoderContext ctx) {return new Encoded(r.readString().substring(4));}
        public void encode(BsonWriter w, Encoded value, EncoderContext ctx) {w.writeString("tag:"+value.text());}
    }

    private void codec() {
        var encoder=new Encoder();
        try {
            var property=base.getMongoPlusClient().getBaseProperty();
            var configured=Configuration.builder().codec(encoder).connection(property).getMongoPlusClient();
            awaitReady(configured.getMongoClient().getDatabase(db.getName()));
            var collection=configured.getCollection(Row.class);
            assertEquals(raw.getNamespace(),collection.getNamespace());
            assertSame(encoder,collection.getCodecRegistry().get(Encoded.class));
            collection.insertOne(new Document("_id","encoded").append("label",new Encoded("written")));
            assertEquals("tag:written",wire("insert").getList("documents",Document.class).get(0).getString("label"));
            var actual=mapper.list(new QueryWrapper<Row>().eq("_id","encoded"),Document.class);
            assertEquals(List.of(new Document("_id","encoded").append("label","tag:written")),actual);
            assertEquals(raw.find(new Document("_id","encoded")).into(new ArrayList<>()),actual);
        } finally { MongoPlusCodecCache.remove(encoder); }
    }

    private void banner() {
        var original=System.out;
        var mode=PropertyCache.ikun;
        var texts=new ArrayList<String>();
        try {
            for (boolean custom:List.of(false,true)) {
                var buffer=new ByteArrayOutputStream();
                var c=configured().banner(true);
                if(custom) new MongoDBConfigurationProperty().setIkun(true); else c.ikun(false);
                try (var captured=new PrintStream(buffer)) {
                    System.setOut(captured);
                    var mapped=c.getBaseMapper();
                    System.setOut(original);
                    validate(mapped);
                } finally {System.setOut(original);}
                assertTrue(buffer.toString().contains("MongoPlus"));
                texts.add(buffer.toString());
            }
            assertNotEquals(texts.get(0),texts.get(1));
            cover(config("ikun",boolean.class));
            cover(api(MongoDBConfigurationProperty.class,"setIkun",Boolean.class));
        } finally {PropertyCache.ikun=mode;}
    }

    @CollectionName("mp_it_placeholder")
    public static class Sample {
        @ID public String id;
        public String camelText;
        public String blank;
    }
    public static class TestName {}
    @CollectionName("mp_it_config_alias")
    public static class Mapped {
        @ID public String id;
        public String tag;
    }
    @TestFactory List<DynamicTest> mapping() {
        var tests=new ArrayList<DynamicTest>();
        for (String name:List.of("ignoringNull","camelToUnderline","autoConvertObjectId","objectIdConvertType","autoIdCollectionName")) {
            Class<?> property=(name.equals("ignoringNull")||name.equals("camelToUnderline"))?
                    MongoDBFieldProperty.class:MongoDBConfigurationProperty.class;
            boolean counters=name.equals("autoIdCollectionName");
            var setter=api(property,"set"+Character.toUpperCase(name.charAt(0))+name.substring(1),counters?String.class:Boolean.class);
            for (var m:List.of(setter,config(name,counters?String.class:boolean.class))) {
                tests.add(check(m,()->setting(name,m)));
            }
        }
        tests.add(check(config("collectionNameConvert",CollectionNameConvertEnum.class),()->{
            try {
                Configuration.builder().collectionNameConvert(CollectionNameConvertEnum.CAMEL_TO_UNDERLINE);
                String suffix=AnnotationOperate.getCollectionName(TestName.class);
                assertEquals("test_name",suffix);
                var c=create(name+"_"+suffix);
                c.insertMany(data());
                assertEquals(c.find().into(new ArrayList<>()),base.list(c.getNamespace().getCollectionName(),Document.class));
            } finally { AnnotationOperate.setCollectionNameConvertEnum(CollectionNameConvertEnum.ALL_CHAR_LOWERCASE); }
        }));
        tests.add(check(config("annotationHandler",AnnotationHandler.class),()->{
            var saved=AnnotationOperate.getAnnotationHandler();
            try {
                Configuration.builder().annotationHandler(new AnnotationHandler(){
                    @SuppressWarnings("unchecked") public <T,R> R getProperty(T obj,Function<? super T,? extends R> f) {
                        R value=saved.getProperty(obj,f);
                        return "mp_it_config_alias".equals(value)?(R)name:value;
                    }
                });
                var mapped=bind(Mapped.class);
                var doc=mapped.getById("r2");
                assertEquals("blue",doc.tag);
                assertEquals(doc.tag,raw.find(new Document("_id",doc.id)).first().get("tag"));
                assertEquals(name,wire("find").get("find"));
            } finally { AnnotationOperate.setAnnotationHandler(saved); }
        }));
        tests.add(check(config("simpleTypeHolder",SimpleTypeHolder.class),()->{
            var holder=new SimpleTypeHolder(Set.of(Encoded.class),true);
            var c=configured().simpleTypeHolder(holder);
            assertSame(holder,SimpleCache.getSimpleTypeHolder());
            assertTrue(holder.isSimpleType(Encoded.class));
            validate(c.getBaseMapper());
        }));
        tests.add(check(config("convert",Class[].class),()->{
            Configuration.builder().convert(TagConverter.class);
            var result=bind(Tagged.class).getById("r1");
            assertEquals("tag:red",result.tag.value);
            assertEquals("tag:"+raw.find(new Document("_id",result.id)).first().get("tag"),result.tag.value);
        }));
        return tests;
    }
    public static class Tag { public String value; }
    public static class TagConverter implements ConversionStrategy<Tag> {
        public Tag convertValue(Object raw,Class<?> type,MongoConverter converter) {
            var tag=new Tag();tag.value="tag:"+raw;return tag;
        }
    }
    @CollectionName("mp_it_placeholder") public static class Tagged {
        @ID public String id;
        public Tag tag;
    }
    private void setting(String key,Method m) throws Throwable {
        var state=PropertyCache.class.getField(key);
        Object previous=state.get(null);
        Object target=m.getDeclaringClass()==Configuration.class?Configuration.builder():
                m.getDeclaringClass().getConstructor().newInstance();
        String suffix=m.getDeclaringClass()==Configuration.class?"builder":"properties";
        try {
            if(key.equals("autoIdCollectionName")) {
                var bucket=create(name+"_"+suffix+"_counters");
                String counter=bucket.getNamespace().getCollectionName();
                m.invoke(target,counter);
                assertEquals(counter,PropertyCache.autoIdCollectionName);
                assertEquals(bucket.getNamespace(),base.getMongoPlusClient()
                        .getCollection(StorageLiveIT.Counter.class,counter).getNamespace());
                var rows=bind(StorageLiveIT.Counter.class);
                var sample=new StorageLiveIT.Counter();
                if(raw.countDocuments(new Document("_id",1))!=0) raw.deleteOne(new Document("_id",1));
                assertTrue(rows.save(sample));
                assertEquals(1,sample.id);
                assertEquals(new Document("_id",name).append("autoNum",1),bucket.find().first());
                assertEquals(new Document("_id",1),raw.find(new Document("_id",1)).first());
                return;
            }
            for (boolean enabled:List.of(false,true)) {
                m.invoke(target,enabled);
                assertEquals(enabled,state.get(null));
                String id=key+suffix+enabled;
                switch(key) {
                    case "ignoringNull","camelToUnderline" -> {
                        var row=new Sample();
                        row.id=id;
                        row.camelText="data";
                        var rows=bind(Sample.class);
                        assertTrue(rows.save(row));
                        var expected=new Document("_id",id).append(PropertyCache.camelToUnderline?"camel_text":"camelText","data");
                        if(!PropertyCache.ignoringNull) expected.append("blank",null);
                        assertEquals(expected,raw.find(new Document("_id",id)).first());
                        assertEquals(row.camelText,rows.getById(id).camelText);
                    }
                    case "autoConvertObjectId" -> {
                        var objectId=new ObjectId();
                        var value=ObjectIdUtil.getObjectIdValue(objectId.toHexString());
                        Object expected=enabled?objectId:objectId.toHexString();
                        assertEquals(expected,value);
                        assertTrue(base.save(name,new Document("_id",id).append("oid",value)));
                        assertEquals(new Document("_id",id).append("oid",expected),raw.find(new Document("_id",id)).first());
                    }
                    case "objectIdConvertType" -> {
                        String generated=new ObjectId().toHexString();
                        Configuration.builder().idGenerateHandler((kind,type)->generated);
                        assertTrue(mapper.save(CrudLiveIT.row(null,80)));
                        Object expected=enabled?new ObjectId(generated):generated;
                        assertEquals(80,raw.find(new Document("_id",expected)).first().getInteger("score"));
                        cover(config("idGenerateHandler",IdGenerateHandler.class));
                    }
                    default -> fail(key);
                }
            }
            wire("insert");
        } finally {state.set(null,previous);}
    }

    public static class Trace implements Listener {
        static String collection;
        public int getOrder(){ return -1; }
        public void commandStarted(CommandStarted started) {
            if("find".equals(started.getCommandName())) collection=started.getCommandDocument().getString("find").getValue();
        }
        public void commandFailed(CommandFailed failed){ fail(failed.getCommandName()); }
        public void commandSucceeded(CommandSucceeded succeeded){}
    }

    public static class Audit implements Interceptor {
        static String collection;
        public void beforeExecute(ExecuteMethodEnum op,Object[] args,MongoCollection<Document> target) {
            collection=target.getNamespace().getCollectionName();
        }
    }

    public static class AdvancedAudit implements AdvancedInterceptor {
        static String collection;
        public Object intercept(Invocation invocation) throws Throwable {
            collection=invocation.getCollection().getNamespace().getCollectionName();
            return invocation.proceed();
        }
    }

    @TestFactory List<DynamicTest> hooks() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(check(config("interceptor",Class[].class),()->{
            Audit.collection=null;
            Configuration.builder().interceptor(Audit.class);
            validate(base);
            assertEquals(name,Audit.collection);
        }));
        tests.add(check(config("listener",Class[].class),()->{
            Trace.collection=null;
            Configuration.builder().listener(Trace.class);
            validate(base);
            assertEquals(name,Trace.collection);
        }));
        for (var m:methods(Configuration.class,"advancedInterceptor")) tests.add(check(m,()->{
            AdvancedAudit.collection=null;
            if (m.getParameterTypes()[0]==List.class) Configuration.builder().advancedInterceptor(List.of(new AdvancedAudit()));
            else Configuration.builder().advancedInterceptor(AdvancedAudit.class);
            validate(base);
            assertEquals(name,AdvancedAudit.collection);
        }));
        tests.add(check(config("aware",Aware.class),()->{
            List<NamespaceAware.Namespace> events=new ArrayList<>();
            NamespaceAware aware=events::add;
            Configuration.builder().aware(aware);
            try {
                assertTrue(MongoAwareUtils.listHandlers(NamespaceAware.class).contains(aware));
                var indexes=base.listIndexes(Row.class);
                assertEquals(name,wire("listIndexes").getString("listIndexes"));
                assertEquals(raw.listIndexes().into(new ArrayList<>()),indexes);
                assertEquals(name,events.get(0).getCollectionName());
                assertEquals(db.getName(),events.get(0).getDataBase());
                assertEquals(Row.class,events.get(0).getEntityClass());
            } finally {AwareHandlerCache.listHandlers(NamespaceAware.class).remove(aware);}
        }));
        tests.add(check(config("setLogicFiled",LogicProperty.class,Class[].class),this::logical));
        tests.add(check(config("dataChangeRecorder",DataChangeRecorderInnerInterceptor.class),this::record));
        tests.add(check(config("asyncMultipleWrite",AsyncMultipleWriteInterceptor.class),this::replicate));
        tests.add(check(api(MongoSpringProperty.class,"setTransaction",Boolean.class),()->{
            var old=PropertyCache.transaction;
            var property=new MongoSpringProperty();
            try {
                for(boolean enabled:List.of(true,false)) {
                    property.setTransaction(enabled);
                    assertEquals(enabled,PropertyCache.transaction);
                    validate(base);
                }
            } finally { property.setTransaction(old); }
        }));
        for(var m:methods(Configuration.class,"log")) tests.add(check(m,()->{
            var c=Configuration.builder();
            if(m.getParameterCount()==0)c.log(); else c.log(false);
            c.blockAttackInner();
            var log=ListenerCache.listeners.stream().filter(LogListener.class::isInstance).findFirst().orElseThrow();
            var block=ListenerCache.listeners.stream().filter(BlockAttackInnerListener.class::isInstance).findFirst().orElseThrow();
            c.logOrder(31).blockAttackInnerOrder(-5);
            assertTrue(ListenerCache.listeners.indexOf(block)<ListenerCache.listeners.indexOf(log));
            assertEquals(31,log.getOrder());
            assertEquals(-5,block.getOrder());
            new MongoDBLogProperty().setLogOrder(-9);
            new MongoDBCollectionProperty().setBlockAttackInnerOrder(45);
            ListenerCache.sorted();
            assertEquals(-9,log.getOrder());
            assertEquals(45,block.getOrder());
            assertTrue(ListenerCache.listeners.indexOf(block)>-1);
            assertTrue(ListenerCache.listeners.indexOf(log)<ListenerCache.listeners.indexOf(block));
            String id="guarded"+m.getParameterCount();
            raw.insertOne(ReadLiveIT.document(CrudLiveIT.row(id,33)));
            assertTrue(mapper.update(new UpdateWrapper<Row>().eq("_id",id).inc("score",1)));
            assertTrue(wire("update").getList("updates",Document.class).get(0).get("q",Document.class).containsKey("_id"));
            assertEquals(34,raw.find(new Document("_id",id)).first().getInteger("score"));
            cover(config("blockAttackInner"));
            cover(config("logOrder",int.class));
            cover(config("blockAttackInnerOrder",int.class));
            cover(api(MongoDBLogProperty.class,"setLogOrder",int.class));
            cover(api(MongoDBCollectionProperty.class,"setBlockAttackInnerOrder",int.class));
        }));
        return tests;
    }

    private void logical() throws Exception {
        var original=raw;
        var primary=name;
        var open=LogicManager.open;
        var policy=LogicManager.logicProperty;
        try {
            name+="_logic";
            raw=create(name);
            var rows=bind(FeatureLiveIT.Item.class);
            var configured=new LogicProperty();
            configured.setOpen(true);
            configured.setAutoFill(true);
            Configuration.builder().logic(configured).setLogicFiled(configured,FeatureLiveIT.Item.class);
            var row=new FeatureLiveIT.Item();
            row.id="logical";
            assertTrue(rows.save(row));
            assertEquals(1,rows.count());
            assertTrue(rows.removeById(row.id));
            wire("update");
            assertEquals(0,rows.count());
            assertEquals(new Document("_id",row.id).append("deleted",1),raw.find().first());
        } finally {
            LogicManager.logicProperty=policy;
            LogicManager.open=open;
            LogicManager.logicDeleteResultHashMap.remove(FeatureLiveIT.Item.class);
            raw=original;
            name=primary;
        }
    }

    private void record() throws Exception {
        var output=create(name+"_history");
        var recorder=new DataChangeRecorderInnerInterceptor();
        String history=output.getNamespace().getCollectionName();
        assertTrue(owned.contains(history));
        recorder.setIgnoredColumnList(new ArrayList<>());
        recorder.isMasterDatasource(true);
        recorder.setDatabaseName(db.getName());
        recorder.setCollectionName(history);
        recorder.setBatchUpdateLimit(1);
        recorder.setExceptionMessage("only one row");
        recorder.setDisplayCompleteData(true);
        assertTrue(recorder.getIgnoredColumnList().contains(history));
        recorder.enableSaveDatabase(base);
        Configuration.builder().dataChangeRecorder(recorder);
        var record=CrudLiveIT.row("logged",72);
        assertTrue(mapper.save(record));
        assertEquals(ReadLiveIT.document(record),raw.find(new Document("_id","logged")).first());
        assertEquals(1,output.countDocuments());
        var doc=output.find().first();
        assertEquals("SAVE",doc.get("operation"));
        assertEquals(name,doc.get("collectionName"));
        assertTrue(doc.getString("changedData").contains("logged"));
        assertEquals(true,doc.get("recordStatus"));
        assertEquals(2,Collections.frequency(success,"insert"));
        assertEquals(List.of(name,history),commands.stream().filter(c->c.containsKey("insert"))
                .map(c->c.getString("insert")).toList());
        assertEquals(db.getName(),doc.getString("databaseName"));
        assertEquals(DataSourceNameCache.getDataSource(),doc.getString("datasourceName"));
        var rejected=assertThrows(DataChangeRecorderInnerInterceptor.DataUpdateLimitationException.class,
                ()->mapper.saveBatch(List.of(CrudLiveIT.row("blocked1",75),CrudLiveIT.row("blocked2",77))));
        assertEquals("only one row",rejected.getMessage());
        assertEquals(2,Collections.frequency(success,"insert"));
        assertNull(raw.find(new Document("_id",new Document("$in",List.of("blocked1","blocked2")))).first());
        assertEquals(1,output.countDocuments());
        var type=DataChangeRecorderInnerInterceptor.class;
        cover(api(type,"beforeExecute",ExecuteMethodEnum.class,Object[].class,MongoCollection.class));
        cover(api(type,"afterExecute",ExecuteMethodEnum.class,Object[].class,Object.class,MongoCollection.class));
        cover(api(type,"enableSaveDatabase",BaseMapper.class));
        cover(api(type,"setCollectionName",String.class));
        cover(api(type,"isMasterDatasource",Boolean.class));
    }

    private void replicate() throws Exception {
        var destination=create(name+"_replica");
        var plus=base.getMongoPlusClient();
        var remote=new CollectionManager(db.getName());
        String secondary=name+"_secondary";
        var gate=new CountDownLatch(1);
        var executor=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
        executor.submit(()->{ gate.await(); return null; });
        try {
            // Route the secondary namespace to a separate owned collection on the same YAML deployment.
            remote.setCollectionMap(name,destination);
            MongoClientFactory.getInstance().addMongoClient(secondary,plus.getMongoClient());
            plus.getCollectionManagers().put(secondary,Map.of(db.getName(),remote));
            DataSourceNameCache.setBaseProperty(secondary,plus.getBaseProperty());
            assertEquals(destination.getNamespace(),plus.getCollection(secondary,db.getName(),name).getNamespace());
            var strategy=new MultipleWriteHandler(plus){};
            strategy.addMultipleWriteStrategy(MultipleWrite.SAVE,List.of(secondary));
            assertNull(strategy.multipleWrite(DataSourceNameCache.getDataSource(),raw.getNamespace()));
            assertEquals(List.of(secondary),strategy.getMultipleWrite(MultipleWrite.SAVE,raw.getNamespace()));
            var interceptor=new AsyncMultipleWriteInterceptor(plus,executor);
            interceptor.setMultipleWriteHandler(strategy);
            interceptor.setExecute(new DefaultExecute());
            Configuration.builder().asyncMultipleWrite(interceptor);
            var row=CrudLiveIT.row("replicated",92);
            assertTrue(mapper.save(row));
            assertEquals(0,destination.countDocuments());
            gate.countDown();
            executor.shutdown();
            assertTrue(executor.awaitTermination(30,TimeUnit.SECONDS));
            assertEquals(ReadLiveIT.document(row),raw.find(new Document("_id",row.id)).first());
            assertEquals(List.of(ReadLiveIT.document(row)),destination.find().into(new ArrayList<>()));
            assertEquals(2,Collections.frequency(success,"insert"));
            assertEquals(List.of(name,destination.getNamespace().getCollectionName()),commands.stream()
                    .filter(c->c.containsKey("insert")).map(c->c.getString("insert")).toList());
            cover(api(AsyncMultipleWriteInterceptor.class,"intercept",Invocation.class));
            cover(api(MultipleWriteHandler.class,"multipleWrite",String.class,MongoNamespace.class));
            cover(api(MultipleWriteHandler.class,"getMultipleWrite",MultipleWrite.class,MongoNamespace.class));
            cover(api(MultipleWriteHandler.class,"addMultipleWriteStrategy",MultipleWrite.class,List.class));
        } finally {
            gate.countDown();
            executor.shutdownNow();
            plus.getCollectionManagers().remove(secondary);
        }
    }
}
