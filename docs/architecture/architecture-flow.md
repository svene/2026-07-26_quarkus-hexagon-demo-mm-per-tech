# Architecture Flow Analysis

Flow analysis of the supermarket inventory system, starting from all Receiver classes and tracing through to their endpoints.

## Important: Original vs. Indirect Flows

**This document shows only flows with an original external source** (HTTP requests from users, form submissions, or API calls). It does NOT include flows triggered indirectly by other events (like Kafka delivery topics).

**Why?** All Kafka inbound delivery flows originate from HTTP order flows and are the response paths—documenting them separately would be redundant. The tree diagrams below show the complete end-to-end paths including where Kafka topics fit in the flow.

**For technical reference on Kafka topic cycles and integrations**, see `architecture-flow-kafka-reference.md`.

## Key Insight: Kafka Cycles

The system uses **Kafka as the integration point between internal ordering logic and external supplier stubs**. When an order is placed, it triggers a cycle:

1. HTTP request → Handler → Supplier Service → External Supplier Stub
2. Supplier Stub sends delivery notification → **Kafka topic**
3. Kafka Inbound Receiver → InventoryHandler → PostgreSQL inventory update

This creates bidirectional flows through Kafka topics, connecting request/response cycles that would otherwise be synchronous into event-driven asynchronous flows.

## HTTP Inbound Flows

### AdminReceiver (/admin) - HTML Forms → REST/SOAP/Kafka → Kafka Delivery Topics

`/` is a static landing page (`META-INF/resources/index.html` in inbound-http-html) with one link per audience:
`/admin`, `/locations`, `/shop` and `/audit-log`. The pages themselves have no nav and don't link to each other.

The HTML receivers don't render HTML: `GET /admin`, `GET /locations`, `GET /shop` and `GET /audit-log` return a static page shell, and every
view endpoint returns a JSON envelope `{route, vm}` (`UiResponse`) that the browser renders with the
hono/html templates in `hx-hono.js` (see `docs/architecture/browser-templating_wip.md`).

#### GET /admin - Admin Dashboard
```
AdminReceiver.shell()  → static shell (shells/admin.html), whose #app loads GET /admin/page
AdminReceiver.page()   → UiResponse(AdminPage, {catalog, locations, products, pendingRequests, supplierOrders})
├─ Catalog.PRODUCTS  (core: the products the order forms offer, by type)
├─ ProductsHandler.listAllLocations()  (as in GET /admin/inventory-fragment)
├─ ReplenishmentHandler.listPending()  (as in GET /admin/requests-fragment)
└─ PurchasingHandler.listOpen()  (as in GET /admin/supplier-orders-fragment)
```

#### GET /admin/inventory-fragment - Inventory Update
Fetched by `/admin` on every `inventoryChanged` event from `GET /inventory/events`; the browser morphs the rendered
product × location matrix (`hx-swap="innerMorph"`) into `#admin-inventory`, so new products appear and quantities
of rows that stay keep focus. Columns are the locations, DC first (`Locations.ALL`). Read-only: it is on the
*Inventory* tab, and manual restocking is on the *Manual restock* tab (`GET /admin/dc-inventory-fragment`).
```
AdminReceiver.inventoryFragment()   → UiResponse(AdminInventory, {locations, products})
└─ ProductsHandler.listAllLocations()   (one ProductStock per product, with its stock per location)
   └─ InventoryRepositorySPI.findAllLocations()
      └─ InventoryService (outbound-postgres)
         └─ PostgreSQL (StockTable.findAll(), table stock)
   └─ Sorted by name (case-insensitive), then type; sold-out products stay listed
```

#### GET /admin/dc-inventory-fragment - DC Inventory (Manual Restock)
Fetched by `/admin` on every `inventoryChanged` event, morphed into `#admin-dc-inventory` on the *Manual restock* tab
(next to the supplier order forms; refreshed while that tab is hidden, too). Same data as
`GET /admin/inventory-fragment`; the template renders only the DC column. Each row's *Restock DC* buttons post to the
`POST /admin/order-*` endpoint of its product type's supplier, so it restocks the DC - for what the automatic supplier
orders don't foresee.
```
AdminReceiver.dcInventoryFragment()   → UiResponse(AdminDcInventory, {locations, products})
└─ ProductsHandler.listAllLocations()   (as in GET /admin/inventory-fragment)
```

#### GET /admin/requests-fragment - Pending Requests
Fetched by `/admin` on every `inventoryChanged` event, morphed into `#admin-requests`.
```
AdminReceiver.requestsFragment()   → UiResponse(AdminRequests, {requests})
└─ ReplenishmentHandler.listPending()
   └─ ReplenishmentRepositorySPI.findPending()   (oldest first)
      └─ ReplenishmentService (outbound-postgres)
         └─ PostgreSQL (table replenishment_request)
```

#### GET /admin/supplier-orders-fragment - Open Supplier Orders
Fetched by `/admin` on every `inventoryChanged` event, morphed into `#admin-supplier-orders`. Read-only.
```
AdminReceiver.supplierOrdersFragment()   → UiResponse(AdminSupplierOrders, {supplierOrders})
└─ PurchasingHandler.listOpen()
   └─ SupplierOrderRepositorySPI.findOpen()   (oldest first)
      └─ SupplierOrderService (outbound-postgres)
         └─ PostgreSQL (table supplier_order)
```

