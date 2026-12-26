package com.mongoplus.reactive.mapping;

import com.mongodb.MongoClientSettings;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.collection.DBRef;
import com.mongoplus.annotation.comm.Desensitization;
import com.mongoplus.annotation.comm.EnumValue;
import com.mongoplus.annotation.comm.FieldEncrypt;
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.enums.FieldFill;
import com.mongoplus.enums.IdTypeEnum;
import com.mongoplus.handlers.TypeHandler;
import org.bson.BsonDocument;
import org.bson.BsonDocumentReader;
import org.bson.Document;
import org.bson.codecs.Codec;
import org.bson.codecs.DecoderContext;
import org.bson.types.ObjectId;
import org.junit.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.Assert.*;

public class ReactiveEntityMapperTest {

    private final ReactiveEntityMapper mapper = new ReactiveEntityMapper();

    @Test
    public void mapsNamespacesAndInheritedFieldsWithoutConstructingAnEntity() {
        assertEquals("orders", mapper.collectionName(Order.class));
        assertEquals("warehouse", mapper.databaseName(Order.class));
        assertEquals("west", mapper.dataSourceName(Order.class));
        assertEquals("_id", mapper.fieldName(Order.class, "key"));
        assertEquals("display_name", mapper.fieldName(Order.class, "name"));
        assertEquals("external", mapper.fieldName(Order.class, "external"));
        assertNull(mapper.databaseName(Projection.class));
        assertNull(mapper.dataSourceName(Projection.class));
        assertEquals("projection", mapper.collectionName(Projection.class));
        assertEquals("fixed", mapper.collectionName(WriteOnly.class));
        assertThrows(UnsupportedOperationException.class, () -> mapper.dataSourceName(Dynamic.class));
    }

    @Test
    public void preservesIdTypesAndBackfillsOnce() {
        Order order = new Order();
        assertFalse(mapper.write(order).containsKey("_id"));
        assertNull(mapper.getId(order));
        Document document = mapper.writeForInsert(order);
        ObjectId id = document.getObjectId("_id");
        assertEquals(id.toHexString(), mapper.getId(order));
        assertEquals(id, mapper.idValue(Order.class, order.key));
        assertEquals(id, document.get("order_key"));
        assertEquals(document, mapper.writeForInsert(order));
        assertEquals(order.key, mapper.read(document, Order.class).key);
        order.key = "manual";
        assertEquals("manual", mapper.writeForInsert(order).get("_id"));
        NativeId nativeId = new NativeId();
        assertEquals(mapper.writeForInsert(nativeId).getObjectId("_id"), nativeId.id);
        assertEquals(nativeId.id, mapper.read(new Document("_id", nativeId.id.toHexString()), NativeId.class).id);
    }

    @Test
    public void preservesRawBsonIdsAndGeneratesForDocuments() {
        String hex = new ObjectId().toHexString();
        Document input = new Document("_id", hex);
        assertEquals(hex, mapper.idValue(Document.class, hex));
        assertEquals(hex, mapper.writeForInsert(input).get("_id"));
        assertSame(input, mapper.read(input, Document.class));
        assertSame(input, mapper.read(input, Map.class));
        Document empty = new Document();
        assertEquals(mapper.writeForInsert(empty).getObjectId("_id"), mapper.getId(empty));
    }

    @Test
    public void keepsIdGenerationLocal() {
        assertEquals(32, mapper.writeForInsert(new UuidId()).getString("_id").length());
        assertEquals(26, mapper.writeForInsert(new UlidId()).getString("_id").length());
        AutoId auto = new AutoId();
        assertThrows(UnsupportedOperationException.class, () -> mapper.writeForInsert(auto));
        assertNull(auto.id);
        auto.id = 37;
        assertEquals(37, mapper.writeForInsert(auto).get("_id"));
        Assigned assigned = new Assigned();
        assertThrows(UnsupportedOperationException.class, () -> mapper.writeForInsert(assigned));
        ReactiveEntityMapper configured = new ReactiveEntityMapper(entity -> 42L);
        assertEquals(42L, configured.writeForInsert(assigned).get("_id"));
        assertEquals(Long.valueOf(42), assigned.id);
    }

