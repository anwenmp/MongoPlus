package com.mongoplus.regression;

import com.mongodb.client.MongoClient;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.comm.FieldEncrypt;
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.annotation.tenant.IgnoreTenant;
import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.cache.global.*;
import com.mongoplus.config.Configuration;
import com.mongoplus.encryptor.AESExample;
import com.mongoplus.enums.*;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.interceptor.InterceptorChain;
import com.mongoplus.manager.*;
import com.mongoplus.mapper.*;
import com.mongoplus.mapping.*;
import com.mongoplus.model.LogicProperty;
import com.mongoplus.property.*;
import com.mongoplus.regression.containerextrascan.ContainerExtraFixtures;
import com.mongoplus.scanner.PackageScanner;
import org.bson.BsonString;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.aspect.*;
import org.noear.solon.core.wrap.MethodWrap;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import static com.mongoplus.regression.Live.*;
import static org.junit.jupiter.api.Assertions.*;

final class ContainerExtraSolon {
    private final ContainerExtraLiveIT it;
    private final AppContext context=Solon.context();
    private final Class<?> cfg=Class.forName("com.mongoplus.config.MongoPlusConfiguration");
    private final Class<?> auto=Class.forName("com.mongoplus.config.MongoPlusAutoConfiguration");
    private final Object bean;
    private final MongoPlusClient client;
    private final MongoClientFactory factory;

    ContainerExtraSolon(ContainerExtraLiveIT it) throws Exception {
        this.it=it;
        bean=it.container.bean(cfg);
        client=it.base.getMongoPlusClient();
        factory=MongoClientFactory.getInstance();
    }