#### POST /admin/requests/{id}/fulfil, /reject - Head Office Decides on a Pending Request
```
AdminReceiver.fulfilRequest(id) / rejectRequest(id)
├─ AuditLogHandler.log("FULFIL_RECEIVED" / "REJECT_RECEIVED")
└─ ReplenishmentHandler.fulfil(id) / reject(id)
   ├─ ReplenishmentRepositorySPI.fulfil(id) / reject(id)   (one transaction)
   │  └─ ReplenishmentService (outbound-postgres)
   │     └─ PostgreSQL: lock DC stock row, then the request (FOR UPDATE);
   │        fulfil ships what the DC has (ahead of older requests; IN_TRANSIT shipment), the rest stays PENDING;
   │        reject cancels what is outstanding
   ├─ AuditLogSPI.log("STOCK_SHIPPED" / "REQUEST_PENDING" / "REQUEST_CANCELLED")
   ├─ CarrierSPI.dispatch(shipment)   fulfil only, if anything was shipped
   └─ AsyncEvents.fire(ReplenishmentChanged(location))
   → 200 empty body, or 409 UiResponse(OrderErrors) if the request is no longer pending
```

#### POST /admin/reset - Reset Demo Data (dev)
The shell's *Reset demo data* button (`hx-confirm`, `hx-swap="none"`). Needed since Flyway keeps the data across
restarts. Not audit-logged on receipt: the reset clears the log.
```
AdminReceiver.reset()
└─ ResetHandler.reset()
   ├─ ResetRepositorySPI.deleteAll()   (one transaction)
   │  └─ ResetService (outbound-postgres)
   │     └─ PostgreSQL: DELETE shipment, replenishment_request, supplier_order, purchase, stock (sequences untouched)
   ├─ AuditLogSPI.clear()
   │  └─ AuditLogService (outbound-mongodb) → MongoDB: delete every audit entry
   ├─ AuditLogSPI.log("INVENTORY_RESET")
   └─ AsyncEvents.fire(InventoryReset)   (refreshes every page except /audit-log, which polls every 2 s instead)
      └─ DcSeedReceiver.onInventoryReset (@ObservesAsync) → seeds the now empty DC (see "Event: seeding the DC")
   → 200 empty body
```
Messages in flight: a late supplier delivery just adds to the DC, a late shipment arrival finds no shipment and is ignored.

#### POST /admin/order-fruits - HTML Form → REST Client → Kafka Delivery Topic
```
AdminReceiver.orderFruits()
├─ AuditLogHandler.log("FRUITS_ORDER_RECEIVED")
└─ FruitsHandler.order(productName, quantity)
   ├─ AuditLogSPI.log("FRUITS_ORDER_PROCESSING")
   │  └─ AuditLogService (outbound-mongodb)
   │     └─ MongoDB
   ├─ SupplierOrderRepositorySPI.open(…, MANUAL)   (recorded before sending: the delivery may arrive first)
   │  └─ SupplierOrderService (outbound-postgres) → PostgreSQL (table supplier_order)
   │  ── FruitsHandler.place(supplierOrder): the rest of this tree; automatic orders join here (Event: DcDemandChanged)
   ├─ FruitSupplierSPI.placeOrder()   (throws → SupplierOrderRepositorySPI.cancel(), audit "FRUITS_ORDER_CANCELLED")
   │  └─ FruitSupplierService (outbound-httpclient)
   │     └─ FruitSupplierClient (REST)
   │        └─ FruitSupplierStub (external-outbound-rest, same Quarkus instance)
   │           └─ Emitter → fruit-deliveries-out channel
   │              └─ Kafka Topic: fruit-deliveries
   │                 └─ FruitDeliveryReceiver (@Incoming("fruit-deliveries"))
   │                    ├─ AuditLogHandler.log("FRUIT_DELIVERY_RECEIVED")
   │                    └─ InventoryHandler.updateFruitAmount()
   │                       ├─ SupplierOrderRepositorySPI.receiveDelivery(…)   (every delivery goes to the DC; one transaction:
   │                       │  │                                                DC stock + close open orders oldest first)
   │                       │  └─ SupplierOrderService (outbound-postgres)
   │                       │     └─ PostgreSQL (tables stock, supplier_order)
   │                       ├─ AuditLogSPI.log("SUPPLIER_ORDER_DELIVERED")   (per order the delivery went to)
   │                       ├─ AuditLogSPI.log("FRUIT_INVENTORY_UPDATED")
   │                       └─ AsyncEvents.fire(DeliveredToDc)   (after the commit; decoupled from the delivery;
   │                          │                                                also refreshes the pages, see GET /inventory/events)
   │                          └─ DeliveryEventReceiver (inbound-event, @ObservesAsync)
   │                             ├─ AuditLogHandler.log("DELIVERED_TO_DC_RECEIVED")
   │                             └─ ReplenishmentHandler.fulfilPending(productName)
   │                                ├─ ReplenishmentRepositorySPI.allocate()   (shared among all pending requests, FairShare)
   │                                │  └─ ReplenishmentService (outbound-postgres) → PostgreSQL
   │                                └─ CarrierSPI.dispatch(shipment)   per share (see "Kafka: shipment-arrivals")
   ├─ AuditLogSPI.log("FRUITS_ORDER_PLACED")
   │  └─ AuditLogService (outbound-mongodb)
   │     └─ MongoDB
   └─ AsyncEvents.fire(SupplierOrdersChanged)   (refreshes /admin)
```

