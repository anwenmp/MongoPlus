package com.mongoplus.regression;

import com.mongodb.client.model.UpdateOptions;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.enums.*;
import com.mongoplus.model.MutablePair;
import com.mongoplus.options.PushOptions;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class UpdateLiveIT extends Mutation {
    @TestFactory List<DynamicTest> updates() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var m : methods(UpdateWrapper.class, "set setNull inc mul max min unset currentDate rename "
                +"setOnInsert push pop addToSet pull pullAll")) {
            tests.add(test(key(m),m,()->run(m)));
        }
        return tests;
    }

    void run(Method m) throws Throwable {
        String op = m.getName();
        boolean upsert = op.equals("setOnInsert");
        String id = upsert ? "new" : "r2";
        prepare(data());
        var filter = new Document("_id",id);
        var u = new UpdateWrapper<Row>().eq("_id",id);
        List<Object> args = new ArrayList<>();
        Class<?>[] p = m.getParameterTypes();
        boolean array = Set.of("push","pop","pull","pullAll","addToSet").contains(op);
        String field = array ? "nums" : "score";
        SFunction<Row,Object> getter = array ? Row::getNums : Row::getScore;
        SFunction<QueryWrapper<Row>,QueryWrapper<Row>> pull = q -> q.eq(Row::getNums,2);
        List<Integer> elements = op.equals("pullAll") ? List.of(2,9) : List.of(3,9);
        boolean many = p[p.length-1]==boolean.class || p[p.length-1]==Object[].class
                || Arrays.asList(p).contains(List.class) || Arrays.asList(p).contains(Collection.class);
        Object value = switch (op) {
            case "min" -> 1;
            case "unset" -> "";
            case "rename" -> "changed";
            case "currentDate" -> new Document("$type","date");
            case "setNull" -> null;
            case "pop" -> 1;
            case "pullAll" -> elements;
            case "pull" -> 2;
            case "addToSet","push" -> many ? new Document("$each",elements) : 9;
            default -> 7;
        };
        int start = p[0] == boolean.class ? 1 : 0;
        if (start==1) args.add(true);
        for (int i=start;i<p.length;i++) {
            Class<?> t=p[i];
            if (t==boolean.class) args.add(true);
            else if (t==String.class) args.add(i==start ? field : "changed");
            else if (t==SFunction.class) {
                if (op.equals("pull") && p.length==start+1) args.add(pull);
                else args.add(i==start ? getter : (SFunction<Row,Object>)Row::getChanged);
            } else if (t==SFunction[].class) args.add(new SFunction[]{getter});
            else if (t==String[].class) args.add(new String[]{field});
            else if (t==Object[].class) args.add(elements.toArray());
            else if (t==MutablePair[].class) args.add(new MutablePair[]{new MutablePair<>(field,elements)});
            else if (t==List.class || t==Collection.class) args.add(array ? elements : List.of(field));
            else if (t==PushOptions.class) args.add(new PushOptions());
            else if (t==PopType.class) args.add(PopType.LAST);
            else if (t==CurrentDateType.class) args.add(CurrentDateType.DATE);
            else if (t==Wrapper.class) args.add(pull.apply(new QueryWrapper<>()));
            else args.add(array && many ? elements : value);
        }
        invoke(m,u,args);
        var options = new UpdateOptions().upsert(upsert);
        mapper.update(u,options);
        var sent = wire("update").getList("updates",Document.class).get(0);
        String operator = "$"+(op.equals("setNull")?"set":op);
        assertTrue(sent.get("u",Document.class).containsKey(operator),sent::toJson);
        var nativeUpdate = new Document(operator,new Document(field,value));
        control.updateOne(filter,nativeUpdate,options);
        if (op.equals("currentDate")) {
            Date actual = raw.find(filter).first().getDate(field);
            Date reference = control.find(filter).first().getDate(field);
            assertTrue(Math.abs(actual.getTime()-reference.getTime())<10000);
            // Compare the other fields exactly after accounting for two server timestamps.
            var expected = control.find().sort(new Document("_id",1)).into(new ArrayList<>());
            expected.get(1).put(field,actual);
            assertEquals(expected,raw.find().sort(new Document("_id",1)).into(new ArrayList<>()));
        } else compare();
    }
}
