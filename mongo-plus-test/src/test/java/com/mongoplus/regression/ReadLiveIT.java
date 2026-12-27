package com.mongoplus.regression;

import com.mongoplus.aggregate.*;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.mapper.*;
import com.mongoplus.mapping.TypeReference;
import com.mongoplus.model.*;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReadLiveIT extends Live {
    @TestFactory List<DynamicTest> reads() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Class<?> api : List.of(MongoMapper.class,BaseMapper.class)) {
            for (Method m : methods(api,"list one aggregateList aggregateOne getById getByIds getByColumn count "
                    + "recentPageCount page pageList queryCommand command exist isExist distinct")) {
                tests.add(test(key(m),m,()->run(m)));
            }
        }
        return tests;
    }

    private void run(Method m) throws Throwable {
        String op = m.getName();
        Class<?> owner = m.getDeclaringClass();
        List<Class<?>> types = Arrays.asList(m.getParameterTypes());
        boolean one = List.of("one","aggregateOne","getById").contains(op);
        boolean paged = op.equals("page") || op.equals("pageList");
        boolean distinct = op.equals("distinct");
        boolean agg = types.contains(Aggregate.class);
        boolean filtered = types.contains(Wrapper.class) || agg || op.equals("recentPageCount");
        Document filter = switch (op) {
            case "getById" -> new Document("_id","r2");
            case "getByIds" -> Document.parse("{_id:{$in:['r2','r4']}}");
            case "getByColumn","queryCommand","command" -> new Document("tag","red");
            case "exist","isExist" -> new Document("_id","missing");
            case "distinct" -> filtered ? new Document("tag","blue") : new Document();
            default -> one ? new Document("score",2) :
                    filtered ? Document.parse("{score:{$gte:2}}") : new Document();
        };
        var q = new QueryWrapper<Row>();
        if (one) q.eq(Row::getScore,2);
        else if (distinct) q.eq(Row::getTag,"blue");
        else if (op.endsWith("xist")) q.eq("_id","missing");
        else q.gte(Row::getScore,2);
        if (paged) q.orderByDesc(Row::getScore);
        List<Object> args = new ArrayList<>();
        if (op.equals("command")) {
            if (types.size()==3) args.add(db.getName());
            args.add("db."+name+".find("+filter.toJson()+")");
        } else {
            if (owner == SuperMapper.class) args.add(db.getName());
            if (owner == Mapper.class || owner == SuperMapper.class) args.add(name);
        }
        Iterator<Integer> numbers = (types.contains(PageParam.class)?List.of(5):List.of(2,2,5)).iterator();
        boolean entity = owner == BaseMapper.class;
        for (Class<?> t : types.subList(args.size(), types.size())) {
            if (t == Wrapper.class) args.add(q);
            else if (t == Aggregate.class) args.add(new AggregateWrapper().match(q));
            else if (t == Serializable.class) args.add(op.endsWith("xist")?"missing":"r2");
            else if (t == PageParam.class) args.add(new PageParam(2,2));
            else if (t == Integer.class) args.add(numbers.next());
            else if (t == Collection.class) args.add(List.of("r2","r4"));
            else if (t == List.class) args.add(q.getConditionMetaObjects());
            else if (t == SFunction.class) args.add((SFunction<Row,Object>)Row::getTag);
            else if (t == String.class) args.add(op.equals("queryCommand") ? filter.toJson() : "tag");
            else if (t == Object.class) args.add("red");
            else if (t == Class.class) {
                args.add(entity ? Row.class : distinct ? String.class : Document.class);
                entity = false;
            } else if (t == TypeReference.class)
                args.add(distinct ? new TypeReference<String>(){} : new TypeReference<Document>(){});
            else fail("Unmapped parameter "+t);
        }
        Object actual = invoke(m,owner==MongoMapper.class?mapper:base,args);
        assertFalse(success.isEmpty());
        assertTrue(commands.stream().anyMatch(c->name.equals(c.values().iterator().next())));
        if (agg) {
            List<Document> pipeline = wire("aggregate").getList("pipeline",Document.class);
            assertEquals(1,pipeline.size());
            assertTrue(pipeline.get(0).containsKey("$match"));
        }
        if (distinct) {
            assertEquals("tag",wire("distinct").get("key"));
            var expected = raw.distinct("tag",filter,String.class).into(new ArrayList<>());
            assertEquals(expected.stream().sorted().toList(), ((List<?>)actual).stream().sorted().toList());
            return;
        }
        if (op.endsWith("xist")) {
            assertEquals(raw.countDocuments(filter)>0,actual);
            return;
        }
        if (op.equals("count") || op.equals("recentPageCount")) {
            assertEquals(raw.countDocuments(filter),actual);
            return;
        }
        if (actual instanceof PageResult<?> page) {
            long total = raw.countDocuments(filter);
            assertEquals(total,page.getTotalSize());
            assertEquals((total+1)/2,page.getTotalPages());
            assertEquals(2,page.getPageNum());
            assertEquals(2,page.getPageSize());
            actual = page.getContentData();
        }
        List<Document> expected;
        if (agg) expected = raw.aggregate(List.of(new Document("$match",filter))).into(new ArrayList<>());
        else {
            var find = raw.find(filter);
            if (paged) {
                if (filtered) find.sort(new Document("score",-1));
                find.skip(2).limit(2);
            }
            expected = find.into(new ArrayList<>());
        }
        var values = one ? List.of(actual) : (List<?>)actual;
        assertEquals(expected, values.stream().map(ReadLiveIT::document).toList());
    }

    static Document document(Object value) {
        if (value instanceof Document doc) return doc;
        Row r = (Row)value;
        return new Document("_id",r.id).append("score",r.score).append("tag",r.tag).append("nums",r.nums);
    }
}