#### POST /admin/order-vegetables - HTML Form → REST Client → Kafka Delivery Topic
```
AdminReceiver.orderVegetables()
├─ AuditLogHandler.log("VEGETABLES_ORDER_RECEIVED")
└─ VegetablesHandler.order()
   ├─ AuditLogSPI.log("VEGETABLES_ORDER_PROCESSING")
   ├─ VegetablesSupplierService (outbound-httpclient)
   │  └─ REST → VegetablesSupplierStub
   │     └─ Kafka: vegetables-deliveries-out
   │        └─ Topic: vegetables-deliveries
   │           └─ VegetablesDeliveryReceiver
   │              └─ InventoryHandler.update()
   │                 └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("VEGETABLES_ORDER_PLACED")
```

#### POST /admin/order-dairy - HTML Form → REST Client → Kafka Delivery Topic
```
AdminReceiver.orderDairy()
├─ AuditLogHandler.log("DAIRY_ORDER_RECEIVED")
└─ DairyHandler.order()
   ├─ AuditLogSPI.log("DAIRY_ORDER_PROCESSING")
   ├─ DairySupplierService (outbound-httpclient)
   │  └─ REST → DairySupplierStub
   │     └─ Kafka: dairy-deliveries-out
   │        └─ Topic: dairy-deliveries
   │           └─ DairyDeliveryReceiver
   │              └─ InventoryHandler.update()
   │                 └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("DAIRY_ORDER_PLACED")
```

#### POST /admin/order-beverages - HTML Form → SOAP Client → Kafka Delivery Topic
```
AdminReceiver.orderBeverages()
├─ AuditLogHandler.log("BEVERAGES_ORDER_RECEIVED")
└─ BeveragesHandler.order()
   ├─ AuditLogSPI.log("BEVERAGES_ORDER_PROCESSING")
   ├─ BeverageSupplierService (outbound-webservice)
   │  └─ SOAP → BeverageSupplierStub
   │     └─ Kafka: beverages-deliveries-out
   │        └─ Topic: beverages-deliveries
   │           └─ BeveragesDeliveryReceiver
   │              └─ InventoryHandler.update()
   │                 └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("BEVERAGES_ORDER_PLACED")
```

#### POST /admin/order-meat - HTML Form → SOAP Client → Kafka Delivery Topic
```
AdminReceiver.orderMeat()
├─ AuditLogHandler.log("MEAT_ORDER_RECEIVED")
└─ MeatHandler.order()
   ├─ AuditLogSPI.log("MEAT_ORDER_PROCESSING")
   ├─ MeatSupplierService (outbound-webservice)
   │  └─ SOAP → MeatSupplierStub
   │     └─ Kafka: meat-deliveries-out
   │        └─ Topic: meat-deliveries
   │           └─ MeatDeliveryReceiver
   │              └─ InventoryHandler.update()
   │                 └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("MEAT_ORDER_PLACED")
```

#### POST /admin/order-bakery - HTML Form → SOAP Client → Kafka Delivery Topic
```
AdminReceiver.orderBakery()
├─ AuditLogHandler.log("BAKERY_ORDER_RECEIVED")
└─ BakeryHandler.order()
   ├─ AuditLogSPI.log("BAKERY_ORDER_PROCESSING")
   ├─ BakerySupplierService (outbound-webservice)
   │  └─ SOAP → BakerySupplierStub
   │     └─ Kafka: bakery-deliveries-out
   │        └─ Topic: bakery-deliveries (Avro, schema registry)
   │           └─ BakeryDeliveryReceiver
   │              └─ InventoryHandler.update()
   │                 └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("BAKERY_ORDER_PLACED")
```

#### POST /admin/order-nonfood - HTML Form → Kafka Order Topic → Kafka Delivery Topic
```
AdminReceiver.orderNonFood()
├─ AuditLogHandler.log("NONFOOD_ORDER_RECEIVED")
└─ NonFoodHandler.order()
   ├─ AuditLogSPI.log("NONFOOD_ORDER_PROCESSING")
   ├─ NonFoodSupplierService (outbound-kafka)
   │  └─ Emitter → nonfood-orders-out channel
   │     └─ Topic: nonfood-orders
   │        └─ NonFoodSupplierStub (@Incoming("nonfood-orders"))
   │           (external-outbound-kafka - reads orders from Kafka)
   │           └─ Emitter → nonfood-deliveries-out channel
   │              └─ Topic: nonfood-deliveries
   │                 └─ NonFoodDeliveryReceiver
   │                    └─ InventoryHandler.update()
   │                       └─ InventoryService (PostgreSQL)
   └─ AuditLogSPI.log("NON_FOOD_ORDER_PLACED")
```

### ShopReceiver (/shop) - HTML Forms → PostgreSQL/MongoDB

#### GET /shop - Shop Catalog
The cart lives on the server; the browser keeps only its id, in the `shop-cart` cookie (HttpOnly, path `/shop`), handed
out by the shell - so the first picks (e.g. several at once from Randomize) all go into one cart.
```
ShopReceiver.shell(cookie)  → static shell (shells/shop.html), whose #app loads GET /shop/page; Set-Cookie shop-cart if none
ShopReceiver.page(cookie)   → UiResponse(ShopPage, {shop: {products, expired}})
├─ CartHandler.cart(ONLINE, cartId)   (status and lines of the customer's cart, if any)
│  └─ CartRepositorySPI.find() → CartService (outbound-postgres) → PostgreSQL (cart, cart_line)
└─ ProductsHandler.listAll(ONLINE)   (the shop sells the online FC's stock)
   └─ InventoryRepositorySPI.findAll(ONLINE)
      └─ InventoryService (outbound-postgres)
         └─ PostgreSQL
   └─ per product: available = left + what this cart holds, quantity = what it holds, hint if it got less than
      wanted; listed if available > 0 or in the cart; sorted by name. expired: the cart is EXPIRED
```

