package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.bson.*;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.convert.*;
import com.mongoplus.convert.shell.MongoShellConverter;
import com.mongoplus.domain.MongoPlusUnsupportedException;
import com.mongoplus.parser.command.*;
import com.mongoplus.support.SFunction;
import org.bson.*;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraDocumentLiveIT extends MappingExtraBase {
    final SFunction<Row,Integer> score=Row::getScore;
    final SFunction<Row,String> tag=Row::getTag;

    @TestFactory List<DynamicTest> documents() {
        var cases=new ArrayList<DynamicTest>();
        for (var type:List.of(EmptyDocument.class,ImmutableDocument.class,MongoPlusBasicDBObject.class,MongoPlusDocument.class))
            for (var method:declared(type))
                cases.add(test(key(method),method,()->document(type,method)));
        return cases;
    }

    void document(Class<?> type,Method m) throws Throwable {
        boolean empty=type==EmptyDocument.class;
        boolean immutable=type==ImmutableDocument.class;
        String op=m.getName();
        var expected=new Document("score",2);
        if (empty||immutable) {
            Document doc=empty?new EmptyDocument():new ImmutableDocument(expected);
            if (empty) expected.clear();
            switch (op) {
                case "values","entrySet","keySet" -> assertTrue(((Collection<?>)invoke(m,doc,List.of())).isEmpty());
                default -> {
                    var args=new ArrayList<>();
                    for (Class<?> t:m.getParameterTypes()) {
                        Object arg="score";
                        if (t==SFunction.class) arg=score;
                        if (t==Map.class) arg=Map.of("score",4);
                        if (t==BiFunction.class) arg=(BiFunction<Object,Object,Object>)(a,b)->3;
                        if (t==Function.class) arg=(Function<Object,Object>)a->3;
                        args.add(arg);
                    }
                    Class<? extends RuntimeException> ex=empty?UnsupportedOperationException.class:MongoPlusUnsupportedException.class;
                    assertThrows(ex,()->invoke(m,doc,args));
                }
            }
            query(doc,expected);
            return;
        }
        if (op.equals("getId")) {
            var oid=new ObjectId();
            raw.insertOne(new Document("_id",oid).append("score",12));
            var actual=mapper.list(new QueryWrapper<Row>().eq("score",12),Document.class);
            assertEquals(oid,new MongoPlusDocument(actual.get(0)).getId());
            assertEquals(actual,raw.find(new Document("_id",oid)).into(new ArrayList<>()));
            wire("find");
            raw.deleteOne(new Document("_id",oid));
            return;
        }
        boolean basic=type==MongoPlusBasicDBObject.class;
        Map<String,Object> doc=basic?new MongoPlusBasicDBObject():new MongoPlusDocument();
        var params=Arrays.asList(m.getParameterTypes());
        var args=new ArrayList<Object>();
        switch (op) {
            case "put","append" -> {
                if (params.get(0)==Bson.class) args.add(expected);
                else if (params.get(1)==SFunction.class) {
                    args.add(score); args.add(tag);
                    expected.put("score","tag");
                } else {
                    args.add(params.get(0)==String.class?"score":score);
                    if (basic) {
                        args.add(new BasicDBObject("$gte",2));
                        expected.put("score",new Document("$gte",2));
                    } else args.add(2);
                }
            }
            case "putOption" -> { args.add(score);args.add(tag);expected.put("score","$tag"); }
            case "putIsNotNull" -> {
                invoke(m,doc,Arrays.asList("unused",null));
                args.add("score");args.add(2);
            }
            case "putIsNotNullByEnum" -> {
                invoke(m,doc,Arrays.asList("unused",null));
                args.add("tag");args.add(Color.blue);
                expected=new Document("tag","blue");
            }
            case "get","containsKey","remove" -> {
                doc.put("score",2);
                args.add(score);
                if (m.getParameterCount()==2) args.add(op.equals("get")?Integer.class:2);
                if (op.equals("remove")) expected.clear();
            }
            default -> fail(op);
        }
        var returned=invoke(m,doc,args);
        if (op.equals("containsKey")) assertEquals(true,returned);
        if (op.equals("get")&&!basic) assertEquals(2,returned);
        if (op.equals("remove")) assertEquals(m.getParameterCount()==2?true:2,returned);
        if (params.size()==2 && params.get(1)==SFunction.class) {
            var pipeline=List.of(new Document("$project",expected));
            var rows=mapper.list(new AggregateWrapper().project((Bson)doc),Document.class);
            assertEquals(pipeline,wire("aggregate").get("pipeline"));
            assertEquals(raw.aggregate(pipeline).into(new ArrayList<>()),rows);
        } else query((Bson)doc,expected);
    }

    void query(Bson doc,Document expected) {
        var rows=mapper.list(new QueryWrapper<Row>().custom(doc),Document.class);
        assertEquals(expected,wire("find").get("filter",new Document()));
        assertEquals(raw.find(expected).into(new ArrayList<>()),rows);
    }
    enum Color { blue }

    @TestFactory List<DynamicTest> parsers() {
        var tests=new ArrayList<DynamicTest>();
        for (boolean find:List.of(true,false)) {
            String method=find?"parseCommand":"parseArrayCommand";
            tests.add(test(method,api(CommandParse.class,method,String.class),()->{
                var previous=CommandParse.parserInstance;
                var parser=new CommandParse();
                var filter=new Document("score",3);
                var stage=new Document("$match",filter);
                String command=find?filter.toJson():"["+stage.toJson()+"]";
                String collection="getCollection('"+name+"')";
                String input="db."+collection+(find?".find(":".aggregate(")+command+")";
                try {
                    CommandParse.setParser(parser);
                    assertSame(parser,CommandParse.parserInstance);
                    assertEquals(name,AbstractCommandParse.extractContent(collection));
                    var parts=parser.buildParseCommand(input);
                    assertEquals(command,parts.getUnresolvedCommand());
                    assertEquals(collection,parts.getCollection());
                    var parsed=CommandParse.parserInstance.parse(input);
                    assertEquals(name,parsed.getCollection());
                    assertEquals(input,parsed.getOriginal());
                    if (find) {
                        assertEquals(filter,parser.parseCommand(command));
                        query((Bson)parsed.getCommand(),filter);
                    } else {
                        assertEquals(List.of(stage.toBsonDocument()),parser.parseArrayCommand(command));
                        Bson bson=(Bson)((List<?>)parsed.getCommand()).get(0);
                        var result=mapper.list(new AggregateWrapper().custom(bson),Document.class);
                        assertEquals(List.of(stage),wire("aggregate").get("pipeline"));
                        assertEquals(raw.aggregate(List.of(stage)).into(new ArrayList<>()),result);
                    }
                    called(AbstractCommandParse.class,method,String.class);
                    called(AbstractCommandParse.class,"buildParseCommand",String.class);
                    called(AbstractCommandParse.class,"extractContent",String.class);
                    called(AbstractCommandParse.class,"parse",String.class);
                    called(Parser.class,"parse",String.class);
                    called(CommandParse.class,"setParser",Parser.class);
                } finally { CommandParse.setParser(previous); }
            }));
        }
        tests.add(test("shell",api(MongoShellConverter.class,"toShell",String.class,String.class,BsonDocument.class),()->{
            var filter=new Document("tag","blue");
            query(filter,filter);
            var shell=MongoShellConverter.toShell("find",db.getName(),wire("find").toBsonDocument());
            assertNotNull(shell);
            assertTrue(shell.contains(name)&&shell.contains(".find(")&&shell.contains("tag")&&shell.contains("blue"));
            assertNull(MongoShellConverter.toShell("getMore",db.getName(),wire("find").toBsonDocument()));
        }));
        tests.add(test("indexes",api(DocumentMapperConvert.class,"indexesIterableToDocument",com.mongodb.client.ListIndexesIterable.class),()->{
            var keys=new Document("tag",1);
            raw.createIndex(keys);
            var actual=DocumentMapperConvert.indexesIterableToDocument(mapper.getCollection().listIndexes());
            assertEquals(raw.listIndexes().into(new ArrayList<>()),actual);
            assertTrue(actual.stream().anyMatch(i->keys.equals(i.get("key"))));
            wire("listIndexes");
        }));
        tests.add(test("camel",api(Converter.class,"convertKeysToCamelCase",Map.class),()->{
            var previous=PropertyCache.camelToUnderline;
            try {
                var actual=stored("alias",new Document("external_name","blue"));
                reset();
                PropertyCache.camelToUnderline=true;
                var mapped=Converter.convertKeysToCamelCase(actual.get("value",Document.class));
                assertEquals(Map.of("externalName","blue"),mapped);
                query(new Document("tag",mapped.get("externalName")),new Document("tag","blue"));
            } finally { PropertyCache.camelToUnderline=previous; }
        }));
        return tests;
    }
}
