package com.mongoplus.regression;

import com.mongodb.client.model.*;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.annotation.index.*;
import com.mongoplus.enums.*;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapping.TypeInformation;
import com.mongoplus.model.IndexMetaObject;
import com.mongoplus.parser.index.*;
import com.mongoplus.toolkit.AutoUtil;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AnnotationIndexLiveIT extends Live {
    @CollectionName("mp_it_placeholder")
    @MongoIndexDs(dataSource="master")
    @MongoCompoundIndex(name="pair", value="{tag:1,score:-1}", unique=true, background=true, sparse=true)
    @MongoCompoundIndex(name="rated", value="{score:1,tag:1}", partialFilterExpression="{score:{$gt:0}}")
    @MongoTextIndex(fields={"tag","title"},name="mpwords",language=TextLanguages.FRENCH,textIndexVersion=3)
    public static class Meta {
        @MongoIndex(name="score_desc", unique=true, sparse=true, direction=IndexDirection.DESC,background=true)
        public Integer score;
        @MongoIndex(name="title_partial", partialFilterExpression="{$exists:true}") public String title;
        @MongoIndex(name="expires",expireAfterSeconds=3600) public Date expiry;
        @MongoIndex(name="lifespan",expireAfter="2h") public Date timestamp;
        public String tag;
        @MongoGeoIndex(type=GeoType.SPHERE) public Document loc;
        @MongoHashIndex public String code;
    }

    @CollectionName("mp_it_placeholder")
    @TimeSeries(dataSource="master",timeField="$moment",metaField="$device",granularity=TimeSeriesGranularity.MINUTES,expireAfter=86400)
    public static class Series {
        @CollectionField("at") public Date moment;
        @CollectionField("sensor") public String device;
    }

    @CollectionName("mp_it_placeholder")
    @TimeSeries(timeField="moment",bucketMaxSpan=1800,bucketRounding=1800)
    public static class Timed {
        public Date moment;
    }

    @TestFactory List<DynamicTest> definitions() {
        return List.of(
            test("regular",api(AutoUtil.class,"autoCreateIndexes",Collection.class,MongoPlusClient.class),this::regular),
            test("granularity",api(TimeSeries.class,"granularity"),()->series(Series.class)),
            test("bucket",api(TimeSeries.class,"bucketMaxSpan"),()->series(Timed.class)));
    }

    void mark(Class<?> type,String fields) {
        for (var field:fields.split(" ")) cover(api(type,field));
    }

    List<Document> indexes(com.mongodb.client.MongoCollection<Document> c) {
        List<Document> docs=c.listIndexes().into(new ArrayList<>());
        docs.sort(Comparator.comparing(d->d.getString("name")));
        return docs;
    }

    void regular() throws Exception {
        var nativeCollection=create(name+"_native");
        nativeCollection.insertMany(data());
        var client = base.getMongoPlusClient();
        assertEquals(name,client.getCollectionName(Meta.class));
        assertEquals(raw.getNamespace(),client.getCollectionManager("master",Meta.class).getCollection(Meta.class).getNamespace());
        var models=new Resolver().resolve(Meta.class);
        assertEquals("master",models.getDataSource());
        assertEquals(9,models.getIndexModels().size());
        AutoUtil.autoCreateIndexes(List.of(Meta.class),client);
        var sent=wire("createIndexes").getList("indexes",Document.class);
        var expected=List.of(
            new IndexModel(new Document("score",-1),new IndexOptions().name("score_desc").unique(true).sparse(true).background(true)),
            new IndexModel(new Document("title",1),new IndexOptions().name("title_partial")
                    .partialFilterExpression(Document.parse("{title:{$exists:true}}"))),
            new IndexModel(new Document("expiry",1),new IndexOptions().name("expires").expireAfter(3600L,TimeUnit.SECONDS)),
            new IndexModel(new Document("timestamp",1),new IndexOptions().name("lifespan").expireAfter(7200L,TimeUnit.SECONDS)),
            new IndexModel(Document.parse("{tag:1,score:-1}"),new IndexOptions().name("pair").unique(true).sparse(true).background(true)),
            new IndexModel(Document.parse("{score:1,tag:1}"),new IndexOptions().name("rated")
                    .partialFilterExpression(Document.parse("{score:{$gt:0}}"))),
            new IndexModel(Document.parse("{tag:'text',title:'text'}"),new IndexOptions().name("mpwords").defaultLanguage("french").textVersion(3)),
            new IndexModel(new Document("code","hashed")), new IndexModel(new Document("loc","2dsphere")));
        nativeCollection.createIndexes(expected);
        var reference=commands.stream().filter(d->nativeCollection.getNamespace().getCollectionName().equals(d.get("createIndexes")))
            .findFirst().orElseThrow().getList("indexes",Document.class);
        assertEquals(reference.size(),sent.size());
        assertEquals(new HashSet<>(reference),new HashSet<>(sent));
        assertEquals(indexes(nativeCollection),indexes(raw));
        assertEquals(10,indexes(raw).size());
        assertEquals(data(),mapper.list(Document.class));
        mark(MongoIndex.class,"name direction unique sparse background expireAfter expireAfterSeconds partialFilterExpression");
        mark(MongoCompoundIndex.class,"name value unique sparse background partialFilterExpression");
        mark(MongoCompoundIndexes.class,"value");
        mark(MongoIndexDs.class,"dataSource");
        mark(MongoGeoIndex.class,"type");
        mark(MongoTextIndex.class,"name fields language textIndexVersion");
        cover(api(Resolver.class,"resolve",Class.class));
        cover(api(MongoPlusClient.class,"getCollectionManager",String.class,Class.class));
        for (var parser:List.of(new CompoundParser(),new GeoParser(),new HashParser(),new IndexParser(),new TextParser())) {
            var type=TypeInformation.of(Meta.class);
            assertTrue(parser.activate().apply(type));
            IndexMetaObject meta=new IndexMetaObject();
            meta.setTypeInformation(type);
            meta.setIndexModels(new ArrayList<>());
            parser.parse(type,meta);
            assertFalse(meta.getIndexModels().isEmpty());
            for (var model:meta.getIndexModels()) {
                var key=model.getKeys().toBsonDocument();
                assertTrue(sent.stream().anyMatch(d->d.get("key",Document.class).toBsonDocument().equals(key)));
            }
            cover(api(parser.getClass(),"activate"));
            cover(api(parser.getClass(),"parse",TypeInformation.class,IndexMetaObject.class));
        }
        cover(api(Parser.class,"activate"));
        cover(api(Parser.class,"parse",TypeInformation.class,IndexMetaObject.class));
    }

    void series(Class<?> type) throws Exception {
        boolean custom=type==Timed.class;
        var hello=db.runCommand(new Document("hello",1));
        assumeTrue(hello.getInteger("maxWireVersion",0)>=(custom?21:13),"NOT_RUN time series server version");
        String save=name;
        try {
            name=save+(custom?"_timed":"_series");
            assertTrue(name.matches("mp_it_[0-9a-f]{32}_annotationindex_(timed|series)"));
            assertEquals(name,AnnotationOperate.getCollectionName(type));
            assertEquals(db.getName(),base.getMongoPlusClient().getDatabase(type));
            var filter=new Document("name",name);
            assertNull(db.listCollectionNames().filter(filter).first());
            reset();
            AutoUtil.autoCreateTimeSeries(List.of(type),base.getMongoPlusClient());
            // AutoUtil suppresses server errors. Own only an acknowledged create for our exact namespace.
            if (success.contains("create") && commands.stream().anyMatch(d->name.equals(d.get("create")))) {
                owned.add(name);
                log("resources.tsv",name+"\tCREATED");
            }
            var options=wire("create").get("timeseries",Document.class);
            var state=db.listCollections().filter(filter).first();
            assertNotNull(state);
            assertEquals("timeseries",state.get("type"));
            var actual=state.get("options",Document.class);
            var ts=actual.get("timeseries",Document.class);
            String key=custom?"moment":"at";
            assertEquals(key,ts.getString("timeField"));
            assertEquals(key,options.getString("timeField"));
            if (custom) {
                for (String option:List.of("bucketMaxSpanSeconds","bucketRoundingSeconds")) {
                    assertEquals(1800L,((Number)options.get(option)).longValue());
                    assertEquals(1800L,((Number)ts.get(option)).longValue());
                }
                mark(TimeSeries.class,"bucketMaxSpan bucketRounding");
            } else {
                assertEquals("sensor",ts.get("metaField"));
                assertEquals("minutes",ts.get("granularity"));
                assertEquals(86400L,((Number)actual.get("expireAfterSeconds")).longValue());
                mark(TimeSeries.class,"metaField granularity dataSource expireAfter");
            }
            var nativeOptions=new TimeSeriesOptions(key);
            if (custom) nativeOptions.bucketMaxSpan(1800L,TimeUnit.SECONDS).bucketRounding(1800L,TimeUnit.SECONDS);
            else nativeOptions.granularity(TimeSeriesGranularity.MINUTES).metaField("sensor");
            var control=new CreateCollectionOptions().timeSeriesOptions(nativeOptions);
            if (!custom) control.expireAfter(86400,TimeUnit.SECONDS);
            String reference=name+"_native";
            db.createCollection(reference,control);
            owned.add(reference);
            log("resources.tsv",reference+"\tCREATED");
            assertEquals(db.listCollections().filter(new Document("name",reference)).first().get("options"),actual);
            var collection=db.getCollection(name);
            collection.insertOne(new Document(key,Date.from(Instant.now())).append("sensor","s"));
            assertEquals(collection.find().into(new ArrayList<>()),
                    base.list(type,Document.class));
            cover(api(TimeSeries.class,"timeField"));
            cover(api(AutoUtil.class,"autoCreateTimeSeries",Collection.class,MongoPlusClient.class));
        } finally { name=save; }
    }
}
