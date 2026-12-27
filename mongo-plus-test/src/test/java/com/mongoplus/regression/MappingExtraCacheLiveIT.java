package com.mongoplus.regression;

import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.aware.Aware;
import com.mongoplus.cache.codec.*;
import com.mongoplus.cache.global.*;
import com.mongoplus.codecs.InstantCodec;
import com.mongoplus.codecs.LocalDateCodec;
import com.mongoplus.codecs.MongoPlusCodec;
import com.mongoplus.handlers.ReadHandler;
import com.mongoplus.holder.ExtraFieldsHolder;
import com.mongoplus.mapping.*;
import com.mongoplus.strategy.mapping.MappingStrategy;
import com.mongoplus.strategy.conversion.ConversionStrategy;
import org.bson.*;
import org.bson.codecs.*;
import org.bson.codecs.configuration.*;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraCacheLiveIT extends MappingExtraBase {
    public record Tag(String value) {}
    @CollectionName("mp_it_placeholder")
    public static class Entry {
        @ID public String id;
        @CollectionField("display_tags") public List<String> labels;
        public Tag group;
        @ExtraFields public ExtraFieldsHolder extras;
    }
    interface RowObserver extends Aware { void observe(Document row); }
    @TestFactory List<DynamicTest> cache() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(test("extra",api(ExtraFieldsHolder.class,"putValue",String.class,Object.class),this::extras));
        tests.add(test("field",api(InformationCache.class,"add",TypeInformation.class),this::fields));
        tests.add(test("mapper",api(MappingCache.class,"putMappingStrategy",Class.class,MappingStrategy.class),this::mapping));
        tests.add(test("codec",api(MapCodecCache.class,"getDefaultCodecRegistry"),this::codec));
        tests.add(test("aware",api(AwareHandlerCache.class,"putAware",Aware.class),this::aware));
        for (var m:methods(HandlerCache.class,"addReadHandler setReadHandler")) {
            tests.add(test(key(m),m,()->handlers(m)));
        }
        return tests;
    }

    void extras() {
        var expected=Document.parse("{_id:'extra',display_tags:['one','two'],score:3,flag:false}");
        raw.insertOne(new Document(expected));
        var row=bind(Entry.class).getById("extra");
        var observed=raw.find(new Document("_id","extra")).first();
        assertEquals(expected,observed);
        assertEquals(List.of("one","two"),row.labels);
        assertEquals(Set.of("score","flag"),row.extras.keySet());
        assertEquals(observed.get("score"),row.extras.getValue("score"));
        assertEquals(false,row.extras.getValue("flag",Boolean.class));
        assertEquals(Integer.class,row.extras.getType("score"));
        assertEquals("3",row.extras.getValue("score",Object::toString));
        assertThrows(ClassCastException.class,()->row.extras.getValue("score",String.class));
        row.extras.putValue("alias",observed.get("score"));
        assertEquals(observed.get("score"),row.extras.getValue("alias"));
        wire("find");
        called(ExtraFieldsHolder.class,"getValue",String.class);
        called(ExtraFieldsHolder.class,"getValue",String.class,Class.class);
        called(ExtraFieldsHolder.class,"getValue",String.class,Function.class);
        called(ExtraFieldsHolder.class,"getType",String.class);
    }

    void fields() throws Exception {
        var field=Entry.class.getField("labels");
        var annotation=field.getAnnotation(CollectionField.class);
        FieldCache.setCollectionFieldMapCache(field,annotation);
        FieldCache.setGenericTypeMapCache(field,field.getGenericType());
        assertEquals(annotation,FieldCache.getCollectionField(field));
        assertEquals(field.getGenericType(),FieldCache.getGenericType(field));
        FieldCache.setCollectionFieldMapCache(Map.of(field,annotation));
        FieldCache.setGenericTypeMapCache(Map.of(field,field.getGenericType()));
        var info=TypeInformation.of(Entry.class);
        InformationCache.add(info);
        assertSame(info,InformationCache.get(Entry.class));
        var label=info.getField("display_tags");
        assertEquals(field.getGenericType(),label.getGenericType());
        var doc=new Document("_id","cached").append(label.getName(),List.of("blue"));
        raw.insertOne(doc);
        var actual=bind(Entry.class).getById("cached");
        assertEquals("cached",actual.id);
        assertEquals(doc.get("display_tags"),actual.labels);
        assertEquals(doc,readStored("cached"));
        called(InformationCache.class,"get",Class.class);
        called(FieldCache.class,"getGenericType",Field.class);
        called(FieldCache.class,"getCollectionField",Field.class);
        called(FieldCache.class,"setCollectionFieldMapCache",Field.class,CollectionField.class);
        called(FieldCache.class,"setGenericTypeMapCache",Field.class,Type.class);
        called(FieldCache.class,"setCollectionFieldMapCache",Map.class);
        called(FieldCache.class,"setGenericTypeMapCache",Map.class);
    }

    void mapping() {
        var oldWrite=MappingCache.getMappingStrategy(Tag.class);
        var oldRead=ConversionCache.getConversionStrategy(Tag.class);
        var oldSimple=SimpleCache.getSimpleTypeHolder();
        try {
            MappingStrategy<Tag> write=t->"tag:"+t.value();
            ConversionStrategy<Tag> read=(v,t,c)->new Tag(v.toString().substring(4));
            MappingCache.putMappingStrategy(Tag.class,write);
            ConversionCache.putConversionStrategy(Tag.class,read);
            assertSame(write,MappingCache.getMappingStrategy(Tag.class));
            assertSame(read,ConversionCache.getConversionStrategy(Tag.class));
            SimpleCache.setSimpleTypeHolder(new SimpleTypeHolder(Set.of(Tag.class),oldSimple));
            assertTrue(SimpleCache.getSimpleTypeHolder().isSimpleType(Tag.class));
            var entry=new Entry();
            entry.id="custom-mapping";
            entry.group=new Tag("active");
            var items=bind(Entry.class);
            assertTrue(items.save(entry));
            var observed=raw.find(new Document("_id",entry.id)).first();
            assertEquals("tag:active",observed.get("group"));
            assertEquals(observed,wire("insert").getList("documents",Document.class).get(0));
            assertEquals(entry.group,items.getById(entry.id).group);
            called(ConversionCache.class,"putConversionStrategy",Class.class,ConversionStrategy.class);
            called(ConversionCache.class,"getConversionStrategy",Class.class);
            called(MappingCache.class,"getMappingStrategy",Class.class);
            called(SimpleCache.class,"getSimpleTypeHolder");
            called(SimpleCache.class,"setSimpleTypeHolder",SimpleTypeHolder.class);
        } finally {
            MappingCache.putMappingStrategy(Tag.class,oldWrite);
            ConversionCache.putConversionStrategy(Tag.class,oldRead);
            SimpleCache.setSimpleTypeHolder(oldSimple);
        }
    }

    void codec() {
        var prior=new ArrayList<>(MongoPlusCodecCache.getAllCodec());
        var extra=new com.mongoplus.codecs.Jsr310CodecProvider();
        try {
            MongoPlusCodecCache.clear();
            assertTrue(MongoPlusCodecCache.isEmpty());
            var local=new LocalDateCodec();
            MongoPlusCodecCache.addCodec(local);
            MongoPlusCodecCache.addAllCodec(List.of(new InstantCodec()));
            MongoPlusCodecCache.remove(local);
            assertEquals(1,MongoPlusCodecCache.getAllCodec().size());
            MapCodecCache.addCodecProvider(extra);
            assertTrue(MapCodecCache.getAllCodecProvider().contains(extra));
            var standard=MapCodecCache.withUuidRepresentation(MapCodecCache.getDefaultCodecRegistry(),UuidRepresentation.STANDARD);
            var registry=CodecRegistries.fromRegistries(CodecRegistries.fromCodecs(
                    MongoPlusCodecCache.getAllCodec().toArray(new Codec<?>[0])),standard);
            var id=UUID.randomUUID();
            var instant=Instant.parse("2025-05-06T01:02:03.004Z");
            Document doc=Document.parse("{_id:'codec-cache'}",MapCodecCache.getDefaultCodec());
            var bson=doc.toBsonDocument();
            var fields=new BsonDocument();
            try (var writer=new BsonDocumentWriter(fields)) {
                writer.writeStartDocument();
                writer.writeName("uuid");
                registry.get(UUID.class).encode(writer,id,EncoderContext.builder().build());
                writer.writeName("time");
                registry.get(Instant.class).encode(writer,instant,EncoderContext.builder().build());
                writer.writeEndDocument();
            }
            fields.put("_id",bson.get("_id"));
            raw.withDocumentClass(BsonDocument.class).insertOne(fields);
            var result=readStored("codec-cache");
            assertEquals(new BsonBinary(id,UuidRepresentation.STANDARD),result.toBsonDocument().get("uuid"));
            assertEquals(Date.from(instant),result.get("time"));
            called(MapCodecCache.class,"getDefaultCodec");
            called(MapCodecCache.class,"getAllCodecProvider");
            called(MapCodecCache.class,"addCodecProvider",CodecProvider.class);
            called(MapCodecCache.class,"withUuidRepresentation",CodecRegistry.class,UuidRepresentation.class);
            called(MongoPlusCodecCache.class,"isEmpty");
            called(MongoPlusCodecCache.class,"getAllCodec");
            called(MongoPlusCodecCache.class,"addCodec",MongoPlusCodec.class);
            called(MongoPlusCodecCache.class,"addAllCodec",Collection.class);
            called(MongoPlusCodecCache.class,"clear");
            called(MongoPlusCodecCache.class,"remove",MongoPlusCodec.class);
        } finally {
            MapCodecCache.getAllCodecProvider().remove(extra);
            MongoPlusCodecCache.clear();
            MongoPlusCodecCache.addAllCodec(prior);
        }
    }

    void aware() {
        var result=new ArrayList<Document>();
        RowObserver observer=result::add;
        AwareHandlerCache.putAware(observer);
        try {
            assertSame(AwareHandlerCache.getInstance(),AwareHandlerCache.getInstance());
            var doc=readStored("r1");
            for (var handler:AwareHandlerCache.listHandlers(RowObserver.class)) handler.observe(doc);
            assertEquals(List.of(data().get(0)),result);
            called(AwareHandlerCache.class,"getInstance");
            called(AwareHandlerCache.class,"listHandlers",Class.class);
        } finally { AwareHandlerCache.listHandlers(RowObserver.class).remove(observer); }
    }

    void handlers(Method m) throws Throwable {
        var previous=new ArrayList<>(HandlerCache.getReadHandler());
        try {
            var trace=new ArrayList<Integer>();
            class Marker implements ReadHandler {
                private final int priority;
                Marker(int priority){this.priority=priority;}
                public Integer order(){return priority;}
                public Object read(FieldInformation f,Object value) {
                    if ("tag".equals(f.getName())) {
                        trace.add(priority);
                        return value.toString()+priority;
                    }
                    return value;
                }
            }
            boolean multiple=m.getParameterTypes()[0]==List.class;
            Object value=multiple?List.of(new Marker(8),new Marker(7)):new Marker(7);
            invoke(m,null,List.of(value));
            HandlerCache.sortReadHandler();
            var doc=raw.find(new Document("_id","r2")).first();
            assertEquals(doc.get("tag")+(multiple?"78":"7"),mapper.getById("r2").tag);
            assertEquals(multiple?List.of(7,8):List.of(7),trace);
            called(HandlerCache.class,"sortReadHandler");
            called(HandlerCache.class,"getReadHandler");
        } finally {
            HandlerCache.getReadHandler().clear();
            HandlerCache.getReadHandler().addAll(previous);
        }
    }
}