#### GET /shop/inventory-fragment - Inventory Fragment
Fetched by `/shop` on every `inventoryChanged` event - from `GET /inventory/events`, and the one each pick's response
triggers; the browser morphs the rendered products section (`hx-swap="innerMorph"`) into `#shop-products`, so new
products appear, sold-out ones disappear. Every quantity input carries an explicit `value` (the cart's quantity, `""`
if none): the morph sets it unless the input has the focus, so a field being typed in keeps its input, and an expired
cart's fields are emptied.
```
ShopReceiver.inventoryFragment(cookie)   → UiResponse(ShopProducts, {products, expired})   (as GET /shop/page)
```

#### POST /shop/cart/pick - Leaving a Quantity Field (reserves)
```
ShopReceiver.pick(cookie, productName, quantity)   (hx-sync #shop-cart: queue all - before a checkout clicked meanwhile)
├─ AuditLogHandler.log("PICK_RECEIVED")
├─ blank → 0; Pick.parse(cartId, productName, text) invalid → AuditLogHandler.log("INVALID") → 400, nothing reserved
├─ CartHandler.pick(ONLINE, pick)   (as for a store, see Kafka: cashpoint-cart-events: capped at what is there,
│                                    demand recorded, StockChanged if the reservation changed)
├─ PickResult.CartClosed (checked out, or expired while typing) → CartHandler.pick() into a new cart id
└─ 204, HX-Trigger: inventoryChanged (→ GET /shop/inventory-fragment, after this pick's commit), Set-Cookie if a new cart
```

#### POST /shop/cart/touch - Typing (keeps the cart alive)
```
ShopReceiver.touch(cookie)   (hx-trigger "input throttle:60s" on the products table)
└─ CartHandler.touch(ONLINE, cartId) → CartRepositorySPI.touch() → an open cart marked active now → 204
```

#### GET /inventory/events - Inventory Change Stream (SSE)
Served by `InventoryEventsReceiver` (`/inventory`) and opened once by the shop, admin and locations shells
(`hx-sse:connect`, outside `#app`, so a re-render of the page keeps it). Replaces the former 3 s polling: each event
makes `/shop` re-fetch `GET /shop/inventory-fragment`, `/admin` re-fetch `GET /admin/inventory-fragment`,
`GET /admin/dc-inventory-fragment` and `GET /admin/requests-fragment`, and each section of `/locations` re-fetches `GET /locations/{id}/inventory-fragment`. The event
carries no location: every page refreshes on every change (the core events do carry one, for filtering later).
```
InventoryEventsReceiver.events()   → text/event-stream, never ends
├─ event: inventoryChanged   (once on (re)connect, so nothing missed while disconnected)
├─ InventoryEventBroadcaster.events()   (inbound-http-html, JDK Flow.Publisher fed by @ObservesAsync InventoryEvent)
│  └─ event: inventoryChanged per InventoryEvent, fired by core via AsyncEvents (fireAsync, on a virtual thread) after a committed change:
│     ├─ DeliveredToDc          ← InventoryHandler.update*Amount()   (every Kafka delivery)
│     ├─ StockChanged           ← PurchaseHandler.checkout()         (completed JSON API checkout)
│     │                         ← CartHandler.pick()                 (a pick into a cart that changed the reservation)
│     │                         ← CartHandler.expireInactiveSince()  (an online cart expired, its stock back)
│     ├─ CartCheckedOut         ← CartHandler.checkout()             (a cart paid at a till or in the shop)
│     ├─ ReplenishmentChanged   ← ReplenishmentHandler               (every request, fulfil, reject, automatic request; fulfilPending per location served; shipment arrival)
│     ├─ LevelsRecalculated     ← ReorderPolicyHandler.closePeriod() (end of every demand period)
│     └─ InventoryReset         ← ResetHandler.reset()               (POST /admin/reset)
├─ InventoryEventBroadcaster.occupancyEvents()   (fed by @ObservesAsync OccupancyChanged)
│  └─ event: occupancyChanged-{storeId} per OccupancyChanged ← OccupancyHandler.record()   (a newer report stored;
│     only that store's line on /locations re-fetches; none on connect - a store reports every 5 s anyway)
└─ ": heartbeat" comment every 15 s
```

#### POST /shop/checkout - Customer Purchase
Sells the cart: it cannot fail on stock, the picks reserved it.
```
ShopReceiver.checkout(cookie)   (hx-sync #shop-cart: queue all - after a pending pick)
├─ AuditLogHandler.log("CHECKOUT_RECEIVED")
└─ CartHandler.checkout(ONLINE, cartId)   (as for a store, see Kafka: cashpoint-cart-events)
   ├─ CartRepositorySPI.checkout() → CartService → PostgreSQL (cart CHECKED_OUT, lines dropped)
   ├─ PurchaseHandler.record(ONLINE, purchase of the reserved lines) → PurchaseService → PostgreSQL (purchase)
   └─ AsyncEvents.fire(CartCheckedOut(ONLINE))
→ 200 UiResponse(ShopPage), fresh page, Set-Cookie: a new cart id
  CheckoutResult.Expired → 200 UiResponse(ShopPage) with the "reservation expired" note, nothing sold
```

### LocationReceiver (/locations) - Stores / Online FC Page → PostgreSQL

One page with a section per store and the online FC, in `Locations.REPLENISHED` order (`#location-{id}`, so
`/locations#bern` jumps to Bern); the DC (managed on `/admin`) and unknown ids are 404 on the `{id}` endpoints.

