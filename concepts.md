# Architectural concepts

> The general architecture (Triptych roles, module-per-technology, rules, Kafka conventions) is defined in
> [TTA](https://github.com/svene/2026-12-06_tta), see its [architecture](https://github.com/svene/2026-12-06_tta/blob/main/docs/architecture/README.md). This file
> keeps the demo's view of it, including the supermarket-specific flows.

This document explains the conceptual decisions behind
`quarkus-hexagon-demo-mm-per-tech` and what makes it a useful proof of concept.

---

## Concepts / Aspects

- Hexagonal architecture in the Triptych variant.
- Single maven module for core
- One maven module per [inbound|outbound]-technology combination. E.g.: inbound-kafka, outbound-webservice
- Other modules which are not part of the system but needed to run the demo are named 'external-*'. Note \
that they are NOT part of the system.

## Pros

- The usage of maven modules per hexagonal-technology makes it possible to prevent hexagonal architecture violations at compile time. \
  Therefore usage of archunit is not nessary.
- The number of modules does not explode: two for hexagonal architecture (inbound and outbound) and technology combination. 

## Cons

- It does not prevent cross feature access violations. Needs archunit for this. 

## Recommendation

This approach can be used for small to large sized and complex projects but especially when 
they have a variety of technologies in use.

## Other remarks

This project uses the Triptych naming conventions (API,SPI,Receiver,Service) as opposed to the
ports and adapters naming conventions - with one deliberate deviation: there are no `*API` interfaces;
receivers call the `*Handler` classes directly (see "Why inbound ports have no interface" below).

## Goal

Show that **hexagonal architecture** (also called Ports & Adapters) maps cleanly
onto a real Quarkus multi-module Maven project, and that **one module per adapter
technology** is a practical and scalable way to slice those modules.

The domain is a supermarket inventory system intentionally kept simple so the
architecture is the thing worth studying, not the business rules.

---

## Hexagonal architecture in one paragraph

The core of the application (domain model + use cases) lives in isolation. It
defines two kinds of contracts:

- **Inbound ports** — the use cases that *callers* invoke to drive the
  application (REST endpoints, Kafka consumers, schedulers). Here: the public
  methods of a `*Handler` class, not a separate interface.
- **Outbound ports (SPI)** — interfaces that the application *calls* to reach
  outside infrastructure (databases, messaging brokers, remote APIs).

Adapters sit at the boundary. An inbound adapter translates an external event
(HTTP request, Kafka message, timer tick) into a call on a Handler. An
outbound adapter implements an SPI interface using a concrete technology
(Hibernate, MongoDB, MicroProfile REST Client, CXF).

The core never imports anything from an adapter. Adapters know about core but
not about each other.

---

## Naming conventions

| Layer | Java naming | Example |
|---|---|---|
| Inbound port + use-case implementation | `*Handler` | `FruitsHandler`, `PurchaseHandler` |
| Outbound port | `*SPI` | `FruitSupplierSPI`, `InventoryRepositorySPI` |
| Inbound adapter | `*Receiver` | `FruitDeliveryReceiver`, `ProductApiReceiver` |
| Outbound adapter | `*Service` | `FruitSupplierService`, `InventoryService` |

### Why inbound ports have no interface

Outbound ports (`*SPI`) are essential: they invert the dependency, so `core` can
call Postgres, Kafka or MongoDB without depending on any of them. Inbound ports
invert nothing - a receiver depends on `core` whether it injects an interface or
the Handler class itself. Every former `*API` interface had exactly one
implementation, and tests always drive a receiver against the real Handler (and
Quarkus' `@InjectMock`/`@InjectSpy` work on classes anyway), so the interfaces
were ceremony without variation. Receivers therefore inject Handlers directly.

The convention that replaces them: **a Handler's public methods are exactly its
inbound port** - anything else is private.

Receivers must not bypass a Handler by injecting an SPI. The module graph cannot
prevent this (SPIs live in `core`, which every inbound module depends on - only the
`*Service` implementations are out of reach), so `ArchitectureTest`
(`inbound_adapters_do_not_use_spis`) enforces it.

---

## Module-per-technology, not module-per-domain

The key architectural decision in this project is the module cut.

**Alternative: one module per domain concept.** You could have a
`fruits`, `beverages`, `vegetables` module, each
containing everything related to that product type: the REST client, the Kafka
receiver, the database entity. This is intuitive at first. But as the number of
product categories grows (7 here, hundreds in a real system), the number of
modules explodes — and every module does the same thing, just for a different
noun.

**Chosen approach: one module per technology.** `outbound-httpclient`
handles *all* REST-client suppliers (fruits, vegetables, dairy). Adding a new
REST-based supplier means adding one class to an existing module and wiring one
Kafka channel. No new module, no new pom.xml, no new Maven dependency.

The benefits:

- **Coherence**: all code for "how to call a REST API" lives together. If the
  REST client configuration changes, there is exactly one place to change it.
- **Bounded blast radius**: a CXF upgrade affects only
  `outbound-webservice`. Everything else is untouched.
- **Reuse of technology configuration**: the Hibernate entity scanning, the CXF
  bus setup, the Kafka serializer — each configured once, used for all products.
- **Predictable growth**: adding a 10th product type adds at most one class per
  adapter module (the handler, the receiver, the SPI implementation). Adding a
  new adapter technology adds exactly one new module.

---

## The core module

`core` is plain Java + CDI. No Quarkus extensions, no framework annotations
beyond `@ApplicationScoped` and `@Inject`. This is deliberate: the domain logic
must not depend on infrastructure choices, and must be testable without a
container.

All use cases (Handlers) and all infrastructure contracts (SPI) are declared
here. Outbound adapter modules implement SPIs; inbound adapters call Handlers.

---

## External system stubs

The `external-*` modules simulate external systems that in production would be
separate services. They run inside the same Quarkus process in dev and test —
made possible by Quarkus Dev Services and the fact that all Kafka topics are
shared inside the same Redpanda container.

**Deliberate decoupling:** stubs share no Java types with the adapters that call
them. The contract is the wire protocol:

- REST stubs: same HTTP path and JSON structure.
- SOAP stubs: same WSDL `targetNamespace` and operation name. The SEI interface
  is duplicated — one copy in `outbound-webservice`, one in
  `external-outbound-soap`. That is intentional: in production
  the stub would not exist in the same JVM at all.
- Kafka stubs: same topic name and JSON message structure.

---

## Kafka channel naming: the `-out` suffix

When a Quarkus application has both an `@Incoming("foo")` consumer **and** an
`@Channel("foo") Emitter` for the same Kafka topic, SmallRye Reactive Messaging
requires they be declared as separate channels. The convention used here is:

- `foo` — the `@Incoming` consumer channel name (matches the Kafka topic name)
- `foo-out` — the `@Channel` / outgoing emitter channel name (mapped to the same
  Kafka topic via `mp.messaging.outgoing.foo-out.topic=foo`)

This applies to all stub emitters (`fruit-deliveries-out`,
`vegetables-deliveries-out`, etc.) and to the non-food order channel
(`nonfood-orders-out`).

---

## Kafka-based supplier (non-food) vs. REST/SOAP suppliers

Fruits, vegetables, and dairy use synchronous REST. Beverages, meat, and bakery
use synchronous SOAP. Both return immediately after the order is placed; the
delivery arrives later on a Kafka topic.

The non-food supplier uses a fully asynchronous Kafka round-trip:

```
app → nonfood-orders (Kafka) → NonFoodSupplierStub
NonFoodSupplierStub → nonfood-deliveries (Kafka) → NonFoodDeliveryReceiver → InventoryHandler
```

This illustrates that the same hexagonal boundary works regardless of whether the
outbound call is synchronous (REST/SOAP) or asynchronous (Kafka). The
`NonFoodSupplierSPI` interface in core is identical in shape to
`FruitSupplierSPI` — the asynchrony is entirely hidden inside the adapter.

---

## Audit log and the single-responsibility rule

Only `core` writes to the audit log. Inbound adapters (Kafka receivers, REST
endpoints) never call `AuditLogSPI` directly — they call a Handler method, and the
handler logs inside its own boundary. This ensures the audit trail reflects
**what the application decided to do**, not the raw events it received.

---

## Customer checkout: external stub → Kafka → inbound adapter

The customer purchase flow demonstrates the full event-driven path:

```
CashpointStub (scheduler) → cashpoint-cart-events (Kafka) → CashpointReceiver → CartHandler
```

`CashpointStub` lives in `external-inbound-kafka`. Like the supplier stubs it is not part of
the hexagonal architecture — it simulates the checkout systems of the physical stores and emits a
Kafka message whenever a customer takes a product into the cart, and when they pay. Per store a `StoreSimulation` models its customers: they
arrive along a rush-hour curve, shop and queue for one of the store's tills; the tills limit how many
customers pay per minute, so a bigger store with more tills sells more. At the rush hour more customers arrive
than the tills serve, the queue grows until the store is full (its capacity), and who arrives then turns
away - a lost sale. For each customer who comes in, the stub calls
`GET /api/locations/{id}/products` via a MicroProfile REST Client to discover what the store has in
stock, and fills a basket from those products (4-15 of them, with the quantities the customer wants). The
picks are spread over the customer's shopping time, one `ITEM_PICKED` each; paying at the till is the cart's
`CART_CHECKED_OUT`. Keyed by cart id, so a cart's picks arrive before its checkout. Capacity and tills are
configuration of the stub (`cashpoint-stub.*`), not domain data: the app sees the carts, and the occupancy
reports below.

`CashpointReceiver` in `inbound-kafka` is the actual inbound adapter: it receives the Kafka
message and calls `CartHandler`, exactly as a Kafka delivery receiver calls `InventoryHandler`.

**Stock is reserved as it goes into the cart.** Only one customer at a time can take apples from the shelf:
whoever comes first gets them, the next one gets what is left. `CartHandler.pick` models exactly that with
the stock row's lock - it reserves `min(wanted, available + already in this cart)` and takes it off the
available amount at once, so everything that reads the stock (the pages, the reorder trigger, the stub's own
read) sees reserved units as gone. A pick is never rejected, only capped; it *sets* the cart's quantity, so
a redelivered pick changes nothing. What the customer wanted is recorded as demand - "wanted 5, got 3" is
lost demand the reorder levels learn from. The checkout sells what the cart holds and cannot fail on stock;
a cart is checked out once, so a redelivered checkout sells nothing twice. Store carts don't expire: what is
picked is bought. On `/locations` each location shows what its open carts hold - in a store mostly the carts
of the customers queuing for a till, so the reserved stock piles up where the tills are the bottleneck.

The online shop uses the same `CartHandler`: each quantity field reserves as the customer leaves it, and they
see at once what they got ("only 3 available"). The cart lives on the server, the browser only keeps its id in a
cookie. Unlike a store cart, an online cart is often abandoned, so it expires: left alone longer than the
reservation time (`cart.online.reservation-time`, 15 min - no pick, no typing), `CartExpiryReceiver` puts its
reservations back into stock, and the open page shows the fields empty again with a note.

## Store occupancy: a snapshot topic, and tills behind an outbound port

The same checkout systems also report each store's occupancy (customers inside and the capacity, queuing
for a till, busy/open tills, paid and turned away in the last demo day) on the `store-occupancy` topic, every 5 s per store, keyed by store id. Unlike every
other topic, these messages are **state snapshots, not events**: only the latest per store counts.
`OccupancyHandler.record` stores a report only if it is newer than the stored one (one upsert), so a
redelivered or overtaken message changes nothing - no inbox needed, not even with two pods. A keyed
snapshot topic is what Kafka's log compaction (`cleanup.policy=compact`) is made for; the demo does not
configure it. The app shows the occupancy on `/locations`, and acts on it: it opens and closes the tills.

Opening a till is the store's only means against turning customers away: the demand stays the same, but
more of it gets served before the store fills up. A till also costs staff, so an idle one should close
again. The app decides this itself, like it reorders stock by itself: every stored report fires
`OccupancyChanged`, `AutoTillsReceiver` (inbound-event) hands it to `AutoTillsHandler`, and the pure
function `TillPolicy` judges the report - one till more when more customers queue than tills are open (or
the store is full and every till busy), one less when nobody queues and two tills are free. After a change
the store gets a 10 s cooldown, so the change shows its effect before it is judged again. The tills belong
to the external checkout systems, so the change goes through the hexagon like any other outbound call:
`CheckoutSystemSPI` → `CheckoutSystemService` (REST client) → the stub's `PUT
/cashpoint-stub/stores/{id}/tills`. The app learns the result the way it learns everything about the
stores - from the next occupancy report, which the stub sends right after the change. It is the first
loop in the demo that closes over an external system: a report leads to a command to the same system,
whose next report shows the effect.

To show that effect as a trend, not only as the current numbers, every stored report is also appended to
a history (`store_occupancy_history`, the last 30 min per store), and `/locations` draws the last 10 min
per store as two small charts: inside vs. capacity, and queue, paid, turned away and open tills. In flow
terms: work in progress (the queue), throughput (paid) and lost demand (turned away) side by side - the
till is the bottleneck, and the charts show whether opening one raises the throughput or only shortens
the queue. The history stays idempotent like the snapshot: its key is (store, measuredAt), so a
redelivered report adds no row. The throughput comes from the checkout system's report (`paid` in the
last demo day), not from counting purchases in the app: a current value can be repeated or lost without
harm, and with two pods each pod only sees its own partitions.

The sales themselves - the input to that flow - show next to the restocking they trigger: every completed
purchase (each store cart checked out with anything in it, and each online checkout that was not rejected) is
stored with its number of products and units (table `purchase`, the last 30 min per location), and each
location's section on `/locations` lists its latest 10 above its requests to the DC. Unlike the occupancy
history these are events, not snapshots; a redelivered checkout still adds no second row, since a cart is
checked out once (the checked-out cart is kept for 30 min to recognize it).

`PurchaseHandler` is also reachable directly via the REST endpoint (`/api/products/purchase`), which
bypasses Kafka entirely and is what tests and tooling use to drive a purchase synchronously.

The `/shop` HTML page reaches the same port for a different reason: it is not a simulation at all,
but the actual online-shopping channel — a customer who is not physically in the store, buying
through a browser instead of a till. Like the cashpoint it goes through `CartHandler` (see above), which hands
a checked-out cart to `PurchaseHandler`; the next section shows how one port serves all these callers without
knowing which one it is.

---

## One inbound port, multiple adapters

`PurchaseHandler` is a good example of how a single inbound port can be driven by more than one adapter
without any change to the core:

| Adapter | Technology | Use case |
|---|---|---|
| `CashpointReceiver` | Kafka (`cashpoint-cart-events`) | Physical cashpoint: the store's checkout system reports each pick into a cart and the payment at the till |
| `ShopReceiver` | HTML (`POST /shop/cart/pick`, `POST /shop/checkout`) | Online shop: each quantity field reserves as the customer leaves it, Purchase sells the cart |
| `ProductApiReceiver` | REST (`POST /api/products/purchase`) | Any script or external frontend submitting a purchase directly |

All three adapters translate a different external event into a completed purchase recorded by the same
`PurchaseHandler`: `checkout()` for the JSON API's one-shot purchase; the cashpoint and the shop go through
`CartHandler`, whose checkout hands the cart's reserved lines to `PurchaseHandler.record()`.
The core is unaware of how the purchase arrived. Adding a fourth channel — say a mobile push
notification or a voice assistant — would mean adding one more adapter class with zero changes to
`PurchaseHandler`.

This is the central promise of hexagonal architecture: the application core defines *what* can happen;
adapters decide *how* it is triggered.

---

## External stub modules: technology-per-module, product-type-per-package

The four `external-*` modules simulate external systems that would be separate
services in production. They are **not part of the hexagonal architecture** of
the application — they sit entirely outside its boundary.

**Module cut — by direction and technology.** Modules are named
`external-outbound-<tech>` for systems the application calls outbound
(suppliers), and `external-inbound-<tech>` for systems that drive the
application inbound (cashpoint). Within each direction, one module per
technology keeps the total module count low.

| Module | Technology | Stubs inside |
|---|---|---|
| `external-outbound-rest` | JAX-RS endpoints + Kafka producer | Fruit, Vegetable, Dairy suppliers |
| `external-outbound-soap` | CXF SOAP endpoints + Kafka producer | Beverage, Meat, Bakery suppliers |
| `external-outbound-kafka` | Kafka consumer + producer | Non-food supplier |
| `external-inbound-kafka` | Quarkus Scheduler + Kafka producer | Customer checkout (cashpoint) |

**Package structure — by product type, no sharing.** Within each module,
every product type lives in its own sub-package
(`external.rest.fruit`, `external.rest.vegetable`, `external.rest.dairy`, …).
Types such as `DeliveryMessage` and `OrderRequest` that have the same shape
are deliberately duplicated rather than shared. The reason: in reality each
supplier is a completely independent system that knows nothing about the
others. Sharing a class would falsely imply a common contract between systems
that have no relationship. A future change to one supplier's message format
must not affect any other supplier — isolation at the package level enforces
that.

**Package root.** The package root is `org.svenehrke.triptychdemo.external.*`,
not `…adapter.external.*`. The word "adapter" is reserved for modules that
implement or consume a hexagonal port; these stubs do neither.

---

## HTML interface vs. JSON API

There are two HTML pages, each aimed at a different kind of user, sharing the
same core ports:

- **`/admin`** — supermarket staff: inventory view, supplier ordering forms
  grouped by technology in tabs. The audit log, backed by `AuditLogHandler`, has a page of
  its own (`/audit-log`, reloaded with a Refresh button).
- **`/shop`** — customers: a cart over `CartHandler` - each quantity field reserves as
  it is left, Purchase sells the cart - plus a dev-only "Randomize" button that fills
  in random quantities (each reserved like a typed one) so testers don't have to
  type values by hand; purchasing stays a user action.

Both pages are thin receivers in `inbound-http-html`; neither contains business
logic, they only translate form submissions into calls on core Handlers. They
don't render HTML either: they return view models as `{route, vm}` JSON, and the
browser renders them with hono/html templates (`hx-hono.js`, an htmx extension).

The JSON API at `/api/products` serves a different purpose: it is aimed at
tests and development tooling. During development of backend functionality —
new handlers, new adapters, new Kafka flows — it is faster to drive the system
through HTTP calls in a unit or integration test than to open a browser. The
flow tests in `app-server` use this API exclusively for that reason.

The JSON API also provides a natural integration point if someone wants to
build a separate frontend using Angular, React, or another framework. That
frontend would be a completely separate project consuming the API; it is not
part of this system and would not live in this repository.

---

## What this POC does not show

- **Authentication / authorization** — out of scope.
- **Schema evolution / Avro** — Kafka messages use plain JSON for simplicity.
- **Production deployment** — no Kubernetes manifests; Dev Services handles
  infrastructure for dev and test.
- **Native build** — no `quarkus.package.type=native` configuration.

These are all compatible with the architecture but would add noise without
illuminating the hexagonal structure.
