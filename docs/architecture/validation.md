# Input Validation

Moved to TTA: [Validation](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/validation/README.md) ("parse, don't validate"),
[Validation with Quarkus](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/validation/quarkus.md),
[Kafka with validation](https://github.com/svene/2026-12-06_tta/blob/main/docs/technologies/kafka/validation.md) (log and skip; Avro),
[HTTP JSON API with validation](https://github.com/svene/2026-12-06_tta/blob/main/docs/technologies/http-jsonapi/validation.md) (answer `400`),
[HTTP JSON view models with validation](https://github.com/svene/2026-12-06_tta/blob/main/docs/technologies/http-json-vm/validation.md) (the admin form's error fragment).
How it got here: the [tutorial](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/validation/tutorial/README.md); adding a feature: the
[new-feature guide](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/validation/new-feature.md).

## Demo-specific notes

- **Rollout status** and what to do when extending the pattern further: [`wip_validation.md`](wip_validation.md).
- **Where the Avro schema lives:** with the supplier, who owns it:
  `external-outbound-soap/src/main/resources/avro/DeliveryNotification.avsc`. The stub sends a `GenericRecord` built
  from it and registers it (`auto-register`). `inbound-kafka` copies the file at build time (`maven-resources-plugin`,
  `generate-sources`) and generates `DeliveryNotification` from the copy (`avro-maven-plugin`); there is no Maven
  dependency between the two modules.
- **The outbound side:** `FruitSupplierSPI.placeOrder(FruitOrder)` takes the parsed value; only the adapter
  (`FruitSupplierService` in `outbound-httpclient`) unpacks `productName`/`quantity`, to build the REST client's
  own `OrderRequest` wire type.
