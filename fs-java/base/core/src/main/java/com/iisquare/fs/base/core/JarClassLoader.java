package com.iisquare.fs.base.core;

import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandlerFactory;
import java.util.List;

public class JarClassLoader extends URLClassLoader {

    private static final List<String> PARENT_FIRST_PREFIXES = List.of(
            "java.", "javax.", "jakarta.", "jdk.", "sun.", "scala.", "kotlin.",
            "org.apache.spark.", "org.apache.flink.",
            "org.slf4j.", "org.apache.logging.", "org.apache.log4j.",
            "com.fasterxml.jackson.",
            "com.iisquare.fs.base.", "com.iisquare.fs.app.spark.",
            "com.iisquare.fs.app.flink.", "com.iisquare.fs.web."
    );

    public static JarClassLoader fromUrl(URL url, ClassLoader parent) {
        return new JarClassLoader(new URL[]{url}, parent);
    }

    public static JarClassLoader fromUrl(String url, ClassLoader parent) throws MalformedURLException {
        return new JarClassLoader(new URL[]{new URL(url)}, parent);
    }
    
    public JarClassLoader(URL[] urls, ClassLoader parent) {
        super(urls, parent);
    }

    public JarClassLoader(URL[] urls) {
        super(urls);
    }

    public JarClassLoader(URL[] urls, ClassLoader parent, URLStreamHandlerFactory factory) {
        super(urls, parent, factory);
    }

    @Override
    public Class<?> loadClass(String name) throws ClassNotFoundException {
        return loadClass(name, false);
    }

    /**
     * 插件自有类优先从本次上传的 JAR 加载，避免宿主旧版本覆盖新版本；
     * JDK、DAG 框架及引擎 API 仍由父加载器提供，保证跨边界类型一致。
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve)
            throws ClassNotFoundException {
        if (parentFirst(name)) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> result = findLoadedClass(name);
            if (null == result) {
                try {
                    result = findClass(name);
                } catch (ClassNotFoundException ignored) {
                    return super.loadClass(name, resolve);
                }
            }
            if (resolve) resolveClass(result);
            return result;
        }
    }

    private static boolean parentFirst(String name) {
        for (String prefix : PARENT_FIRST_PREFIXES) {
            if (name.startsWith(prefix)) return true;
        }
        return false;
    }

}
