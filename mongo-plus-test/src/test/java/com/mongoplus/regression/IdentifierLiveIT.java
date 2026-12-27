package com.mongoplus.regression;

import com.mongoplus.incrementer.*;
import com.mongoplus.incrementer.id.*;
import com.mongoplus.toolkit.ObjectIdUtil;
import com.mongoplus.mapping.*;
import com.mongoplus.enums.IdTypeEnum;
import com.mongoplus.handlers.IdGenerateHandler;
import com.mongoplus.cache.global.PropertyCache;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;
import java.util.*;
import java.lang.reflect.*;
import static org.junit.jupiter.api.Assertions.*;

class IdentifierLiveIT extends Live {
    void store(String input){
        var row=CrudLiveIT.row(input,17);
        assertTrue(mapper.save(row));
        var id=ObjectId.isValid(input)?new ObjectId(input):input;
        assertEquals(id,wire("insert").getList("documents",Document.class).get(0).get("_id"));
        assertEquals(ReadLiveIT.document(row).append("_id",id),raw.find(new Document("_id",id)).first());
        assertEquals(17,mapper.getById(input).score);
    }
    @TestFactory List<DynamicTest> generator(){
        var tests=new ArrayList<DynamicTest>();
        for (var m:methods(IdWorker.class,"getId getIdStr getMillisecond getTimeId get26ULID get32UUID initSequence")){
            tests.add(test(key(m),m,()->{
                String op=m.getName();
                long before=System.currentTimeMillis();
                var value=invoke(m,null,m.getParameterCount()==2?List.of(3L,4L):m.getParameterCount()==1?List.of(new Row()):List.of());
                if(op.equals("initSequence"))value=IdWorker.getId();
                String id=String.valueOf(value);
                switch(op){
                    case "get26ULID" -> assertEquals(26,id.length());
                    case "get32UUID" -> assertTrue(id.matches("[0-9a-fA-F]{32}"));
                    case "getMillisecond","getTimeId" -> {
                        assertTrue(id.length()>=17);
                        java.time.LocalDateTime.parse(id.substring(0,17),IdWorker.MILLISECOND);
                    }
                    default -> {
                        var timestamp=Sequence.parseIdTimestamp(Long.parseLong(id));
                        assertTrue(timestamp>=before-5000 && timestamp<=System.currentTimeMillis());
                        cover(api(Sequence.class,"parseIdTimestamp",long.class));
                    }
                }
                store(op+"-"+id);
            }));
        }
        for(var m:methods(ULID.class,"appendULID fromBytes nextMonotonicValue nextStrictlyMonotonicValue nextULID nextValue parseULID")){
            tests.add(test(key(m),m,()->{
                var generator=new ULID();
                var earlier=generator.nextValue(1680000000000L);
                var sb=new StringBuilder();
                var list=new ArrayList<Object>();
                for(var type:m.getParameterTypes()){
                    if(type==long.class)list.add(earlier.timestamp());
                    else if(type==byte[].class)list.add(earlier.toBytes());
                    else if(type==String.class)list.add(earlier.toString());
                    else if(type==StringBuilder.class)list.add(sb);
                    else list.add(earlier);
                }
                var result=invoke(m,Modifier.isStatic(m.getModifiers())?null:generator,list);
                if(result==null)result=sb;
                if(result instanceof Optional<?> o)result=o.orElseThrow();
                var id=ULID.parseULID(result.toString());
                assertEquals(26,result.toString().length());
                assertArrayEquals(id.toBytes(),ULID.fromBytes(id.toBytes()).toBytes());
                if(m.getName().contains("Monotonic")){
                    assertTrue(id.compareTo(earlier)>0);
                    if(m.getParameterCount()==2)assertEquals(earlier.increment(),id);
                    cover(api(ULID.Value.class,"compareTo",ULID.Value.class));
                    if(m.getParameterCount()==2)cover(api(ULID.Value.class,"increment"));
                }
                if(list.contains(1680000000000L))assertEquals(earlier.timestamp(),id.timestamp());
                if(Modifier.isStatic(m.getModifiers()))assertEquals(earlier,id);
                cover(api(ULID.Value.class,"toBytes"));
                if(list.contains(1680000000000L))cover(api(ULID.Value.class,"timestamp"));
                store(id.toString());
            }));
        }
        for(var m:methods(ObjectIdUtil.class,"convertObjectId getObjectIdList getObjectIdValue")){
            tests.add(test(key(m),m,()->{
                var id=new ObjectId();
                Object value=m.getParameterTypes()[0]==Collection.class||m.getName().endsWith("List")?List.of(id.toHexString()):id.toHexString();
                var result=invoke(m,null,List.of(value));
                if(result instanceof Collection<?> c)result=c.iterator().next();
                assertEquals(id,result);
                store(result.toString());
            }));
        }
        tests.add(test("sequence",api(Sequence.class,"nextId"),()->{
            for(long bad:List.of(-1L,32L)){
                assertThrows(com.mongoplus.domain.MongoPlusWriteException.class,()->new Sequence(bad,3));
                assertThrows(com.mongoplus.domain.MongoPlusWriteException.class,()->new Sequence(2,bad));
            }
            assertTrue(new Sequence(0,31).nextId()>0);
            assertTrue(new Sequence(31,0).nextId()>0);
            var sequence=new Sequence(2,3);
            long a=sequence.nextId(),b=sequence.nextId();
            assertTrue(a<b);
            IdentifierGenerator generator=new DefaultIdentifierGenerator(sequence);
            assertTrue(generator.assignId(null));assertFalse(generator.assignId(b));
            var next=generator.nextId(new Row());
            assertTrue(next.longValue()>b);
            store(next.toString());
            reset();
            String uuid=generator.nextUUID(new Row());
            assertEquals(32,uuid.length());store(uuid);
            for(var m:methods(IdentifierGenerator.class,"assignId nextId nextUUID"))cover(m);
            cover(api(DefaultIdentifierGenerator.class,"nextId",Object.class));
        }));
        tests.add(test("counter",api(AutoIdGenerate.class,"addAndGet",int.class),()->{
            var counter=AutoIdGenerate.getInstance();
            int previous=counter.getNextId();
            counter.addAndGet(20);
            int id=counter.getNextId();
            assertEquals(previous+21,id);store("seq-"+id);
            cover(api(AutoIdGenerate.class,"getInstance"));
            cover(api(AutoIdGenerate.class,"getNextId"));
        }));
        tests.add(test("clock",api(SystemClock.class,"now"),()->{
            long now=SystemClock.now();
            String text=SystemClock.nowDate();
            assertTrue(Math.abs(java.sql.Timestamp.valueOf(text).getTime()-now)<5000);
            store("clock-"+text);
            cover(api(SystemClock.class,"nowDate"));
        }));
        tests.add(test("handler",api(AbstractIdGenerateHandler.class,"generateAutoId",TypeInformation.class),()->{
            var counters=create(name+"_sequence");
            var old=PropertyCache.autoIdCollectionName;
            try{
                PropertyCache.autoIdCollectionName=name+"_sequence";
                var handler=new AbstractIdGenerateHandler(base.getMongoPlusClient()){};
                var info=SimpleTypeInformation.of(new Row());
                assertEquals(1,handler.generateAutoId(info));
                var second=handler.generateId(IdTypeEnum.AUTO,info);
                assertEquals(2,second);
                assertEquals(new Document("_id",name).append("autoNum",2),counters.find().first());
                reset();store("counter-"+second);
                cover(api(AbstractIdGenerateHandler.class,"generateId",IdTypeEnum.class,TypeInformation.class));
                cover(api(IdGenerateHandler.class,"generateId",IdTypeEnum.class,TypeInformation.class));
            }finally{PropertyCache.autoIdCollectionName=old;}
        }));
        return tests;
    }
}
