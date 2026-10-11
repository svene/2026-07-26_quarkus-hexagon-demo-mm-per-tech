package org.svenehrke.triptychdemo.external.outbound.soap.bakery;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.svenehrke.triptychdemo.external.outbound.soap.LeadTime;
import jakarta.jws.WebService;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * Sends the delivery notification as Avro, using the schema this supplier owns
 * ({@code avro/DeliveryNotification.avsc}). A {@link GenericRecord}, not a class generated from the
 * schema: the consumer (inbound-kafka) generates that class from its copy, and both in the one app
 * JVM would be duplicate classes. A real supplier runs in a JVM of its own.
 */
@ApplicationScoped
@WebService(
    endpointInterface = "org.svenehrke.triptychdemo.external.outbound.soap.bakery.BakeryOrderService",
    serviceName = "BakeryOrderService",
    targetNamespace = "http://bakerysupplier.example.com/"
)
public class BakerySupplierStub implements BakeryOrderService {

    static final Schema SCHEMA = loadSchema("/avro/DeliveryNotification.avsc");

    @Inject
    @Channel("bakery-deliveries-out")
    Emitter<GenericRecord> emitter;

    @Inject
    LeadTime leadTime;

    @Override
    public void placeOrder(String productName, int quantity) {
        GenericRecord notification = new GenericData.Record(SCHEMA);
        notification.put("productName", productName);
        notification.put("quantity", quantity);
        leadTime.deliverLater(() -> emitter.send(notification));
    }

    private static Schema loadSchema(String resource) {
        try (InputStream in = BakerySupplierStub.class.getResourceAsStream(resource)) {
            return new Schema.Parser().parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
