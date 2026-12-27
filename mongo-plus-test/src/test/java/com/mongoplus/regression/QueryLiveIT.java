package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.model.Projection;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.enums.*;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class QueryLiveIT extends Live {
    static final SFunction<Row,Object> SCORE = Row::getScore;
    static final SFunction<Row,Object> NUMS = Row::getNums;
    static final SFunction<Row,Object> TAG = Row::getTag;

    @Override void seed() {
        var rows = data();
        for (Document d : rows) d.put("items", List.of(new Document("n",d.get("score"))));
        raw.insertMany(rows);
    }

    @TestFactory List<DynamicTest> predicates() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Method m : methods(QueryWrapper.class, "eq ne gt gte lt lte in nin between and or nor combine not expr "
                + "exists type mod all size elemMatch regex like likeLeft likeRight bitsAllClear bitsAllSet bitsAnySet bitsAnyClear "
                + "order orderByAsc orderByDesc project projectDisplay projectNone")) {
            tests.add(test(key(m),m,()->run(m,true)));
            if (m.getParameterTypes()[0] == boolean.class && !m.getName().startsWith("project"))
                tests.add(test(key(m)+".disabled",m,()->run(m,false)));
        }
        return tests;
    }

    private void run(Method m, boolean enabled) throws Throwable {
        String op = m.getName();
        QueryWrapper<Row> q = new QueryWrapper<>();
        List<Object> args = new ArrayList<>();
        Class<?>[] types = m.getParameterTypes();
        int i = 0;
        boolean projection = op.startsWith("project");
        if (types[0] == boolean.class) {
            args.add(projection ? false : enabled);
            i++;
        }
        Document filter = new Document();
        Document sort = new Document();
        Document fields = new Document();
        if (Set.of("and","or","nor","combine","not","expr").contains(op)) {
            SFunction<QueryWrapper<Row>,QueryWrapper<Row>> nested = inner -> {
                if (op.equals("expr") && types[types.length-1] != ConditionMetaObject.class) {
                    inner.addBasicDBObject(new BasicDBObject("$gt",List.of("$score",2)));
                    return inner;
                }
                inner.gt(SCORE,2);
                if (!op.equals("not") && !op.equals("expr")) inner.eq(TAG,"blue");
                return inner;
            };
            var inner = nested.apply(new QueryWrapper<>());
            if (types[i] == SFunction.class) args.add(nested);
            else if (types[i] == Wrapper.class) args.add(inner);
            else args.add(inner.getConditionMetaObjects().get(0));
            Document gt = Document.parse("{score:{$gt:2}}");
            Document blue = new Document("tag","blue");
            filter = switch (op) {
                case "combine" -> gt.append("tag","blue");
                case "not" -> Document.parse("{score:{$not:{$gt:2}}}");
                case "expr" -> Document.parse("{$expr:{$gt:['$score',2]}}");
                default -> new Document("$"+op,List.of(gt,blue));
            };
        } else if (projection) {
            boolean hide = op.equals("projectNone");
            fields.put("score", hide ? 0 : 1);
            if (i==1) fields.put("_id",0);
            if (types[i] == SFunction[].class) args.add(new SFunction[]{SCORE});
            else if (types[i] == String[].class) args.add(new String[]{"score"});
            else if (types[i] == List.class) args.add(List.of(Projection.display(SCORE)));
            else args.add(new Projection[]{Projection.display(SCORE)});
        } else {
            String column = switch (op) {
                case "all","size" -> "nums";
                case "elemMatch" -> "items";
                case "like","regex","likeLeft","likeRight" -> "tag";
                default -> "score";
            };
            SFunction<Row,Object> getter = switch (column) {
                case "nums" -> NUMS;
                case "items" -> Row::getItems;
                case "tag" -> TAG;
                default -> SCORE;
            };
            args.add(types[i++] == String.class ? column : getter);
            Object value = 2;
            switch (op) {
                case "order","orderByAsc","orderByDesc" -> {
                    int direction = op.endsWith("Asc") ? 1 : -1;
                    if (op.equals("order")) args.add(direction);
                    sort.put(column,direction);
                }
                case "between" -> {
                    args.addAll(List.of(2,3,false));
                    filter = Document.parse("{score:{$gte:2,$lte:3}}");
                }
                case "like","likeLeft","likeRight","regex" -> {
                    String term = op.endsWith("Right") ? "UE" : "BL";
                    args.add(term);
                    if (i+1<types.length) args.add(RegexOptions.CASE_INSENSITIVE);
                    String pattern = (op.endsWith("Left")?"^":"")+term+(op.endsWith("Right")?"$":"");
                    filter.put(column,new Document("$regex",pattern).append("$options","i"));
                }
                default -> {
                    switch (op) {
                        case "in","nin" -> value = List.of(2,4);
                        case "all" -> value = List.of(2,3);
                        case "elemMatch" -> value = new Document("n",2);
                        case "size" -> value = 2;
                        case "exists" -> value = true;
                        case "type" -> value = types[i]==String.class ? "int" : 16;
                        case "mod" -> value = List.of(2L,1L);
                        default -> { if (op.startsWith("bits")) value = 3L; }
                    }
                    if (types[i].isArray()) args.add(new Integer[]{2,4});
                    else if (types[i]==TypeEnum.class) args.add(TypeEnum.INT32);
                    else if (op.equals("mod") && types[i]==long.class) args.addAll(List.of(2L,1L));
                    else if (op.equals("elemMatch")) args.add(new QueryWrapper<>().eq("n",2));
                    else args.add(value);
                    filter.put(column,new Document("$"+op,value));
                }
            }
        }
        if (!enabled) filter.clear();
        invoke(m,q,args);
        var actual = mapper.list(q,Document.class);
        var sent = wire("find");
        var requested = sent.get("filter", new Document());
        assertEquals(filter.isEmpty(), requested.isEmpty(), sent::toJson);
        if (!sort.isEmpty()) assertEquals(sort,sent.get("sort"));
        if (!fields.isEmpty()) assertNotNull(sent.get("projection"));
        if (enabled && Set.of("eq","ne","gt","gte","lt","lte","in","nin","and","or","nor").contains(op))
            assertTrue(requested.toJson().contains("\"$"+op+"\""),sent::toJson);
        var expected = raw.find(filter).sort(sort).projection(fields).into(new ArrayList<>());
        assertEquals(expected,actual,sent::toJson);
    }
}
