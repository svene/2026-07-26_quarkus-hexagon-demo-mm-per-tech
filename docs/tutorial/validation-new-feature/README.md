# Validation for a New Feature

What to do about input validation when you add a feature to this application. It describes the
current state only. How we got here is told in [`../validation-history/`](../validation-history/README.md),
and the reasons behind each decision are in *Part 2* of
[`docs/architecture/validation.md`](../../architecture/validation.md).

The running example is a new commodity, **flowers**: suppliers announce `FlowerDelivery`s on a Kafka
topic, and an administrator places `FlowerOrder`s via the JSON API and an HTML form. Copy the
existing fruit classes and rename; the snippets below show what matters.

## The rule in one sentence

Untrusted input enters the core only through `Xxx.parse(...)`, which returns either a valid `Xxx` or
a `ParsedXxx.Invalid`. The receiver `switch`es over the result; only the invalid branch differs by
boundary.

## 1. Core: the domain record and its parse result

Two files in `core`, package `feature.flower` (or `cross.<concern>` for a cross-cutting feature).

`ParsedFlowerOrder.java`: it must be a separate top-level file, not nested in the record.

```java
public sealed interface ParsedFlowerOrder permits FlowerOrder, ParsedFlowerOrder.Invalid {
    record Invalid(Set<ConstraintViolation<FlowerOrder>> violations) implements ParsedFlowerOrder {}
}
```

`FlowerOrder.java`: the constraints are annotations on the record components, declared exactly once.

```java
public record FlowerOrder(@NotBlank String productName, @Min(1) @Max(2000) int quantity) implements ParsedFlowerOrder {

    private static final Constructor<FlowerOrder> CANONICAL_CONSTRUCTOR = declaredConstructor(FlowerOrder.class, String.class, int.class);

    /** For trusted data only - throws on a violation. Untrusted input uses parse(); enforced by ArchitectureTest. */
    public FlowerOrder {
        Set<ConstraintViolation<FlowerOrder>> violations = validate(productName, quantity);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException(violations.iterator().next().getMessage());
        }
    }

    public static ParsedFlowerOrder parse(String productName, int quantity) {
        Set<ConstraintViolation<FlowerOrder>> violations = validate(productName, quantity);
        return violations.isEmpty()
            ? new FlowerOrder(productName, quantity)
            : new ParsedFlowerOrder.Invalid(violations);
    }

    private static Set<ConstraintViolation<FlowerOrder>> validate(String productName, int quantity) {
        return validateParameters(CANONICAL_CONSTRUCTOR, productName, quantity);
    }
}
```

`declaredConstructor`/`validateParameters` come from `ConstructorValidation` (`core`,
`cross.validation`). If you change the components, update the parameter types in
`declaredConstructor(...)` too; it fails at class load if they don't match.

Variants:

- **Text input** (an HTML form field): add a never-invoked `private FlowerOrder(String, String)`
  constructor with `@NotBlank @Pattern(regexp = "\\s*([+-]?\\d{1,9}\\s*)?", message = "must be a number")`
  on the quantity, and a `parse(String, String)` overload that validates against it and then
  delegates to `parse(String, int)`. Copy both from `FruitOrder`.
- **A list of items, all or nothing:** parse each item, then an aggregate `parse(List<ParsedItem>)`
  that is valid only if every item is. Copy `Purchase`/`PurchaseItem`.
- **Other component types** work the same way, e.g. `@NotNull Replenished location` in `StockRequest`.

## 2. Core: handlers and SPIs take the domain type

```java
public void order(FlowerOrder flowerOrder) { ... }                // FlowersHandler
void placeOrder(FlowerOrder flowerOrder);                          // FlowerSupplierSPI
```

Never `(String productName, int quantity)`. Only the outbound adapter unpacks the record, at the
last step, into its own wire type.

