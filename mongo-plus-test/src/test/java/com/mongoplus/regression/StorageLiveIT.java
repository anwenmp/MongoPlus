package com.mongoplus.regression;

import com.mongodb.client.gridfs.*;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.enums.IdTypeEnum;
import com.mongoplus.grid.GridFSBucketManager;
import com.mongoplus.manager.MongoPlusClient;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StorageLiveIT extends Live {
    @Override void seed() {
        try {
            create(name+".files");
            create(name+".chunks");
            create(name+"_native.files");
            create(name+"_native.chunks");
        } catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    @TestFactory List<DynamicTest> upload() {
        var cases = new ArrayList<DynamicTest>();
        for (var m:methods(GridFSBucketManager.class,"upload")) {
            cases.add(test(key(m),m,()->{
                com.mongoplus.registry.MongoPlusRegistry.register(MongoPlusClient.class,base.getMongoPlusClient());
                var owned = GridFSBucketManager.create(db.getName(),name);
                assertEquals(name,owned.getGridFSBucket().getBucketName());
                var manager = GridFSBucketManager.create(db.getName());
                assertEquals("fs", manager.getGridFSBucket().getBucketName());
                // Never perform I/O on the shared default bucket, even when it appears empty.
                manager.setGridFSBucket(owned.getGridFSBucket());
                assertSame(owned.getGridFSBucket(),manager.getGridFSBucket());
                cover(api(GridFSBucketManager.class,"create",String.class));
                cover(api(GridFSBucketManager.class,"setGridFSBucket",GridFSBucket.class));
                var bytes = "MongoPlus binary fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                var filename = "sample.bin";
                var file = Files.createTempFile(dir,"local-",".dat");
                var metadata = new Document("purpose","regression");
                boolean custom = m.getParameterCount()==3;
                var options = new GridFSUploadOptions();
                if (custom) options.chunkSizeBytes(5).metadata(metadata);
                ObjectId id;
                try (var stream=new ByteArrayInputStream(bytes)) {
                    Files.write(file,bytes);
                    var t = m.getParameterTypes()[0];
                    Object input = t==byte[].class ? bytes : t==String.class ? file.toString() : stream;
                    id=(ObjectId)invoke(m,manager,custom?List.of(input,filename,options):List.of(input,filename));
                } finally { Files.deleteIfExists(file); }
                wire("insert");
                var nativeBucket = GridFSBuckets.create(db,name+"_native");
                var ref = nativeBucket.uploadFromStream(filename,new ByteArrayInputStream(bytes),options);
                var doc = db.getCollection(name+".files").find(new Document("_id",id)).first();
                var expected = db.getCollection(name+"_native.files").find(new Document("_id",ref)).first();
                assertNotNull(doc);
                assertNotNull(expected);
                for (var record:List.of(doc,expected)) {
                    assertNotNull(record.remove("uploadDate"));
                    record.remove("_id");
                }
                assertEquals(expected,doc);
                assertEquals(filename,doc.getString("filename"));
                var output = new ByteArrayOutputStream();
                GridFSBuckets.create(db,name).downloadToStream(id,output);
                assertArrayEquals(bytes,output.toByteArray());
                assertEquals(custom?5:1,db.getCollection(name+".chunks").countDocuments(new Document("files_id",id)));
                cover(api(GridFSBucketManager.class,"create",String.class,String.class));
                cover(api(GridFSBucketManager.class,"getGridFSBucket"));
            }));
        }
        return cases;
    }

    @CollectionName("mp_it_placeholder") public static class Unique { @ID(type=IdTypeEnum.ASSIGN_UUID) public String id; }
    @CollectionName("mp_it_placeholder") public static class Sortable { @ID(type=IdTypeEnum.ASSIGN_ULID) public String id; }
    @CollectionName("mp_it_placeholder") public static class Sequence { @ID(type=IdTypeEnum.ASSIGN_ID) public Long id; }
    @CollectionName("mp_it_placeholder") public static class Counter { @ID(type=IdTypeEnum.AUTO) public Integer id; }

    @TestFactory List<DynamicTest> ids() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var type:List.of(Unique.class,Sortable.class,Sequence.class,Counter.class))
            tests.add(test(type.getSimpleName(),api(ID.class,"type"),()->checkIds(type)));
        return tests;
    }

    <T> void checkIds(Class<T> type) throws Exception {
        var rows = bind(type);
        var field = type.getField("id");
        var mode = field.getAnnotation(ID.class).type();
        String previous = PropertyCache.autoIdCollectionName;
        try {
            if (mode==IdTypeEnum.AUTO) {
                var counters = create(name+"_counters");
                PropertyCache.autoIdCollectionName = name+"_counters";
                assertEquals(counters.getNamespace(),base.getMongoPlusClient()
                        .getCollection(type,PropertyCache.autoIdCollectionName).getNamespace());
            }
            var ids = new HashSet<Object>();
            for (int i=1;i<=2;i++) {
                T row = type.getConstructor().newInstance();
                assertTrue(rows.save(row));
                Object id = field.get(row);
                assertNotNull(id);
                assertTrue(ids.add(id));
                assertEquals(new Document("_id",id),raw.find(new Document("_id",id)).first());
                switch (mode) {
                    case AUTO -> {
                        assertEquals(i,id);
                        assertEquals(name+"_counters",wire("findAndModify").get("findAndModify"));
                        assertEquals(new Document("_id",name).append("autoNum",i),
                                db.getCollection(name+"_counters").find().first());
                        cover(api(MongoPlusClient.class,"getCollection",Class.class,String.class));
                    }
                    case ASSIGN_UUID -> assertTrue(id.toString().matches("[0-9a-fA-F]{32}"));
                    case ASSIGN_ULID -> assertTrue(id.toString().matches("[0-9A-HJKMNP-TV-Z]{26}"));
                    case ASSIGN_ID -> assertTrue((Long)id>0);
                    default -> fail();
                }
            }
            wire("insert");
        } finally { PropertyCache.autoIdCollectionName=previous; }
    }
}