#### GET /locations - Locations Page
```
LocationReceiver.shell()  → static shell (shells/locations.html), whose #app loads GET /locations/page
LocationReceiver.page()   → UiResponse(LocationsPage, {locations: [inventory per location], occupancy: [per store]})
                            (ProductsHandler.listAllLocations() and OccupancyHandler.current() once, each part as in the
                            fragments below)
```

#### GET /locations/{id}/inventory-fragment - Stock, Carts, Purchases and Requests
Fetched per section on every `inventoryChanged` event and morphed into it; the ids inside carry the location id.
```
LocationReceiver.inventoryFragment(id)   → UiResponse(LocationInventory, {locationId, locationName, products, cartUnits, openCarts, purchases, requests})
├─ ProductsHandler.listAllLocations()   (every product the DC carries, with its stock and learned levels here)
│  └─ InventoryRepositorySPI.findAllLocations()
│     └─ InventoryService (outbound-postgres) → PostgreSQL
├─ CartHandler.summary(location)   (units reserved per product in the open carts, number of open carts)
│  └─ CartRepositorySPI.summary()
│     └─ CartService (outbound-postgres) → PostgreSQL (cart, cart_line)
├─ PurchaseHandler.listRecent(location, 10)   (completed purchases, newest first)
│  └─ PurchaseRepositorySPI.findRecent()
│     └─ PurchaseService (outbound-postgres) → PostgreSQL (purchase)
└─ ReplenishmentHandler.listRecent(location, 10)   (newest first)
   └─ ReplenishmentRepositorySPI.findRecent()
      └─ ReplenishmentService (outbound-postgres) → PostgreSQL
```

#### POST /locations/{id}/requests - Request Stock from the DC
```
LocationReceiver.request(id, productName, quantity)
├─ AuditLogHandler.log("REQUEST_RECEIVED")
├─ StockRequest.parse(location, productName, quantity)   → 400 UiResponse(OrderErrors) if invalid
└─ ReplenishmentHandler.request(stockRequest)
   ├─ AuditLogSPI.log("REQUEST_PROCESSING")
   ├─ ReplenishmentRepositorySPI.request()   (one transaction)
   │  └─ ReplenishmentService (outbound-postgres)
   │     └─ PostgreSQL: lock DC stock row; store the request; share what the DC has among all pending requests
   │        of the product in proportion to what each still needs (FairShare) - the rest stays PENDING;
   │        each share leaves the DC as an IN_TRANSIT shipment (location stock grows on arrival)
   ├─ AuditLogSPI.log("STOCK_SHIPPED" / "REQUEST_PENDING")
   ├─ CarrierSPI.dispatch(shipment)   per transfer, after the commit (see "Kafka: shipment-arrivals" below)
   ├─ AsyncEvents.fire(ReplenishmentChanged(location))
   └─ AsyncEvents.fire(DcDemandChanged(productName))   (see AutoPurchasingReceiver below)
   → 200 empty body; 409 UiResponse(OrderErrors) if the DC never carried the product ("REQUEST_REJECTED")
```

#### GET /locations/{id}/occupancy-fragment - A Store's Occupancy
Stores only (the online FC has no customers inside). Fetched on that store's `occupancyChanged-{id}` event and morphed
into its line: inside / capacity ("full") · queuing for a till · tills busy / open ("auto" if
`inventory.auto-tills.enabled`) · paid / turned away in the last demo minute; greyed out if the report is older than
30 s. Below the line two inline-SVG charts of the last 10 min (`OccupancyHandler.WINDOW`): inside vs. capacity (full
periods shaded, "full N % of the time"), and queuing, paid / min, turned away / min and open tills (Ø paid / turned
away). The tills are opened and closed by the app itself (see "Event: OccupancyChanged" below), not on the page.
```
LocationReceiver.occupancyFragment(id)   → UiResponse(StoreOccupancy, {storeId, report (null: none yet), autoTills,
│                                           metrics: {windowSeconds, points, fullPercent, avgPaid, avgTurnedAway}})
├─ OccupancyHandler.current()
│  └─ OccupancyRepositorySPI.findAll()
│     └─ OccupancyService (outbound-postgres) → PostgreSQL (store_occupancy)
└─ OccupancyHandler.history(store)   the reports of the last 10 min, oldest first (StoreMetricsVM)
   └─ OccupancyRepositorySPI.history(store, since)
      └─ OccupancyService (outbound-postgres) → PostgreSQL (store_occupancy_history)
```

### AuditLogReceiver (/audit-log) - Audit Log Page → MongoDB

#### GET /audit-log - Audit Log
No SSE: the shell's `#app` polls `GET /audit-log/page` every 2 s (`hx-trigger="load, every 2s"`).
```
AuditLogReceiver.shell()  → static shell (shells/audit-log.html), whose #app loads GET /audit-log/page
AuditLogReceiver.page()   → UiResponse(AuditLogPage, {auditEntries, limit})
└─ AuditLogHandler.recent(300)
   └─ AuditLogSPI.findRecent()
      └─ AuditLogService (outbound-mongodb)
         └─ MongoDB (audit_log collection, AuditLogEntryEntity, newest first)
```

### ProductApiReceiver (/api/products) - JSON API → REST/SOAP/Kafka → Kafka Delivery Topics

#### GET /api/products - Product List (JSON)
```
ProductApiReceiver.list()   → List<ProductJson>
└─ ProductsHandler.listAll(ONLINE)   (the JSON API is the online shop's)
   └─ InventoryRepositorySPI.findAll(ONLINE)
      └─ InventoryService (outbound-postgres)
         └─ PostgreSQL
```

