package com.iisquare.fs.web.spark.service;

import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.web.spark.SparkApplication;
import org.apache.spark.sql.SparkSession;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 采用临时视图处理SQL查询，用于Session隔离。
 * 每次请求创建新的Session，避免Session之间数据冲突。
 */
@Service
public class SparkService implements InitializingBean, DisposableBean, Serializable {

    private transient ReentrantReadWriteLock runtimeLock = new ReentrantReadWriteLock(true);
    private volatile SparkSession session = null;
    private volatile long generation;
    private volatile long startedTime;
    @Value("${spark.master:local}")
    private String sparkMaster;
    @Value("${spark.jarUri:}")
    private String sparkJarUri;

    @Override
    public void afterPropertiesSet() throws Exception {
        session = createSession();
        generation = 1L;
        startedTime = System.currentTimeMillis();
    }

    private SparkSession createSession() {
        SparkSession.Builder builder = SparkSession.builder();
        builder.master(sparkMaster);
        builder.appName(SparkApplication.class.getSimpleName());
        if (!DPUtil.empty(sparkJarUri)) builder.config("jars", sparkJarUri);
        if (!"local".equals(sparkMaster)) {
            builder.config("spark.dynamicAllocation.enabled", "true");
            builder.config("spark.dynamicAllocation.maxExecutors", "4");
            builder.config("spark.dynamicAllocation.initialExecutors", "1");
            builder.config("spark.dynamicAllocation.shuffleTracking.enabled", "true");
        }
        return builder.getOrCreate();
    }

    @Override
    public void destroy() throws Exception {
        runtimeLock.writeLock().lock();
        try {
            closeSession();
        } finally {
            runtimeLock.writeLock().unlock();
        }
    }

    /**
     * 获取受生命周期保护的独立 Session。存在活动租约时禁止重建 SparkContext。
     */
    public Lease acquire() {
        runtimeLock.readLock().lock();
        try {
            SparkSession current = session;
            if (null == current) throw new IllegalStateException("本地 SparkContext 尚未就绪");
            return new Lease(current.newSession(), runtimeLock.readLock());
        } catch (RuntimeException e) {
            runtimeLock.readLock().unlock();
            throw e;
        }
    }

    /**
     * 重建本地内嵌的 SparkSession/SparkContext。存在活动请求时返回 null，不等待也不中断任务。
     */
    public RuntimeStatus restart() throws Exception {
        if (!runtimeLock.writeLock().tryLock()) return null;
        try {
            closeSession();
            session = createSession();
            generation++;
            startedTime = System.currentTimeMillis();
            return status();
        } finally {
            runtimeLock.writeLock().unlock();
        }
    }

    public RuntimeStatus status() {
        SparkSession current = session;
        return new RuntimeStatus(generation, startedTime,
                null != current && !current.sparkContext().isStopped());
    }

    private void closeSession() {
        SparkSession current = session;
        session = null;
        if (null == current) return;
        current.close();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L);
        while (!current.sparkContext().isStopped() && System.nanoTime() < deadline) {
            try {
                TimeUnit.MILLISECONDS.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    public static final class RuntimeStatus implements Serializable {
        private final long generation;
        private final long startedTime;
        private final boolean running;

        private RuntimeStatus(long generation, long startedTime, boolean running) {
            this.generation = generation;
            this.startedTime = startedTime;
            this.running = running;
        }

        public long generation() {
            return generation;
        }

        public long startedTime() {
            return startedTime;
        }

        public boolean running() {
            return running;
        }
    }

    public static final class Lease implements AutoCloseable {
        private final SparkSession session;
        private final java.util.concurrent.locks.Lock readLock;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Lease(SparkSession session, java.util.concurrent.locks.Lock readLock) {
            this.session = session;
            this.readLock = readLock;
        }

        public SparkSession session() {
            return session;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            readLock.unlock();
        }
    }

}
