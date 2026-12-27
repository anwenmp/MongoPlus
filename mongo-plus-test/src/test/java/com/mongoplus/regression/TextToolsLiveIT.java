package com.mongoplus.regression;

import com.mongoplus.enums.DesensitizationTypeEnum;
import com.mongoplus.toolkit.*;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class TextToolsLiveIT extends Derived {
    record Sample(Object expected,Object... args){}
    Sample sample(Object expected,Object... args){return new Sample(expected,args);}

    @TestFactory List<DynamicTest> transformations(){
        var tests=new ArrayList<DynamicTest>();
        for(var cls:List.of(StringUtils.class,DesensitizedUtil.class,InstantUtil.class,StringEscape.class))
            for(var m:cls.getDeclaredMethods())if(Modifier.isStatic(m.getModifiers())&&Modifier.isPublic(m.getModifiers())&&!m.isSynthetic())
                tests.add(test(key(m),m,()->run(m)));
        return tests;
    }

    void run(Method m)throws Throwable{
        String op=m.getName();
        if(m.getDeclaringClass()==InstantUtil.class){
            var at=Instant.parse("2025-01-01T13:14:15Z");
            var local=LocalDateTime.ofInstant(at,ZoneId.systemDefault());
            boolean instant=m.getParameterTypes()[0]==Instant.class;
            var target=switch(op){
                case "convertTimestampToLocalTime" -> (instant?local.minusHours(8):local).toLocalTime().toString();
                case "convertTimestampToLocalDate" -> local.minusHours(8).toLocalDate().toString();
                case "convertTimestampToLocalDateTime8" -> local.minusHours(8).toString();
                case "convertTimestampToLocalDateTime" -> local.toString();
                default -> throw new AssertionError(op);
            };
            Object value=invoke(m,null,List.of(instant?at:at.toEpochMilli()));
            persist(value.toString(),target);
            return;
        }
        var s=switch(op){
            case "equals" -> m.getParameterCount()==2?sample(true,"red","red"):sample(true,"red","red",false);
            case "bytesToHex" -> sample("0aff",new byte[]{10,-1});
            case "hexToBytes" -> sample(new byte[]{10,-1},"0aff");
            case "toHyphenation" -> sample("order-no","orderNo","-");
            case "camelToHyphen" -> sample("order-no","orderNo");
            case "camelToUnderline","convertCamelToUnderscore","toUnderline" -> sample("order_no","orderNo");
            case "convertToCamelCase","underlineToCamel" -> sample("orderNo","order_no");
            case "compareVersion" -> sample(1,"2.12.1","2.9.1");
            case "concatCapitalize" -> sample("getName","get","name");
            case "containsUpperCase","isCamel","hasLength","hasText","checkValNotNull","isNotBlank","isNotEmpty" -> sample(true,"orderNo");
            case "isBlank","isEmpty","checkValNull" -> sample(false,"red");
            case "isBlankChar" -> sample(true,32);
            case "isMixedMode" -> sample(true,"order_No");
            case "isCapitalMode" -> sample(true,"ABC");
            case "isCharSequence" -> sample(true,String.class);
            case "getTargetColumn","str" -> sample("score","score");
            case "isNotColumnName" -> sample(false,"score");
            case "isSqlColumnChar" -> sample(true,'A');
            case "cleanBlank" -> sample("ab","a b");
            case "containCount" -> sample(3,"abca",0,4,new char[]{'a','b'});
            case "countOf" -> sample(2,"abca",'a');
            case "endsWith" -> sample(true,"abc","bc");
            case "filter" -> sample("ab","a1b",(Function<Character,Boolean>)Character::isLetter);
            case "firstCharToLowerCase" -> sample("red","Red");
            case "firstCharToUpperCase" -> sample("Red","red");
            case "hide" -> sample("a**d","abcd",1,3);
            case "indexOf" -> m.getParameterCount()==2?sample(1,"abcba","b"):sample(3,"abcba","b",2);
            case "isNotBlankAndConvert" -> sample("123",123);
            case "matches" -> sample(true,"a.*","abc");
            case "prefixToLower" -> sample("abCd","ABCd",2);
            case "quotaMark","sqlParam","escapeString" -> sample("'red'","red");
            case "escapeRawString" -> sample("a\\nb","a\nb");
            case "quotaMarkList" -> sample("('red','blue')",List.of("red","blue"));
            case "removePrefixAfterPrefixToLower" -> sample("score","getScore",3);
            case "repeat" -> sample("xxx",'x',3);
            case "replace" -> sample("aXXd","abcd",1,3,'X');
            case "sqlContains" -> sample(true,"select score from test","score");
            case "subBefore" -> sample("a","a.b.c",'.',false);
            case "toStringTrim" -> sample("red"," red ");
            case "firstMask","chineseName" -> sample("张**","张小三");
            case "mobilePhone" -> sample("139****0123","13900000123");
            case "fixedPhone" -> sample("1234****90","1234567890");
            case "carLicense" -> sample("京AB***4","京AB1234");
            case "address" -> sample("北区**","北区西楼",2);
            case "bankCard" -> sample("1234 **** 9012","123456789012");
            case "email" -> sample("a**@example.org","abc@example.org");
            case "idCardNum" -> sample("12****78","12345678",2,2);
            case "ipv4" -> sample("192.*.*.*","192.0.2.9");
            case "ipv6" -> sample("2001:*:*:*:*:*:*:*","2001:db8::1");
            case "clear" -> sample("");
            case "clearToNull" -> sample(null);
            case "desensitized" -> sample("a**d","abcd",1,3,DesensitizationTypeEnum.CUSTOM);
            case "userId" -> sample(0L);
            case "password" -> sample("*****","token");
            default -> throw new AssertionError(op);
        };
        var result=invoke(m,null,Arrays.asList(s.args()));
        if(result instanceof byte[] bytes){
            assertArrayEquals((byte[])s.expected(),bytes);
            persist(HexFormat.of().formatHex(bytes),"0aff");
        }else if(result==null){
            assertNull(s.expected());
            persist(result,null);
        }else if(result instanceof Long n)persist(n.toString(),s.expected().toString());
        else persist(result,s.expected());
    }
}
