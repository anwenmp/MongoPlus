package com.mongoplus.regression;

import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.*;
import com.mongoplus.mapping.*;
import com.mongoplus.domain.MongoPlusFieldException;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraMetadataLiveIT extends MappingExtraBase {
    public static class Parent { @ID public String id; }
    @CollectionName("mp_it_placeholder")
    public static class Item extends Parent {
        @CollectionField("display_name") public String label;
        public List<Integer> numbers;
        public Map<String,Long> values;
        @CollectionField(exist=false) public String hidden;
        public String getLabel(){ return label; }
        public void setLabel(String value){label=value;}
    }
    Item item(String id) {
        var row=new Item();
        row.id=id;
        row.label="blue";
        row.numbers=List.of(2,4);
        row.values=Map.of("large",5000000000L);
        row.hidden="secret";
        return row;
    }

    @Override void seed() {
        assertTrue(bind(Item.class).save(item("metadata")));
    }

    @TestFactory List<DynamicTest> metadata() {
        var cases=new ArrayList<DynamicTest>();
        for (var m:declared(TypeInformation.class))
            if (!Set.of("setInstance","getInstance","getClazz").contains(m.getName()))
                cases.add(test(key(m),m,()->checkType(m)));
        for (var m:declared(FieldInformation.class))
            if (!Set.of("setInstance","getInstance","getTypeClass","getField").contains(m.getName()))
                cases.add(test(key(m),m,()->checkField(m)));
        cases.add(test("simpleTypes",api(SimpleTypeHolder.class,"isSimpleType",Class.class),()->{
            var holder=new SimpleTypeHolder();
            var doc=readStored("metadata");
            assertTrue(holder.isSimpleType(doc.get("display_name").getClass()));
            assertFalse(holder.isSimpleType(Item.class));
            assertFalse(holder.isMongoType(Item.class));
            assertTrue(holder.isMongoType(doc.toBsonDocument().get("numbers").getClass()));
            called(SimpleTypeHolder.class,"isMongoType",Class.class);
        }));
        cases.add(test("rawType",api(TypeReference.class,"of",Type.class),()->{
            var fi=Item.class.getField("numbers");
            var ref=TypeReference.of(fi.getGenericType());
            assertEquals(List.class,ref.getClazz());
            assertEquals(readStored("metadata").get("numbers"),base.getMongoConverter().readInternal(List.of("2","4"),ref));
            called(TypeReference.class,"getClazz");
        }));
        return cases;
    }

    Item readItem() {
        var row=bind(Item.class).getById("metadata");
        assertEquals("metadata",row.id);
        var cmd=wire("find");
        assertTrue(cmd.get("filter",Document.class).containsKey("_id"));
        var doc=raw.find(new Document("_id","metadata")).first();
        assertEquals(new Document("_id","metadata").append("display_name","blue")
                .append("numbers",List.of(2,4)).append("values",new Document("large",5000000000L)),doc);
        assertEquals(doc.get("display_name"),row.label);
        assertEquals(doc.get("numbers"),row.numbers);
        assertEquals(doc.get("values"),new Document(row.values));
        assertNull(row.hidden);
        return row;
    }

    void checkType(Method m) throws Throwable {
        Item row=readItem();
        String op=m.getName();
        var info=TypeInformation.of(row);
        var args=new ArrayList<Object>();
        for (var p:m.getParameterTypes()) {
            if (p==Class.class) args.add(op.startsWith("of")?Item.class:
                    op.contains("Field")?(op.contains("This")?CollectionField.class:ID.class):CollectionName.class);
            else if (p==String.class) args.add(op.equals("getField")?"display_name":op.equals("getFieldNotException")?"label":"missing ID");
            else args.add(row);
        }
        var result=invoke(m,Modifier.isStatic(m.getModifiers())?null:info,args);
        switch (op) {
            case "of","ofCache" -> {
                var actual=(TypeInformation)result;
                assertEquals(Item.class,actual.getClazz());
                assertEquals("display_name",actual.getField("display_name").getName());
                assertEquals(row.label,SimpleTypeInformation.of(row).getField("display_name").getValue());
                called(SimpleTypeInformation.class,"of",Object.class);
            }
            case "getFields" -> assertEquals(5,((List<?>)result).size());
            case "getThisFields" -> assertEquals(4,((List<?>)result).size());
            case "getField","getFieldNotException","getAnnotationThisField" -> assertEquals(row.label,((FieldInformation)result).getValue());
            case "getAnnotation" -> assertEquals("mp_it_placeholder",((CollectionName)result).value());
            case "getAnnotationsByType" -> assertEquals("mp_it_placeholder",((CollectionName[])result)[0].value());
            case "isAnnotationPresent" -> assertEquals(true,result);
            case "getAnnotationField" -> assertEquals(row.id,((FieldInformation)result).getValue());
            case "getAnnotationFieldValue" -> assertEquals(row.id,result);
            case "getAnnotationFields" -> assertEquals(1,((List<?>)result).size());
            case "getAnnotationThisFields" -> assertEquals(2,((List<?>)result).size());
            case "isMap","isCollection","isSimpleType" -> {
                assertEquals(false,result);
                Object value=op.equals("isMap")?row.values:op.equals("isCollection")?row.numbers:row.label;
                assertEquals(true,invoke(m,TypeInformation.of(value),List.of()));
            }
            case "getType" -> assertEquals(0,((Type[])result).length);
            default -> fail(op);
        }
    }

    void checkField(Method m) throws Throwable {
        var row=readItem();
        String op=m.getName();
        String field=switch (op) {
            case "getId","isId","getIdOrCamelCaseName","isSkipCheckFieldAndId" -> "id";
            case "isCollection","collectionValueType","getType","getGenericType","getTypeInformation" -> "numbers";
            case "isMap","mapValueType" -> "values";
            case "isSkipCheckField" -> "hidden";
            default -> "label";
        };
        FieldInformation fi=new SimpleFieldInformation<>(row,Item.class.getField(field));
        var args=new ArrayList<Object>();
        var second=item("another");
        second.label="red";
        if (op.equals("clear")) {
            assertEquals("blue",fi.getValue());
            row.label="red";
        }
        if (op.equals("setValue")) {
            if (m.getParameterCount()==2) args.add(row);
            args.add("red");
        } else if (m.getParameterCount()==1) args.add(m.getParameterTypes()[0]==Class.class?CollectionField.class:second);
        var actual=invoke(m,fi,args);
        switch (op) {
            case "clear","clearAndSetInstance" -> assertEquals("red",fi.getValue());
            case "getBelongClass" -> assertEquals(Item.class,actual);
            case "getValue" -> assertEquals(args.isEmpty()?"blue":"red",actual);
            case "setValue" -> assertEquals("red",row.label);
            case "getName","getCamelCaseName" -> assertEquals("display_name",actual);
            case "getIdOrCamelCaseName" -> assertEquals("_id",actual);
            case "isMap","isCollection","isSimpleType","isSkipCheckField","isSkipCheckFieldAndId","isId","isAnnotation" -> assertEquals(true,actual);
            case "getId" -> assertEquals(Parent.class.getField("id").getAnnotation(ID.class),actual);
            case "getGenericType" -> assertEquals(Item.class.getField("numbers").getGenericType(),actual);
            case "getType" -> assertArrayEquals(new Type[]{Integer.class},(Type[])actual);
            case "getTypeInformation" -> {
                assertArrayEquals(new Type[]{Integer.class},((TypeInformation)actual).getType());
                assertEquals(List.class,((TypeInformation)actual).getClazz());
            }
            case "mapValueType" -> assertEquals(Long.class,actual);
            case "collectionValueType" -> assertEquals(Integer.class,actual);
            case "getMethod" -> assertEquals(row.getLabel(),((Method)actual).invoke(row));
            case "setMethod" -> { ((Method)actual).invoke(row,"changed");assertEquals("changed",row.label); }
            case "getCollectionField","getAnnotation" -> assertEquals("display_name",((CollectionField)actual).value());
            default -> fail(op);
        }
    }
}
