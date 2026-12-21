package com.iisquare.fs.app.flink.sink;

import org.apache.flink.api.common.operators.MailboxExecutor;
import org.apache.flink.api.connector.sink2.SinkWriter;
import org.apache.flink.api.connector.sink2.WriterInitContext;
import org.apache.flink.util.function.ThrowingRunnable;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class AbstractBatchSinkTests {

    private FakeProcessingTimeService processingTime;
    private QueuedMailboxExecutor mailbox;
    private WriterInitContext initContext;
    private SinkWriter.Context writerContext;

    @Before
    public void setUp() {
        processingTime = new FakeProcessingTimeService(100L);
        mailbox = new QueuedMailboxExecutor();
        initContext = (WriterInitContext) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class[]{WriterInitContext.class},
                (proxy, method, args) -> {
                    if ("getProcessingTimeService".equals(method.getName())) {
                        return processingTime;
                    }
                    if ("getMailboxExecutor".equals(method.getName())) return mailbox;
                    return null;
                });
        writerContext = (SinkWriter.Context) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class[]{SinkWriter.Context.class},
                (proxy, method, args) -> null);
    }

    @Test
    public void countReachedFlushesImmediatelyAndCancelsTimeout() throws Exception {
        RecordingSink sink = new RecordingSink(3, 1000L);
        SinkWriter<String> writer = sink.createWriter(initContext);

        writer.write("a", writerContext);
        writer.write("b", writerContext);
        Assert.assertTrue(sink.batches.isEmpty());
        Assert.assertEquals(1, processingTime.activeTimers());

        writer.write("c", writerContext);
        Assert.assertEquals(List.of(List.of("a", "b", "c")), sink.batches);
        Assert.assertEquals(0, processingTime.activeTimers());

        processingTime.advanceToAndFire(5000L);
        mailbox.runAll();
        Assert.assertEquals(1, sink.batches.size());
        writer.close();
    }

    @Test
    public void timeoutFlushesPartialBatchAndNextBatchRestartsTimeout() throws Exception {
        RecordingSink sink = new RecordingSink(3, 1000L);
        SinkWriter<String> writer = sink.createWriter(initContext);

        writer.write("a", writerContext);
        processingTime.advanceToAndFire(1099L);
        mailbox.runAll();
        Assert.assertTrue(sink.batches.isEmpty());

        processingTime.advanceToAndFire(1100L);
        mailbox.runAll();
        Assert.assertEquals(List.of(List.of("a")), sink.batches);

        processingTime.setNow(5000L);
        writer.write("b", writerContext);
        Assert.assertEquals(6000L, processingTime.nextDeadline());
        writer.close();
    }

    @Test
    public void staleTimeoutCannotFlushNextGeneration() throws Exception {
        RecordingSink sink = new RecordingSink(3, 1000L);
        SinkWriter<String> writer = sink.createWriter(initContext);

        writer.write("a", writerContext);
        processingTime.fireDueCallbacksOnly(1100L);
        Assert.assertEquals(1, mailbox.pending());

        writer.write("b", writerContext);
        writer.write("c", writerContext);
        Assert.assertEquals(List.of(List.of("a", "b", "c")), sink.batches);
        writer.write("d", writerContext);

        mailbox.runAll();
        Assert.assertEquals(1, sink.batches.size());
        Assert.assertEquals(1, processingTime.activeTimers());
        writer.close();
    }

    @Test
    public void checkpointFlushCommitsPendingBatch() throws Exception {
        RecordingSink sink = new RecordingSink(5, 1000L);
        SinkWriter<String> writer = sink.createWriter(initContext);

        writer.write("a", writerContext);
        writer.write("b", writerContext);
        writer.flush(false);

        Assert.assertEquals(List.of(List.of("a", "b")), sink.batches);
        Assert.assertEquals(0, processingTime.activeTimers());
        writer.close();
        Assert.assertEquals(1, sink.batches.size());
    }

    private static final class RecordingSink extends AbstractBatchSink<String> {

        private final List<List<String>> batches = new ArrayList<>();

        private RecordingSink(int batchSize, long flushIntervalMs) {
            super(batchSize, flushIntervalMs);
        }

        @Override
        protected BatchWriter<String> newWriter(
                WriterInitContext context, int batchSize, long flushIntervalMs) {
            return new RecordingWriter(context, batchSize, flushIntervalMs, batches);
        }
    }

    private static final class RecordingWriter extends AbstractBatchSink.BatchWriter<String> {

        private final List<List<String>> batches;

        private RecordingWriter(WriterInitContext context, int batchSize, long flushIntervalMs,
                                List<List<String>> batches) {
            super(context, batchSize, flushIntervalMs);
            this.batches = batches;
        }

        @Override
        protected void writeBatch(List<String> batch) {
            batches.add(List.copyOf(batch));
        }
    }

    private static final class QueuedMailboxExecutor implements MailboxExecutor {

        private final List<ThrowingRunnable<? extends Exception>> tasks = new ArrayList<>();

        @Override
        public void execute(MailOptions mailOptions,
                            ThrowingRunnable<? extends Exception> command,
                            String description, Object... args) {
            tasks.add(command);
        }

        @Override
        public void yield() {
        }

        @Override
        public boolean tryYield() {
            return false;
        }

        @Override
        public boolean shouldInterrupt() {
            return false;
        }

        private int pending() {
            return tasks.size();
        }

        private void runAll() throws Exception {
            while (!tasks.isEmpty()) {
                tasks.remove(0).run();
            }
        }
    }

    private static final class FakeProcessingTimeService
            implements org.apache.flink.api.common.operators.ProcessingTimeService {

        private long now;
        private final List<Timer> timers = new ArrayList<>();

        private FakeProcessingTimeService(long now) {
            this.now = now;
        }

        @Override
        public long getCurrentProcessingTime() {
            return now;
        }

        @Override
        public ScheduledFuture<?> registerTimer(long timestamp, ProcessingTimeCallback target) {
            Timer timer = new Timer(timestamp, target);
            timers.add(timer);
            return timer;
        }

        private int activeTimers() {
            return (int) timers.stream().filter(timer -> !timer.isDone()).count();
        }

        private long nextDeadline() {
            return timers.stream()
                    .filter(timer -> !timer.isDone())
                    .mapToLong(timer -> timer.timestamp)
                    .min()
                    .orElseThrow();
        }

        private void setNow(long now) {
            this.now = now;
        }

        private void advanceToAndFire(long timestamp) throws Exception {
            now = timestamp;
            fireDueCallbacksOnly(timestamp);
        }

        private void fireDueCallbacksOnly(long timestamp) throws Exception {
            List<Timer> due = new ArrayList<>(timers);
            Collections.sort(due, (left, right) -> Long.compare(left.timestamp, right.timestamp));
            for (Timer timer : due) {
                if (!timer.isCancelled() && !timer.isDone() && timer.timestamp <= timestamp) {
                    timer.fired = true;
                    timer.target.onProcessingTime(timestamp);
                }
            }
        }

        private static final class Timer implements ScheduledFuture<Void>, ProcessingTimeCallback {

            private final long timestamp;
            private final ProcessingTimeCallback target;
            private boolean cancelled;
            private boolean fired;

            private Timer(long timestamp, ProcessingTimeCallback target) {
                this.timestamp = timestamp;
                this.target = target;
            }

            @Override
            public void onProcessingTime(long time) throws Exception {
                target.onProcessingTime(time);
            }

            @Override
            public long getDelay(TimeUnit unit) {
                return 0;
            }

            @Override
            public int compareTo(Delayed other) {
                return 0;
            }

            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                cancelled = true;
                return true;
            }

            @Override
            public boolean isCancelled() {
                return cancelled;
            }

            @Override
            public boolean isDone() {
                return cancelled || fired;
            }

            @Override
            public Void get() {
                return null;
            }

            @Override
            public Void get(long timeout, TimeUnit unit) {
                return null;
            }
        }
    }
}
