package com.iisquare.fs.app.spark.function;

import org.apache.spark.TaskContext;
import org.apache.spark.api.java.function.MapPartitionsFunction;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 按固定条数分批调用 {@code map}，并将每批返回的 {@code List<U>} 展开输出。
 */
public abstract class BatchedMapPartitionsFunction<T, U> implements MapPartitionsFunction<T, U> {

    private final int batchSize;

    public BatchedMapPartitionsFunction(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize " + batchSize + " must be positive");
        }
        this.batchSize = batchSize;
    }

    protected abstract void open() throws Exception;

    protected abstract List<U> map(List<T> rows) throws Exception;

    protected abstract void close() throws Exception;

    @Override
    public Iterator<U> call(Iterator<T> input) throws Exception {
        open();
        BatchIterator iterator = new BatchIterator(input);
        TaskContext taskContext = TaskContext.get();
        if (null != taskContext) {
            taskContext.addTaskCompletionListener(context -> {
                iterator.close();
            });
        }
        return iterator;
    }

    private final class BatchIterator implements Iterator<U> {

        private final Iterator<T> input;
        private Iterator<U> output = Collections.emptyIterator();
        private boolean closed;

        private BatchIterator(Iterator<T> input) {
            this.input = input;
        }

        @Override
        public boolean hasNext() {
            while (!output.hasNext()) {
                if (!input.hasNext()) {
                    close();
                    return false;
                }
                List<T> batch = new ArrayList<>(batchSize);
                while (batch.size() < batchSize && input.hasNext()) {
                    batch.add(input.next());
                }
                try {
                    output = map(batch).iterator();
                } catch (Exception e) {
                    close();
                    throw new RuntimeException(e);
                }
            }
            return true;
        }

        @Override
        public U next() {
            if (!hasNext()) throw new NoSuchElementException();
            return output.next();
        }

        private void close() {
            if (closed) return;
            closed = true;
            try {
                BatchedMapPartitionsFunction.this.close();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