    List<DynamicTest> cases() throws Exception {
        var tests=new ArrayList<DynamicTest>();
        var plugin=Class.forName("com.mongoplus.config.XPluginAuto");
        var start=api(plugin,"start",AppContext.class);
        tests.add(it.test("plugin",start,()->{
            start.invoke(plugin.getConstructor().newInstance(),context);
            assertSame(it.base,context.getBean(BaseMapper.class));
            var aspect=context.beanInterceptorGet(MongoTransactional.class);
            assertEquals("com.mongoplus.transactional.MongoTransactionalAspect",aspect.getReal().getClass().getName());
            it.query();
        }));
        var mongo=api(cfg,"mongo",MongoClientFactory.class);
        tests.add(it.test("mongo",mongo,()->{
            var actual=(MongoClient)mongo.invoke(bean,factory);
            assertSame(client.getMongoClient(),actual);
            it.query(actual,it.db.getName(),"score");
        }));
        var source=api(cfg,"dataSourceManager",MongoPlusClient.class,MongoClientFactory.class);
        tests.add(it.test("datasource",source,()->{
            var manager=(DataSourceManager)source.invoke(bean,client,factory);
            try {
                manager.changeDataSource("master");
                assertEquals("master",manager.currentDataSourceName());
                it.query();
            } finally { manager.clearDataSource(); }
        }));
        var converter=api(cfg,"mongoConverter");
        tests.add(it.test("converter",converter,()->{
            var created=(MongoConverter)converter.invoke(bean);
            var result=created.read(it.raw.find(new Document("score",3)),Row.class);
            assertEquals(1,result.size());
            assertEquals(data().get(2),ReadLiveIT.document(result.get(0)));
            assertEquals(ReadLiveIT.document(it.mapper.getById("r3")),ReadLiveIT.document(result.get(0)));
            it.wire("find");
        }));
        var types=api(cfg,"simpleTypeHolder");
        tests.add(it.test("simpleType",types,()->{
            var holder=(SimpleTypeHolder)types.invoke(bean);
            assertSame(holder,SimpleCache.getSimpleTypeHolder());
            assertTrue(holder.isSimpleType(String.class));
            assertFalse(holder.isSimpleType(Row.class));
            assertEquals(it.raw.find(new Document("_id","r1")).first(),ReadLiveIT.document(it.mapper.getById("r1")));
        }));
        var encrypt=api(cfg,"mongoEncryptorProperty");
        tests.add(it.test("encrypt",encrypt,()->{
            var prop=(MongoEncryptorProperty)encrypt.invoke(bean);
            String old=PropertyCache.key;
            try {
                var key=AESExample.generateRandom();
                prop.setKey(key);
                var rows=it.bind(Secret.class);
                var secret=new Secret();
                secret.id="private";
                secret.token="token";
                assertTrue(rows.save(secret));
                var expected=new Document("_id",secret.id).append("token",AESExample.encrypt(secret.token,key));
                assertEquals(expected,it.wire("insert").getList("documents",Document.class).get(0));
                assertEquals(expected,it.raw.find(new Document("_id",secret.id)).first());
                assertEquals(secret.token,rows.getById(secret.id).token);
                it.cover(api(MongoEncryptorProperty.class,"setKey",String.class));
            } finally { prop.setKey(old); }
        }));
        var bind=api(cfg,"mongoDBFieldProperty",AppContext.class);
        var read=api(cfg,"mongoDBFieldProperty");
        tests.add(it.test("fieldConfiguration",bind,()->{
            var field=(MongoDBFieldProperty)bind.invoke(bean,context);
            assertSame(field,read.invoke(bean));
            var old=field.getCamelToUnderline();
            try {
                field.setCamelToUnderline(true);
                var rows=it.bind(Alias.class);
                Alias row=new Alias();
                row.id="alias";
                row.guestName="guest";
                assertTrue(rows.save(row));
                var expected=new Document("_id",row.id).append("guest_name","guest");
                assertEquals(expected,it.wire("insert").getList("documents",Document.class).get(0));
                assertEquals(expected,it.raw.find(new Document("_id",row.id)).first());
                assertEquals(row.guestName,rows.getById(row.id).guestName);
                it.cover(read);
                it.cover(api(MongoDBFieldProperty.class,"setCamelToUnderline",Boolean.class));
            } finally { field.setCamelToUnderline(old); }
        }));
        var buildAuto=api(cfg,"mongoPlusAutoConfiguration",BaseMapper.class,MongoLogicDelProperty.class,MongoPlusClient.class);
        tests.add(it.test("autoConfiguration",buildAuto,()->{
            Object result=buildAuto.invoke(bean,it.base,new MongoLogicDelProperty(),client);
            assertTrue(auto.isInstance(result));
            it.query();
        }));
        for(String op:List.of("init","setIdGenerateHandler","collectionNameConvert")) {
            var method=op.equals("collectionNameConvert")?api(auto,op):api(auto,op,AppContext.class);
            tests.add(it.test(op,method,()->{
                var properties=new MongoDBCollectionProperty();
                properties.setMappingStrategy(CollectionNameConvertEnum.CAMEL_TO_UNDERLINE);
                var target=newAuto(properties,new MongoDBConfigurationProperty());
                try {
                    if (op.equals("collectionNameConvert")) {
                        AnnotationOperate.setCollectionNameConvertEnum(CollectionNameConvertEnum.CLASS_NAME);
                        method.invoke(target);
                        assertEquals("converted_name",AnnotationOperate.getCollectionName(ConvertedName.class));
                        var destination=it.create(it.name+"_"+AnnotationOperate.getCollectionName(ConvertedName.class));
                        destination.insertMany(data());
                        var records=it.base.list(destination.getNamespace().getCollectionName(),Document.class);
                        assertEquals(destination.find().into(new ArrayList<>()),records);
                    } else {
                        HandlerCache.idGenerateHandler=null;
                        method.invoke(target,context);
                        assertNotNull(HandlerCache.idGenerateHandler);
                        var row=CrudLiveIT.row(null,71);
                        assertTrue(it.mapper.save(row));
                        assertTrue(org.bson.types.ObjectId.isValid(row.id));
                        var actual=it.raw.find(new Document("_id",new org.bson.types.ObjectId(row.id))).first();
                        assertEquals(71,actual.getInteger("score"));
                        assertEquals(actual,it.wire("insert").getList("documents",Document.class).get(0));
                    }
                } finally { AnnotationOperate.setCollectionNameConvertEnum(CollectionNameConvertEnum.ALL_CHAR_LOWERCASE); }
            }));
        }
        for (String op:List.of("autoCreateIndexes","autoCreateTimeSeries")) {
            var method=api(auto,op,AppContext.class);
            tests.add(it.test(op,method,()->automaticDdl(method)));
        }
        var scanner=Class.forName("com.mongoplus.scanner.CollectionScanner");
        var add=api(scanner,"addCollectionClass",Class.class,Class.class);
        tests.add(it.test("collectionScanner",add,()->{
            var all=api(scanner,"getAll");
            var classes=api(scanner,"getClasses",Class.class);
            var contains=api(scanner,"contains",Class.class,Class.class);
            var clear=api(scanner,"clear");
            assertTrue(((Map<?,?>)all.invoke(null)).isEmpty());
            try {
                add.invoke(null,CollectionName.class,Row.class);
                add.invoke(null,CollectionName.class,Row.class);
                assertEquals(true,contains.invoke(null,CollectionName.class,Row.class));
                assertEquals(false,contains.invoke(null,CollectionName.class,Secret.class));
                var set=(Set<?>)classes.invoke(null,CollectionName.class);
                assertEquals(Set.of(Row.class),set);
                Class<?> type=(Class<?>)set.iterator().next();
                assertEquals(it.name,client.getCollectionName(type));
                var actual=it.base.list(type,Document.class);
                assertEquals(it.raw.find().into(new ArrayList<>()),actual);
            } finally { clear.invoke(null); }
            assertTrue(((Map<?,?>)all.invoke(null)).isEmpty());
            for(var m:List.of(all,classes,contains,clear))it.cover(m);
        }));
        aspects(tests);
        var driver=api(cfg,"mongoClientFactory");
        var adapter=api(cfg,"mongoPlusClient",MongoClient.class,MongoClientFactory.class);
        tests.add(it.test("clientFactory",driver,()->{
            var previous=factory.getMongoClient();
            var previousClient=MongoPlusClientCache.mongoPlusClient;
            var config=client.getBaseProperty();
            String user=config.getUsername(), password=config.getPassword();
            var builder=new com.mongoplus.toolkit.UrlJoint(config);
            assertTrue(builder.jointMongoUrl().equals(builder.jointMongoUrl()),"Repeated URI generation differs");
            assertTrue(Objects.equals(user,config.getUsername())&&Objects.equals(password,config.getPassword()),"Credentials mutated");
            var actual=(MongoClientFactory)driver.invoke(bean);
            var next=actual.getMongoClient();
            try {
                var plus=(MongoPlusClient)adapter.invoke(bean,next,actual);
                assertEquals(it.raw.getNamespace(),plus.getCollection(Row.class).getNamespace());
                assertSame(plus,MongoPlusClientCache.mongoPlusClient);
                it.query(plus.getMongoClient(),plus.getDatabase(Row.class),"score");
                assertTrue(Objects.equals(user,config.getUsername())&&Objects.equals(password,config.getPassword()),"Credentials mutated");
                it.cover(api(com.mongoplus.toolkit.UrlJoint.class,"jointMongoUrl"));
                it.cover(adapter);
            } finally {
                actual.addMongoClient("master",previous);
                MongoPlusClientCache.mongoPlusClient=previousClient;
                if (next!=previous) next.close();
            }
        }));
        return tests;
    }

