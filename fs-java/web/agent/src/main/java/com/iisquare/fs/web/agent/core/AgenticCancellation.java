package com.iisquare.fs.web.agent.core;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.http.client.methods.HttpRequestBase;

/**
 * 单次编排运行的取消标识。
 *
 * <p>运行线程会定期检查 stopped；正在访问模型网关或其他 HTTP 服务时，取消还会直接 abort
 * 当前请求，让阻塞中的读操作尽快退出。并行容器需要把同一个实例传给子线程。</p>
 */
public final class AgenticCancellation {

    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final Set<HttpRequestBase> requests = ConcurrentHashMap.newKeySet();
    private final Set<Runnable> actions = ConcurrentHashMap.newKeySet();

    public boolean isStopped() {
        return stopped.get();
    }

    public void stop() {
        stopped.set(true);
        for (HttpRequestBase request : requests) request.abort();
        requests.clear();
        for (Runnable action : actions) action.run();
        actions.clear();
    }

    public void bind(HttpRequestBase value) {
        requests.add(value);
        if (stopped.get()) value.abort();
    }

    public void unbind(HttpRequestBase value) {
        requests.remove(value);
    }

    /**
     * 注册额外的可取消资源（例如 HttpURLConnection.disconnect）。
     * 返回的方法用于资源正常关闭时注销，避免长时间运行累积回调。
     */
    public Runnable register(Runnable action) {
        if (null == action) return () -> {};
        actions.add(action);
        if (stopped.get() && actions.remove(action)) action.run();
        return () -> actions.remove(action);
    }

    public void check() {
        if (stopped.get()) throw new AgenticCancelledException();
    }
}
