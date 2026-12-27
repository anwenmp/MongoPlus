package com.mongoplus.regression;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.cache.global.HandlerCache;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.encryptor.AESExample;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.handlers.DataSourceHandler;
import com.mongoplus.handlers.ReadHandler;
import com.mongoplus.handlers.collection.*;
import com.mongoplus.mapping.FieldInformation;
import com.mongoplus.property.*;
import org.bson.Document;
import org.junit.jupiter.api.DynamicTest;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import java.util.*;
import java.util.function.Function;
import static com.mongoplus.regression.Live.*;
import static org.junit.jupiter.api.Assertions.*;

final class ContainerExtraBoot {
    private final ContainerExtraLiveIT it;
    private final ConfigurableApplicationContext context;
    private final boolean boot3="boot3".equals(System.getProperty("live.profile"));

    ContainerExtraBoot(ContainerExtraLiveIT it) throws Exception {
        this.it=it;
        var type=Class.forName("com.mongoplus.annotation.SpelAnnotationHandler");
        var handler=it.container.bean(type);
        context=(ConfigurableApplicationContext)(boot3 ? type.getField("applicationContext").get(handler) :
                type.getMethod("applicationContext").invoke(handler));
    }

    List<DynamicTest> cases() throws Exception {
        var tests=new ArrayList<DynamicTest>();
        var cfg=Class.forName("com.mongoplus.config.MongoPlusConfiguration");
        var properties=Class.forName("com.mongoplus.config.MongoPropertyConfiguration");
        var encryptor=Class.forName("com.mongoplus.property.EncryptionPostProcessor");
        var override=Class.forName("com.mongoplus.config.OverrideMongoConfiguration");
        var client=it.base.getMongoPlusClient().getMongoClient();
        var spel=api(cfg,"spelAnnotationHandler",ApplicationContext.class);
        tests.add(it.test("spelFactory",spel,()->{
            String column;
            var previous=AnnotationOperate.getAnnotationHandler();
            try {
                var handler=(AnnotationHandler)spel.invoke(it.container.bean(cfg),context);
                column=handler.getProperty("#'score'",Function.identity());
            } finally { AnnotationOperate.setAnnotationHandler(previous); }
            it.query(client,it.db.getName(),column);
        }));
        var init=api(properties,"init");
        tests.add(it.test("mongoProperties",init,()->{
            var type=Class.forName(boot3 ? "org.springframework.boot.autoconfigure.mongo.MongoProperties":
                    "org.springframework.boot.mongodb.autoconfigure.MongoProperties");
            var bound=type.getConstructor().newInstance();
            var source=it.container.bean(MongoDBConnectProperty.class);
            Object adapter=properties.getConstructor(MongoDBConnectProperty.class,type).newInstance(source,bound);
            type.getMethod("setDatabase",String.class).invoke(bound,"unset");
            init.invoke(adapter);
            assertTrue(Objects.equals(it.settings.get("host"),type.getMethod("getHost").invoke(bound)));
            assertTrue(Objects.equals(it.settings.get("username"),type.getMethod("getUsername").invoke(bound)));
            it.query(client,(String)type.getMethod("getDatabase").invoke(bound),"score");
        }));
        var process=api(encryptor,"postProcessEnvironment",ConfigurableEnvironment.class,SpringApplication.class);
        tests.add(it.test("encryptedQueryColumn",process,()->{
            var env=new StandardEnvironment();
            String key=AESExample.generateRandom();
            String protectedColumn="${ENC:"+AESExample.encrypt("score",key)+"}";
            var source=new OriginTrackedMapPropertySource("regression",Map.of("mpw.key",key,"query.column",protectedColumn));
            env.getPropertySources().addFirst(source);
            process.invoke(encryptor.getConstructor().newInstance(),env,new SpringApplication(Containers.Spring.Application.class));
            assertEquals(protectedColumn,source.getProperty("query.column"));
            it.query(client,it.db.getName(),env.getProperty("query.column"));
        }));
        var method=boot3 ? api(override,"mongo",ObjectProvider.class,MongoClientSettings.class) :
                api(override,"mongo",MongoClient.class);
        tests.add(it.test("overrideMongo",method,()->{
            MongoClient actual;
            if (boot3) {
                var settings=new MongoSpringProperty();
                settings.setOverrideMongoClient(false);
                var adapter=override.getConstructor(MongoClient.class,MongoSpringProperty.class).newInstance(client,settings);
                actual=(MongoClient)method.invoke(adapter,context.getBeanProvider(Class.forName(
                        "org.springframework.boot.autoconfigure.mongo.MongoClientSettingsBuilderCustomizer")),MongoClientSettings.builder().build());
            } else {
                actual=(MongoClient)method.invoke(override.getConstructor().newInstance(),client);
            }
            assertSame(client,actual);
            it.query(actual,it.db.getName(),"score");
        }));
        var aspect=Class.forName("com.mongoplus.datasource.MongoDataSourceAspect");
        tests.add(it.test("dynamicDatasource",api(MongoDs.class,"dsHandler"),()->{
            var proxy=new AspectJProxyFactory(new Routed());
            proxy.addAspect(it.container.bean(aspect));
            Routed route=proxy.getProxy();
            assertNull(DataSourceNameCache.getDataSourceOrNull());
            var result=route.rows(it);
            it.wire("find");
            assertNull(DataSourceNameCache.getDataSourceOrNull());
            assertEquals(it.raw.find(new Document("score",3)).into(new ArrayList<>()),result);
            it.cover(api(MongoDs.class,"value"));
            it.cover(api(aspect,"manageDataSource",Class.forName("org.aspectj.lang.ProceedingJoinPoint")));
        }));
        if (boot3) {
            var factory=Class.forName("com.mongoplus.factory.MongoClientFactoryBean");
            var get=api(factory,"getObject");
            tests.add(it.test("clientFactory",get,()->{
                var provider=factory.getConstructor(MongoClientFactory.class).newInstance(it.container.bean(MongoClientFactory.class));
                var type=api(factory,"getObjectType");
                var exposed=(Class<?>)type.invoke(provider);
                var value=get.invoke(provider);
                assertEquals(MongoClient.class,exposed);
                assertTrue(exposed.isInstance(value));
                assertSame(client,value);
                it.query((MongoClient)value,it.db.getName(),"score");
                it.cover(type);
            }));
            var auto=Class.forName("com.mongoplus.config.MongoPlusAutoConfiguration");
            for(String name:List.of("init","setReadHandler")) {
                var handler=api(auto,name);
                tests.add(it.test("readHandler."+name,handler,()->{
                    var fields=new ArrayList<String>();
                    ReadHandler h=new ReadHandler() {
                        public Object read(FieldInformation f,Object source) {
                            if ("tag".equals(f.getName())) {
                                fields.add(f.getName());
                                return "mapped-"+source;
                            }
                            return source;
                        }
                    };
                    var previous=List.copyOf(HandlerCache.getReadHandler());
                    var factoryBean=context.getBeanFactory();
                    var key="liveRead"+name;
                    factoryBean.registerSingleton(key,h);
                    try {
                        handler.invoke(it.container.bean(auto));
                        assertTrue(HandlerCache.getReadHandler().contains(h));
                        var row=it.mapper.getById("r3");
                        it.wire("find");
                        var dbRow=it.raw.find(new Document("_id","r3")).first();
                        assertEquals(data().get(2),dbRow);
                        assertEquals("mapped-"+dbRow.getString("tag"),row.tag);
                        assertEquals(List.of("tag"),fields);
                    } finally {
                        HandlerCache.getReadHandler().clear();
                        HandlerCache.getReadHandler().addAll(previous);
                        ((org.springframework.beans.factory.support.DefaultSingletonBeanRegistry)factoryBean).destroySingleton(key);
                    }
                }));
            }
        }
        return tests;
    }

    public static class Alias implements DataSourceHandler {
        public String getDataSource(String value) {
            assertEquals("alias",value);
            return "master";
        }
    }
    public static class Routed {
        @MongoDs(value="alias",dsHandler=Alias.class)
        public List<Document> rows(ContainerExtraLiveIT it) {
            assertEquals("master",DataSourceNameCache.getDataSourceOrNull());
            return it.mapper.list(new QueryWrapper<Row>().eq("score",3),Document.class);
        }
    }
}
