package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongodb.client.model.geojson.Point;
import com.mongodb.client.model.geojson.Position;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.model.Indexes;
import com.mongoplus.model.geo.*;
import com.mongoplus.regression.annotationfixture.AnnotationScanned;
import com.mongoplus.scanner.*;
import com.mongoplus.scanner.meta.*;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AnnotationScannerLiveIT extends Live {
    com.mongodb.client.MongoCollection<Document> reference;

    @Override void seed() {
        var rows=data();
        for (var d:rows) {
            var xy=List.of(d.getInteger("score").doubleValue(),1.0);
            d.put("xy",xy);
            d.put("loc",new Document("type","Point").append("coordinates",xy));
        }
        raw.insertMany(rows);
    }

    @BeforeAll void indexes() throws Exception {
        reference=create(name+"_native");
        reference.insertMany(raw.find().into(new ArrayList<>()));
    }

    @TestFactory List<DynamicTest> packageAndIndexes() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(test("scan",api(PackageScanner.class,"scanPackage",String.class),this::scan));
        for (var method:methods(Indexes.class,"ascending ascendingFunc descending descendingFunc compoundIndex geo2d geo2dsphere geo2dsphereFunc geoHaystack hashed text"))
            tests.add(test(key(method),method,()->index(method)));
        return tests;
    }

    void scan() throws Exception {
        var scanner=new PackageScanner();
        ScannerFilter selected=info->info.getAnnotationMetadata().getAnnotation(CollectionName.class)!=null
                && info.getClassMetadata().getInterface(Serializable.class)!=null;
        scanner.addScannerFilter(selected);
        List<Class<?>> found=scanner.scanPackage(AnnotationScanned.class.getPackageName());
        assertEquals(List.of(AnnotationScanned.class),found);
        var reader=new MetadataReaderFactory(found.get(0)).getMetadataReader();
        assertTrue(selected.match(reader));
        var meta=reader.getClassMetadata();
        var annotations=reader.getAnnotationMetadata();
        assertFalse(meta.isAbstract());
        assertFalse(meta.isInterface());
        assertTrue(meta.isFinal());
        assertEquals(Object.class,meta.getSuperClass());
        assertEquals(Object.class.getName(),meta.getSuperClassName());
        assertEquals(AnnotationScanned.class.getName(),meta.getClassName());
        assertEquals(Serializable.class,meta.getInterface(Serializable.class));
        assertNull(meta.getInterface(Cloneable.class));
        assertArrayEquals(new Class<?>[]{Serializable.class},meta.getInterfaces());
        assertArrayEquals(new String[]{Serializable.class.getName()},meta.getInterfaceNames());
        assertNull(annotations.getAnnotation(Deprecated.class));
        assertArrayEquals(AnnotationScanned.class.getAnnotations(),annotations.getAnnotations());
        var getter=AnnotationScanned.class.getMethod("getTag");
        assertEquals(MongoTransactional.class,annotations.getMethodAnnotations().get(getter)[0].annotationType());
        var entity=reader.getClazz().asSubclass(AnnotationScanned.class);
        var actual=base.list(entity,Document.class);
        assertEquals(raw.find().into(new ArrayList<>()),actual);
        assertEquals(name,wire("find").getString("find"));
        cover(api(PackageScanner.class,"addScannerFilter",ScannerFilter.class));
        cover(api(ScannerFilter.class,"match",MetadataReader.class));
        cover(api(MetadataReaderFactory.class,"getMetadataReader"));
        for (String op:List.of("getClassMetadata","getAnnotationMetadata","getClazz")) cover(api(MetadataReader.class,op));
        cover(api(AnnotationMetadata.class,"getAnnotation",Class.class));
        cover(api(ClassMetadata.class,"getInterface",Class.class));
        for (String op:List.of("getInterfaceNames","getSuperClassName")) cover(api(ClassMetadata.class,op));
        for (String op:List.of("isAbstract","isInterface","isFinal","getSuperClass","getClassName","getInterfaces"))
            for (var owner:List.of(ClassMetadata.class,ClassMetadataImpl.class)) cover(api(owner,op));
        for (String op:List.of("getAnnotations","getMethodAnnotations"))
            for (var owner:List.of(AnnotationMetadata.class,AnnotationMetadataImpl.class)) cover(api(owner,op));
    }

    void index(Method method) throws Throwable {
        assertTrue(owned.contains(name) && owned.contains(reference.getNamespace().getCollectionName()));
        String op=method.getName();
        boolean stack=op.equals("geoHaystack");
        boolean sphere=op.startsWith("geo2dsphere");
        boolean horizontal=op.equals("geo2d")||stack;
        String field=sphere?"loc":horizontal?"xy":"tag";
        SFunction<Row,Object> getter=sphere?Row::getLoc:horizontal?Row::getXy:Row::getTag;
        List<Object> args=new ArrayList<>();
        Document expected;
        if (op.equals("compoundIndex")) {
            Bson[] keys={new Document("tag",1),new Document("score",-1)};
            args.add(method.getParameterTypes()[0].isArray()?keys:List.of(keys));
            expected=Document.parse("{tag:1,score:-1}");
        } else {
            if (method.getParameterCount()>0) {
                var t=method.getParameterTypes()[0];
                if (t==String.class) args.add(field);
                else if (t==SFunction.class) args.add(getter);
                else if (t==String[].class) args.add(new String[]{field});
                else if (t==SFunction[].class) args.add(new SFunction[]{getter});
                else args.add(op.endsWith("Func")?List.of(getter):List.of(field));
            }
            expected=switch (op) {
                case "text" -> new Document(method.getParameterCount()==0?"$**":field,"text");
                case "geo2dsphere","geo2dsphereFunc" -> new Document("loc","2dsphere");
                case "geo2d" -> new Document("xy","2d");
                case "geoHaystack" -> Document.parse("{xy:'geoHaystack',score:1}");
                case "hashed" -> new Document("tag","hashed");
                case "ascending","ascendingFunc" -> new Document("tag",1);
                case "descending","descendingFunc" -> new Document("tag",-1);
                default -> throw new AssertionError(op);
            };
            if (stack) args.add(new Document("score",1));
        }
        var keys=(Bson)invoke(method,null,args);
        assertEquals(expected.toBsonDocument(),keys.toBsonDocument());
        String title="mp_keys";
        assertFalse(raw.listIndexes().into(new ArrayList<>()).stream().anyMatch(d->title.equals(d.get("name"))));
        try {
            if (stack) {
                var hello=db.runCommand(new Document("hello",1));
                assumeTrue(hello.getInteger("maxWireVersion",0)<13,"NOT_RUN geoHaystack removed since MongoDB 5.0");
                // A legacy server still requires bucketSize in the command.
                var control=new Document("key",expected).append("name",title).append("bucketSize",1);
                db.runCommand(new Document("createIndexes",reference.getNamespace().getCollectionName())
                        .append("indexes",List.of(control)));
                var request=new Document("key",keys.toBsonDocument()).append("name",title).append("bucketSize",1);
                db.runCommand(new Document("createIndexes",name).append("indexes",List.of(request)));
            } else {
                var options=new com.mongodb.client.model.IndexOptions().name(title);
                assertEquals(title,base.createIndex(name,keys,options));
                assertEquals(title,reference.createIndex(expected,options));
            }
            assertTrue(success.contains("createIndexes"));
            var command=commands.stream().filter(d->name.equals(d.get("createIndexes"))).findFirst().orElseThrow();
            var spec=command.getList("indexes",Document.class).get(0).get("key",Document.class);
            assertEquals(expected,spec);
            assertEquals(new ArrayList<>(expected.keySet()),new ArrayList<>(spec.keySet()));
            assertEquals(reference.listIndexes().into(new ArrayList<>()),raw.listIndexes().into(new ArrayList<>()));
            assertEquals(reference.find().into(new ArrayList<>()),mapper.list(Document.class));
        } finally {
            for (var c:List.of(reference,raw)) {
                if (c.listIndexes().into(new ArrayList<>()).stream().anyMatch(d->title.equals(d.get("name"))))
                    c.dropIndex(title);
            }
        }
    }

    @TestFactory List<DynamicTest> positions() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(test("box",api(GeoBox.class,"toBson",String.class),()->{
            var box=new GeoBox(0.25,0.5,2.5,2.0);
            var expected=Document.parse("{xy:{$geoWithin:{$box:[[0.25,0.5],[2.5,2.0]]}}}");
            filter(box.toBson("xy"),expected);
            reset();
            var query=new QueryWrapper<Row>().geoWithinBox("xy",box.getLowerLeftX(),box.getLowerLeftY(),
                    box.getUpperRightX(),box.getUpperRightY());
            var rows=mapper.list(query,Document.class);
            assertEquals(expected,wire("find").get("filter"));
            assertEquals(raw.find(expected).into(new ArrayList<>()),rows);
            assertEquals(2,rows.size());
            for (String op:List.of("getLowerLeftX","getLowerLeftY","getUpperRightX","getUpperRightY"))
                cover(api(GeoBox.class,op));
        }));
        for (boolean sphere:List.of(false,true)) {
            var center=new GeoCenter(1.0,1.0,sphere?0.026:1.5);
            tests.add(test("center"+sphere,api(GeoCenter.class,sphere?"buildCenterSphere":"buildCenter",String.class),()->
                    filter(sphere?center.buildCenterSphere("xy"):center.buildCenter("xy"),
                            Document.parse(sphere?"{xy:{$geoWithin:{$centerSphere:[[1.0,1.0],0.026]}}}":
                                    "{xy:{$geoWithin:{$center:[[1.0,1.0],1.5]}}}"))));
            for (var source:List.of(new Point(new Position(1.0,1.0)),new Coordinate(1.0,1.0),
                    Document.parse("{type:'Point',coordinates:[1.0,1.0]}"))) {
                boolean coords=source instanceof Coordinate;
                String field=coords?"xy":"loc";
                double distance=coords?(sphere?0.026:1.5):180000;
                var near=new GeoNear(source,distance,null);
                String operation=sphere?"$nearSphere":"$near";
                var shape=coords?new Document(operation,List.of(1.0,1.0)).append("$maxDistance",distance):
                        new Document(operation,new Document("$geometry",Document.parse("{type:'Point',coordinates:[1.0,1.0]}"))
                                .append("$maxDistance",distance));
                tests.add(test("near"+sphere+source.getClass().getSimpleName(),
                        api(GeoNear.class,sphere?"buildNearSphere":"buildNear",String.class),()->{
                    String idx=raw.createIndex(new Document(field,coords?"2d":"2dsphere"));
                    try {filter(sphere?near.buildNearSphere(field):near.buildNear(field),new Document(field,shape));}
                    finally {raw.dropIndex(idx);}
                }));
            }
        }
        return tests;
    }

    void filter(Bson actual,Document expected) {
        var encoded=actual.toBsonDocument(Document.class,raw.getCodecRegistry());
        assertEquals(expected.toBsonDocument(),encoded);
        var found=mapper.list(new QueryWrapper<Row>().custom(encoded),Document.class);
        assertEquals(expected,wire("find").get("filter"));
        var nativeResult=raw.find(expected).into(new ArrayList<>());
        assertEquals(2,nativeResult.size());
        assertEquals(nativeResult,found);
    }
}
