package org.svenehrke.triptychdemo.feature.bakery;

import com.acmebakery.delivery.DeliveryNotification;
import io.apicurio.registry.serde.avro.AvroDatumProvider;
import io.apicurio.registry.serde.avro.AvroDeserializer;
import io.apicurio.registry.serde.avro.AvroKafkaDeserializer;
import org.apache.avro.Schema;
import org.apache.avro.io.DatumReader;
import org.apache.avro.io.DatumWriter;
import org.apache.avro.specific.SpecificData;
import org.apache.avro.specific.SpecificDatumReader;

import java.util.Map;

/**
 * Apicurio's Avro deserializer, reading into {@link DeliveryNotification} - the class generated from our
 * copy of the supplier's schema, which is our reader schema. The writer schema comes from the registry
 * (via the schema id in the message); Avro resolves the one against the other.
 * <p>
 * The reader is set here instead of with {@code apicurio.registry.use-specific-avro-reader}: that one
 * finds the class by the writer schema's name through the thread's context class loader, which on the
 * Kafka consumer thread under {@code @QuarkusTest} is not Quarkus's, so the record can't be cast.
 */
public class DeliveryMessageDeserializer extends AvroKafkaDeserializer<DeliveryNotification> {

    private static final SpecificData SPECIFIC_DATA = new SpecificData(DeliveryNotification.class.getClassLoader());

    @Override
    public void configure(Map<String, ?> configs, boolean isKey) {
        super.configure(configs, isKey);
        ((AvroDeserializer<DeliveryNotification>) delegatedDeserializer).setAvroDatumProvider(new ReaderSchemaProvider());
    }

    private static final class ReaderSchemaProvider implements AvroDatumProvider<DeliveryNotification> {

        @Override
        public DatumReader<DeliveryNotification> createDatumReader(Schema writerSchema) {
            return new SpecificDatumReader<>(writerSchema, DeliveryNotification.getClassSchema(), SPECIFIC_DATA);
        }

        @Override
        public DatumWriter<DeliveryNotification> createDatumWriter(DeliveryNotification data, Schema schema) {
            throw new UnsupportedOperationException("deserializer only");
        }

        @Override
        public Schema toSchema(DeliveryNotification data) {
            return data.getSchema();
        }
    }
}
