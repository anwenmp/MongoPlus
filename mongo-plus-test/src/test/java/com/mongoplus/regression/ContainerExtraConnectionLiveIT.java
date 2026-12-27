package com.mongoplus.regression;

import com.mongodb.client.*;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conn.*;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.model.BaseProperty;
import com.mongoplus.model.command.CommandSucceeded;
import com.mongoplus.toolkit.MongoUtil;
import com.mongoplus.toolkit.UrlJoint;
import com.mongoplus.toolkit.IPAddressUtil;
import com.mongoplus.meta.MongoPlusBanner;
import com.mongoplus.meta.MongoPlusVersion;
import com.mongoplus.enums.BannerType;
import com.mongoplus.registry.MongoPlusRegistry;
import com.mongoplus.mapper.BaseMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ContainerExtraConnectionLiveIT extends Live {
    private boolean listing;

    @Override public void commandSucceeded(CommandSucceeded event) {
        if (listing && "getMore".equals(event.getCommandSucceededEvent().getCommandName())) {
            // Other collections' metadata is irrelevant to this test and should never enter its report.
            success.add("getMore");
            results.add(new Document("ok",event.getResponse().get("ok").asNumber().doubleValue()));
        } else super.commandSucceeded(event);
    }

    void compare(MongoCollection<?> target) {
        assertEquals(raw.getNamespace(),target.getNamespace());
        var filter=new Document("score",3);
        var nativeRows=target.find(filter).into(new ArrayList<>());
        var actual=mapper.list(new QueryWrapper<Row>().eq("score",3),Document.class);
        assertEquals(List.of(data().get(2)),nativeRows);
        assertEquals(nativeRows,actual);
        assertEquals(name,wire("find").get("find"));
    }

    @TestFactory List<DynamicTest> routing() {
        var client=base.getMongoPlusClient();
        var tests=new ArrayList<DynamicTest>();
        for (Method method:methods(MongoPlusClient.class,
                "getCollection getCollectionManager getCollectionName getDatabase getMongoDatabase getMongoClient")) {
            if (method.getName().equals("getMongoDatabase") && method.getParameterCount()==0) continue;
            tests.add(test(key(method),method,()->{
                var types=List.of(method.getParameterTypes());
                var args=new ArrayList<Object>();
                switch(method.getName()) {
                    case "getCollection" -> {
                        if (types.size()==3) args.add("master");
                        if(types.size()>=2 && types.get(0)==String.class) args.add(db.getName());
                        if(types.get(0)==Class.class) args.add(Row.class);
                        if (types.get(types.size()-1)==String.class) args.add(name);
                        else if (types.size()>1)args.add(Row.class);
                    }
                    case "getCollectionManager" -> {
                        if (types.size()==2)args.add("master");
                        args.add(types.get(types.size()-1)==Class.class?Row.class:db.getName());
                    }
                    case "getDatabase","getCollectionName" -> {
                        if(types.size()==2) args.add("master");
                        args.add(Row.class);
                    }
                    case "getMongoDatabase" -> args.add(db.getName());
                    case "getMongoClient" -> {if (!types.isEmpty()) args.add("master");}
                }
                var actual=invoke(method,client,args);
                if (actual instanceof MongoCollection<?> c) compare(c);
                else if (actual instanceof CollectionManager m) compare(m.getCollection(name));
                else if (actual instanceof MongoClient c) compare(c.getDatabase(db.getName()).getCollection(name));
                else if (actual instanceof MongoDatabase d) compare(d.getCollection(name));
                else if (method.getName().equals("getDatabase")) {
                    assertTrue(db.getName().equals(actual));
                    compare(client.getMongoDatabase((String)actual).getCollection(name));
                } else {
                    assertEquals(name,actual);
                    compare(db.getCollection((String)actual));
                }
            }));
        }
        for (Method m:methods(CollectionManager.class,"getCollection")) {
            tests.add(test(key(m),m,()->{
                var types=List.of(m.getParameterTypes());
                var args=new ArrayList<Object>();
                if(types.size()==3 || types.equals(List.of(String.class,String.class))) args.add("master");
                if(types.get(0)!=Class.class) args.add(name);
                if(types.get(types.size()-1)==Class.class) args.add(Row.class);
                var manager=new CollectionManager(db.getName());
                compare((MongoCollection<?>)invoke(m,manager,args));
                assertEquals(raw.getNamespace(),manager.getCollection(name).getNamespace());
            }));
        }
        tests.add(test("bindCollection",api(CollectionManager.class,"setCollectionMap",String.class,MongoCollection.class),()->{
            var manager=new CollectionManager(db.getName());
            String key=name+"_alias";
            manager.setCollectionMap(key,raw);
            assertSame(raw,manager.getCollection(key));
            compare(manager.getCollection(key));
        }));
        tests.add(test("initializeManagers",api(MongoPlusClient.class,"setCollectionManagers",String.class),()->{
            var isolated=new MongoPlusClient();
            isolated.setCollectionManagerMap(new HashMap<>());
            isolated.setMongoDatabase(new ArrayList<>());
            isolated.setBaseProperty(client.getBaseProperty());
            isolated.setCollectionManagers(db.getName());
            assertEquals(List.of("master"),isolated.getDataSourceNameList());
            assertEquals(1,isolated.getMongoDatabase().size());
            assertTrue(db.getName().equals(isolated.getMongoDatabase().get(0).getName()));
            compare(isolated.getCollection(Row.class));
            cover(api(MongoPlusClient.class,"getDataSourceNameList"));
        }));
        for (var m:methods(ConnectMongoDB.class,"open")) {
            tests.add(test(key(m),m,()->{
                var connection=new ConnectMongoDB(client.getMongoClient(),db.getName(),name);
                assertTrue(connection.isSame(db.getName(),name));
                assertFalse(connection.isSame(db.getName(),name+"_other"));
                assertFalse(connection.isSame("unbound",name));
                var value=m.getParameterCount()==0?connection.open():connection.open(db);
                compare(value);
                cover(api(ConnectMongoDB.class,"isSame",String.class,String.class));
            }));
        }
        return tests;
    }

    @TestFactory List<DynamicTest> management() {
        var tests=new ArrayList<DynamicTest>();
        var plus=base.getMongoPlusClient();
        var list=api(MongoPlusClient.class,"getCollectionListByDatabase",String.class);
        tests.add(test("listOwned",list,()->{
            boolean found;
            listing=true;
            try { found=plus.getCollectionListByDatabase(db.getName()).contains(name); }
            finally { listing=false; }
            assertTrue(found);
            assertTrue(success.contains("listCollections"));
            assertEquals(name,db.listCollectionNames().filter(new Document("name",name)).first());
            compare(raw);
        }));
        for (var drop:methods(MongoPlusClient.class,"dropCollection")) {
            tests.add(test(key(drop),drop,()->{
                String original=name;
                String ownedTarget=original+(drop.getParameterCount()==1?"_class":"_direct");
                var target=create(ownedTarget);
                target.insertMany(data());
                assertEquals(data(),target.find().into(new ArrayList<>()));
                assertTrue(owned.contains(ownedTarget));
                try {
                    if (drop.getParameterCount()==1) {
                        name=ownedTarget;
                        assertEquals(target.getNamespace(),plus.getCollection(Row.class).getNamespace());
                        plus.dropCollection(Row.class);
                    } else {
                        assertEquals(target.getNamespace(),plus.getCollection(db.getName(),ownedTarget).getNamespace());
                        plus.dropCollection(db.getName(),ownedTarget);
                    }
                    confirmDropped(ownedTarget);
                } finally { name=original; }
                assertEquals(data(),mapper.list(Document.class));
                assertEquals(data(),raw.find().into(new ArrayList<>()));
                assertTrue(commands.stream().anyMatch(d->original.equals(d.get("find"))));
            }));
        }
        return tests;
    }

    @TestFactory List<DynamicTest> runtimeUtilities() {
        var tests=new ArrayList<DynamicTest>();
        var properties=base.getMongoPlusClient().getBaseProperty();
        for (var method:methods(MongoUtil.class,"getMongo")) {
            tests.add(test(key(method),method,()->{
                String alias=name+"_driver_"+method.getParameterCount();
                assertFalse(DataSourceNameCache.getBasePropertyMap().containsKey(alias));
                try (var child=method.getParameterCount()==2 ? MongoUtil.getMongo(alias,properties) :
                        MongoUtil.getMongo(alias,properties,com.mongodb.connection.SslSettings.builder().build())) {
                    assertSame(properties,DataSourceNameCache.getBaseProperty(alias));
                    awaitReady(child.getDatabase(db.getName()));
                    reset();
                    compare(child.getDatabase(db.getName()).getCollection(name));
                    assertNotEquals(clusters.get(0),clusters.get(1));
                } finally {DataSourceNameCache.getBasePropertyMap().remove(alias);}
            }));
        }
        var mask=api(IPAddressUtil.class,"maskSensitiveInfo",String.class);
        tests.add(test("maskBeforeConnection",mask,()->{
            var connection=new UrlJoint(properties).jointMongoUrl();
            var masked=IPAddressUtil.maskSensitiveInfo(connection);
            if (connection.contains("@")) {
                assertTrue(masked.startsWith("mongodb://***:***@") || masked.startsWith("mongodb+srv://***:***@"),
                        "MongoDB userinfo must be masked");
            }
            assertEquals("mongodb://***:***@192.*.*.1:**017/",IPAddressUtil.maskSensitiveInfo("mongodb://x:y@192.0.2.1:27017/"));
            String alias=name+"_mask";
            try (var child=MongoUtil.getMongo(alias,properties)) {
                awaitReady(child.getDatabase(db.getName()));
                compare(child.getDatabase(db.getName()).getCollection(name));
            } finally {DataSourceNameCache.getBasePropertyMap().remove(alias);}
        }));
        for(var m:methods(MongoPlusRegistry.class,"register")) {
            tests.add(test(key(m),m,()->{
                BaseMapper routed;
                if(m.getParameterCount()==2) {
                    assertSame(base,MongoPlusRegistry.register(BaseMapper.class,base));
                    routed=MongoPlusRegistry.get(BaseMapper.class);
                } else {
                    assertSame(base,MongoPlusRegistry.register(base));
                    routed=MongoPlusRegistry.get(base.getClass());
                }
                assertSame(base,routed);
                assertEquals(raw.find().into(new ArrayList<>()),routed.list(Row.class,Document.class));
                wire("find");
                cover(api(MongoPlusRegistry.class,"get",Class.class));
            }));
        }
        var print=api(MongoPlusBanner.class,"printBanner",boolean.class,BannerType.class);
        tests.add(test("runtimeDriverAndBanner",print,()->{
            String actual=MongoPlusVersion.getActualUseMongoDriverVersion();
            assertNotNull(actual);
            assertFalse(MongoPlusVersion.isMongoDriverVersionBefore(actual));
            assertTrue(MongoPlusVersion.isMongoDriverVersionBefore("99.0.0"));
            assertFalse(MongoPlusVersion.isMongoDriverVersionBefore("0.0.1"));
            var artifact=MongoClient.class.getProtectionDomain().getCodeSource().getLocation().getPath();
            assertTrue(artifact.contains("mongodb-driver-sync-"+actual));
            assertFalse(MongoPlusVersion.getMongoDriverVersion().isBlank());
            var stdout=System.out;
            var bytes=new ByteArrayOutputStream();
            try (var target=new PrintStream(bytes)) {
                System.setOut(target);
                MongoPlusBanner.printBanner(false,BannerType.DEFAULT);
                assertEquals(0,bytes.size());
                MongoPlusBanner.printBanner(true,BannerType.DEFAULT);
            } finally { System.setOut(stdout); }
            assertTrue(bytes.toString().contains("(v"+actual+")"));
            assertTrue(bytes.toString().contains("(v"+MongoPlusVersion.getVersion()+")"));
            compare(base.getMongoPlusClient().getCollection(Row.class));
            for (String op:List.of("getVersion","getMongoDriverVersion","getActualUseMongoDriverVersion"))
                cover(api(MongoPlusVersion.class,op));
            cover(api(MongoPlusVersion.class,"isMongoDriverVersionBefore",String.class));
        }));
        return tests;
    }

    @TestFactory List<DynamicTest> factories() {
        var tests=new ArrayList<DynamicTest>();
        String alias=name+"_client";
        for (var method:methods(MongoClientFactory.class,"getInstance")) {
            tests.add(test(key(method),method,()->{
                var factory=MongoClientFactory.getInstance();
                var previous=new LinkedHashMap<>(factory.getMongoClientMap());
                var primary=factory.getMongoClient();
                try {
                    var args=new ArrayList<Object>();
                    if (method.getParameterCount()==2) args.add(alias);
                    if (method.getParameterCount()>0) {
                        if (method.getParameterTypes()[0]==Map.class) args.add(Map.of("master",primary));
                        else args.add(primary);
                    }
                    var result=(MongoClientFactory)invoke(method,null,args);
                    assertSame(result,MongoClientFactory.getInstance());
                    if(method.getParameterCount()!=2)result.addMongoClient(alias,primary);
                    assertTrue(result.containsMongoClient(alias));
                    assertSame(primary,result.getMongoClient(alias));
                    compare(result.getMongoClient(alias).getDatabase(db.getName()).getCollection(name));
                    cover(api(MongoClientFactory.class,"addMongoClient",String.class,MongoClient.class));
                    cover(api(MongoClientFactory.class,"containsMongoClient",String.class));
                    cover(api(MongoClientFactory.class,"getMongoClient",String.class));
                    cover(api(MongoClientFactory.class,"getMongoClient"));
                } finally {
                    factory.getMongoClientMap().remove(alias);
                    MongoClientFactory.getInstance(previous);
                }
            }));
        }
        var select=api(DataSourceNameCache.class,"setDataSource",String.class);
        tests.add(test("threadDatasource",select,()->{
            var factory=MongoClientFactory.getInstance();
            var primary=factory.getMongoClient();
            var props=base.getMongoPlusClient().getBaseProperty();
            assertFalse(factory.containsMongoClient(alias));
            try {
                factory.addMongoClient(alias,primary);
                DataSourceNameCache.setBaseProperty(alias,props);
                DataSourceNameCache.setDataSource(alias);
                assertEquals(alias,DataSourceNameCache.getDataSourceOrNull());
                assertEquals(alias,DataSourceNameCache.getDataSource());
                assertSame(props,DataSourceNameCache.getBaseProperty(alias));
                assertTrue(db.getName().equals(DataSourceNameCache.getDatabase()));
                assertTrue(db.getName().equals(DataSourceNameCache.getDatabase(alias)));
                assertSame(primary,factory.getMongoClient());
                var scoped=factory.getMongoClient().getDatabase(DataSourceNameCache.getDatabase()).getCollection(name);
                DataSourceNameCache.clear();
                assertNull(DataSourceNameCache.getDataSourceOrNull());
                assertEquals("master",DataSourceNameCache.getDataSource());
                compare(scoped);
                for (String method:List.of("clear","getDataSource","getDataSourceOrNull","getDatabase"))
                    cover(api(DataSourceNameCache.class,method));
                cover(api(DataSourceNameCache.class,"setBaseProperty",String.class,BaseProperty.class));
                cover(api(DataSourceNameCache.class,"getBaseProperty",String.class));
                cover(api(DataSourceNameCache.class,"getDatabase",String.class));
            } finally {
                DataSourceNameCache.clear();
                DataSourceNameCache.getBasePropertyMap().remove(alias);
                factory.getMongoClientMap().remove(alias);
            }
        }));
        var close=api(MongoClientFactory.class,"close");
        tests.add(test("closePrivateClient",close,()->{
            var original=new HashMap<>(MongoClientFactory.getInstance().getMongoClientMap());
            var props=base.getMongoPlusClient().getBaseProperty();
            try (var child=MongoUtil.getMongo(alias,props)) {
                assertFalse(original.containsValue(child));
                awaitReady(child.getDatabase(db.getName()));
                var isolated=MongoClientFactory.getInstance(Map.of(alias,child));
                try {
                    var routed=isolated.getMongoClient(alias).getDatabase(db.getName()).getCollection(name);
                    assertEquals(raw.getNamespace(),routed.getNamespace());
                    assertEquals(data(),routed.find().into(new ArrayList<>()));
                    assertEquals(Set.of(alias),isolated.getMongoClientMap().keySet());
                    isolated.close();
                    assertThrows(IllegalStateException.class,()->routed.find().first());
                } finally { MongoClientFactory.getInstance(original); }
                compare(raw);
            } finally {DataSourceNameCache.getBasePropertyMap().remove(alias);}
        }));
        return tests;
    }
}