#### POST /api/products/order-* (Fruits, Vegetables, Dairy, Beverages, Meat, Bakery, NonFood)

Same Kafka cycle flows as admin endpoints above. The order flows through the same handlers and supplier services, connecting to Kafka delivery topics:

**Common to all order endpoints (REST API and HTML):**
- **Fruits, Vegetables, Dairy** → REST Supplier Stubs → publish to Kafka delivery topics
- **Beverages, Meat, Bakery** → SOAP Supplier Stubs → publish to Kafka delivery topics  
- **NonFood** → Kafka order topic → Stub consumes → publishes to Kafka delivery topic

Example (REST order flow):
```
ProductApiReceiver.orderFruits(request)
├─ AuditLogHandler.log("FRUITS_ORDER_RECEIVED")
└─ FruitsHandler.order()
   ├─ AuditLogSPI.log("FRUITS_ORDER_PROCESSING")
   ├─ FruitSupplierService (outbound-httpclient)
   │  └─ REST Stub
   │     └─ Kafka: fruit-deliveries topic
   │        └─ FruitDeliveryReceiver
   │           └─ Inventory updated (PostgreSQL)
   └─ AuditLogSPI.log("FRUITS_ORDER_PLACED")
```

#### POST /api/products/purchase - Purchase Request (JSON)
```
ProductApiReceiver.purchase(request)
├─ AuditLogHandler.log("PURCHASE_RECEIVED")
└─ PurchaseHandler.checkout(purchase)
   ├─ AuditLogSPI.log("PURCHASE_PROCESSING")
   │  └─ AuditLogService (outbound-mongodb)
   │     └─ MongoDB
   ├─ InventoryRepositorySPI.deductAll(ONLINE, quantities)  (one transaction, all-or-nothing)
   │  └─ InventoryService (outbound-postgres)
   │     └─ PostgreSQL (SELECT ... FOR UPDATE per product, sorted by name)
   ├─ InventoryRepositorySPI.recordDemand(ONLINE, quantities)   (own transaction: a rejected checkout is demand, too)
   ├─ PurchaseRepositorySPI.append(ONLINE, purchase, now, keepSince)   (if completed: products, units; rows older than 30 min dropped)
   │  └─ PurchaseService (outbound-postgres) → PostgreSQL (purchase)
   ├─ AsyncEvents.fire(StockChanged)   (if completed; see Automatic Replenishment below)
   └─ Completed: AuditLogSPI.log("INVENTORY_DEDUCTED") → 204
      Rejected:  AuditLogSPI.log("PURCHASE_REJECTED") → 409 with shortage messages, nothing deducted
         └─ AuditLogService (outbound-mongodb)
            └─ MongoDB
```

### LocationApiReceiver (/api/locations) - JSON API → PostgreSQL

#### GET /api/locations/{id}/products - Stock of One Location (JSON)
Read by the cashpoint stub to pick what a store sells. Any location incl. the DC; unknown id → 404.
```
LocationApiReceiver.list(id)   → List<ProductJson>
└─ ProductsHandler.listAll(location)
   └─ InventoryRepositorySPI.findAll(location)
      └─ InventoryService (outbound-postgres)
         └─ PostgreSQL
```

## Event and Timer Inbound Flows (inbound-event)

Automatic replenishment of the stores and the online FC (`split-inventory` phase 2) and automatic supplier orders of
the DC (phase 3). All switches are off in `%test` and in the e2e dev server (`inventory.demand-period=off`,
`inventory.auto-replenishment.enabled=false`, `inventory.auto-purchasing.enabled=false`).

#### Timer: end of a demand period (`inventory.demand-period`, 1 min)
The first close comes one period after the start (`delayed = inventory.first-period-close-delay`, 1 min): a close right at the start would end a period of almost
no length (learning a demand of 0), and its observers would call the supplier stubs before the HTTP server listens.
```
DemandPeriodReceiver.closePeriod()   (@Scheduled)
└─ ReorderPolicyHandler.closePeriod()
   ├─ InventoryRepositorySPI.closePeriod()
   │  └─ InventoryService (outbound-postgres)
   │     ├─ every store / online FC gets a row for every DC product (available 0, cold-start estimate)
   │     └─ per row (the DC's included), one transaction (FOR UPDATE): DemandEstimate.next(periodDemand)
   │        → LearnedLevels.of() → periodDemand = 0   (the DC's demand: what the locations requested)
   ├─ AuditLogSPI.log("PERIOD_CLOSED")
   └─ AsyncEvents.fire(LevelsRecalculated)
      ├─ AutoReplenishmentReceiver.onLevelsRecalculated (@ObservesAsync)
      │  └─ ReplenishmentHandler.replenishAllIfLow(DC products)
      │     └─ per product: requestIfLow for every store and the online FC, then one allocate (as below),
      │        so a DC shortfall is shared among all of them
      ├─ AutoPurchasingReceiver.onLevelsRecalculated (@ObservesAsync)
      │  └─ PurchasingHandler.orderIfLow(productName)   per DC product (as below)
      ├─ ShipmentCatchUpReceiver.onLevelsRecalculated (@ObservesAsync)
      │  └─ ReplenishmentHandler.redispatchOverdue(inventory.shipment-redispatch-after = 2m)
      │     ├─ ReplenishmentRepositorySPI.findInTransit(now − 2m)
      │     └─ per shipment: AuditLogSPI.log("SHIPMENT_REDISPATCHED"), CarrierSPI.dispatch(shipment)
      └─ DcSeedReceiver.onLevelsRecalculated (@ObservesAsync) → seeds what the DC neither carries nor has on order (as below)
```