Checks that depend on current state (enough stock, a request still pending) are **not**
validation. Decide them in the handler, after `parse()`, and return a sealed outcome such as
`PurchaseOutcome` = `Completed | Rejected(...)`. HTTP answers those with `409`, not `400`.

## 3. Receivers: one per boundary

Every receiver first audit-logs `"<Receiver>: …_RECEIVED"` with the raw input (HTTP: only for
state-changing `POST`s), then parses.

### Kafka (`inbound-kafka`)

A raw message record (`RawFlowerDelivery(String productName, int quantity)`) and a receiver:

```java
@Incoming("flower-deliveries")
@RunOnVirtualThread
@Retry(maxRetries = 3, delay = 1, delayUnit = ChronoUnit.SECONDS, abortOn = UnprocessableMessageException.class)
public void receive(RawFlowerDelivery message) {
    logReceived(message);   // FLOWER_DELIVERY_RECEIVED; a tombstone is logged as "null payload (tombstone)"
    validated(message).ifPresent(inventoryHandler::updateFlowerAmount);
}

private Optional<FlowerDelivery> validated(RawFlowerDelivery message) {
    if (message == null) throw new UnprocessableMessageException("null payload (tombstone)");   // -> DLQ
    return switch (FlowerDelivery.parse(message.productName(), message.quantity())) {
        case ParsedFlowerDelivery.Invalid invalid -> {
            auditLog.log("FlowerDeliveryReceiver: INVALID", "%s, %d: %s".formatted(...));
            yield Optional.empty();   // nobody to reject to: log and keep consuming
        }
        case FlowerDelivery delivery -> Optional.of(delivery);
    };
}
```

In `app-server/src/main/resources/application.properties`, copy the `fruit-deliveries` block. These
lines are the validation-relevant ones:

```properties
mp.messaging.incoming.flower-deliveries.fail-on-deserialization-failure=false
mp.messaging.incoming.flower-deliveries.failure-strategy=dead-letter-or-fail-stop
mp.messaging.incoming.flower-deliveries.dead-letter-queue.topic=flower-deliveries-dlq
mp.messaging.incoming.flower-deliveries.dead-letter-queue.value.serializer=io.quarkus.kafka.client.serialization.ObjectMapperSerializer
```

Result: undeserializable messages and `UnprocessableMessageException`s go to the dead-letter topic,
other exceptions are retried and then stop the channel without committing.

