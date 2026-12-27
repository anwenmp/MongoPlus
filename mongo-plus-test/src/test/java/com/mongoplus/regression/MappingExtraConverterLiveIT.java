package com.mongoplus.regression;

import com.mongodb.client.MongoIterable;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.mapping.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraConverterLiveIT extends MappingExtraBase {
    @CollectionName("mp_it_placeholder")
    public static class Sample {
        @ID public String id;
        @CollectionField("external") public int score;
        @CollectionField(exist=false) public String transientName;
    }

    @TestFactory List<DynamicTest> conversion() {
        var cases=new ArrayList<DynamicTest>();
        for (var type:List.of(MongoWriter.class,MongoConverter.class,EntityRead.class,AbstractMongoConverter.class,MappingMongoConverter.class))
            for (var method:declared(type))
                cases.add(test(key(method),method,()->check(method)));
        return cases;
    }

    Sample sample(String id,int score) {
        var field=new Sample();
        field.id=id;
        field.score=score;
        field.transientName="ignored";
        return field;
    }
    int sequence;
    void check(Method m) throws Throwable {
        var converter=(MappingMongoConverter)base.getMongoConverter();
        String name=m.getName();
        String id="m"+(++sequence);
        var in=sample(id,7);
        var expected=new Document("_id",id).append("external",7);
        var p=Arrays.asList(m.getParameterTypes());
        if (name.startsWith("write")) {
            boolean map=p.get(0)==Map.class||name.equals("writeBatch");
            boolean batch=name.endsWith("Batch");
            boolean hasId=map||name.startsWith("writeBy");
            Object item=map?new LinkedHashMap<>(expected):in;
            var sink=new Document();
            var list=new ArrayList<Document>();
            var args=new ArrayList<Object>();
            args.add(batch?List.of(item):item);
            if (p.size()>1) args.add(batch?list:sink);
            if (p.size()>2) args.add(TypeInformation.of(in));
            Object result=invoke(m,converter,args);
            var output=batch?(Document)((List<?>)(result==null?list:result)).get(0):(Document)(result==null?sink:result);
            if (!hasId) {
                assertFalse(output.containsKey("_id"));
                output.put("_id",id);
                if (name.equals("writeInternal")) expected.put("id",id);
            }
            raw.insertOne(output);
            assertEquals(expected,wire("insert").getList("documents",Document.class).get(0));
            assertEquals(expected,readStored(id));
            return;
        }
        raw.insertOne(new Document(expected));
        var doc=readStored(id);
        var type=new TypeReference<Sample>(){};
        var cursor=raw.find(new Document("_id",id));
        var args=new ArrayList<Object>();
        if (name.startsWith("read")||name.equals("convertDocument")) {
            args.add(p.get(0)==MongoIterable.class?cursor:doc);
            args.add(p.get(1)==Class.class?Sample.class:type);
            if (p.size()>2) args.add(true);
            Object result=invoke(m,converter,args);
            Sample sample;
            if (result instanceof List<?> list) {
                assertEquals(1,list.size());
                sample=(Sample)list.get(0);
            } else sample=(Sample)result;
            assertEquals(7,sample.score);
            if (name.equals("readInternal")&&p.size()==2) assertNull(sample.id);
            else assertEquals(id,sample.id);
            assertNull(sample.transientName);
            return;
        }
        switch (name) {
            case "batchReSetIdValue","reSetIdValue" -> {
                var blank=new Sample();
                if (name.equals("batchReSetIdValue")) invoke(m,converter,List.of(List.of(blank),List.of(doc)));
                else invoke(m,converter,List.of(blank,doc));
                assertEquals(id,blank.id);
            }
            case "checkObjectId" -> {
                String generated=new ObjectId().toHexString();
                var row=sample(generated,12);
                assertTrue(bind(Sample.class).save(row));
                var rawId=raw.find(new Document("_id",new ObjectId(generated))).first().get("_id");
                assertEquals(true,invoke(m,converter,List.of(rawId.toString())));
                assertEquals(false,invoke(m,converter,List.of(rawId)));
            }
            case "getConversionStrategy" -> {
                var strategy=(com.mongoplus.strategy.conversion.ConversionStrategy<?>)invoke(m,converter,List.of(String.class));
                assertEquals("7",strategy.convertValue(doc.get("external"),String.class,converter));
            }
            case "convertCollection" -> {
                var list=invoke(m,converter,List.of(String.class,List.of(doc.get("external")),new ArrayList<>()));
                assertEquals(List.of("7"),list);
            }
            case "convertMap" -> {
                var map=invoke(m,converter,List.of(String.class,doc,new HashMap<>()));
                assertEquals(Map.of("_id",id,"external","7"),map);
            }
            case "createMapInstance" -> {
                var map=(Map<?,?>)invoke(m,converter,List.of(Map.class));
                assertTrue(map.isEmpty());
                assertEquals(Map.of("_id",id,"external","7"),converter.convertMap(String.class,doc,map));
            }
            case "getGenericTypeClass" -> {
                var parameter=(ParameterizedType)new TypeReference<List<String>>(){}.getType();
                var field=(Type)invoke(m,null,List.of(parameter,0));
                assertEquals(String.class,field);
                assertEquals(List.of("7"),converter.convertCollection(field,List.of(doc.get("external")),new ArrayList<>()));
            }
            default -> fail(name);
        }
    }
}