#### Event: seeding the DC (after the start, after the admin reset, at every period close)
An empty DC - after a start or the admin reset - would stay empty until someone orders by hand. After the start a
one-off timer seeds it `inventory.dc-seed.startup-delay` (5 s) later, once the HTTP server listens (the supplier stubs
run in the same app). The check is per product and idempotent, so running it at every period close is harmless - and it re-orders a product whose seed order a supplier that was down
could not take. Off with `inventory.dc-seed.enabled=false` (`%test`, e2e).
```
DcSeedReceiver.onStart (StartupEvent → Vert.x timer, 5 s, virtual thread) / onInventoryReset / onLevelsRecalculated (@ObservesAsync)
└─ PurchasingHandler.seedDc(inventory.dc-seed.quantity = 500)   (a failure is audit-logged DC_SEED_FAILED)
   ├─ SupplierOrderRepositorySPI.openSeed(Catalog.PRODUCTS, 500)
   │  └─ SupplierOrderService (outbound-postgres), one transaction:
   │     pg_advisory_xact_lock (no row to lock yet: two pods / a reset and a period close wait for each other)
   │     → per catalog product without a DC stock row and without an open supplier order: INSERT a SEED order
   │       (all 28 after a start or a reset; usually none later)
   ├─ AuditLogSPI.log("DC_SEEDED")   (only if orders were recorded)
   └─ per order: the commodity Handler's place(order), by ProductType (as for automatic orders) - every order is
      sent even if one fails; a failed one is cancelled, so the next period close orders it again
      → the stubs deliver after their lead time → receiveDelivery closes the SEED orders; the stores and the online
        FC pull from the DC at the next period close (cold start)
```

#### Timer: online cart expiry (`cart.online.expiry-check`, 30 s)
```
CartExpiryReceiver.expire()   (@Scheduled, SKIP if still running; off in %test)
└─ CartHandler.expireInactiveSince(now - cart.online.reservation-time (15 min))   (only the online FC: store carts don't expire)
   ├─ CartRepositorySPI.expireInactiveSince(ONLINE, cutoff)
   │  └─ CartService (outbound-postgres) → PostgreSQL: per open cart last active before the cutoff, one transaction:
   │     cart FOR UPDATE SKIP LOCKED (a pick right now is skipped), its reserved quantities back into stock (rows
   │     FOR UPDATE, by product name), cart EXPIRED, lines dropped
   ├─ AsyncEvents.fire(StockChanged(ONLINE, products))   per expired cart with anything reserved → the shop pages re-fetch
   └─ AuditLogSPI.log("RESERVATION_EXPIRED")
```

#### Event: StockChanged (after a JSON API checkout, a pick into a cart, or an expired cart)
```
AutoReplenishmentReceiver.onStockChanged (@ObservesAsync)
└─ ReplenishmentHandler.replenishIfLow(location, productNames)
   ├─ ReplenishmentRepositorySPI.requestIfLow(location, productName)   per product, one transaction
   │  └─ ReplenishmentService (outbound-postgres) → PostgreSQL
   │     (DC row, then location row FOR UPDATE; available + in transit + outstanding < min → AUTOMATIC request
   │      up to max, not served yet)
   ├─ ReplenishmentRepositorySPI.allocate(productName)   if a request was created: DC stock shared among all
   │                                                      pending requests (FairShare), one transaction
   ├─ AuditLogSPI.log("AUTO_REQUEST_CREATED"), ("STOCK_SHIPPED"), ("REQUEST_PENDING")
   ├─ CarrierSPI.dispatch(shipment)   per transfer
   ├─ AsyncEvents.fire(ReplenishmentChanged)   (if a request was created)
   └─ AsyncEvents.fire(DcDemandChanged)   (if a request was created)
```

#### Event: DcDemandChanged (a store / the online FC requested from the DC)
```
AutoPurchasingReceiver.onDcDemandChanged (@ObservesAsync)
└─ PurchasingHandler.orderIfLow(productName)
   ├─ SupplierOrderRepositorySPI.openIfLow(productName)   one transaction
   │  └─ SupplierOrderService (outbound-postgres) → PostgreSQL
   │     (DC row FOR UPDATE; position = available + open supplier orders − pending requests;
   │      below min → AUTOMATIC supplier order up to max, at most 2000)
   ├─ AuditLogSPI.log("AUTO_SUPPLIER_ORDER_CREATED")
   └─ FruitsHandler.place(supplierOrder) / VegetablesHandler.place(…) / …   by ProductType
      └─ as in POST /admin/order-fruits from FruitSupplierSPI.placeOrder() on: supplier → Kafka delivery →
         receiveDelivery closes the order → DeliveredToDc → fulfilPending
```

#### Kafka: shipment-arrivals (the carrier reports a DC shipment as arrived)
```
CarrierService (outbound-kafka) → shipments → CarrierStub (external-outbound-kafka, waits carrier-stub.transit-time)
→ shipment-arrivals →
ShipmentArrivalReceiver.receive(message)   (inbound-kafka)
├─ AuditLogHandler.log("SHIPMENT_ARRIVAL_RECEIVED")
├─ null payload / missing shipmentId → DLQ (shipment-arrivals-dlq)
└─ ReplenishmentHandler.receiveShipment(shipmentId)
   ├─ AuditLogSPI.log("SHIPMENT_ARRIVAL_PROCESSING")
   ├─ ReplenishmentRepositorySPI.receiveShipment(id)   one transaction
   │  └─ ReplenishmentService (outbound-postgres) → PostgreSQL
   │     (shipment FOR UPDATE if IN_TRANSIT, then location row; available += quantity, shipment ARRIVED)
   ├─ AuditLogSPI.log("SHIPMENT_ARRIVED") / ("SHIPMENT_ARRIVAL_IGNORED")   unknown or arrived already
   └─ AsyncEvents.fire(ReplenishmentChanged(location))   if booked
```

