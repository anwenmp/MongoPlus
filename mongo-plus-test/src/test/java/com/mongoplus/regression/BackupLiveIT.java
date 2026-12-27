package com.mongoplus.regression;

import com.mongoplus.manager.BackupManager;
import com.mongoplus.listener.BackupListener;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.toolkit.ZipUtil;
import com.mongodb.MongoNamespace;
import org.bson.*;
import org.junit.jupiter.api.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class BackupLiveIT extends Live {
    @TestFactory List<DynamicTest> archive(){
        List<DynamicTest> tests=new ArrayList<>();
        for(var m:methods(BackupManager.class,"setCollectionNames setCollectionNamesStr"))
            tests.add(test(key(m),m,()->{
                Path temp=Files.createTempDirectory(dir,"archive-");
                try {
                    var backup=new BackupManager(temp.toString(),base.getMongoPlusClient());
                    var exported=new ArrayList<Document>();
                    BackupListener observer=(path,n,d)->{
                        assertEquals(name,n);assertTrue(Path.of(path).normalize().startsWith(temp));exported.add(d);
                    };
                    backup.setBackupListeners(observer);
                    backup.setLimit(2);
                    invoke(m,backup,List.of(m.getName().endsWith("Str")?List.of(name):List.of(Row.class)));
                    assertEquals(List.of(name),backup.getCollectionNames());
                    assertEquals(db.getName(),DataSourceNameCache.getDatabase(backup.getDataSourceName()));
                    assertTrue(owned.contains(name));
                    var original=raw.find().sort(new Document("_id",1)).into(new ArrayList<>());
                    reset();
                    var files=backup.export();
                    wire("find");
                    assertEquals(original,exported);
                    assertEquals(Set.of(name),files.keySet());
                    Path archive=Path.of(files.get(name)).normalize();
                    assertTrue(archive.startsWith(temp));
                    var batches=new ArrayList<Document>();
                    int parts=0;
                    try(var zip=new ZipInputStream(Files.newInputStream(archive))){
                        while(zip.getNextEntry()!=null){
                            String json=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                            var docs=BsonArray.parse(json);
                            assertEquals(3,docs.size());
                            var info=docs.get(0).asDocument().getDocument("information");
                            assertEquals(name,info.getString("collection_name").getValue());
                            assertEquals(db.getName(),info.getString("database").getValue());
                            assertEquals(backup.getDataSourceName(),info.getString("data_source").getValue());
                            for(int i=1;i<docs.size();i++)batches.add(Document.parse(docs.get(i).asDocument().toJson()));
                            parts++;
                        }
                    }
                    assertEquals(2,parts);
                    batches.sort(Comparator.comparing(d->d.getString("_id")));
                    assertEquals(original,batches);
                    raw.insertOne(new Document("_id","sentinel"));
                    reset();
                    backup.imports(archive.toString());
                    assertEquals(name,wire("drop").getString("drop"));
                    wire("insert");
                    assertEquals(original,raw.find().sort(new Document("_id",1)).into(new ArrayList<>()));
                    assertEquals(original,mapper.list(new com.mongoplus.conditions.query.QueryWrapper<Row>().orderByAsc("_id"),Document.class));
                    for(var method:methods(BackupManager.class,"export imports setBackupListeners getFileName writeCollectionInfo"))cover(method);
                    cover(api(BackupListener.class,"export",String.class,String.class,Document.class));
                    cover(api(ZipUtil.class,"zipDirectory",String.class,String.class));
                } finally {
                    try(var paths=Files.walk(temp)){
                        for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);
                    }
                }
            }));
        return tests;
    }
}
