package org.svenehrke.triptychdemo.cross.kafka;

import com.microsoft.kiota.ApiException;
import io.smallrye.common.annotation.Identifier;
import io.smallrye.mutiny.Uni;
import io.smallrye.reactive.messaging.kafka.DeserializationFailureHandler;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.kafka.common.header.Headers;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.time.Duration;

/**
 * Deserialization failure handler for Avro channels: an Avro deserializer needs the schema registry,
 * so not every deserialization failure is permanent any more.
 * <ul>
 *   <li>Registry unavailable (I/O error, 5xx): transient. Retried a few times (with exponential
 *       backoff, {@code schema-registry-failure-handler.*}); if it still fails, the
 *       exception is thrown on, SmallRye reports it as fatal and the channel stops without committing
 *       (fail-stop, like {@link DeadLetterOrFailStop} does for other transient failures). Without this,
 *       every message would go to the dead-letter topic during a registry outage.</li>
 *   <li>Anything else (no schema id, unknown schema id, bytes that don't decode): permanent. Handled as
 *       without a handler: failure headers added, {@code null} returned, and the record goes to the
 *       dead-letter topic.</li>
 * </ul>
 * The handler sees the real exception; {@link DeadLetterOrFailStop} only gets a
 * {@code RecordDeserializationException} with the message, so the decision can't be made there.
 */
@ApplicationScoped
@Identifier(SchemaRegistryFailureHandler.IDENTIFIER)
public class SchemaRegistryFailureHandler implements DeserializationFailureHandler<Object> {

    public static final String IDENTIFIER = "schema-registry-failure-handler";

    @ConfigProperty(name = "schema-registry-failure-handler.retries", defaultValue = "3")
    int retries;
    @ConfigProperty(name = "schema-registry-failure-handler.backoff", defaultValue = "500ms")
    Duration backoff;

    @Override
    public Object decorateDeserialization(Uni<Object> deserialization, String topic, boolean isKey, String deserializer,
            byte[] data, Headers headers) {
        return deserialization
            .onFailure(SchemaRegistryFailureHandler::isRegistryUnavailable).retry().withBackOff(backoff).atMost(retries)
            .onFailure(failure -> !isRegistryUnavailable(failure)).recoverWithItem(failure -> {
                DeserializationFailureHandler.addFailureDetailsToHeaders(deserializer, topic, isKey, headers, data, failure);
                return null;
            })
            .await().indefinitely();
    }

    static boolean isRegistryUnavailable(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof IOException) {
                return true;
            }
            if (t instanceof ApiException api && api.getResponseStatusCode() >= 500) {
                return true;
            }
        }
        return false;
    }
}
