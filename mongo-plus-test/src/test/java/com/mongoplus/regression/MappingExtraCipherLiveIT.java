package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.comm.FieldEncrypt;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.config.Configuration;
import com.mongoplus.encryptor.*;
import com.mongoplus.enums.AlgorithmEnum;
import com.mongoplus.handlers.condition.EncryptorConditionHandler;
import com.mongoplus.handlers.field.EncryptFieldHandler;
import com.mongoplus.handlers.read.FieldEncryptApply;
import com.mongoplus.mapping.*;
import com.mongoplus.property.MongoEncryptorProperty;
import com.mongoplus.toolkit.EncryptorUtil;
import com.mongoplus.toolkit.GenerateKeyUtil;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.security.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Functional interoperation only, using ephemeral fixtures and keys that never enter command logs. */
class MappingExtraCipherLiveIT extends MappingExtraBase {
    @CollectionName("mp_it_placeholder")
    public static class Entry {
        @ID public String id;
        @FieldEncrypt(algorithm=AlgorithmEnum.AES) public String value;
        public String getValue(){ return value; }
    }

    final String plain="fixture-value";
    @TestFactory List<DynamicTest> operations() {
        var cases=new ArrayList<DynamicTest>();
        for (var algorithm:List.of(AlgorithmEnum.AES,AlgorithmEnum.MD5_16,AlgorithmEnum.MD5_32,AlgorithmEnum.BASE64,
                AlgorithmEnum.RSA,AlgorithmEnum.PBEWithMD5AndDES,AlgorithmEnum.SM2,AlgorithmEnum.SM3,AlgorithmEnum.SM4)) {
            cases.add(test(algorithm.name(),api(Encryptor.class,"encrypt",String.class,String.class,String.class),()->{
                var crypto=switch (algorithm) {
                    case SM2 -> new SM2Example();
                    case SM3 -> new SM3Example();
                    case SM4 -> new SM4Example();
                    default -> EncryptorUtil.algorithmEnumEncryptorMap.get(algorithm);
                };
                String password=AESExample.generateRandom(20);
                String pub=null,priv=null;
                if (algorithm==AlgorithmEnum.SM4) {
                    password=GenerateKeyUtil.generateSM4Key();
                    called(GenerateKeyUtil.class,"generateSM4Key");
                } else if (algorithm==AlgorithmEnum.SM2||algorithm==AlgorithmEnum.RSA) {
                    boolean rsa=algorithm==AlgorithmEnum.RSA;
                    var keys=rsa?GenerateKeyUtil.generateRSAKey():GenerateKeyUtil.generateSM2Key();
                    pub=keys.getLeft();
                    priv=keys.getRight();
                    called(GenerateKeyUtil.class,rsa?"generateRSAKey":"generateSM2Key");
                    PublicKey publicKey=rsa?EncryptorUtil.getPublicKeyFromString(pub,"RSA"):EncryptorUtil.getPublicKeyFromString(pub,"EC","BC");
                    PrivateKey privateKey=rsa?EncryptorUtil.getPrivateKeyFromString(priv,"RSA"):EncryptorUtil.getPrivateKeyFromString(priv,"EC","BC");
                    var signature=rsa?new Class<?>[]{String.class,String.class}:new Class<?>[]{String.class,String.class,String.class};
                    called(EncryptorUtil.class,"getPublicKeyFromString",signature);
                    called(EncryptorUtil.class,"getPrivateKeyFromString",signature);
                    keyed(crypto,new KeyPair(publicKey,privateKey),algorithm.name()+"-parsed");
                    var pair=rsa?((RSAExample)crypto).generateKeyPair():((SM2Example)crypto).generateKeyPair();
                    keyed(crypto,pair,algorithm.name()+"-generated");
                    called(crypto.getClass(),"generateKeyPair");
                }
                String ciphertext=crypto.encrypt(plain,password,pub);
                assertNotEquals(plain,ciphertext);
                String dbText=stored("encoded-"+algorithm.name(),ciphertext).getString("value");
                assertEquals(ciphertext,dbText);
                String result=crypto.decrypt(dbText,password,priv);
                if (algorithm==AlgorithmEnum.SM3||algorithm==AlgorithmEnum.MD5_16||algorithm==AlgorithmEnum.MD5_32) {
                    String hash=HexFormat.of().formatHex(MessageDigest.getInstance(algorithm==AlgorithmEnum.SM3?"SM3":"MD5").digest(plain.getBytes()));
                    assertTrue((algorithm==AlgorithmEnum.MD5_16?hash.substring(8,24):hash).equalsIgnoreCase(dbText));
                    assertEquals(ciphertext,result);
                } else assertEquals(plain,result);
                called(Encryptor.class,"decrypt",String.class,String.class,String.class);
                called(crypto.getClass(),"encrypt",String.class,String.class,String.class);
                called(crypto.getClass(),"decrypt",String.class,String.class,String.class);
                called(AESExample.class,"generateRandom",int.class);
            }));
        }
        cases.add(test("aes",api(AESExample.class,"encrypt",String.class,String.class),()->{
            String password=AESExample.generateRandom();
            assertEquals(16,password.length());
            String key=GenerateKeyUtil.generateAESKey(password);
            assertTrue(Arrays.equals(HexFormat.of().parseHex(key),new AESExample().getKeyFromPassword(password).getEncoded()));
            String fromDb=stored("aes-static",AESExample.encrypt(plain,password)).getString("value");
            assertNotEquals(plain,fromDb);
            assertEquals(plain,AESExample.decrypt(fromDb,password));
            called(AESExample.class,"decrypt",String.class,String.class);
            called(AESExample.class,"generateRandom");
            called(AESExample.class,"getKeyFromPassword",String.class);
            called(GenerateKeyUtil.class,"generateAESKey",String.class);
        }));
        for (boolean bean:List.of(false,true))
            cases.add(test("field-"+bean,api(EncryptorUtil.class,"encrypt",FieldEncrypt.class,Object.class),()->field(bean)));
        return cases;
    }

