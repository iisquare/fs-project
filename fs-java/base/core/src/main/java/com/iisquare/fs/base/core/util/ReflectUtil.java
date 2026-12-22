package com.iisquare.fs.base.core.util;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * 反射处理类
 *
 * @author Ouyang <iisquare@163.com>
 */
public class ReflectUtil {

    /**
     * 获取某包下（包括该包的所有子包）所有类
     *
     * @param packageName 包名
     * @return 类的完整名称
     */
    public static List<String> getClassName(String packageName) {
        return getClassName(packageName, true);
    }

    /**
     * 获取某包下所有类
     *
     * @param packageName  包名
     * @param childPackage 是否遍历子包
     * @return 类的完整名称
     */
    public static List<String> getClassName(String packageName, boolean childPackage) {
        return getClassName(packageName, childPackage, Thread.currentThread().getContextClassLoader());
    }

    /**
     * 使用指定类加载器获取某包下所有类，供 Spark 等拥有独立 user classloader 的场景使用。
     */
    public static List<String> getClassName(String packageName, boolean childPackage, ClassLoader loader) {
        if (null == loader) loader = ReflectUtil.class.getClassLoader();
        Set<String> fileNames = new LinkedHashSet<>();
        String packagePath = packageName.replace(".", "/");
        try {
            Enumeration<URL> resources = loader.getResources(packagePath);
            while (resources.hasMoreElements()) {
                fileNames.addAll(getClassNameByUrl(resources.nextElement(), packageName, packagePath, childPackage));
            }
        } catch (IOException ignored) {
            // 无法枚举的类路径资源不应阻断其他位置的扫描。
        }
        return new ArrayList<>(fileNames);
    }

    /**
     * 从目录、普通 JAR 或 Spring Boot 嵌套 JAR 的包资源中获取类名。
     * 可执行 JAR 的资源 URL 可能包含多级 {@code !/}，应交给 URL 对应的
     * JarURLConnection 处理，不能只按普通 {@code jar:file:...!/} 路径拆包。
     */
    private static List<String> getClassNameByUrl(
            URL url, String packageName, String packagePath, boolean childPackage) {
        if ("file".equals(url.getProtocol())) {
            try {
                return getClassNameByFile(new File(url.toURI()), packageName, childPackage);
            } catch (URISyntaxException e) {
                return getClassNameByFile(new File(url.getPath()), packageName, childPackage);
            }
        }
        try {
            URLConnection connection = url.openConnection();
            if (!(connection instanceof JarURLConnection jarConnection)) return Collections.emptyList();
            jarConnection.setUseCaches(false);
            try (JarFile jarFile = jarConnection.getJarFile()) {
                return getClassNameByJar(jarFile, packagePath, childPackage);
            }
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
    }

    /**
     * 从包目录获取类名。URL 已指向目标包目录，直接相对该目录计算类名，
     * 不再依赖路径中必须存在 {@code /classes} 目录。
     */
    private static List<String> getClassNameByFile(File packageDir, String packageName, boolean childPackage) {
        if (!packageDir.isDirectory()) return Collections.emptyList();
        List<String> myClassName = new ArrayList<>();
        Path root = packageDir.toPath();
        int depth = childPackage ? Integer.MAX_VALUE : 1;
        try (Stream<Path> paths = Files.walk(root, depth)) {
            paths.filter(Files::isRegularFile).forEach(path -> {
                String relative = root.relativize(path).toString().replace(File.separatorChar, '.');
                if (relative.endsWith(".class")) {
                    myClassName.add(packageName + "." + relative.substring(0, relative.length() - 6));
                }
            });
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
        return myClassName;
    }

    /**
     * 从 JAR 中获取指定包下的类。JarFile 可以是普通 JAR，也可以是类加载器
     * 为 Spring Boot 嵌套依赖打开的 JAR，因此这里不再自行解析 URL。
     */
    private static List<String> getClassNameByJar(JarFile jarFile, String packagePath, boolean childPackage) {
        List<String> myClassName = new ArrayList<>();
        String prefix = packagePath.endsWith("/") ? packagePath : packagePath + "/";
        Enumeration<JarEntry> entries = jarFile.entries();
        while (entries.hasMoreElements()) {
            String entryName = entries.nextElement().getName();
            if (!entryName.startsWith(prefix) || !entryName.endsWith(".class")) continue;
            String relative = entryName.substring(prefix.length());
            if (!childPackage && relative.contains("/")) continue;
            myClassName.add(entryName.substring(0, entryName.length() - 6).replace('/', '.'));
        }
        return myClassName;
    }

    /**
     * 将实体对象转化为Map
     *
     * @param object       对象实例
     * @param bUnderscores 是否添加下划线
     * @param extendFields 拓充属性数组
     * @return
     */
    public static Map<String, Object> convertEntityToMap(Object object, boolean bUnderscores, String[] extendFields) {
        Class<?> instance = object.getClass();
        Field[] field = instance.getDeclaredFields();
        try {
            /* 获取类属性 */
            int length = field.length;
            Object[] fields = new String[length];
            for (int i = 0; i < length; i++) {
                fields[i] = field[i].getName();
            }
            fields = DPUtil.merge(Object.class, fields, extendFields); // 拓充属性数组
            /* 获取属性键值对 */
            Map<String, Object> map = new LinkedHashMap<String, Object>(DPUtil.parseInt(fields.length / 0.75f));
            for (Object item : fields) {
                String name = DPUtil.parseString(item);
                name = name.substring(0, 1).toUpperCase() + name.substring(1);
                Method method = instance.getMethod("get" + name);
                Object value = method.invoke(object);
                if (bUnderscores) name = DPUtil.addUnderscores(name);
                map.put(name, value);
            }
            return map;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取对象属性值
     *
     * @param object   对象实例
     * @param property 属性名称
     * @return
     */
    public static Object getPropertyValue(Object object, String property) {
        if (object instanceof Map) {
            Map map = (Map) object;
            return map.get(property);
        }
        Class<?> instance = object.getClass();
        try {
            property = property.substring(0, 1).toUpperCase() + property.substring(1);
            Method method = instance.getMethod("get" + property);
            return method.invoke(object);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 设置对象属性值
     *
     * @param object         对象实例
     * @param property       属性名称
     * @param parameterTypes 参数类型，若为null值，则从属性值中自动转换类型，此时基础类型也会作为Class处理
     * @param args           属性值
     * @return
     */
    public static Object setPropertyValue(Object object, String property, Class<?>[] parameterTypes, Object[] args) {
        if (object instanceof Map) {
            if (args.length != 1) return null;
            Map map = (Map) object;
            return map.put(property, args[0]);
        }
        Class<?> instance = object.getClass();
        try {
            property = property.substring(0, 1).toUpperCase() + property.substring(1);
            if (null == parameterTypes && null != args) {
                int length = args.length;
                parameterTypes = new Class<?>[length];
                for (int i = 0; i < length; i++) {
                    parameterTypes[i] = args[i].getClass();
                }
            }
            Method method = instance.getMethod("set" + property, parameterTypes);
            return method.invoke(object, args);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取泛型类型
     * 直接获取时获取不到，类型被虚拟机擦除了，利用子类实现父类的泛型是可以的。
     */
    public static Type[] types(Object object) {
        if (null == object) return null;
        Type type = object.getClass().getGenericSuperclass();
        if (!(type instanceof ParameterizedType)) return null;
        ParameterizedType parameterized = (ParameterizedType) type;
        Type[] types = parameterized.getActualTypeArguments();
        return types;
    }

}