**If the supplier sends Avro** (with a schema in the registry), copy the `bakery-deliveries` channel
instead. The receiver and its `parse()` stay exactly as above; only the message type (generated from
a copy of the supplier's schema, see `inbound-kafka/pom.xml`), the deserializer and the
configuration change. Keep `value-deserialization-failure-handler=schema-registry-failure-handler`:
without it, every message goes to the DLQ while the registry is down. The schema only checks
structure, so `@Min`/`@Max`/`@NotBlank` are still needed. Details: `validation.md`, "One channel
with Avro", and how it came about: steps [15](../validation-history/15-avro-schema.md) and
[16](../validation-history/16-registry-outage.md) of the history.

### JSON API (`inbound-http-jsonapi`)

A **bare** request record: no constraint annotations, no `@Valid`, boxed `Integer` so a missing
value stays `null`. It only checks its own structure:

```java
public record FlowerOrderRequest(String productName, Integer quantity) implements OrderRequest {
    public static List<String> structureErrors(FlowerOrderRequest request) {
        if (request == null) return List.of(BODY_REQUIRED);
        var errors = new ArrayList<String>();
        if (request.productName() == null) errors.add(PRODUCT_NAME_REQUIRED);
        if (request.quantity() == null) errors.add(QUANTITY_REQUIRED);
        return errors;
    }
}
```

The resource method:

```java
@POST
@Path("/order-flowers")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public Response orderFlowers(FlowerOrderRequest request) {
    logReceived("FLOWERS_ORDER_RECEIVED", request);
    var structureErrors = FlowerOrderRequest.structureErrors(request);
    if (!structureErrors.isEmpty()) return badRequest(structureErrors);
    return switch (FlowerOrder.parse(request.productName(), request.quantity())) {
        case ParsedFlowerOrder.Invalid invalid -> badRequest(messagesOf(invalid.violations()));
        case FlowerOrder order -> {
            flowersHandler.order(order);
            yield Response.noContent().build();
        }
    };
}
```

Added to `ProductApiReceiver`, it gets strict JSON reading and the deserialization-error mappers for
free. In a **new** resource class that accepts JSON bodies, add
`@CustomDeserialization(StrictJsonReader.class)` on the class and copy the two
`@ServerExceptionMapper` methods (they only work resource-local). Otherwise `"5"` is silently
accepted as `5`, and bad JSON returns Quarkus's default error body instead of a JSON array.

### HTML form (`inbound-http-html`)

Take the quantity as `String` (an `int` `@FormParam` fails before your method runs) and use the text
overload of `parse`:

```java
public Response orderFlowers(@FormParam("productName") String productName,
                             @FormParam("quantity") String quantity) {
    logReceived("FLOWERS_ORDER_RECEIVED", productName, quantity);
    return switch (FlowerOrder.parse(productName, quantity)) {
        case ParsedFlowerOrder.Invalid invalid -> badRequest(invalid.violations());   // 400 orderErrors fragment
        case FlowerOrder order -> {
            flowersHandler.order(order);
            yield orderAccepted();   // 200 with empty body, not 204: clears a previous error
        }
    };
}
```

In the template, the form targets the error line below it with `hx-target="next .order-error"`.

## 4. Build

A module whose own classes use `jakarta.validation.*` declares `quarkus-hibernate-validator` in its
`pom.xml` (plain scope, not `test`). `core`, `inbound-http-jsonapi` and `inbound-http-html` already
do. A new module needs it too; don't rely on getting it transitively.

## 5. Tests

| What | Where | Copy from |
|---|---|---|
| `parse()` accepts and rejects; the constructor throws | `core` | `FruitOrderTest`, `FruitDeliveryTest`, `StockRequestTest` |
| JSON: `204`, `400` with exact messages, structure errors | `app-server` | `ProductApiReceiverTest` |
| HTML form: `400` fragment | `app-server` | `AdminReceiverTest` |
| Kafka: bad messages go to the DLQ, next one still processed | `app-server` | `KafkaMalformedMessageTest` (add the channel to `ProbeTopics`) |
| Kafka: transient failure is retried | `app-server` | `KafkaTransientFailureTest` |

Nothing to add to `ArchitectureTest`: `inbound_adapters_construct_domain_values_only_via_parse`
already fails the build if an inbound adapter calls `new FlowerOrder(...)`, and
`entry_points_run_on_virtual_threads` if you forget `@RunOnVirtualThread`.

## Checklist

- [ ] `Xxx` record with constraint annotations, implementing `ParsedXxx`
- [ ] `ParsedXxx` sealed interface with `Invalid(Set<ConstraintViolation<Xxx>>)`, own file
- [ ] `validate()` via `ConstructorValidation`, throwing constructor, `parse()`
- [ ] Text overload with `@Pattern` if the input comes from a form
- [ ] Handler and SPI methods take `Xxx`; state-dependent checks return a sealed outcome
- [ ] Receiver logs `…_RECEIVED` first, then `switch`es over `parse()`
- [ ] Kafka: `UnprocessableMessageException` for structural problems, `@Retry`, DLQ config
- [ ] JSON: bare request record with `structureErrors()`; strict reader + mappers on a new resource
- [ ] HTML: quantity as `String`, `400` fragment, `200` with empty body on success
- [ ] `quarkus-hibernate-validator` in any new module that uses `jakarta.validation`
- [ ] Tests for parse, each boundary's reject path, and the DLQ
- [ ] `docs/architecture/validation.md` updated if the feature adds a new kind of input
