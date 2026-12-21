package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
import com.iisquare.fs.app.flink.sink.AbstractBatchSink;
import com.iisquare.fs.app.flink.util.FlinkSinkUtil;
import com.iisquare.fs.app.flink.util.FlinkUtil;
import com.iisquare.fs.base.core.util.DPUtil;
import com.iisquare.fs.base.dag.core.DAGType;
import com.iisquare.fs.base.dag.sink.AbstractMongoSink;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.InsertOneModel;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.WriteModel;
import org.apache.flink.api.connector.sink2.WriterInitContext;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * MongoDB 写入节点，流批统一按批大小和刷新超时执行 bulkWrite。
 */
public class MongoSinkNode extends AbstractMongoSink<Void> {

    private String uri;
    private String database;
    private String collection;
    private String operationType;
    private List<String> idFields;
    private int batchSize;
    private long flushInterval;

    @Override
    public DAGType<Void> outputType() {
        return FlinkTypes.VOID;
    }

    @Override
    public boolean configure(JsonNode... configs) {
        if (!super.configure(configs)) return false;
        uri = options.at("/uri").asText("");
        if (DPUtil.empty(uri)) {
            uri = "mongodb://";
            String username = options.at("/username").asText("");
            if (!DPUtil.empty(username)) {
                uri += username + ":" + options.at("/password").asText("") + "@";
            }
            uri += options.at("/hosts").asText("") + "/";
        }
        database = options.at("/database").asText("");
        collection = options.at("/collection").asText("");
        operationType = options.at("/operationType").asText("update").toLowerCase(Locale.ROOT);
        idFields = fields(options.at("/idFieldList").asText(""));
        batchSize = Math.max(1, options.at("/batchSize").asInt(1000));
        long configuredInterval = options.at("/flushInterval").asLong(5000L);
        flushInterval = configuredInterval <= 0L
                ? 5000L : Math.min(86400000L, configuredInterval);
        if (DPUtil.empty(uri) || DPUtil.empty(database) || DPUtil.empty(collection)) {
            return false;
        }
        if (!Arrays.asList("replace", "insert", "update").contains(operationType)) {
            return false;
        }
        if ("insert".equals(operationType)) idFields = Collections.emptyList();
        if (idFields.isEmpty() && !"insert".equals(operationType)) idFields = List.of("_id");
        return true;
    }

    @Override
    public Void process() {
        DataStream<Object> stream = FlinkUtil.union(inputs());
        if (null == stream) return null;
        FlinkSinkUtil.object(stream)
                .sinkTo(new MongoSink(uri, database, collection, operationType,
                        idFields, batchSize, flushInterval))
                .name(getClass().getSimpleName())
                .setParallelism(parallelism);
        return null;
    }

    private static List<String> fields(String value) {
        if (DPUtil.empty(value)) return Collections.emptyList();
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static final class MongoSink extends AbstractBatchSink<ObjectNode> {

        private final String uri;
        private final String database;
        private final String collection;
        private final String operationType;
        private final List<String> idFields;

        private MongoSink(String uri, String database, String collection,
                          String operationType, List<String> idFields,
                          int batchSize, long flushInterval) {
            super(batchSize, flushInterval);
            this.uri = uri;
            this.database = database;
            this.collection = collection;
            this.operationType = operationType;
            this.idFields = idFields;
        }

        @Override
        protected BatchWriter<ObjectNode> newWriter(
                WriterInitContext context, int batchSize, long flushInterval) {
            return new MongoWriter(context, uri, database, collection, operationType,
                    idFields, batchSize, flushInterval);
        }
    }

    private static final class MongoWriter extends AbstractBatchSink.BatchWriter<ObjectNode> {

        private final String uri;
        private final String database;
        private final String collection;
        private final String operationType;
        private final List<String> idFields;

        private transient MongoClient client;
        private transient MongoCollection<Document> target;

        private MongoWriter(WriterInitContext context, String uri, String database,
                            String collection, String operationType, List<String> idFields,
                            int batchSize, long flushInterval) {
            super(context, batchSize, flushInterval);
            this.uri = uri;
            this.database = database;
            this.collection = collection;
            this.operationType = operationType;
            this.idFields = idFields;
        }

        @Override
        protected void openWriter() {
            client = MongoClients.create(uri);
            target = client.getDatabase(database).getCollection(collection);
        }

        @Override
        protected void writeBatch(List<ObjectNode> batch) {
            List<WriteModel<Document>> operations = new ArrayList<>(batch.size());
            for (ObjectNode value : batch) {
                Document document = Document.parse(DPUtil.stringify(value));
                if ("insert".equals(operationType)) {
                    operations.add(new InsertOneModel<>(document));
                } else {
                    List<Bson> conditions = idFields.stream()
                            .map(field -> Filters.eq(field, document.get(field)))
                            .collect(Collectors.toList());
                    Bson filter = conditions.size() == 1
                            ? conditions.get(0) : Filters.and(conditions);
                    operations.add(new ReplaceOneModel<>(filter, document,
                            new com.mongodb.client.model.ReplaceOptions().upsert(true)));
                }
            }
            target.bulkWrite(operations, new BulkWriteOptions().ordered(false));
        }

        @Override
        protected void closeWriter() {
            if (null != client) client.close();
        }
    }
}