    @Test
    public void rejectsDuplicateIdsAndAmbiguousAliasesBeforeBackfill() {
        IdConflict collision = new IdConflict();
        assertThrows(IllegalArgumentException.class, () -> mapper.writeForInsert(collision));
        assertNull(collision.key);
        assertThrows(IllegalArgumentException.class, () -> mapper.writeForInsert(new DuplicateId()));
        assertThrows(IllegalArgumentException.class, () -> mapper.writeForInsert(new AliasConflict()));
        assertThrows(IllegalArgumentException.class, () -> mapper.writeForInsert(new UnstoredIdAlias()));
        assertThrows(IllegalArgumentException.class, () -> mapper.write(42));
    }

    @Test
    public void distinguishesNullFromMissingProjection() {
        DefaultFields projection = mapper.read(new Document(), DefaultFields.class);
        assertEquals("initial", projection.name);
        DefaultFields actual = mapper.read(new Document("label", null).append("number", null), DefaultFields.class);
        assertNull(actual.name);
        assertEquals(9, actual.number);
    }

    static class DefaultFields {
        @CollectionField("label")
        String name = "initial";
        int number = 9;
    }

    static class UnstoredIdAlias {
        @ID
        @CollectionField("legacy")
        String id;
    }

    @Test
    public void roundTripsNestedGenericValuesThroughDriverCodecs() {
        Order order = new Order();
        order.name = "apple";
        order.owner = new ObjectId().toHexString();
        order.subtotal = new BigDecimal("43.26");
        order.timestamp = LocalDateTime.of(2025, 5, 24, 11, 12, 13);
        order.payload = new byte[]{1, 2};
        order.children = Collections.singletonMap("items", Arrays.asList(new Child("abc"), null));
        order.states = new Status[]{Status.CLOSED, Status.OPEN};
        order.reference = "ABC";
        Document doc = mapper.writeForInsert(order);
        assertEquals("apple", doc.get("display_name"));
        assertEquals(new ObjectId(order.owner), doc.get("owner"));
        assertEquals(Arrays.asList(2, 1), doc.get("states"));
        assertEquals("ref-ABC", doc.get("reference"));
        assertFalse(doc.containsKey("temporary"));
        assertTrue(doc.containsKey("nullable"));
        assertFalse(doc.containsKey("ignoredNull"));
        // 4.4.2 的 Document.getList 对 null 元素执行 getClass，直接核对完整列表。
        assertEquals(Arrays.asList(new Document("code", "abc"), null), doc.get("children", Document.class).get("items"));
        Codec<Document> codec = MongoClientSettings.getDefaultCodecRegistry().get(Document.class);
        BsonDocument bson = doc.toBsonDocument(Document.class, MongoClientSettings.getDefaultCodecRegistry());
        assertTrue(bson.get("_id").isObjectId());
        Document decoded = codec.decode(new BsonDocumentReader(bson), DecoderContext.builder().build());
        Order restored = mapper.read(decoded, Order.class);
        assertEquals(order.key, restored.key);
        assertEquals(order.name, restored.name);
        assertEquals(order.owner, restored.owner);
        assertEquals(order.subtotal, restored.subtotal);
        assertEquals(order.timestamp, restored.timestamp);
        assertArrayEquals(order.payload, restored.payload);
        assertEquals("abc", restored.children.get("items").get(0).code);
        assertNull(restored.children.get("items").get(1));
        assertArrayEquals(order.states, restored.states);
        assertEquals(order.reference, restored.reference);
    }

    @Test
    public void preservesProjectionDefaultsAndRejectsUnknownEnums() {
        Projection projection = mapper.read(new Document("display_name", "banana").append("extra", 23), Projection.class);
        assertEquals("banana", projection.label);
        assertEquals(9, projection.other);
        assertNull(mapper.read(null, Projection.class));
        assertThrows(IllegalArgumentException.class, () -> mapper.read(
                new Document("states", Collections.singletonList(17)), Order.class));
    }

