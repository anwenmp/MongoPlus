import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.*;
import com.mongodb.client.model.FindOneAndReplaceOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.config.Configuration;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.repository.impl.RepositoryImpl;
import org.bson.*;

import java.io.PrintWriter;
import java.util.*;
import java.util.function.Supplier;

/** Exercises the Markdown snippets against a new database in the temporary local process. */
public final class LiveValidation implements CommandListener {
    private final String name = "skill_" + UUID.randomUUID().toString().replace("-", "");
    private final List<BsonDocument> captured = new ArrayList<>();
    private MongoDatabase db;
    private BaseMapper base;
    private PrintWriter log;

    @Override public void commandStarted(CommandStartedEvent event) {
        if (event.getDatabaseName().equals(name)) captured.add(event.getCommand().clone());
    }

    private <T> RepositoryImpl<T> repo(Class<T> type) {
        RepositoryImpl<T> mapper = new RepositoryImpl<>();
        mapper.setBaseMapper(base);
        mapper.setClazz(type);
        return mapper;
    }

    private static Document doc(String json) { return Document.parse(json); }
    private static void same(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError("actual " + actual + " expected " + expected);
        }
    }

    private List<Document> rows(String collection) {
        return db.getCollection(collection).find().sort(doc("{_id:1}")).into(new ArrayList<>());
    }

    private void seed(String collection, String... values) {
        List<Document> docs = new ArrayList<>();
        for (String json : values) docs.add(doc(json));
        db.getCollection(collection).insertMany(docs);
    }

    private BsonDocument command(String operation) {
        if (captured.size() != 1 || !captured.get(0).containsKey(operation)) {
            throw new AssertionError(operation + " expected, received " + captured);
        }
        BsonDocument command = captured.get(0);
        captured.clear();
        return command;
    }

    // Replay each write against an independent copy of the initial collection.
    private void compare(String label, String target, String op, Supplier<?> example, Supplier<?> nativeCall,
                         String... fields) {
        boolean write = Arrays.asList("insert", "update", "delete", "findAndModify").contains(op);
        if (write) {
            MongoCollection<Document> control = db.getCollection("control");
            control.deleteMany(new Document());
            List<Document> initial = rows(target);
            if (!initial.isEmpty()) control.insertMany(initial);
        }
        captured.clear();
        Object result = example.get();
        BsonDocument actual = command(op);
        Object expected = nativeCall.get();
        BsonDocument control = command(op);
        same(actual.getString(op).getValue(), target);
        same(control.getString(op).getValue(), write ? "control" : target);
        for (String key : fields) {
            if (!control.containsKey(key)) throw new AssertionError("missing control key " + key);
            if (!Objects.equals(actual.get(key), control.get(key))) {
                throw new AssertionError(label + ": " + actual + " vs " + control);
            }
        }
        same(result, expected);
        if (actual.containsKey("sort")) same(actual.getDocument("sort").toJson(), control.getDocument("sort").toJson());
        if (actual.containsKey("pipeline")) {
            same(actual.getArray("pipeline").toString(), control.getArray("pipeline").toString());
        }
        List<Document> after = write ? rows(target) : null;
        if (write) same(after, rows("control"));
        log.println(new Document("case", label).append("command", actual).append("native", control)
                .append("result", result).append("state", after).toJson());
        log.flush();
        System.out.println("PASS " + label);
    }

    private void queries() {
        RepositoryImpl<OrderFilters.Order> orders = repo(OrderFilters.Order.class);
        seed("orders",
            "{_id:1,customer_id:'A',amount:15,title:'A.1',urgent:false,shipments:[{site:'A',lots:[{sku:'X',qty:2}]}]}",
            "{_id:2,customer_id:'B',amount:19,title:'none',urgent:true,shipments:[{site:'A',lots:[{sku:'Y',qty:3},{sku:'X',qty:1}]}]}",
            "{_id:3,customer_id:'A',amount:12,title:'a.1',urgent:false,shipments:[{site:'B',lots:[{sku:'X',qty:3}]}]}",
            "{_id:4,amount:20,title:'A.2',urgent:true}", "{_id:5,amount:15,title:'Ab',urgent:false}");
        MongoCollection<Document> table = db.getCollection("orders");
        for (String customer : new String[]{"A", null, "B"}) {
            Document filter = doc("{_id:{$eq:1}}");
            if (customer != null) filter.put("customer_id", new Document("$eq",customer));
            compare("eq / optional " + customer, "orders", "find",
                () -> orders.list(OrderFilters.byId(1, customer), Document.class),
                () -> table.find(filter).into(new ArrayList<>()), "filter");
        }
        Document title = new Document("$regex","^\\QA.\\E").append("$options","u");
        Document range = doc("{amount:{$gte:10,$lt:20}}").append("$or", Arrays.asList(
            new Document("title",title), doc("{urgent:{$eq:true}}")));
        compare("range / or / sort / projection", "orders", "find",
            () -> OrderFilters.rows(orders,10,20,"A."),
            () -> table.find(range).sort(doc("{amount:-1,_id:1}")).projection(doc("{_id:1,amount:1}")).into(new ArrayList<>()),
            "filter", "sort", "projection");
        Document lots = doc("{shipments:{$elemMatch:{site:{$eq:'A'},lots:{$elemMatch:{sku:{$eq:'X'},qty:{$gte:2}}}}}}");
        compare("nested elemMatch", "orders", "find",
            () -> orders.list(OrderFilters.byLot("A","X",2), Document.class),
            () -> table.find(lots).into(new ArrayList<>()), "filter");
    }

    private void writes() {
        RepositoryImpl<OrderWrites.Order> orders = repo(OrderWrites.Order.class);
        seed("jobs","{_id:1,state:'OPEN',revision:3}","{_id:2,state:'DRAFT'}");
        MongoCollection<Document> ctl = db.getCollection("control");
        for (int i=0; i<2; i++) {
            compare("claim " + i, "jobs", "update", () -> OrderWrites.claim(orders,1,"Bob"),
                () -> ctl.updateOne(doc("{_id:{$eq:1},state:{$eq:'OPEN'}}"),
                    doc("{$set:{state:'CLAIMED',worker:'Bob'}}")).getModifiedCount()>0, "updates");
            compare("revision " + i,"jobs","update", () -> OrderWrites.edit(orders,1,3,"v4"),
                () -> ctl.updateOne(doc("{_id:{$eq:1},revision:{$eq:3}}"),
                    doc("{$set:{title:'v4'},$inc:{revision:1}}")).getModifiedCount()>0, "updates");
        }
        compare("removeOne","jobs","delete", () -> OrderWrites.discardDraft(orders,2),
            () -> ctl.deleteOne(doc("{_id:{$eq:2},state:{$eq:'DRAFT'}}")).getDeletedCount()>0, "deletes");
        seed("carts","{_id:1,items:[{sku:'X',qty:3},{sku:'X',qty:1},{sku:'Y',qty:5}]}");
        compare("pull by element","carts","update",
            () -> base.updateOne(RemoveQualifiedItems.remove(1), RemoveQualifiedItems.Cart.class, null),
            () -> ctl.updateOne(doc("{_id:{$eq:1}}"),
               doc("{$pull:{items:{sku:{$eq:'X'},qty:{$gte:2}}}}")).getModifiedCount()>0, "updates");
    }

    private static Document product(Product item) {
        return item == null ? null : new Document("_id",item.id).append("category_name",item.category).append("active",item.active);
    }

    private void products() {
        RepositoryImpl<Product> products = repo(Product.class);
        seed("products","{_id:1,category_name:'A',active:true,obsolete:1}","{_id:2,category_name:'A',active:true}",
                "{_id:3,category_name:'C',active:false}","{_id:4,category_name:'B',active:true}");
        MongoCollection<Document> table = db.getCollection("products");
        MongoCollection<Document> ctl = db.getCollection("control");
        Supplier<List<String>> categories = () -> table.distinct("category_name",
            doc("{active:{$eq:true}}"), String.class).into(new ArrayList<>());
        compare("distinct mapper","products","distinct", () -> Product.categories(products), categories, "key","query");
        compare("distinct chain","products","distinct", () -> Product.categoriesOnChain(products), categories, "key","query");
        Product next = new Product();
        next.id=99;
        next.category="D";
        next.active=true;
        Document replacement = doc("{category_name:'D',active:true}");
        for (int id : new int[]{1,10}) {
            compare("replace " + id, "products", "update", () -> Product.replace(products,id,next),
                () -> ctl.replaceOne(new Document("_id",new Document("$eq", id)),replacement).getModifiedCount(), "updates");
        }
        // Replacing a visually identical document can still count as a modification.
        // Compare against the Driver on the same server rather than assuming a fixed count.
        compare("repeat replacement", "products", "update", () -> Product.replace(products,1,next),
            () -> ctl.replaceOne(doc("{_id:{$eq:1}}"),replacement).getModifiedCount(), "updates");
        for (int id : new int[]{2, 10}) {
            compare("replace AFTER " + id,"products","findAndModify", () -> product(Product.replaceAndRead(products,id,next)),
                () -> ctl.findOneAndReplace(new Document("_id",new Document("$eq",id)),replacement,
                    new FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER)), "query","update","new");
        }
        compare("replace BEFORE","products","findAndModify",
            () -> product(products.findOneAndReplace(new QueryWrapper<Product>().eq(Product::getId,3),next)),
            () -> ctl.findOneAndReplace(doc("{_id:{$eq:3}}"),replacement), "query","update");
        next.active=false;
        compare("replace chain","products","findAndModify",
            () -> product(products.lambdaQuery().eq(Product::getId,3).findOneAndReplace(next)),
            () -> ctl.findOneAndReplace(doc("{_id:{$eq:3}}"),doc("{category_name:'D',active:false}")), "query","update");
    }

    private void fill() {
        RepositoryImpl<Invoice> invoices = repo(Invoice.class);
        MongoCollection<Document> ctl = db.getCollection("control");
        Invoice invoice = new Invoice();
        invoice.id = "inv-01";
        invoice.state = InvoiceState.OPEN;
        long start = System.currentTimeMillis();
        compare("mapped insert fill", "invoices", "insert", () -> invoices.save(invoice), () -> {
            if (invoice.createdAt == null || invoice.createdAt < start || invoice.createdAt > System.currentTimeMillis())
                throw new AssertionError("missing creation time");
            same(invoice.updatedAt,invoice.createdAt);
            Document original = doc("{_id:'inv-01',state:1}").append("created_at",invoice.createdAt)
                    .append("updated_at",invoice.createdAt);
            return ctl.insertOne(original).wasAcknowledged();
        }, "documents");
        Invoice patch = new Invoice();
        patch.id = invoice.id;
        patch.state = InvoiceState.CLOSED;
        compare("mapped update fill", "invoices", "update", () -> invoices.updateById(patch), () -> {
            if (patch.updatedAt == null || patch.updatedAt < start || patch.updatedAt > System.currentTimeMillis())
                throw new AssertionError("missing update time");
            same(patch.createdAt,null);
            return ctl.updateOne(doc("{_id:{$eq:'inv-01'}}"), new Document("$set",
                    doc("{state:2}").append("updated_at",patch.updatedAt))).getModifiedCount()>0;
        }, "updates");
    }

    private void pipelines() {
        seed("sales","{_id:1,state:'OPEN',customer_id:'A',amount:5}","{_id:2,state:'OPEN',customer_id:'A',amount:10}",
                "{_id:3,state:'CLOSED',customer_id:'B',amount:15}","{_id:4,state:'OPEN',customer_id:'B',amount:7}");
        List<Document> group = Arrays.asList(doc("{$match:{state:{$eq:'OPEN'}}}"),
                doc("{$group:{_id:'$customer_id',total:{$sum:'$amount'}}}"));
        compare("group totals","sales","aggregate",
            () -> ordered(OrderTotals.totals(repo(OrderTotals.Order.class))),
            () -> ordered(db.getCollection("sales").aggregate(group).into(new ArrayList<>())), "pipeline");
        seed("requests","{_id:1,state:'OPEN',customer:'A'}","{_id:2,state:'OPEN',customer:'B'}","{_id:3,state:'CLOSED',customer:'A'}");
        seed("offers","{_id:1,customer:'A',fee:5,active:true}","{_id:2,customer:'A',fee:9,active:false}",
                "{_id:3,customer:'A',fee:5,active:true}","{_id:4,customer:'C',fee:8,active:true}");
        List<Document> lookup = Arrays.asList(doc("{$match:{state:{$eq:'OPEN'}}}"),
            doc("{$lookup:{from:'offers',let:{buyer:'$customer'},pipeline:[{$match:{active:{$eq:true}}},"
                + "{$match:{$expr:{$eq:['$customer','$$buyer']}}},{$sort:{fee:-1,_id:1}},{$limit:1}],as:'quotes'}}"),
            doc("{$sort:{_id:1}}"));
        compare("lookup / let / sort","requests","aggregate",
            () -> QuoteJoin.list(repo(QuoteJoin.Order.class),"offers"),
            () -> db.getCollection("requests").aggregate(lookup).into(new ArrayList<>()), "pipeline");
    }

    private static List<Document> ordered(List<Document> result) {
        result.sort(Comparator.comparing(d -> d.getString("_id")));
        return result;
    }

    public static void main(String[] args) throws Exception {
        LiveValidation run = new LiveValidation();
        MongoClientSettings settings = MongoClientSettings.builder().applyConnectionString(
            new ConnectionString("mongodb://127.0.0.1:"+Integer.parseInt(args[0])+"/?directConnection=true&serverSelectionTimeoutMS=5000"))
            .addCommandListener(run).build();
        try (MongoClient client=MongoClients.create(settings); PrintWriter writer=new PrintWriter(args[1],"UTF-8")) {
            run.db = client.getDatabase(run.name);
            System.out.println("MongoDB " + run.db.runCommand(doc("{buildInfo:1}")).getString("version"));
            run.base = Configuration.builder().mongoClient(client).database(run.name).metaObjectHandler(new AuditTimes()).banner(false).getBaseMapper();
            run.log = writer;
            run.queries();
            run.writes();
            run.products();
            run.pipelines();
            run.fill();
        }
    }
}