#### Kafka: cashpoint-cart-events (a store's checkout system reports its carts)
```
CashpointStub (external-inbound-kafka; a pick per basket product while shopping, a checkout at the till; key = cartId)
→ cashpoint-cart-events →
CashpointReceiver.receive(message)   (inbound-kafka)
├─ AuditLogHandler.log("ITEM_PICKED_RECEIVED") / ("CART_CHECKED_OUT_RECEIVED")
├─ null payload, no/unknown type, missing storeId / cartId / wanted → DLQ (cashpoint-cart-events-dlq)
├─ storeId no store, or Pick.parse() invalid → AuditLogHandler.log("INVALID"), skipped
├─ ITEM_PICKED → CartHandler.pick(store, pick)
│  ├─ CartRepositorySPI.reserve(store, pick, now)   one transaction
│  │  └─ CartService (outbound-postgres) → PostgreSQL
│  │     (cart FOR UPDATE, created on the first pick; checked out → CartClosed. Then the stock row FOR UPDATE:
│  │      cart line = min(wanted, available + already reserved), the difference off stock.availableAmount)
│  ├─ InventoryRepositorySPI.recordDemand(store, raised wanted)   own transaction: wanting more than there is counts
│  ├─ AsyncEvents.fire(StockChanged(store, product))   if the reservation changed (→ auto-replenishment, live pages)
│  └─ AuditLogSPI.log("ITEM_RESERVED") / ("CART_CLOSED")
└─ CART_CHECKED_OUT → CartHandler.checkout(store, cartId)
   ├─ CartRepositorySPI.checkout(store, cartId, now, keepSince)   one transaction
   │  └─ CartService → PostgreSQL (cart FOR UPDATE; lines read, cart CHECKED_OUT, lines deleted; checked-out carts
   │     older than 30 min deleted) - no stock change, the picks reserved it
   ├─ PurchaseHandler.record(store, purchase of the reserved lines)   if anything was reserved
   │  └─ PurchaseRepositorySPI.append() → PurchaseService → PostgreSQL (purchase)
   ├─ AsyncEvents.fire(CartCheckedOut(store))
   └─ AuditLogSPI.log("CART_CHECKED_OUT") / unknown cart ("CART_UNKNOWN") / checked out already ("CART_CLOSED")
```

#### Kafka: store-occupancy (a store's checkout system reports its occupancy)
```
CashpointStub (external-inbound-kafka; every 5 s per store and right after a till change; key = storeId)
→ store-occupancy →
StoreOccupancyReceiver.receive(message)   (inbound-kafka; no audit entry for a valid report)
├─ null payload / a missing field → DLQ (store-occupancy-dlq)
├─ storeId no store, or StoreOccupancy.parse() invalid → AuditLogHandler.log("INVALID"), skipped
└─ OccupancyHandler.record(occupancy)
   ├─ OccupancyRepositorySPI.saveIfNewer(occupancy)
   │  └─ OccupancyService (outbound-postgres) → PostgreSQL: one upsert, only if newer than the stored report
   ├─ OccupancyRepositorySPI.appendToHistory(occupancy, keepSince)   if stored: one row more (a repeated one is
   │  └─ OccupancyService → PostgreSQL (store_occupancy_history)       skipped), the store's rows older than 30 min dropped
   └─ AsyncEvents.fire(OccupancyChanged(store))   if stored (see GET /inventory/events and the next section)
```

#### Event: OccupancyChanged (a store reported a newer occupancy) - automatic tills
Off with `inventory.auto-tills.enabled=false` (`%test`, e2e). The tills belong to the store's checkout system
(external), so the app asks it; the new number shows up with the checkout system's next report, which it sends right
after the change.
```
AutoTillsReceiver.onOccupancyChanged (@ObservesAsync)
└─ AutoTillsHandler.adjust(store)   synchronized; skipped while the latest report was measured < 10 s after the store's
   │                                last change (cooldown, in memory)
   ├─ OccupancyRepositorySPI.findAll()   the store's latest report
   ├─ TillPolicy.decide(occupancy)   +1: queuing > tills, or full with every till busy;
   │                                 −1: nobody queuing and ≥ 2 tills free; within 1..8; else no change
   ├─ CheckoutSystemSPI.setTills(tillCount)
   │  └─ CheckoutSystemService (outbound-httpclient) → PUT /cashpoint-stub/stores/{id}/tills
   │     └─ CashpointTillsStub (external-inbound-kafka) → CashpointStub: applied by the next tick, then reported
   │        on store-occupancy; a busy till closes once its customer has paid
   └─ AuditLogSPI.log("TILLS_OPENED") / ("TILLS_CLOSED") / ("TILLS_CHANGE_FAILED": judged again with the next report)
```

## Note: Kafka Delivery Receivers

The Kafka inbound delivery flows (FruitDeliveryReceiver, VegetablesDeliveryReceiver, etc.) are completions of the HTTP order cycles documented above. They are not independent flows—they are triggered by HTTP POST requests and form the response path through Kafka topics. 

See `architecture-flow-kafka-reference.md` for technical details on Kafka topic cycles, configuration references, and data persistence patterns.