    void keyed(Encryptor crypto,KeyPair pair,String id) throws Throwable {
        String value=(String)invoke(api(crypto.getClass(),"encrypt",String.class,PublicKey.class),crypto,List.of(plain,pair.getPublic()));
        String observed=stored(id,value).getString("value");
        assertEquals(value,observed);
        assertNotEquals(plain,observed);
        assertEquals(plain,invoke(api(crypto.getClass(),"decrypt",String.class,PrivateKey.class),crypto,List.of(observed,pair.getPrivate())));
    }

    void field(boolean bean) throws Exception {
        String previousKey=PropertyCache.key,previousPublic=PropertyCache.publicKey,previousPrivate=PropertyCache.privateKey;
        var pair=GenerateKeyUtil.generateRSAKey();
        String password=AESExample.generateRandom();
        try {
            if (bean) {
                var options=new MongoEncryptorProperty();
                options.setKey(password);
                options.setPublicKey(pair.getLeft());
                options.setPrivateKey(pair.getRight());
                assertTrue(options.getKey().equals(password)&&options.getPublicKey().equals(pair.getLeft())&&options.getPrivateKey().equals(pair.getRight()));
                for (String op:List.of("setKey","setPublicKey","setPrivateKey")) called(MongoEncryptorProperty.class,op,String.class);
            } else {
                Configuration.builder().key(password).publicKey(pair.getLeft()).privateKey(pair.getRight());
                for (String op:List.of("key","publicKey","privateKey")) called(Configuration.class,op,String.class);
            }
            var rsa=new RSAExample();
            String text=stored("pair-"+bean,rsa.encrypt(plain,"","")).getString("value");
            assertNotEquals(plain,text);
            assertEquals(plain,rsa.decrypt(text,"",""));
            int firstAes=commands.size();
            var sample=new Entry();
            sample.id="secret-"+bean;
            sample.value=plain+bean;
            var fi=new SimpleFieldInformation<>(sample,Entry.class.getField("value"));
            var field=fi.getAnnotation(FieldEncrypt.class);
            var entries=bind(Entry.class);
            assertTrue(entries.save(sample));
            var saved=raw.find(new Document("_id",sample.id)).first().getString("value");
            assertNotEquals(sample.value,saved);
            var insert=commands.stream().skip(firstAes).filter(d->name.equals(d.get("insert"))).findFirst().orElseThrow();
            assertEquals(saved,insert.getList("documents",Document.class).get(0).get("value"));
            assertEquals(AESExample.encrypt(sample.value,password),saved);
            assertInstanceOf(AESExample.class,EncryptorUtil.getEncryptor(field));
            assertEquals(saved,EncryptorUtil.encrypt(field,sample.value));
            assertEquals(sample.value,EncryptorUtil.decrypt(field,saved));
            called(EncryptorUtil.class,"getEncryptor",FieldEncrypt.class);
            called(EncryptorUtil.class,"decrypt",FieldEncrypt.class,Object.class);
            var writer=new EncryptFieldHandler();
            var reader=new FieldEncryptApply();
            assertTrue(writer.activate().apply(fi));
            assertEquals(saved,writer.handler(fi));
            assertEquals(saved,writer.handler(fi,sample.value));
            assertEquals(sample.value,reader.read(fi,saved));
            assertEquals(Integer.MAX_VALUE-1,writer.order());
            assertEquals(0,reader.order());
            called(EncryptFieldHandler.class,"handler",FieldInformation.class);
            called(EncryptFieldHandler.class,"handler",FieldInformation.class,Object.class);
            called(EncryptFieldHandler.class,"activate");
            called(EncryptFieldHandler.class,"order");
            called(FieldEncryptApply.class,"order");
            called(FieldEncryptApply.class,"read",FieldInformation.class,Object.class);
            var query=new QueryWrapper<Entry>().eq(Entry::getValue,sample.value);
            var condition=new QueryWrapper<Entry>().eq(Entry::getValue,sample.value).getConditionMetaObjects().get(0);
            new EncryptorConditionHandler().beforeQueryCondition(condition,new BasicDBObject());
            assertEquals(saved,condition.getValue());
            var result=entries.list(query);
            assertEquals(1,result.size());
            assertEquals(sample.value,result.get(0).value);
            assertEquals(sample.id,result.get(0).id);
            called(EncryptorConditionHandler.class,"beforeQueryCondition",ConditionMetaObject.class,BasicDBObject.class);
        } finally {
            PropertyCache.key=previousKey;
            PropertyCache.publicKey=previousPublic;
            PropertyCache.privateKey=previousPrivate;
        }
    }
}
