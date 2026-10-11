package org.svenehrke.triptychdemo.cross.kafka;

import com.microsoft.kiota.ApiException;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;

class SchemaRegistryFailureHandlerTest {

	@Test
	void registry_unreachable_is_transient() {
		// The shape Apicurio throws when the registry is down (seen in the spike).
		var refused = new RuntimeException(new RuntimeException(new ExecutionException(new ConnectException("Connection refused"))));
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(refused)).isTrue();
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(new HttpTimeoutException("request timed out"))).isTrue();
	}

	@Test
	void registry_server_error_is_transient() {
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(apiException(503))).isTrue();
	}

	@Test
	void unknown_schema_id_is_permanent() {
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(apiException(404))).isFalse();
	}

	@Test
	void bytes_that_dont_decode_are_permanent() {
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(new IllegalStateException("artifact reference cannot be null"))).isFalse();
		assertThat(SchemaRegistryFailureHandler.isRegistryUnavailable(new SerializationException("malformed data"))).isFalse();
	}

	private static ApiException apiException(int status) {
		return new ApiException("registry answered " + status) {
			{
				setResponseStatusCode(status);
			}
		};
	}
}
