# From No Validation to "Parse, Don't Validate"

A short tutorial in 15 steps. It retells how input validation grew in a Quarkus application with a
hexagonal architecture: from receivers that passed raw input straight into the core, to one pattern
used at every inbound boundary, Kafka and HTTP alike.

Each step is a small Markdown file that builds on the previous one and takes about five minutes to
read. The code is given as snippets, not as a runnable project. They are written to be copied and
adapted for a similar application, so the imports that matter are shown and unrelated code is left
out.

## Who it is for

A Java developer who knows records and a little Quarkus, but not this project. Sealed interfaces,
pattern-matching `switch` and Jakarta Bean Validation are introduced as they are needed.

## The running example

A supermarket keeps an inventory of products.

- **Kafka:** suppliers announce **fruit deliveries** on the topic `fruit-deliveries`. A delivery
  names a product and a quantity, and the inventory goes up by that quantity.
- **HTTP:** an administrator **orders fruit** from a supplier, via a JSON endpoint
  (`POST /api/products/order-fruits`) and via an HTML form.

The application has six more commodities (vegetables, dairy, …) and a multi-item purchase. They are
mentioned only where they add something new.

The architecture has three parts that matter here:

- **Inbound adapters** (*receivers*): a Kafka consumer or a REST resource. They receive untrusted
  input.
- **The core:** use cases (*handlers*) and domain types.
- **Outbound adapters:** the database, the supplier's REST API.

## The layers you will meet

Bad input is not one thing. By the end of the tutorial, each kind of problem is handled at its own
layer:

| Layer | Example | Handled in |
|---|---|---|
| Transport | invalid JSON, a tombstone, the database is down | Kafka failure strategy, JAX-RS exception mappers |
| Structure | a missing field, `"quantity": "abc"` | the wire-format DTO |
| Domain constraints | a blank name, a quantity of `-5` | the domain record's `parse()` |
| Business rules | not enough stock | the use case in the core |

## Steps

**Part 1: Kafka receivers**

1. [No validation](01-no-validation.md): the starting point
2. [A throwing constructor](02-throwing-constructor.md): no invalid `FruitDelivery` can exist
3. [`Optional` parse](03-optional-parse.md): a way in that doesn't throw
4. [A sealed parse result](04-sealed-parse-result.md): parse, don't validate
5. [Bean Validation](05-bean-validation.md): constraints as annotations, declared once
6. [Enforcing `parse()`](06-enforcing-parse.md): an architecture test instead of `@Deprecated`
7. [Broken messages](07-broken-messages.md): a dead-letter topic for what can't be read
8. [Transient failures](08-transient-failures.md): retry, then stop

**Part 2: HTTP receivers**

9. [Declarative `@Valid`](09-http-declarative-valid.md): the obvious first attempt
10. [The same `parse()`](10-http-same-parse.md): one mechanism for both boundaries
11. [JSON structure errors](11-json-structure-errors.md): the layer below the domain
12. [HTML form text](12-html-form-text.md): a quantity that arrives as text
13. [Multi-item purchase](13-multi-item-purchase.md): all or nothing
14. [Business rules](14-business-rules.md): where validation ends
15. [Recap](15-recap.md): the final picture

The reference for the finished mechanism is
[`docs/architecture/validation.md`](../../architecture/validation.md). This tutorial tells how we
got there; the reference explains the result. Steps link to its *Part 2* sections instead of
repeating them.
