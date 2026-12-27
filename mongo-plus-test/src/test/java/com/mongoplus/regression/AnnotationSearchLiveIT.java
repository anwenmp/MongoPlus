package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.index.search.*;
import com.mongoplus.annotation.index.vector.*;
import com.mongoplus.domain.MongoPlusConvertException;
import com.mongoplus.enums.*;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapping.TypeInformation;
import com.mongoplus.model.IndexMetaObject;
import com.mongoplus.parser.index.*;
import com.mongoplus.toolkit.AutoUtil;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AnnotationSearchLiveIT extends Live {
    @CollectionName("mp_it_placeholder")
    @MongoSearchIndexes(@MongoSearchIndex(name="words", analyzer=Analyzer.STANDARD, searchAnalyzer=Analyzer.STANDARD,
        analyzers="{name:'raw', tokenizer:{type:'keyword'}}", dynamicTypeSet="numeric",
        typeSets="{name:'numeric',types:[{type:'number'}]}",
        storedSource=@MongoSearchStoredSource(include={"score","tag"}),
        fields={
            @MongoSearchField(fieldName="sku",type=SearchFieldType.STRING,customAnalyzer="raw",customSearchAnalyzer="raw"),
            @MongoSearchField(fieldName="hidden",exclude=true),
            @MongoSearchField(fieldName="detail",type=SearchFieldType.DOCUMENT,dynamicTypeSet="numeric",fields="{price:{type:'number'}}"),
            @MongoSearchField(fieldName="lines",type=SearchFieldType.EMBEDDED_DOCUMENTS,dynamic=true,storedSource="true"),
            @MongoSearchField(fieldName="geo",type=SearchFieldType.GEO,indexShapes=true),
            @MongoSearchField(fieldName="cost",type=SearchFieldType.NUMBER,indexIntegers=false),
            @MongoSearchField(fieldName="rank",type=SearchFieldType.NUMBER),
            @MongoSearchField(fieldName="vec",type=SearchFieldType.VECTOR,numDimensions=2,vectorSimilarity=SearchVectorSimilarity.COSINE,
                quantization=SearchQuantization.SCALAR,indexingMethod=SearchIndexingMethod.HNSW,hnswOptions="{maxEdges:32,numEdgeCandidates:200}"),
            @MongoSearchField(fieldName="oldVec",type=SearchFieldType.KNN_VECTOR,dimensions=2,vectorSimilarity=SearchVectorSimilarity.COSINE)
        }, sort=@MongoSearchSort(fieldName="rank",order=IndexDirection.DESC)))
    public static class Search {
        @MongoSearchFields({
            @MongoSearchField(name="words",type=SearchFieldType.STRING,analyzer=Analyzer.STANDARD,searchAnalyzer=Analyzer.STANDARD,
                indexOptions=SearchIndexOptions.POSITIONS,store=false,ignoreAbove=99,norms=SearchNorms.OMIT,
                similarity=SearchSimilarity.BM25,multi="{raw:{type:'string',analyzer:'lucene.keyword'}}"),
            @MongoSearchField(name="words",type=SearchFieldType.TOKEN,normalizer=SearchNormalizer.LOWERCASE),
            @MongoSearchField(name="words",type=SearchFieldType.AUTOCOMPLETE,tokenization=SearchTokenization.EDGE_GRAM,
                minGrams=1,maxGrams=6,foldDiacritics=false)
        })
        @MongoSearchSorts(@MongoSearchSort(name="words",priority=15))
        public String tag;
        @MongoSearchField(name="words",type=SearchFieldType.NUMBER,representation=SearchRepresentation.INT64,indexDoubles=false)
        @MongoSearchSort(name="words",order=IndexDirection.DESC,noData=SearchSortNoData.LOWEST,priority=5)
        public Integer score;
    }
    @CollectionName("mp_it_placeholder")
    @MongoVectorIndexes(@MongoVectorIndex(name="vectors",storedSource=@MongoVectorStoredSource(exclude="vec"),
        fields=@MongoVectorField(fieldName="tag",type=VectorFieldType.FILTER)))
    public static class Vectors {
        @MongoVectorFields(@MongoVectorField(name="vectors",numDimensions=2,similarity=SearchVectorSimilarity.COSINE,
                indexingMethod=SearchIndexingMethod.HNSW,quantization=SearchQuantization.SCALAR,
                hnswOptions=@MongoVectorHnswOptions(maxEdges=32,numEdgeCandidates=200)))
        public List<Double> vec;
    }

    @Override void seed() {
        var values=data();
        for (int i=0;i<4;i++) values.get(i).append("vec",List.of(1.0,(double)i));
        raw.insertMany(values);
    }

    @TestFactory List<DynamicTest> definitions() {
        return List.of(
                test("search",api(MongoSearchIndex.class,"name"),()->run(false)),
                test("vector",api(MongoVectorIndex.class,"name"),()->run(true)),
                test("partitions",api(MongoSearchIndex.class,"numPartitions"),()->reject(Partitions.class,"numPartitions")),
                test("storedConflict",api(MongoSearchStoredSource.class,"value"),()->reject(Conflict.class,"storedSource")),
                test("nested",api(MongoVectorIndex.class,"nestedRoot"),this::nested),
                test("synonyms",api(MongoSearchIndex.class,"synonyms"),this::synonym));
    }

    void mark(Class<?> type,String fields) {
        for (var field:fields.split(" ")) cover(api(type,field));
    }

    @CollectionName("mp_it_placeholder")
    @MongoSearchIndex(name="illegalStored",dynamic=true,storedSource=@MongoSearchStoredSource(value=true,exclude="tag"))
    public static class Conflict { public String tag; }

    @CollectionName("mp_it_placeholder")
    @MongoSearchIndex(name="illegalPartitions",dynamic=true,numPartitions=3)
    public static class Partitions { public String tag; }

    @CollectionName("mp_it_placeholder")
    @MongoVectorIndex(name="nested",nestedRoot="children",storedSource=@MongoVectorStoredSource(include="tag"),
        fields=@MongoVectorField(fieldName="children.vec",numDimensions=2,similarity=SearchVectorSimilarity.EUCLIDEAN))
    public static class Nested { public String tag; }

    void reject(Class<?> type,String marker) {
        probe();
        assertEquals(name,base.getMongoPlusClient().getCollectionName(type));
        var before=raw.listSearchIndexes().map(d->d.getString("name")).into(new ArrayList<>());
        var ex=assertThrows(MongoPlusConvertException.class,()->AutoUtil.autoCreateIndexes(List.of(type),base.getMongoPlusClient()));
        assertTrue(ex.getMessage().contains(marker),ex::getMessage);
        assertTrue(commands.stream().noneMatch(d->d.containsKey("createSearchIndexes")));
        var names=raw.listSearchIndexes().map(d->d.getString("name")).into(new ArrayList<>());
        assertEquals(new TreeSet<>(before),new TreeSet<>(names));
        assertEquals(raw.find().into(new ArrayList<>()),mapper.list(Document.class));
        if (type==Conflict.class) cover(api(MongoSearchStoredSource.class,"exclude"));
    }

    Document ready(Class<?> type,String index) throws Exception {
        assertEquals(name,base.getMongoPlusClient().getCollectionName(type));
        try {
            AutoUtil.autoCreateIndexes(List.of(type),base.getMongoPlusClient());
        } catch (MongoCommandException ex) {
            if (!Set.of(13,59,115,303).contains(ex.getCode()) &&
                    !(ex.getCode()==8000 && ex.getErrorMessage().matches("(?is).*(limit|not allowed|not supported|tier).*"))) throw ex;
            assumeTrue(false,"NOT_RUN createSearchIndexes code "+ex.getCode());
        }
        var spec=wire("createSearchIndexes").getList("indexes",Document.class).get(0);
        assertEquals(index,spec.get("name"));
        Instant end=Instant.now().plusSeconds(150);
        do {
            var state=raw.listSearchIndexes().name(index).first();
            if (state!=null && "FAILED".equals(state.getString("status"))) fail(index+" index build failed");
            if (state!=null && Boolean.TRUE.equals(state.get("queryable")) && "READY".equals(state.get("status"))) {
                assertEquals(spec.get("type"),state.get("type"));
                return spec.get("definition",Document.class);
            }
            Thread.sleep(1200);
        } while (Instant.now().isBefore(end));
        return fail(index+" did not become ready");
    }

    void nested() throws Exception {
        probe();
        var spec=ready(Nested.class,"nested");
        assertEquals("children",spec.get("nestedRoot"));
        assertEquals(Document.parse("{include:['tag']}"),spec.get("storedSource"));
        assertEquals("children.vec",spec.getList("fields",Document.class).get(0).get("path"));
        assertEquals(raw.find().into(new ArrayList<>()),mapper.list(Document.class));
        mark(MongoVectorStoredSource.class,"include");
    }

    // A synonym source is a compile-time annotation constant. Bind the name of an owned collection,
    // never a literal shared collection. No reflection into annotation internals or rewritten DDL.
    void synonym() throws Exception {
        probe();
        String source=name+"_synonyms";
        var dictionary=create(source);
        assertTrue(owned.contains(source) && source.matches("mp_it_[a-z0-9_]+"));
        dictionary.insertOne(Document.parse("{mappingType:'equivalent',synonyms:['blue','azure']}"));
        var root=java.nio.file.Path.of(System.getProperty("live.root"),"mongo-plus-test","target");
        var folder=java.nio.file.Files.createTempDirectory(root,"annotation-");
        var src=folder.resolve("Words.java");
        try {
            java.nio.file.Files.writeString(src,"""
                import com.mongoplus.annotation.collection.CollectionName;
                import com.mongoplus.annotation.index.search.*;
                @CollectionName("mp_it_placeholder")
                @MongoSearchIndex(name="thesaurus",dynamic=true,customAnalyzer="exact",customSearchAnalyzer="exact",
                    analyzers="{name:'exact',tokenizer:{type:'standard'}}",
                    synonyms=@MongoSearchSynonym(name="palette",sourceCollection="%s",customAnalyzer="exact"))
                public class Words { public String tag; }
                """.formatted(source));
            var classes=java.nio.file.Path.of(CollectionName.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();
            assertNotNull(compiler);
            assertEquals(0,compiler.run(null,null,null,"-proc:none","-cp",classes.toString(),"-d",folder.toString(),src.toString()));
            try (var loader=new java.net.URLClassLoader(new java.net.URL[]{folder.toUri().toURL()},getClass().getClassLoader())) {
                var spec=ready(loader.loadClass("Words"),"thesaurus");
                assertEquals("exact",spec.get("analyzer"));
                assertEquals("exact",spec.get("searchAnalyzer"));
                assertEquals(true,spec.get("mappings",Document.class).get("dynamic"));
                assertEquals(List.of(new Document("name","palette").append("source",new Document("collection",source))
                        .append("analyzer","exact")),spec.get("synonyms"));
                var stage=Document.parse("{$search:{index:'thesaurus',text:{path:'tag',query:'azure',synonyms:'palette',matchCriteria:'any'}}}");
                var pipeline=List.of(stage,Document.parse("{$sort:{_id:1}}"));
                var expected=raw.aggregate(pipeline).into(new ArrayList<>());
                var actual=mapper.list(new AggregateWrapper().custom(stage).sortAsc("_id"),Document.class);
                assertEquals(pipeline,commands.get(commands.size()-1).get("pipeline"));
                assertEquals(expected,actual);
                assertEquals(List.of("r2","r4"),actual.stream().map(d->d.getString("_id")).toList());
                mark(MongoSearchIndex.class,"dynamic customAnalyzer customSearchAnalyzer");
                mark(MongoSearchSynonym.class,"name sourceCollection analyzer customAnalyzer");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(src);
            java.nio.file.Files.deleteIfExists(folder.resolve("Words.class"));
            java.nio.file.Files.deleteIfExists(folder);
        }
    }

    void probe() {
        try {
            raw.listSearchIndexes().into(new ArrayList<>());
        } catch (MongoCommandException ex) {
            if (!Set.of(13,59,115,303,40324,31082,8000,6047401).contains(ex.getCode())) throw ex;
            assumeTrue(false,"NOT_RUN $listSearchIndexes code "+ex.getCode());
        }
    }

    void run(boolean vector) throws Exception {
        probe();
        Class<?> type=vector?Vectors.class:Search.class;
        String index=vector?"vectors":"words";
        assertEquals(name,base.getMongoPlusClient().getCollectionName(type));
        try {
            AutoUtil.autoCreateIndexes(List.of(type),base.getMongoPlusClient());
        } catch (MongoCommandException ex) {
            if (!Set.of(13,59,115,303).contains(ex.getCode()) &&
                    !(ex.getCode()==8000 && ex.getErrorMessage().matches("(?is).*(limit|not allowed|not supported|tier).*"))) throw ex;
            assumeTrue(false,"NOT_RUN createSearchIndexes code "+ex.getCode());
        }
        var sent=wire("createSearchIndexes").getList("indexes",Document.class).get(0);
        assertEquals(index,sent.get("name"));
        var definition=sent.get("definition",Document.class);
        var parser=vector?new VectorParse():new SearchParse();
        var info=TypeInformation.of(type);
        assertTrue(parser.activate().apply(info));
        var meta=new IndexMetaObject();
        parser.parse(info,meta);
        var model=meta.getSearchIndexModels().get(0);
        assertEquals(model.getDefinition().toBsonDocument(Document.class,raw.getCodecRegistry()),definition.toBsonDocument());
        cover(api(parser.getClass(),"activate"));
        cover(api(parser.getClass(),"parse",TypeInformation.class,IndexMetaObject.class));
        var stage=vector?Document.parse("{$vectorSearch:{index:'vectors',path:'vec',queryVector:[1.0,0.0],filter:{tag:'red'},numCandidates:10,limit:1}}"):
                Document.parse("{$search:{index:'words',text:{path:'tag',query:'blue'}}}");
        var pipeline=List.of(stage,Document.parse("{$sort:{_id:1}}"));
        var ids=vector?List.of("r1"):List.of("r2","r4");
        Instant end=Instant.now().plusSeconds(150);
        do {
            var state=raw.listSearchIndexes().name(index).first();
            if (state!=null && "FAILED".equals(state.getString("status"))) fail(index+" index build failed");
            if (state!=null && Boolean.TRUE.equals(state.get("queryable")) && "READY".equals(state.get("status"))) {
                var expected=raw.aggregate(pipeline).into(new ArrayList<>());
                if (expected.size()==ids.size()) {
                    var result=mapper.list(new AggregateWrapper().custom(stage).sortAsc("_id"),Document.class);
                    assertEquals(pipeline,commands.get(commands.size()-1).get("pipeline"));
                    assertEquals(expected,result);
                    assertEquals(ids,result.stream().map(d->d.getString("_id")).toList());
                    if (vector) verifyVector(definition); else verifySearch(definition);
                    return;
                }
            }
            Thread.sleep(1200);
        } while (Instant.now().isBefore(end));
        fail(index+" not ready or wrong data after 150 seconds");
    }

    void verifyVector(Document spec) {
        assertEquals(Document.parse("{exclude:['vec']}"),spec.get("storedSource"));
        var fields=spec.getList("fields",Document.class);
        assertEquals(Document.parse("{type:'filter',path:'tag'}"),fields.get(0));
        assertEquals(Document.parse("{type:'vector',path:'vec',numDimensions:2,similarity:'cosine',quantization:'scalar',"
                +"indexingMethod:'hnsw',hnswOptions:{maxEdges:32,numEdgeCandidates:200}}"),fields.get(1));
        mark(MongoVectorField.class,"name fieldName type numDimensions similarity quantization indexingMethod hnswOptions");
        mark(MongoVectorHnswOptions.class,"maxEdges numEdgeCandidates");
        mark(MongoVectorFields.class,"value");
        mark(MongoVectorIndexes.class,"value");
        mark(MongoVectorIndex.class,"fields storedSource");
        mark(MongoVectorStoredSource.class,"exclude");
    }

    void verifySearch(Document spec) {
        assertEquals("lucene.standard",spec.get("analyzer"));
        assertEquals(Analyzer.STANDARD.getAnalyzer(),spec.get("searchAnalyzer"));
        assertEquals(List.of(Document.parse("{name:'raw',tokenizer:{type:'keyword'}}")),spec.get("analyzers"));
        assertEquals(List.of(Document.parse("{name:'numeric',types:[{type:'number'}]}")),spec.get("typeSets"));
        assertEquals(Document.parse("{include:['score','tag']}"),spec.get("storedSource"));
        var sort=spec.get("sort",Document.class);
        assertEquals(List.of("rank","score","tag"),new ArrayList<>(sort.keySet()));
        assertEquals(Document.parse("{rank:-1,score:{order:-1,noData:'lowest'},tag:1}"),sort);
        var mapping=spec.get("mappings",Document.class);
        assertEquals(new Document("typeSet","numeric"),mapping.get("dynamic"));
        var f=mapping.get("fields",Document.class);
        var tag=f.getList("tag",Document.class);
        assertEquals(Document.parse("{type:'string',analyzer:'lucene.standard',searchAnalyzer:'lucene.standard',"
                +"indexOptions:'positions',store:false,ignoreAbove:99,norms:'omit',similarity:{type:'bm25'},"
                +"multi:{raw:{type:'string',analyzer:'lucene.keyword'}}}"),tag.get(0));
        assertEquals(Document.parse("{type:'token',normalizer:'lowercase'}"),tag.get(1));
        assertEquals(Document.parse("{type:'autocomplete',tokenization:'edgeGram',minGrams:1,maxGrams:6,foldDiacritics:false}"),tag.get(2));
        assertEquals("raw",f.get("sku",Document.class).get("analyzer"));
        assertEquals("raw",f.get("sku",Document.class).get("searchAnalyzer"));
        assertEquals(List.of(),f.get("hidden"));
        assertEquals(Document.parse("{type:'document',dynamic:{typeSet:'numeric'},fields:{price:{type:'number'}}}"),f.get("detail"));
        assertEquals(Document.parse("{type:'embeddedDocuments',dynamic:true,storedSource:true}"),f.get("lines"));
        assertEquals(Document.parse("{type:'geo',indexShapes:true}"),f.get("geo"));
        assertEquals(Document.parse("{type:'number',indexIntegers:false,indexDoubles:true,representation:'double'}"),f.get("cost"));
        assertEquals(Document.parse("{type:'number',indexIntegers:true,indexDoubles:false,representation:'int64'}"),f.get("score"));
        assertEquals(Document.parse("{type:'vector',numDimensions:2,similarity:'cosine',quantization:'scalar',"
                +"indexingMethod:'hnsw',hnswOptions:{maxEdges:32,numEdgeCandidates:200}}"),f.get("vec"));
        assertEquals(Document.parse("{type:'knnVector',dimensions:2,similarity:'cosine'}"),f.get("oldVec"));
        mark(MongoSearchField.class,"name fieldName type exclude dynamic dynamicTypeSet fields analyzer customAnalyzer searchAnalyzer "
                +"customSearchAnalyzer indexOptions store ignoreAbove norms similarity multi tokenization minGrams maxGrams "
                +"foldDiacritics normalizer representation indexIntegers indexDoubles indexShapes storedSource numDimensions "
                +"dimensions vectorSimilarity quantization indexingMethod hnswOptions");
        mark(MongoSearchFields.class,"value");
        mark(MongoSearchIndexes.class,"value");
        mark(MongoSearchIndex.class,"fields sort analyzer searchAnalyzer analyzers dynamicTypeSet typeSets storedSource");
        mark(MongoSearchSort.class,"fieldName name order priority noData");
        mark(MongoSearchSorts.class,"value");
        mark(MongoSearchStoredSource.class,"include");
        mark(Analyzer.class,"getAnalyzer");
    }
}
