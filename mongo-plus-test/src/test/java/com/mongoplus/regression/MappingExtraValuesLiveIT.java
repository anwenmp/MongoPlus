package com.mongoplus.regression;

import com.mongodb.client.model.geojson.*;
import com.mongoplus.bson.OverridableUuidRepresentationCodecProvider;
import com.mongoplus.codecs.Jsr310CodecProvider;
import com.mongoplus.mapping.MongoConverter;
import com.mongoplus.strategy.conversion.ConversionStrategy;
import com.mongoplus.strategy.mapping.MappingStrategy;
import org.bson.*;
import org.bson.codecs.*;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.types.Binary;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.*;

import java.math.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraValuesLiveIT extends MappingExtraBase {
    enum Example { BLUE }
    record Value(String name,Class<?> type,Object input,Object expected) {}
    final Instant instant=Instant.parse("2024-08-12T05:06:07.123Z");
    final ZoneId zone=ZoneId.systemDefault();
    final LocalDateTime local=LocalDateTime.ofInstant(instant,zone);
    final LocalDate date=local.toLocalDate();
    final LocalTime time=local.toLocalTime();
    final Date timestamp=Date.from(instant);
    final byte[] bytes={1,0,-7,9};

    @TestFactory List<DynamicTest> reads() throws Exception {
        var cases=new ArrayList<DynamicTest>();
        var values=Arrays.asList(
            new Value("BigDecimal",BigDecimal.class,"0.0123",new BigDecimal("0.0123")),
            new Value("BigInteger",BigInteger.class,"12345678901234567890",new BigInteger("12345678901234567890")),
            new Value("Boolean",Boolean.class,1,true),
            new Value("Byte",Byte.class,31,(byte)31),
            new Value("ByteArray",byte[].class,new Binary(bytes),bytes),
            new Value("Date",Date.class,instant.toEpochMilli(),timestamp),
            new Value("Default",Object.class,21,21),
            new Value("Document",Document.class,new Document("p",3),new Document("p",3)),
            new Value("Double",Double.class,"2.125",2.125),
            new Value("Float",Float.class,"2.125",2.125F),
            new Value("Enum",Example.class,"BLUE",Example.BLUE),
            new Value("Instant",Instant.class,timestamp,instant),
            new Value("Integer",Integer.class,"-81",-81),
            new Value("Long",Long.class,"3000000000",3000000000L),
            new Value("String",String.class,22,"22"),
            new Value("LocalDate",LocalDate.class,instant.toEpochMilli(),local.minusHours(8).toLocalDate()),
            new Value("LocalDateTime",LocalDateTime.class,instant.toEpochMilli(),local),
            new Value("LocalTime",LocalTime.class,instant.toEpochMilli(),time),
            new Value("bson.BsonBoolean",BsonBoolean.class,true,BsonBoolean.TRUE),
            new Value("bson.BsonDateTime",BsonDateTime.class,timestamp,new BsonDateTime(instant.toEpochMilli())),
            new Value("bson.BsonString",BsonString.class,22,new BsonString("22")),
            new Value("bson.BsonInt32",BsonInt32.class,"-35",new BsonInt32(-35)),
            new Value("bson.BsonInt64",BsonInt64.class,"3000000000",new BsonInt64(3000000000L)),
            new Value("bson.BsonDouble",BsonDouble.class,"2.5",new BsonDouble(2.5))
        );
        var all=new ArrayList<>(values);
        var p=new Point(new Position(1.0,2.0));
        var line=Arrays.asList(new Position(1.0,2.0),new Position(3.0,4.0));
        var ring=Arrays.asList(new Position(1.0,2.0),new Position(3.0,4.0),new Position(5.0,1.0),new Position(1.0,2.0));
        for (Geometry geometry:Arrays.asList(p,new LineString(line),new MultiPoint(line),new MultiLineString(Arrays.asList(line,Arrays.asList(line.get(1),line.get(0)))),
                new Polygon(ring),new MultiPolygon(Arrays.asList(new PolygonCoordinates(ring))),
                new GeometryCollection(Arrays.asList(p,new LineString(line))))) {
            var doc=Document.parse(geometry.toJson());
            all.add(new Value("geo."+geometry.getClass().getSimpleName(),geometry.getClass(),doc,geometry));
            if (geometry==p) all.add(new Value("geo.Geometry",Geometry.class,doc,p));
        }
        for (var v:all) {
            Class<?> type=Class.forName("com.mongoplus.strategy.conversion.impl."+v.name()+"ConversionStrategy");
            var method=api(type,"convertValue",Object.class,Class.class,MongoConverter.class);
            cases.add(test(key(method),method,()->{
                Object fromDb=stored("read-"+v.name(),v.input()).get("value");
                assertEquals(v.input(),fromDb);
                ConversionStrategy<?> strategy=(ConversionStrategy<?>)type.getConstructor().newInstance();
                Object actual=strategy.convertValue(fromDb,v.type(),base.getMongoConverter());
                called(ConversionStrategy.class,"convertValue",Object.class,Class.class,MongoConverter.class);
                if (actual instanceof byte[] binary) assertArrayEquals((byte[])v.expected(),binary);
                else assertEquals(v.expected(),actual);
            }));
        }
        return cases;
    }

    @TestFactory List<DynamicTest> writes() throws Exception {
        var cases=new ArrayList<DynamicTest>();
        for (var v:Arrays.asList(
                new Value("BigDecimal",BigDecimal.class,new BigDecimal("1.25"),new Decimal128(new BigDecimal("1.25"))),
                new Value("BigInteger",BigInteger.class,new BigInteger("8000000000"),8000000000L),
                new Value("Enum",Enum.class,Example.BLUE,"BLUE"),
                new Value("LocalDate",LocalDate.class,date,Date.from(date.atStartOfDay(zone).toInstant())),
                new Value("LocalDateTime",LocalDateTime.class,local,timestamp),
                new Value("LocalTime",LocalTime.class,time,Date.from(time.atDate(LocalDate.ofEpochDay(0)).atZone(zone).toInstant())),
                new Value("Object",Object.class,new StringBuilder("preserved"),"preserved"))) {
            var type=Class.forName("com.mongoplus.strategy.mapping.impl."+v.name()+"MappingStrategy");
            var method=api(type,"mapping",v.type());
            cases.add(test(key(method),method,()->{
                Object value=invoke(method,type.getConstructor().newInstance(),Arrays.asList(v.input()));
                assertEquals(v.expected(),stored("write-"+v.name(),value).get("value"));
                called(MappingStrategy.class,"mapping",Object.class);
            }));
        }
        return cases;
    }

    @TestFactory List<DynamicTest> codecs() {
        var cases=new ArrayList<DynamicTest>();
        var provider=new Jsr310CodecProvider();
        for (var v:Arrays.asList(
                new Value("Instant",Instant.class,instant,timestamp),
                new Value("LocalDate",LocalDate.class,date,Date.from(date.atStartOfDay(zone).toInstant())),
                new Value("LocalDateTime",LocalDateTime.class,local,timestamp),
                new Value("LocalTime",LocalTime.class,time,Date.from(time.atDate(LocalDate.ofEpochDay(0)).toInstant(ZoneOffset.UTC))))) {
            var type=provider.get(v.type(),raw.getCodecRegistry()).getClass();
            cases.add(test(v.name(),api(type,"encode",BsonWriter.class,v.type(),EncoderContext.class),()->{
                Codec<?> codec=provider.get(v.type(),raw.getCodecRegistry());
                assertEquals(v.type(),codec.getEncoderClass());
                roundTrip(codec,v);
                called(type,"getEncoderClass");
                called(type,"decode",BsonReader.class,DecoderContext.class);
                called(Jsr310CodecProvider.class,"get",Class.class,CodecRegistry.class);
            }));
        }
        var uuid=api(OverridableUuidRepresentationCodecProvider.class,"get",Class.class,CodecRegistry.class);
        cases.add(test("uuid",uuid,()->{
            var value=UUID.fromString("12345678-abcd-1234-8080-abababababab");
            var wrapped=new OverridableUuidRepresentationCodecProvider(new ValueCodecProvider(),UuidRepresentation.STANDARD);
            var codec=wrapped.get(UUID.class,raw.getCodecRegistry());
            roundTrip(codec,new Value("UUID",UUID.class,value,new Binary(BsonBinarySubType.UUID_STANDARD,
                    new BsonBinary(value,UuidRepresentation.STANDARD).getData())));
        }));
        return cases;
    }

    <T> void roundTrip(Codec<T> codec,Value value) {
        var doc=new BsonDocument();
        try (var w=new BsonDocumentWriter(doc)) {
            w.writeStartDocument();
            w.writeName("value");
            codec.encode(w,codec.getEncoderClass().cast(value.input()),EncoderContext.builder().build());
            w.writeEndDocument();
        }
        var id="codec-"+value.name();
        doc.put("_id",new BsonString(id));
        raw.withDocumentClass(BsonDocument.class).insertOne(doc);
        var observed=readStored(id);
        assertEquals(value.expected(),observed.get("value"));
        try (var reader=new BsonDocumentReader(new BsonDocument("value",observed.toBsonDocument().get("value")))) {
            reader.readStartDocument();
            reader.readName("value");
            assertEquals(value.input(),codec.decode(reader,DecoderContext.builder().build()));
            reader.readEndDocument();
        }
    }
}