    private Object newAuto(MongoDBCollectionProperty names,MongoDBConfigurationProperty flags) throws Exception {
        return auto.getConstructor(BaseMapper.class,MongoDBLogProperty.class,MongoDBCollectionProperty.class,
                MongoLogicDelProperty.class,MongoPlusClient.class,MongoDBConfigurationProperty.class)
                .newInstance(it.base,new MongoDBLogProperty(),names,new MongoLogicDelProperty(),client,flags);
    }

    @CollectionName("mp_it_placeholder") public static class Secret {
        @ID public String id;
        @FieldEncrypt(algorithm=AlgorithmEnum.AES) public String token;
    }
    @CollectionName("mp_it_placeholder") public static class Alias {
        @ID public String id;
        public String guestName;
    }
    public static class ConvertedName {}

    private void automaticDdl(Method method) throws Exception {
        boolean timing=method.getName().equals("autoCreateTimeSeries");
        if (timing) {
            var hello=it.db.runCommand(new Document("hello",1));
            Assumptions.assumeTrue(hello.getInteger("maxWireVersion",0)>=13,"NOT_RUN time-series topology");
        }
        String previousName=it.name;
        var previous=it.raw;
        var flags=new MongoDBConfigurationProperty();
        var target=newAuto(new MongoDBCollectionProperty(),flags);
        var folder=Files.createTempDirectory(it.dir,"scan");
        var parent=Thread.currentThread().getContextClassLoader();
        var fixture=ContainerExtraFixtures.class;
        var selected=timing?ContainerExtraFixtures.Metric.class:ContainerExtraFixtures.Indexed.class;
        String packageName=fixture.getPackageName();
        // The plugin scans filesystem package directories. Expose only this isolated fixture directory.
        try (var loader=new URLClassLoader(new java.net.URL[]{folder.toUri().toURL()},parent)) {
            for (var type:List.of(fixture,selected)) {
                var resource=type.getName().replace('.','/')+".class";
                Files.createDirectories(folder.resolve(resource).getParent());
                try (var in=parent.getResourceAsStream(resource)) {
                    Files.copy(Objects.requireNonNull(in),folder.resolve(resource));
                }
            }
            Thread.currentThread().setContextClassLoader(loader);
            var scanned=new PackageScanner().scanPackage(packageName);
            assertTrue(scanned.contains(selected));
            assertTrue(Set.of(fixture,ContainerExtraFixtures.Metric.class,ContainerExtraFixtures.Indexed.class).containsAll(scanned));
            flags.setAutoScanPackages(List.of(packageName));
            if (timing) {
                it.name=previousName+"_metric";
                assertEquals(it.name,client.getCollectionName(selected));
                assertEquals(it.db.getName(),client.getDatabase(selected));
                assertNull(it.db.listCollectionNames().filter(new Document("name",it.name)).first());
                it.reset();
                try {
                    method.invoke(target,context);
                } finally {
                    if (it.success.contains("create") && it.commands.stream().anyMatch(d->it.name.equals(d.get("create")))) {
                        it.owned.add(it.name);
                        it.log("resources.tsv",it.name+"\tCREATED");
                    }
                }
                assertTrue(it.owned.contains(it.name));
                assertEquals("measured",it.wire("create").get("timeseries",Document.class).getString("timeField"));
                it.raw=it.db.getCollection(it.name);
                var sample=new ContainerExtraFixtures.Metric();
                sample.id="sensor";
                sample.measured=new Date(1728000000000L);
                assertTrue(it.bind(ContainerExtraFixtures.Metric.class).save(sample));
                assertEquals(new Document("_id",sample.id).append("measured",sample.measured),it.raw.find().first());
            } else {
                assertEquals(it.name,client.getCollectionName(selected));
                assertEquals(it.raw.getNamespace(),client.getCollection(selected).getNamespace());
                assertFalse(it.raw.listIndexes().map(d->d.getString("name")).into(new ArrayList<>()).contains("mp_it_score"));
                method.invoke(target,context);
                it.wire("createIndexes");
                var index=it.raw.listIndexes().into(new ArrayList<>()).stream()
                        .filter(d->"mp_it_score".equals(d.getString("name"))).findFirst().orElseThrow();
                assertEquals(new Document("score",1),index.get("key"));
                it.query();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(parent);
            it.name=previousName;
            it.raw=previous;
            try (var stream=Files.walk(folder)) {
                for (var p:stream.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    public static class Service {
        private final ContainerExtraLiveIT t;
        Service(ContainerExtraLiveIT t) { this.t=t; }

        @MongoDs("master")
        public String switched() {
            t.query();
            return DataSourceNameCache.getDataSourceOrNull();
        }

        @IgnoreTenant
        public List<Document> allTenants() {
            assertTrue(TenantManager.getIgnoreTenant());
            return t.mapper.list(Document.class);
        }

        @IgnoreLogic
        public List<Document> withDeleted() {
            assertTrue(LogicManager.isIgnoreLogic());
            return t.bind(FeatureLiveIT.Item.class).list(Document.class);
        }

        @MongoTransactional
        public String commit() {
            var row=CrudLiveIT.row("committed",18);
            assertTrue(t.mapper.save(row));
            assertNull(t.raw.find(new Document("_id",row.id)).first());
            return row.id;
        }

        @MongoTransactional
        public void rollback() {
            assertTrue(t.mapper.save(CrudLiveIT.row("cancelled",18)));
            throw new IllegalStateException("intentional rollback");
        }
    }

    private Object run(Interceptor aspect,String method) throws Throwable {
        MethodWrap wrapper=context.methodGet(Service.class.getMethod(method));
        return aspect.doIntercept(new Invocation(new Service(it),new Object[0],wrapper,
                List.of(new InterceptorEntity(0,wrapper))));
    }

    private void aspects(List<DynamicTest> tests) throws Exception {
        for (String name:List.of("mongoDataSourceAspect","tenantAspect","mongoLogicIgnoreAspect","mongoTransactionalAspect")) {
            var create=api(cfg,name);
            var intercept=api(create.getReturnType(),"doIntercept",Invocation.class);
            tests.add(it.test(name,intercept,()->{
                var aspect=(Interceptor)create.invoke(bean);
                it.cover(create);
                switch(name) {
                    case "mongoDataSourceAspect" -> {
                        assertNull(DataSourceNameCache.getDataSourceOrNull());
                        var result=run(aspect,"switched");
                        assertTrue(result instanceof Optional<?>);
                        assertEquals("master",((Optional<?>)result).orElseThrow());
                        assertNull(DataSourceNameCache.getDataSourceOrNull());
                    }
                    case "mongoTransactionalAspect" -> {
                        var hello=it.db.runCommand(new Document("hello",1));
                        boolean router="isdbgrid".equals(hello.get("msg"));
                        Assumptions.assumeTrue((router||hello.containsKey("setName"))&&hello.containsKey("logicalSessionTimeoutMinutes")
                                &&hello.getInteger("maxWireVersion",0)>=(router?8:7),"NOT_RUN transaction topology");
                        try (var session=client.getMongoClient().startSession()) {
                            session.startTransaction();
                            try { assertNotNull(it.raw.find(session).first()); }
                            finally { if (session.hasActiveTransaction()) session.abortTransaction(); }
                        } catch (com.mongodb.MongoCommandException ex) {
                            if (!Set.of(13,20,263,303).contains(ex.getCode())) throw ex;
                            Assumptions.abort("NOT_RUN transaction probe "+ex.getCode());
                        }
                        it.reset();
                        assertEquals("committed",run(aspect,"commit"));
                        assertTrue(it.success.contains("commitTransaction"));
                        assertEquals(true,it.wire("insert").get("startTransaction"));
                        assertEquals(ReadLiveIT.document(CrudLiveIT.row("committed",18)),
                                it.raw.find(new Document("_id","committed")).first());
                        assertThrows(RuntimeException.class,()->run(aspect,"rollback"));
                        assertEquals(2,Collections.frequency(it.success,"insert"));
                        assertTrue(it.success.contains("abortTransaction"));
                        assertNull(it.raw.find(new Document("_id","cancelled")).first());
                    }
                    default -> ignore(aspect,name.equals("tenantAspect"));
                }
            }));
        }
    }

    private void ignore(Interceptor aspect,boolean tenant) throws Throwable {
        var old=it.raw;
        var original=it.name;
        var rows=it.mapper;
        var chain=List.copyOf(InterceptorChain.getInterceptors());
        var policy=LogicManager.logicProperty;
        var open=LogicManager.open;
        try {
            it.name+=tenant?"_tenants":"_logic";
            it.raw=it.create(it.name);
            if (tenant) {
                it.mapper=it.bind(Row.class);
                Configuration.builder().tenantHandler(()->new BsonString("A"));
                it.raw.insertMany(List.of(new Document("_id","a").append("tenant_id","A"),new Document("_id","b").append("tenant_id","B")));
            } else {
                var logic=new LogicProperty();
                logic.setOpen(true);
                logic.setAutoFill(true);
                Configuration.builder().logic(logic).setLogicFiled(FeatureLiveIT.Item.class);
                it.raw.insertMany(List.of(new Document("_id","a").append("deleted",0),new Document("_id","b").append("deleted",1)));
            }
            var filtered=tenant?it.mapper.list(Document.class):it.bind(FeatureLiveIT.Item.class).list(Document.class);
            assertEquals(List.of(it.raw.find(new Document("_id","a")).first()),filtered);
            var result=run(aspect,tenant?"allTenants":"withDeleted");
            assertTrue(result instanceof Optional<?>);
            assertEquals(it.raw.find().into(new ArrayList<>()),((Optional<?>)result).orElseThrow());
            assertEquals(filtered,tenant?it.mapper.list(Document.class):it.bind(FeatureLiveIT.Item.class).list(Document.class));
            assertFalse(LogicManager.isIgnoreLogic());
            assertNull(TenantManager.getIgnoreTenant());
        } finally {
            it.raw=old;
            it.mapper=rows;
            it.name=original;
            InterceptorChain.getInterceptors().clear();
            InterceptorChain.addInterceptors(chain);
            LogicManager.logicProperty=policy;
            LogicManager.open=open;
            LogicManager.logicDeleteResultHashMap.remove(FeatureLiveIT.Item.class);
        }
    }
}
