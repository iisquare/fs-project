package com.iisquare.fs.app.flink.sink;

import org.apache.flink.api.common.operators.MailboxExecutor;
import org.apache.flink.api.common.operators.ProcessingTimeService;
import org.apache.flink.api.connector.sink2.Sink;
import org.apache.flink.api.connector.sink2.SinkWriter;
import org.apache.flink.api.connector.sink2.WriterInitContext;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

/**
 * 按条数和处理时间双阈值提交的 Sink 基类。
 *
 * 达到 batchSize 时立即提交；不足一批时，从首条记录进入缓冲起超过
 * flushIntervalMs 也会提交。SinkWriter.flush 会提交当前批次，因此检查点
 * 和任务正常结束都不会遗留只在内存中的尾批。
 */
public abstract class AbstractBatchSink<T> implements Sink<T> {

    private final int batchSize;
    private final long flushIntervalMs;

    protected AbstractBatchSink(int batchSize, long flushIntervalMs) {
        if (batchSize < 1) throw new IllegalArgumentException("批大小必须大于0");
        if (flushIntervalMs < 1) throw new IllegalArgumentException("刷新超时必须大于0毫秒");
        this.batchSize = batchSize;
        this.flushIntervalMs = flushIntervalMs;
    }

    @Override
    public final SinkWriter<T> createWriter(WriterInitContext context) throws IOException {
        BatchWriter<T> writer;
        try {
            writer = newWriter(context, batchSize, flushIntervalMs);
            writer.open();
            return writer;
        } catch (Exception e) {
            throw new IOException("初始化批量写入 Sink 失败", e);
        }
    }

    protected abstract BatchWriter<T> newWriter(
            WriterInitContext context, int batchSize, long flushIntervalMs) throws Exception;

    /**
     * 每个并行子任务持有独立实例。缓冲、计数和定时器只在 Flink 任务线程/邮箱中访问，
     * ProcessingTimeService 回调只负责向邮箱投递到期刷新任务。
     */
    public abstract static class BatchWriter<T> implements SinkWriter<T> {

        private final ProcessingTimeService processingTimeService;
        private final MailboxExecutor mailboxExecutor;
        private final List<T> rows;
        private final int batchSize;
        private final long flushIntervalMs;
        private ScheduledFuture<?> timeoutFuture;
        private long generation;
        private long batchStartedAt = -1L;
        private boolean closed;

        protected BatchWriter(
                WriterInitContext context, int batchSize, long flushIntervalMs) {
            this.processingTimeService = context.getProcessingTimeService();
            this.mailboxExecutor = context.getMailboxExecutor();
            this.rows = new ArrayList<>(batchSize);
            this.batchSize = batchSize;
            this.flushIntervalMs = flushIntervalMs;
        }

        protected void openWriter() throws Exception {
        }

        protected abstract void writeBatch(List<T> batch) throws Exception;

        protected void closeWriter() throws Exception {
        }

        private void open() throws Exception {
            try {
                openWriter();
            } catch (Exception e) {
                try {
                    closeWriter();
                } catch (Exception closeError) {
                    e.addSuppressed(closeError);
                }
                throw e;
            }
        }

        @Override
        public final void write(T element, Context context)
                throws IOException, InterruptedException {
            if (closed) throw new IOException("写入 Sink 已关闭");
            if (null == element) return;
            if (rows.isEmpty()) {
                generation++;
                batchStartedAt = processingTimeService.getCurrentProcessingTime();
            }
            rows.add(element);
            if (rows.size() >= batchSize) {
                flushPending();
            } else {
                scheduleTimeout();
            }
        }

        private void scheduleTimeout() {
            if (closed || rows.isEmpty() || null != timeoutFuture) return;
            long expectedGeneration = generation;
            long deadline = batchStartedAt + flushIntervalMs;
            timeoutFuture = processingTimeService.registerTimer(deadline, time ->
                    mailboxExecutor.execute(
                            () -> flushExpired(expectedGeneration),
                            "flush-expired-batch"));
        }

        private void flushExpired(long expectedGeneration)
                throws IOException, InterruptedException {
            if (closed || rows.isEmpty() || generation != expectedGeneration) return;
            timeoutFuture = null;
            flushPending();
        }

        private void cancelTimeout() {
            if (null == timeoutFuture) return;
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }

        private void flushPending() throws IOException, InterruptedException {
            cancelTimeout();
            if (rows.isEmpty()) return;
            try {
                writeBatch(rows);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("批量写入失败", e);
            } finally {
                // 无论提交是否成功都清空缓冲，避免失败关闭时重复提交同一批。
                rows.clear();
                batchStartedAt = -1L;
            }
        }

        /**
         * Flink 在检查点前及任务结束时调用该方法，确保未满批次不会越过检查点。
         */
        @Override
        public final void flush(boolean endOfInput) throws IOException, InterruptedException {
            if (!closed) flushPending();
        }

        @Override
        public final void close() throws Exception {
            if (closed) return;
            closed = true;
            cancelTimeout();
            Exception failure = null;
            try {
                flushPending();
            } catch (Exception e) {
                failure = e;
            }
            try {
                closeWriter();
            } catch (Exception e) {
                if (null == failure) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
            if (null != failure) throw failure;
        }
    }
}
