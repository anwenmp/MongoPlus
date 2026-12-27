package com.mongoplus.regression;

import com.sun.source.util.JavacTask;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.*;
import javax.tools.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Read compiled public declarations without loading either starter into the other's class loader. */
final class Inventory {
    static final List<String> MODULES = List.of("annotation","core","boot","boot-starter",
            "boot4-starter","sensitive-word","solon-plugin");
    final SortedMap<String,String> entries = new TreeMap<>();
    private Types types;
    private Elements elements;

    void scan(Path root) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        List<Path> dirs = MODULES.stream().map(m->root.resolve("mongo-plus-"+m+"/target/classes")).toList();
        for (int i=0;i<dirs.size();i++) {
            Path dir = dirs.get(i);
            if (!Files.isDirectory(dir)) throw new IllegalStateException("Missing build output "+dir);
            // The same qualified name can have separate Boot 3, Boot 4 and Solon implementations.
            try (var fm = compiler.getStandardFileManager(null,null,null);
                 var files = Files.walk(dir)) {
                var cp = new ArrayList<>(dirs);
                cp.remove(dir);
                cp.add(0,dir);
                fm.setLocationFromPaths(StandardLocation.CLASS_PATH,cp);
                var task = (JavacTask)compiler.getTask(null,fm,null,List.of("-proc:none"),null,List.of());
                elements = task.getElements();
                types = task.getTypes();
                for (var file:files.filter(p->p.toString().endsWith(".class")).toList()) {
                    String path = dir.relativize(file).toString().replace('\\','/').replace('/','.');
                    if (path.contains("$") || path.endsWith("-info.class")) continue;
                    String binary = path.substring(0,path.length()-6);
                    var type = Objects.requireNonNull(elements.getTypeElement(binary),binary);
                    visit("mongo-plus-"+MODULES.get(i),type);
                }
            }
        }
    }

    private String name(TypeMirror type) {
        if (type instanceof ArrayType array) return name(array.getComponentType())+"[]";
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element)
            return elements.getBinaryName(element).toString();
        return type.toString();
    }

    private void visit(String module,TypeElement owner) {
        if (!owner.getModifiers().contains(Modifier.PUBLIC)) return;
        String binary = elements.getBinaryName(owner).toString();
        for (var method : ElementFilter.methodsIn(owner.getEnclosedElements())) {
            if (!method.getModifiers().contains(Modifier.PUBLIC)) continue;
            if (elements.getOrigin(method)==Elements.Origin.SYNTHETIC) continue;
            var args = method.getParameters().stream().map(v->name(types.erasure(v.asType())))
                    .collect(Collectors.joining(","));
            String key = binary+"#"+method.getSimpleName()+"("+args+")";
            entries.put(module+"\t"+key,key);
        }
        for (var nested : ElementFilter.typesIn(owner.getEnclosedElements())) visit(module,nested);
    }
}
