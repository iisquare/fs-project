package com.iisquare.fs.app.flink.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iisquare.fs.app.flink.core.FlinkTypes;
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
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * MongoDB 写入节点，流批统一按缓冲区执行 bulkWrite。
 */
public class MongoSinkNode extends AbstractMongoSink<Void> {

    private String uri;
    private String database;
    private String collection;
    private String operationType;
    private List<String> idFields;
    private int batchSize;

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
                .addSink(new MongoWriter(uri, database, collection, operationType,
                        idFields, batchSize))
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

    private static final class MongoWriter extends RichSinkFunction<ObjectNode> {

        private final String uri;
        private final String database;
        private final String collection;
        private final String operationType;
        private final List<String> idFields;
        private final int batchSize;

        private transient MongoClient client;
        private transient MongoCollection<Document> target;
        private transient List<WriteModel<Document>> rows;

        private MongoWriter(String uri, String database, String collection,
                            String operationType, List<String> idFields, int batchSize) {
            this.uri = uri;
            this.database = database;
            this.collection = collection;
            this.operationType = operationType;
            this.idFields = idFields;
            this.batchSize = batchSize;
        }

        @Override
        public void open(Configuration parameters) {
            client = MongoClients.create(uri);
            target = client.getDatabase(database).getCollection(collection);
            rows = new ArrayList<>(batchSize);
        }

        @Override
        public void invoke(ObjectNode value, Context context) {
            if (null == value) return;
            Document document = Document.parse(DPUtil.stringify(value));
            if ("insert".equals(operationType)) {
                rows.add(new InsertOneModel<>(document));
            } else {
                List<Bson> conditions = idFields.stream()
                        .map(field -> Filters.eq(field, document.get(field)))
                        .collect(Collectors.toList());
                Bson filter = conditions.size() == 1
                        ? conditions.get(0) : Filters.and(conditions);
                rows.add(new ReplaceOneModel<>(filter, document, new com.mongodb.client.model.ReplaceOptions().upsert(true)));
            }
            if (rows.size() >= batchSize) flush();
        }

        @Override
        public void close() {
            try {
                if (null != rows && !rows.isEmpty()) flush();
            } finally {
                if (null != client) client.close();
            }
        }

        private void flush() {
            target.bulkWrite(rows, new BulkWriteOptions().ordered(false));
            rows.clear();
        }
    }
}
