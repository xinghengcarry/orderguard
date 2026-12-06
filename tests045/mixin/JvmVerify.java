import java.nio.file.*;
import java.util.*;

/** Force the real JVM verifier without running static initializers or starting Minecraft. */
public final class JvmVerify {
    public static void verify(Map<String,byte[]> classes) throws Exception {
        ClassLoader loader=new ClassLoader(JvmVerify.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
                synchronized(getClassLoadingLock(name)) {
                    Class<?> loaded=findLoadedClass(name);
                    if(loaded==null&&classes.containsKey(name)) {
                        byte[] bytes=classes.get(name);loaded=defineClass(name,bytes,0,bytes.length);
                    }
                    if(loaded==null)loaded=super.loadClass(name,false);
                    if(resolve)resolveClass(loaded);return loaded;
                }
            }
        };
        for(String name:classes.keySet()) {
            Class<?> type=Class.forName(name,false,loader);
            type.getDeclaredConstructors();type.getDeclaredMethods();type.getDeclaredFields();
        }
        System.out.println("JVM VERIFY PASS "+classes.size()+" actual transformed classes; no initialization");
    }
    public static void main(String[] args)throws Exception {
        Map<String,byte[]> classes=new TreeMap<>();Path base=Path.of(args[0]);
        try(var paths=Files.walk(base)){for(Path file:paths.filter(p->p.toString().endsWith(".class")).toList())
            classes.put(base.relativize(file).toString().replace('\\','.').replace('/','.').replaceAll("\\.class$",""),Files.readAllBytes(file));}
        verify(classes);
    }
}
