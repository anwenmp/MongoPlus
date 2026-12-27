package com.mongoplus.regression;

import com.mongodb.client.MongoCollection;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.domain.MongoPlusWriteException;
import com.mongoplus.enums.IdTypeEnum;
import com.mongoplus.incrementer.DefaultIdentifierGenerator;
import com.mongoplus.incrementer.id.AbstractIdGenerateHandler;
import com.mongoplus.incrementer.id.IdWorker;
import com.mongoplus.incrementer.id.Sequence;
import com.mongoplus.mapping.TypeInformation;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class IdCriticalLiveIT extends ConcurrentLive {
    @CollectionName("mp_it_placeholder")
    public static class Snow {
        @ID(type=IdTypeEnum.ASSIGN_ID) public Long id;
        public Integer ticket;
        public Snow() {}
        Snow(int ticket) {this.ticket=ticket;}
        Document expected() {return new Document("_id",id).append("ticket",ticket);}
    }
    @CollectionName("mp_it_placeholder")
    public static class Serial {
        @ID(type=IdTypeEnum.AUTO) public Integer id;
        public Integer ticket;
    }

    MongoCollection<Document> control;
    @Override void seed() {}
    @BeforeAll void counterpart() throws Exception {control=create(name+"_reference");}

    void prepare() {
        for(var c:List.of(raw,control)) {
            assertTrue(owned.contains(c.getNamespace().getCollectionName()));
            c.deleteMany(new Document());
        }
        reset();
    }

    @TestFactory List<DynamicTest> generation() {
        var tests=new ArrayList<DynamicTest>();
        tests.add(test("all1024NodePairs",api(Sequence.class,"nextId"),this::everyNode));
        tests.add(test("sharedGenerator8192",api(Sequence.class,"nextId"),this::burst));
        var init=api(IdWorker.class,"initSequence",long.class,long.class);
        for (long bad:new long[]{Long.MIN_VALUE,-1,32,Long.MAX_VALUE}) {
            tests.add(test("rejectWorker"+bad,init,()->reject(bad,31)));
            tests.add(test("rejectDatacenter"+bad,init,()->reject(31,bad)));
        }
        for (int worker:List.of(0,31))
            tests.add(test("parallelSnowflake"+worker,init,()->concurrentSnow(worker,31-worker)));
        for (int offset:List.of(0,490))
            tests.add(test("parallelAuto"+offset,api(AbstractIdGenerateHandler.class,"generateAutoId",TypeInformation.class),
                    ()->counters(offset)));
        return tests;
    }

    private void verifySnow(Snow record,int worker,int site,long since) {
        long id=Objects.requireNonNull(record.id);
        assertTrue(id>0);
        assertEquals(worker,(id>>>12)&31);
        assertEquals(site,(id>>>17)&31);
        long instant=Sequence.parseIdTimestamp(id);
        assertEquals((id>>>22)+1288834974657L,instant);
        assertTrue(instant>=since-1000 && instant<=System.currentTimeMillis());
        cover(api(Sequence.class,"parseIdTimestamp",long.class));
    }

    private void compareWrites(List<Document> expected) {
        var sent=new ArrayList<Document>();
        for(int i=0;i<commands.size();i++) {
            var cmd=commands.get(i);
            if(!name.equals(cmd.get("insert"))) continue;
            var batch=cmd.getList("documents",Document.class);
            assertEquals(batch.size(),((Number)results.get(i).get("n")).intValue());
            sent.addAll(batch);
        }
        var order=Comparator.comparingInt((Document d)->d.getInteger("ticket"));
        assertEquals(expected.stream().sorted(order).toList(),sent.stream().sorted(order).toList());
        assertEquals(expected.size(),expected.stream().map(d->d.get("_id")).distinct().count());
        control.insertMany(expected.stream().map(Document::new).toList());
        var sort=new Document("ticket",1);
        var nativeRows=control.find().sort(sort).into(new ArrayList<>());
        var actual=raw.find().sort(sort).into(new ArrayList<>());
        assertEquals(nativeRows,actual);
        assertEquals(expected.size(),actual.size());
        assertEquals(nativeRows,base.getExecute().executeQuery(new Document(),null,
                new com.mongodb.BasicDBObject("ticket",1),Document.class,raw).into(new ArrayList<>()));
    }

    private void everyNode() {
        prepare();
        var rows=bind(Snow.class);
        var all=new ArrayList<Snow>();
        long before=System.currentTimeMillis();
        for (int site=0;site<32;site++) for (int worker=0;worker<32;worker++) {
            var record=new Snow(site*32+worker);
            record.id=new Sequence(worker,site).nextId();
            verifySnow(record,worker,site,before);
            all.add(record);
        }
        var expected=all.stream().map(Snow::expected).toList();
        assertTrue(rows.saveBatch(all));
        compareWrites(expected);
        for (var r:all) assertEquals(expected.get(r.ticket),r.expected());
    }

    // No synthetic time source. Share the same generator across writers and check each thread's order.
    private void burst() throws Exception {
        prepare();
        var rows=bind(Snow.class);
        var generator=new Sequence(17,23);
        long before=System.currentTimeMillis();
        var batches=race(8,thread->{
            long prior=-1;
            var batch=new ArrayList<Snow>();
            for (int i=0;i<1024;i++) {
                var item=new Snow(thread*1024+i);
                item.id=generator.nextId();
                assertTrue(item.id>prior);
                prior=item.id;
                batch.add(item);
            }
            return batch;
        });
        var records=batches.stream().flatMap(Collection::stream).toList();
        for(var record:records) verifySnow(record,17,23,before);
        var expected=records.stream().map(Snow::expected).toList();
        assertEquals(8192,expected.size());
        assertTrue(rows.saveBatch(new ArrayList<>(records)));
        compareWrites(expected);
    }

    private void reject(long worker,long site) {
        prepare();
        var rows=bind(Snow.class);
        long before=System.currentTimeMillis();
        try {
            IdWorker.initSequence(13,29);
            Snow a=new Snow(1),b=new Snow(2);
            assertTrue(rows.save(a));
            int count=commands.size();
            assertThrows(MongoPlusWriteException.class,()->new Sequence(worker,site));
            assertThrows(MongoPlusWriteException.class,()->IdWorker.initSequence(worker,site));
            assertEquals(count,commands.size());
            assertTrue(rows.save(b));
            verifySnow(a,13,29,before);
            verifySnow(b,13,29,before);
            assertTrue(b.id>a.id);
            compareWrites(List.of(a.expected(),b.expected()));
        } finally {IdWorker.setIdentifierGenerator(DefaultIdentifierGenerator.getInstance());}
    }

    private void concurrentSnow(int worker,int site) throws Exception {
        prepare();
        var rows=bind(Snow.class);
        long before=System.currentTimeMillis();
        try {
            IdWorker.initSequence(worker,site);
            var batches=race(8,thread->{
                var list=new ArrayList<Snow>();
                for(int i=0;i<128;i++) list.add(new Snow(thread*128+i));
                assertTrue(rows.saveBatch(list));
                return list;
            });
            var expected=new ArrayList<Document>();
            for(var list:batches) {
                for(var record:list) {
                    verifySnow(record,worker,site,before);
                    expected.add(record.expected());
                }
            }
            assertEquals(1024,expected.size());
            compareWrites(expected);
            cover(api(IdWorker.class,"getId"));
        } finally {IdWorker.setIdentifierGenerator(DefaultIdentifierGenerator.getInstance());}
    }

    private void counters(int offset) throws Exception {
        prepare();
        var rows=bind(Serial.class);
        String previous=PropertyCache.autoIdCollectionName;
        String counterName=name+"_counter_"+offset;
        var counter=create(counterName);
        var sentinel=new Document("_id","neighbor").append("autoNum",173);
        counter.insertOne(new Document(sentinel));
        if(offset>0) counter.insertOne(new Document("_id",name).append("autoNum",offset));
        try {
            PropertyCache.autoIdCollectionName=counterName;
            assertEquals(counter.getNamespace(),base.getMongoPlusClient().getCollection(Serial.class,counterName).getNamespace());
            reset();
            var records=race(8,thread->{
                var entry=new Serial();
                entry.ticket=thread;
                assertTrue(rows.save(entry));
                return entry;
            });
            var generated=records.stream().map(a->a.id).sorted().toList();
            assertEquals(java.util.stream.IntStream.rangeClosed(offset+1,offset+8).boxed().toList(),generated);
            var increments=commands.stream().filter(c->counterName.equals(c.get("findAndModify"))).toList();
            assertEquals(8,increments.size());
            for(var c:increments) {
                assertEquals(new Document("_id",name),c.get("query"));
                assertEquals(Document.parse("{$inc:{autoNum:1}}"),c.get("update"));
                assertEquals(true,c.get("new"));
            }
            assertEquals(sentinel,counter.find(new Document("_id","neighbor")).first());
            assertEquals(new Document("_id",name).append("autoNum",offset+8),counter.find(new Document("_id",name)).first());
            assertEquals(2,counter.countDocuments());
            compareWrites(records.stream().map(a->new Document("_id",a.id).append("ticket",a.ticket)).toList());
        } finally { PropertyCache.autoIdCollectionName=previous; }
    }
}
