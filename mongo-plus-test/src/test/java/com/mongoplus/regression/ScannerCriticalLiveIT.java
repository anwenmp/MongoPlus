package com.mongoplus.regression;

import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.scanner.PackageScanner;
import com.mongoplus.scanner.ScannerFilter;
import org.bson.Document;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import javax.tools.ToolProvider;
import java.io.Serializable;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ScannerCriticalLiveIT extends Live {
    enum Location { CLASSES, ENCODED_CLASSES, JAR }

    @TestFactory List<DynamicTest> packages() {
        var scan=api(PackageScanner.class,"scanPackage",String.class);
        return List.of(
                test("classes",scan,()->check("classes",Location.CLASSES)),
                test("encodedClasses",scan,()->check("encoded",Location.ENCODED_CLASSES)),
                test("encodedJar",scan,()->check("archive",Location.JAR)),
                test("twoJars",scan,()->check("two",Location.JAR,Location.JAR)),
                test("mixed",scan,()->check("mixed",Location.ENCODED_CLASSES,Location.JAR)));
    }

    void check(String label,Location... locations) throws Exception {
        String pkg="isolated.scanner."+label;
        Path temp=Files.createTempDirectory(dir,"scan-");
        var thread=Thread.currentThread();
        var previous=thread.getContextClassLoader();
        try {
            var expected=new TreeSet<String>();
            URL[] roots=new URL[locations.length];
            for (int i=0;i<locations.length;i++) {
                String entity="Entity"+i;
                expected.add(pkg+"."+entity);
                expected.add(pkg+".child."+entity);
                roots[i]=fixture(temp,locations[i],pkg,entity);
            }
            try (var loader=new URLClassLoader(roots,previous)) {
                thread.setContextClassLoader(loader);
                String resource=pkg.replace('.','/');
                assertEquals(roots.length,Collections.list(loader.getResources(resource)).size());
                var scanner=new PackageScanner();
                scanner.addScannerFilter(r->r.getAnnotationMetadata().getAnnotation(CollectionName.class)!=null);
                scanner.addScannerFilter(r->r.getClassMetadata().getInterface(Serializable.class)!=null);
                List<Class<?>> found=scanner.scanPackage(pkg);
                assertEquals(expected.stream().toList(),found.stream().map(Class::getName).sorted().toList());
                assertEquals(expected.stream().filter(n->n.startsWith(pkg+".child.")).toList(),
                        scanner.scanPackage(pkg+".child").stream().map(Class::getName).sorted().toList());
                assertTrue(scanner.scanPackage(pkg+".missing").isEmpty());
                cover(api(PackageScanner.class,"addScannerFilter",ScannerFilter.class));
                for (Class<?> type:found) {
                    assertSame(loader,type.getClassLoader());
                    persist(type);
                }
            } finally {
                thread.setContextClassLoader(previous);
            }
        } finally {
            List<Path> paths;
            try (var walk=Files.walk(temp)) { paths=walk.sorted(Comparator.reverseOrder()).toList(); }
            for (var path:paths) Files.delete(path);
        }
    }

    <T> void persist(Class<T> entity) throws Exception {
        var items=bind(entity);
        T item=entity.getConstructor().newInstance();
        String id=entity.getName();
        entity.getField("id").set(item,id);
        entity.getField("tag").set(item,entity.getSimpleName());
        var expected=new Document("_id",id).append("tag",entity.getSimpleName());
        assertTrue(items.save(item));
        var insert=commands.get(commands.size()-1);
        assertEquals(name,insert.get("insert"));
        assertEquals(List.of(expected),insert.get("documents"));
        var actual=items.list(new QueryWrapper<T>().eq("_id",id),Document.class);
        var find=commands.get(commands.size()-1);
        assertEquals(name,find.get("find"));
        assertEquals(new Document("_id",new Document("$eq",id)),find.get("filter"));
        var nativeRows=raw.find(new Document("_id",id)).into(new ArrayList<>());
        assertEquals(List.of(expected),nativeRows);
        assertEquals(nativeRows,actual);
    }

    // Generate classes absent from the parent class path. Both resource enumeration and class
    // resolution must use the context loader, even when the same package spans multiple roots.
    URL fixture(Path temp,Location location,String pkg,String entity) throws Exception {
        Path classes=Files.createDirectory(temp.resolve(location==Location.CLASSES?entity:"目录 + "+entity));
        var annotations=Path.of(CollectionName.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var args=new ArrayList<>(List.of("-proc:none","-encoding","UTF-8","-cp",annotations.toString(),"-d",classes.toString()));
        for (var suffix:List.of("",".child","sibling",".ignored",".unmarked")) {
            Path source=Files.createDirectories(temp.resolve("src/"+(pkg+suffix).replace('.','/'))).resolve(entity+".java");
            Files.writeString(source,"""
                    package %s;
                    %s
                    public final class %s %s {
                        @com.mongoplus.annotation.ID public String id;
                        public String tag;
                    }
                    """.formatted(pkg+suffix,suffix.equals(".unmarked")?"":"@com.mongoplus.annotation.collection.CollectionName(\"mp_it_placeholder\")",
                    entity,suffix.equals(".ignored")?"":"implements java.io.Serializable"));
            args.add(source.toString());
        }
        var compiler=ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        assertEquals(0,compiler.run(null,null,null,args.toArray(String[]::new)));
        if (location!=Location.JAR) return classes.toUri().toURL();
        Path archive=temp.resolve("归档 + "+entity+".jar");
        try (var jar=new JarOutputStream(Files.newOutputStream(archive)); var walk=Files.walk(classes)) {
            for (Path entry:walk.skip(1).toList()) {
                String path=classes.relativize(entry).toString().replace('\\','/');
                jar.putNextEntry(new JarEntry(Files.isDirectory(entry)?path+"/":path));
                if (Files.isRegularFile(entry)) Files.copy(entry,jar);
                jar.closeEntry();
            }
        }
        return archive.toUri().toURL();
    }
}