    @Test
    public void rejectsUnsupportedHandlersBeforeCallingThemIncludingNestedEntities() {
        for (Class<?> type : Arrays.asList(Reference.class, Encrypted.class, Masked.class, Fill.class)) {
            assertThrows(UnsupportedOperationException.class, () -> mapper.collectionName(type));
            assertThrows(UnsupportedOperationException.class, () -> mapper.read(new Document(), type));
        }
        Node root = new Node();
        root.item = new Reference();
        assertThrows(UnsupportedOperationException.class, () -> mapper.write(root));
        assertThrows(UnsupportedOperationException.class, () ->
                mapper.read(new Document("items", Collections.singletonList(new Document())), ReferenceList.class));
    }

    @Test
    public void guardsCyclesWithoutSharingInstanceStateAcrossSubscriptions() {
        Node node = new Node();
        node.item = node;
        assertThrows(IllegalArgumentException.class, () -> mapper.write(node));
        node.item = Collections.singletonList(node);
        assertThrows(IllegalArgumentException.class, () -> mapper.write(node));
        node.item = "resolved";
        assertEquals("resolved", mapper.write(node).get("item"));
        IntStream.range(0, 128).parallel().forEach(index -> {
            Order order = new Order();
            order.name = Integer.toString(index);
            Order restored = mapper.read(mapper.writeForInsert(order), Order.class);
            assertEquals(order.key, restored.key);
            assertEquals(order.name, restored.name);
        });
    }

    static class Base {
        @ID(saveField = true) @CollectionField("order_key") String key;
    }

    @MongoDs("west")
    @CollectionName(value = "orders", database = "warehouse")
    static class Order extends Base {
        @CollectionField("display_name") String name;
        @CollectionField(isObjectId = true) String owner;
        @CollectionField(exist = false) String temporary = "never send";
        @CollectionField(ignoreNull = false) String nullable;
        @CollectionField(typeHandler = ReferenceHandler.class) String reference;
        String ignoredNull;
        BigDecimal subtotal;
        LocalDateTime timestamp;
        byte[] payload;
        Map<String, List<Child>> children;
        Status[] states;
    }

    static class ReferenceHandler implements TypeHandler<String> {
        @Override public Object setParameter(String name, String value) {
            return value == null ? null : "ref-" + value;
        }
        @Override public String getResult(Object value) {
            return value.toString().substring(4);
        }
    }

    static class Child {
        @ID String code;
        Child() {}
        Child(String code) { this.code = code; }
    }

    enum Status {
        OPEN(1), CLOSED(2);
        @EnumValue private final int code;
        Status(int code) { this.code = code; }
    }

    static class Projection {
        @CollectionField("display_name") String label;
        int other = 9;
    }

    @CollectionName("fixed") static class WriteOnly { WriteOnly(String arg) {} }
    @MongoDs(value = "dynamic", dsHandler = Object.class) static class Dynamic {}
    static class NativeId { @ID ObjectId id; }
    static class IdConflict extends Base { @CollectionField("_id") String other; }
    static class AliasConflict extends Base { @CollectionField("order_key") String other; }
    static class DuplicateId extends Base { @ID String other; }
    static class UuidId { @ID(type = IdTypeEnum.ASSIGN_UUID) String id; }
    static class UlidId { @ID(type = IdTypeEnum.ASSIGN_ULID) String id; }
    static class Assigned { @ID(type = IdTypeEnum.ASSIGN_ID) Long id; }
    static class AutoId { @ID(type = IdTypeEnum.AUTO) Integer id; }
    static class Node { Object item; }
    static class Reference { @DBRef Child child; }
    static class ReferenceList { List<Reference> items; }
    static class Encrypted { @FieldEncrypt String secret; }
    static class Masked { @Desensitization String secret; }
    static class Fill { @CollectionField(fill = FieldFill.INSERT) String value; }
}
