package com.mongoplus.regression;

import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.handlers.collection.AnnotationHandler;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.*;
import com.mongoplus.mapping.MongoConverter;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeLiveIT extends Live {
    @TestFactory List<DynamicTest> runtime() throws Exception {
        boolean solon = "solon".equals(System.getProperty("live.profile"));
        var configClass = Class.forName("com.mongoplus.config.MongoPlusConfiguration");
        var factory = configClass.getMethod(solon?"baseMapper":"mongoBaseMapper",MongoPlusClient.class,MongoConverter.class);
        List<DynamicTest> tests = new ArrayList<>();
        tests.add(test("mapperBean",factory,()->{
            var instance = factory.invoke(container.bean(configClass),container.bean(MongoPlusClient.class),
                    container.bean(MongoConverter.class));
            BaseMapper configured = (BaseMapper)instance;
            assertSame(base.getMongoPlusClient(),configured.getMongoPlusClient());
            var actual = configured.list(new QueryWrapper<Row>().eq(Row::getScore,3),Row.class,Document.class);
            wire("find");
            assertEquals(raw.find(new Document("score",3)).into(new ArrayList<>()),actual);
        }));
        if (!solon) {
            var handler = Class.forName("com.mongoplus.annotation.SpelAnnotationHandler");
            tests.add(test("spel",api(handler,"getProperty",Object.class,Function.class),()->{
                var bean = (AnnotationHandler)container.bean(handler);
                String field = bean.getProperty("#'score'",Function.identity());
                assertEquals("score",field);
                var actual = mapper.list(new QueryWrapper<Row>().eq(field,3),Document.class);
                wire("find");
                assertEquals(raw.find(new Document("score",3)).into(new ArrayList<>()),actual);
            }));
        }
        tests.add(test("mapperAccess",api(MongoMapper.class,"getCollection"),()->{
            var impl = (MongoMapperImpl<Row>) mapper;
            impl.setBaseMapper(base);
            impl.setClazz(Row.class);
            assertEquals(Row.class,impl.getClazz());
            cover(api(MongoMapperImpl.class,"getClazz"));
            cover(api(MongoMapperImpl.class,"setClazz",Class.class));
            cover(api(MongoMapperImpl.class,"setBaseMapper",BaseMapper.class));
            assertSame(base,mapper.getBaseMapper());
            assertEquals(Row.class,mapper.getGenericityClass());
            assertEquals(name,mapper.getCollection().getNamespace().getCollectionName());
            assertEquals(mapper.list(Document.class),mapper.getCollection().find().into(new ArrayList<>()));
            wire("find");
            cover(api(MongoMapper.class,"getBaseMapper"));
            cover(api(MongoMapper.class,"getGenericityClass"));
            for (String op : List.of("getCollection","getGenericityClass","getBaseMapper"))
                cover(api(MongoMapperImpl.class,op));
        }));
        tests.add(test("queryFactory",api(QueryWrapper.class,"lambdaQuery"),()->{
            var q = new QueryWrapper<Row>().lambdaQuery().eq(Row::getScore,2);
            var rows = mapper.list(q,Document.class);
            wire("find");
            assertEquals(raw.find(new Document("score",2)).into(new ArrayList<>()),rows);
        }));
        var page = api(AbstractBaseMapper.class,"getPageResult",com.mongodb.client.FindIterable.class,
                long.class,com.mongoplus.model.PageParam.class,com.mongoplus.mapping.TypeReference.class,MongoConverter.class);
        tests.add(test("pageConversion",page,()->{
            var collection = base.getMongoPlusClient().getCollection(Row.class);
            assertEquals(raw.getNamespace(),collection.getNamespace());
            var cursor = base.getExecute().executeQuery(new Document(),null,new com.mongodb.BasicDBObject("_id",1),
                    Document.class,collection);
            var result = ((AbstractBaseMapper)base).getPageResult(cursor,4,new com.mongoplus.model.PageParam(2,2),
                    new com.mongoplus.mapping.TypeReference<Row>(){},base.getMongoConverter());
            assertEquals(2,result.getTotalPages());
            assertEquals(raw.find().sort(new Document("_id",1)).skip(2).limit(2).into(new ArrayList<>()),
                    result.getContentData().stream().map(ReadLiveIT::document).toList());
            for (String op:List.of("getMongoPlusClient","getExecute","getMongoConverter")) {
                cover(api(SuperMapper.class,op));
                cover(api(base.getClass(),op));
            }
        }));
        return tests;
    }
}
