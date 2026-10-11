package org.svenehrke.triptychdemo.server;

import io.apicurio.registry.serde.Default4ByteIdHandler;
import io.apicurio.registry.serde.avro.AvroKafkaSerializer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.eclipse.microprofile.config.ConfigProvider;

import java.util.Map;

/**
 * A Kafka producer for the Avro channel (bakery-deliveries), like the supplier's: same serializer and schema id
 * handling, against the registry Dev Services started (never a channel's own, possibly broken, registry URL).
 */
final class TestAvroProducer {

    private TestAvroProducer() {}

    static <T> KafkaProducer<String, T> create(String bootstrap) {
        String registry = ConfigProvider.getConfig()
            .getValue("mp.messaging.connector.smallrye-kafka.apicurio.registry.url", String.class);
        return new KafkaProducer<>(Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, AvroKafkaSerializer.class,
            "apicurio.registry.url", registry,
            "apicurio.registry.auto-register", "true",
            "apicurio.registry.headers.enabled", "false",
            "apicurio.registry.id-handler", Default4ByteIdHandler.class.getName()));
    }
}
