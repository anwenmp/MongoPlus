package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongodb.client.model.IndexModel;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.index.*;
import com.mongoplus.enums.GeoType;
import com.mongoplus.mapping.TypeInformation;
import com.mongoplus.model.IndexMetaObject;
import com.mongoplus.parser.index.*;
import com.mongoplus.aggregate.AggregateWrapper;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraIndexLiveIT extends MappingExtraBase {
    @CollectionName("mp_it_placeholder")
    @MongoCompoundIndex(name="scoreAndTag",value="{score:1,tag:-1}")
    @MongoTextIndex(name="fulltext",fields={"tag"})
    public static class Indexed {
        @MongoIndex(name="scores",unique=true) public Integer score;
        @MongoHashIndex public String tag;
        @MongoGeoIndex(type=GeoType.SPHERE) public Object location;
    }

    @TestFactory List<DynamicTest> indexes() {
        var tests=new ArrayList<DynamicTest>();
        for (Parser parser:List.of(new IndexParser(),new CompoundParser(),new GeoParser(),new HashParser(),new TextParser())) {
            var type=parser.getClass();
            tests.add(test(type.getSimpleName(),api(type,"parse",TypeInformation.class,IndexMetaObject.class),()->{
                var input=TypeInformation.of(Indexed.class);
                var output=new IndexMetaObject();
                output.setIndexModels(new ArrayList<>());
                assertTrue(parser.activate().apply(input));
                assertFalse(parser.activate().apply(TypeInformation.of(Row.class)));
                parser.parse(input,output);
                assertEquals(1,output.getIndexModels().size());
                var keys=output.getIndexModels().get(0).getKeys();
                var all=new Resolver().resolve(Indexed.class);
                assertEquals(5,all.getIndexModels().size());
                assertTrue(all.getIndexModels().stream().anyMatch(i->i.getKeys().toBsonDocument().equals(keys.toBsonDocument())));
                if (parser instanceof CompoundParser p) {
                    var direct=new ArrayList<IndexModel>();
                    p.compoundIndex(input,direct,Indexed.class.getAnnotation(MongoCompoundIndex.class));
                    assertEquals(keys.toBsonDocument(),direct.get(0).getKeys().toBsonDocument());
                    called(CompoundParser.class,"compoundIndex",TypeInformation.class,List.class,MongoCompoundIndex.class);
                }
                var names=mapper.getCollection().createIndexes(output.getIndexModels());
                wire("createIndexes");
                assertEquals(1,names.size());
                var observed=raw.listIndexes().into(new ArrayList<>()).stream()
                        .filter(i->names.get(0).equals(i.getString("name"))).findFirst().orElseThrow();
                var expected=switch (type.getSimpleName()) {
                    case "IndexParser" -> {
                        assertEquals(true,observed.get("unique"));
                        yield new Document("score",1);
                    }
                    case "CompoundParser" -> new Document("score",1).append("tag",-1);
                    case "HashParser" -> new Document("tag","hashed");
                    case "GeoParser" -> new Document("location","2dsphere");
                    case "TextParser" -> {
                        assertEquals(new Document("tag",1),observed.get("weights"));
                        yield new Document("_fts","text").append("_ftsx",1);
                    }
                    default -> throw new AssertionError(type);
                };
                assertEquals(expected,observed.get("key"));
                called(Resolver.class,"resolve",Class.class);
                called(type,"activate");
                called(Parser.class,"activate");
                called(Parser.class,"parse",TypeInformation.class,IndexMetaObject.class);
            }));
        }
        return tests;
    }

    @TestFactory List<DynamicTest> searches() {
        var tests=new ArrayList<DynamicTest>();
        for (Parser parser:List.of(new SearchParse(),new VectorParse(),new SearchParseTemp())) {
            tests.add(test(parser.getClass().getSimpleName(),api(parser.getClass(),"parse",TypeInformation.class,IndexMetaObject.class),
                    ()->search(parser)));
        }
        return tests;
    }

    void search(Parser parser) throws Exception {
        boolean vector=parser instanceof VectorParse;
        var collection=parser instanceof SearchParseTemp?create(name+"_temporary"):raw;
        if (collection!=raw) collection.insertMany(data());
        var nameOfIndex=vector?"vectors":"words";
        var type=vector?CapabilityLiveIT.Vectors.class:CapabilityLiveIT.Words.class;
        var info=TypeInformation.of(type);
        assertTrue(parser.activate().apply(info));
        called(parser.getClass(),"activate");
        var output=new IndexMetaObject();
        output.setSearchIndexModels(new ArrayList<>());
        try {
            collection.listSearchIndexes().into(new ArrayList<>());
            if (vector) raw.updateOne(new Document("_id","r1"),Document.parse("{$set:{vector:[1.0,0.0]}}"));
            parser.parse(info,output);
            assertEquals(1,output.getSearchIndexModels().size());
            var model=output.getSearchIndexModels().get(0);
            assertEquals(nameOfIndex,model.getName());
            if (parser instanceof SearchParseTemp) {
                var first=new Resolver().resolve(type).getSearchIndexModels().get(0);
                assertEquals(first.getDefinition().toBsonDocument(),model.getDefinition().toBsonDocument());
            }
            var names=collection.createSearchIndexes(output.getSearchIndexModels());
            wire("createSearchIndexes");
            assertEquals(List.of(nameOfIndex),names);
        } catch (MongoCommandException e) {
            if (!Set.of(13,59,115,303,40324,31082,6047401).contains(e.getCode())
                    && !(e.getCode()==8000&&e.getErrorMessage().matches("(?is).*(limit|not allowed|not supported|tier).*"))) throw e;
            Assumptions.abort("NOT_RUN Search probe code "+e.getCode());
        }
        var stage=vector?Document.parse("{$vectorSearch:{index:'vectors',path:'vector',queryVector:[1.0,0.0],numCandidates:10,limit:1}}"):
                Document.parse("{$search:{index:'words',text:{path:'tag',query:'blue'}}}");
        Instant deadline=Instant.now().plusSeconds(150);
        while (Instant.now().isBefore(deadline)) {
            var current=collection.listSearchIndexes().name(nameOfIndex).first();
            if (current!=null && "FAILED".equals(current.getString("status"))) fail("Index build failed");
            if (current!=null && "READY".equals(current.getString("status")) && Boolean.TRUE.equals(current.get("queryable"))) {
                var nativeRows=collection.aggregate(List.of(stage)).into(new ArrayList<>());
                if (nativeRows.size()==(vector?1:2)) {
                    var rows=base.getExecute().executeAggregate(new AggregateWrapper().custom(stage).getAggregateConditionList(),Document.class,collection).into(new ArrayList<>());
                    assertEquals(List.of(stage),commands.get(commands.size()-1).get("pipeline"));
                    var byId=Comparator.comparing((Document doc)->doc.getString("_id"));
                    assertEquals(nativeRows.stream().sorted(byId).toList(),rows.stream().sorted(byId).toList());
                    assertEquals(vector?List.of("r1"):List.of("r2","r4"),rows.stream().map(d->d.getString("_id")).sorted().toList());
                    return;
                }
            }
            Thread.sleep(1500);
        }
        fail("Search index not ready or result mismatch");
    }
}
