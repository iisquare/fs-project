package com.iisquare.fs.app.spark.function;

import org.apache.spark.TaskContext;
import org.apache.spark.api.java.function.MapPartitionsFunction;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 按固定条数分批调用 {@code map}，并将每批返回的 {@code List<U>} 作为一条结果记录输出。
 */
public abstract class BatchedMapToListPartitionsFunction<T, U> implements MapPartitionsFunction<T, List<U>> {

    private final int batchSize;

    public BatchedMapToListPartitionsFunction(int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize " + batchSize + " must be positive");
        }
        this.batchSize = batchSize;
    }

    protected abstract void open() throws Exception;

    protected abstract List<U> map(List<T> rows) throws Exception;

    protected abstract void close() throws Exception;

    @Override
    public Iterator<List<U>> call(Iterator<T> input) throws Exception {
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

    private final class BatchIterator implements Iterator<List<U>> {

        private final Iterator<T> input;
        private boolean closed;

        private BatchIterator(Iterator<T> input) {
            this.input = input;
        }

        @Override
        public boolean hasNext() {
            if (input.hasNext()) return true;
            close();
            return false;
        }

        @Override
        public List<U> next() {
            if (!hasNext()) throw new NoSuchElementException();
            List<T> batch = new ArrayList<>(batchSize);
            while (batch.size() < batchSize && input.hasNext()) {
                batch.add(input.next());
            }
            try {
                return map(batch);
            } catch (Exception e) {
                close();
                throw new RuntimeException(e);
            }
        }

        private void close() {
            if (closed) return;
            closed = true;
            try {
                BatchedMapToListPartitionsFunction.this.close();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
