# Next steps

## shop-ui: Customer UI — online shopping (DONE)

A dedicated HTML interface for customers to browse and purchase products.

- `GET /shop` shows every in-stock product as a cart row (name, type, available amount, quantity input); one form submits the whole basket to `POST /shop/checkout`, which builds a `PurchaseItem` list and calls the existing `PurchaseAPI.purchase(...)`
- No core changes were needed — reuses `ProductsAPI.listAll()` and `PurchaseAPI.purchase(List<PurchaseItem>)` as-is
- **Randomize (dev) button**: client-side JavaScript only (no server round trip) that fills 2–4 random rows with a random quantity up to 10 or that row's available amount, whichever is smaller, so quantities don't have to be typed by hand during development
- Covered by `ShopReceiverTest` in `app-server`
- `architecture.puml` and `README.md` updated with `ShopReceiver`

## admin-ui: Administrator UI — inventory management and ordering (DONE)

A dedicated HTML interface for supermarket staff.

- **Inventory view**: table of all products with name, type, available amount — `GET /admin`
- **Ordering**: forms to reorder from each supplier, grouped by technology (REST/SOAP/Kafka) — `POST /admin/order-*`
- **Audit log view**: recent `AuditLogEntry` records from MongoDB (event + details + timestamp) — `GET /admin/audit`, backed by the new `AuditLogAPI` + `AuditLogHandler` + `AuditLogSPI.findRecent(limit)`
- Covered by `AdminReceiverTest` in `app-server`
- `architecture.puml` updated with `AdminReceiver`, `AuditLogAPI`, `AuditLogHandler`, and the extended `AuditLogSPI`

## remove-products-page: Removed the old `/products` HTML page (DONE)

Once `/admin` and `/shop` existed, `/products` (`ProductReceiver`) had nothing left that wasn't covered by one of the two new pages, so it was deleted.

- Deleted `ProductReceiver.java`, its `templates/ProductReceiver/` directory, and `ProductReceiverTest.java`
- The JSON API at `/api/products` (`ProductApiReceiver`) is untouched — flow tests and `CashpointStub` still use it exclusively
- Playwright suite `products.spec.ts` was split into `admin.spec.ts` (ordering tests, retargeted to `/admin`) and `shop.spec.ts` (purchase test, retargeted to `/shop`'s cart-row UI); `playwright.config.ts`'s `webServer.url` now points at `/admin`
- `architecture.puml`, `README.md`, `concepts.md` updated to remove `/products` references

## bulma-htmx-ui: UI modernization: Bulma CSS + htmx live updates (DONE)

Replaced the hand-rolled inline `<style>` blocks with Bulma, and made both pages update their
inventory/audit numbers live instead of relying on manual refresh.

- **Static assets**: Bulma (`css/bulma.min.css`) and htmx (`js/htmx.org/4.0.0/htmx.js`) are vendored
  locally (no CDN, no build step). They were originally placed under `resources/static`, which Quarkus
  does **not** auto-serve — moved to `inbound-rest/src/main/resources/META-INF/resources/` (the
  directory Quarkus does serve from the classpath root), confirmed by a new `StaticResourcesTest`.
- **Bulma for styling** — `AdminReceiver/admin.html` and `ShopReceiver/shop.html` now use Bulma
  classes (`table`, `box`, `field has-addons`, `columns`, etc.) instead of inline CSS.
- **Merged `/admin` + `/admin/audit`** into one page: inventory + ordering forms in a `column
  is-half` on the left, audit log in a `column is-half` on the right (widened from an initial
  two-thirds/one-third split, plus a fluid container and `overflow-x:auto` + `white-space:nowrap` on
  the audit table, so log lines don't wrap). `/admin/audit` as a standalone page is gone;
  `AdminReceiverTest`'s old audit-page tests were retargeted to `/admin` and the new fragment endpoints.
- **htmx polling for the admin inventory table & audit panel** — both have no user input to protect,
  so each is a self-polling element (`hx-trigger="every 3s" hx-swap="outerHTML"`) that fetches and
  replaces itself wholesale from `GET /admin/inventory-fragment` / `GET /admin/audit-fragment`.
- **htmx polling for shop inventory numbers** — `/shop`'s quantity `<input>`s must survive polling
  (a full swap would wipe what the customer is typing), so each "Available" cell has an id
  (`avail-{name}`) and a hidden poller (`hx-swap="none"`) fetches `GET /shop/inventory-fragment`,
  which returns only `<hx-partial id="avail-...">` snippets — htmx swaps each number into its cell by id without
  touching the inputs.
- **Real bug found during Playwright verification**: merging the audit log onto `/admin` means the
  audit "Details" column also contains product names, so `page.getByRole('row').filter({ hasText:
  productName })` in `admin.spec.ts` started matching audit rows too. Fixed by scoping all row/cell
  lookups to `page.locator('#inventory-body')`.
- Covered by: `AdminReceiverTest` (fragment endpoints), `ShopReceiverTest` (partials fragment),
  `StaticResourcesTest` (asset serving), and the full Playwright suite (all 10 tests, run live against
  `mvn quarkus:dev` with real Postgres/MongoDB/Kafka).
- `architecture.puml` and `README.md` updated with the new routes and htmx/Bulma details.

## admin-randomize: Admin "Randomize (dev)" button for restocking (DONE)

Quick way to fill the 7 supplier order forms on `/admin` with plausible test data (product name +
quantity between 80 and 600) without typing values by hand — mirrors the `/shop` page's existing
randomize button.

- Considered a server-side approach first (a new `InventoryAPI.seedInitialInventoryIfEmpty()` +
  `@Observes StartupEvent` hook in `app-server`), but the user preferred a client-side-only button
  instead, matching `/shop`'s pattern more closely and requiring no backend changes at all.
- Each of the 7 order forms on `/admin/admin.html` now has `class="order-form"` and
  `data-default-name="..."` (Mango, Carrot, Milk, Cola, Chicken, Bread, Detergent — same example names
  already used as form placeholders). The "Randomize (dev)" button next to the "Restock Inventory"
  heading fills every form's `productName` with its default name and `quantity` with a random number
  in `[80, 600]`, pure client-side JavaScript.
- **Auto-submit via htmx (follow-up)** — *reverted by `randomize-fill-only`: Randomize only fills again, a separate
  Submit all button submits*: originally the button only filled the fields and the user had
  to click each *Order* button by hand; changed so all 7 orders submit automatically. Each `.order-form`
  now also has `hx-post="<same as action>" hx-swap="none"` (no swap target needed — the inventory table
  and audit panel already self-refresh via the existing 3s htmx polling). After filling a form's
  fields, the JS calls `htmx.trigger(form, 'submit')` to fire the AJAX POST immediately.
- `AdminReceiver`'s 7 `order-*` endpoints now check the `HX-Request` header: `true` → `204 No Content`
  (htmx call, `hx-swap="none"` discards it anyway, so no need to fetch a full page); absent → the
  original `303` redirect to `/admin`, kept as a plain-form/no-JS fallback.
- Side effect: since the forms are `hx-post`-enabled generally, a manual click on an individual
  **Order** button also now submits via AJAX with no full-page reload — not just the Randomize path.
- Covered by an extended Playwright test in `admin.spec.ts`: fills and triggers all 7 forms, asserts
  no navigation occurred (`page.url()` stays `/admin`), and confirms two of the orders actually landed
  in the inventory table (proving the auto-submit worked, not just the fill). The 7 existing per-supplier
  manual-order tests still pass unchanged, since their completion check already polls via a manual
  `page.reload()`, independent of navigation.

## tech-diagrams: Architecture diagram refactoring — technology-focused views (DONE)

Split the monolithic `architecture.puml` into 4 focused diagrams by technology:

- **`kafka-architecture.puml`** — all async messaging: Kafka topics, inbound receivers, core handlers, outbound emitters, external stubs
- **`rest-architecture.puml`** — HTTP request/response: Browser/REST clients, inbound adapters, core handlers, outbound HTTP services, external stubs
- **`soap-architecture.puml`** — SOAP supplier integration only: order endpoints, handlers, SOAP services, external SOAP stubs
- **`persistence-architecture.puml`** — data storage patterns: SPI interfaces, core handlers, outbound adapters, databases (Postgres transactional inventory, MongoDB append-only audit log)

Each diagram significantly reduces visual complexity compared to the original by focusing on one technology concern at a time. All diagrams keep core in the middle; left-to-right flow through core is not yet fully clean (left-to-right refactoring deferred to `diagram-left-to-right`).

## diagram-left-to-right: Diagram left-to-right flow improvement (DISCARDED)

Reorganize all architecture diagrams (main + 4 focused ones) to ensure **strict left-to-right dependency flow through core**:
- External sources / inbound → **Core** → outbound adapters → external systems
- No arrows crossing the core horizontally
- Visual clarity: where does data/requests come in, where do they go out

This is deferred because PlantUML's auto-layout makes it challenging to enforce; a manual coordinate-based approach or a different diagram tool might be needed for full control.

Discarded 2026-10-05: not worth the effort for the demo.

## html-json-separation: Clean separation: HTML interface vs JSON API (DONE)

Split the monolithic `inbound-rest` module into cleanly separated concerns:

- **Rename module**: `inbound-rest` → `inbound-http` (reflects that it handles HTTP, both HTML and JSON)
- **Create subpackage `inbound-http.jsonapi`**: `ProductApiReceiver` here; contains all JSON API endpoints (`/api/products/*`)
  - Request classes (`OrderRequest`, `PurchaseRequest`) organized under jsonapi subpackages (fruit, vegetable, dairy, beverage, meat, bakery, nonfood, cashpoint) since only consumed by ProductApiReceiver
- **Create subpackage `inbound-http.html`**: `AdminReceiver`, `ShopReceiver` here; contains all HTML UI endpoints (`/admin/*`, `/shop/*`)
- **Rationale**: the term "REST" conflates two different interaction styles — this makes it explicit: JSON API over HTTP is one thing, HTML interfaces over HTTP is another. The original REST meant request-response hypermedia; JSON over HTTP is just "HTTP JSON API"
- Updated module metadata (pom.xml), package structure, all imports in ProductApiReceiver
- Updated `architecture.puml` and focused diagrams (kafka, rest, soap, persistence) to show `inbound-http.html` and `inbound-http.jsonapi` subpackages
- All 30 tests pass (pure refactoring, no functional changes)

## browser-templating: Replace Qute with browser-side hono/html templating (DONE)

Replace the Qute templates in `inbound-http-html` with the approach from
[svene/2026-09-03_hypermedia-quarkus-browser-hono](https://github.com/svene/2026-09-03_hypermedia-quarkus-browser-hono):
receivers return a JSON `{ route, vm }` envelope, and an htmx 4 extension renders the matching
hono/html template in the browser. Large change — plan, decisions and progress are tracked in
[`docs/architecture/browser-templating_wip.md`](docs/architecture/browser-templating_wip.md).

## live-updates: `/shop` updates as soon as the inventory changes, via an SSE event (DONE)

Replaced the 3 s polling on `/shop` with a server push. Design and the decisions that led to it
(2026-10-01) are in [`docs/architecture/live-updates_wip.md`](docs/architecture/live-updates_wip.md).
- **Scope `/shop` only.** `/admin` keeps polling: its inventory table has no input to protect, and
  the audit panel is polled anyway, so a stream would add a second mechanism for little gain.
- **An event, not data.** `GET /shop/events` (SSE; moved to `GET /inventory/events` by `admin-live-inventory`) sends `inventoryChanged`. The page then
  re-fetches `GET /shop/inventory-fragment` and morphs it in (from `shop-product-set-refresh`).
  The original idea (multipart stream into a hidden data island + `hx-live` bindings) was dropped
  as far more machinery for the same result. The client-side `hx-live` part moved to `hx-live-ui`.
- **Core:** `InventoryChangesHandler` (JDK `Flow`/`SubmissionPublisher`, no reactive library in
  core), published to by `InventoryHandler` and `PurchaseHandler` after a committed change. Not an
  SPI: the `inbound_adapters_do_not_use_spis` ArchUnit rule forbids that, and notifications flow
  core → inbound adapter anyway. In-process only (single instance).

## split-inventory: Locations: central DC, 3 stores, online dark store (DONE)

Replace the single inventory with one stock per location: a central DC that receives all supplier
deliveries, 3 physical stores (deducted by cashpoint sales) and an online fulfilment centre (deducted
by `/shop` and JSON API checkouts). Locations pull replenishment from the DC; reorder levels are
learned from sales (no hand-maintained min/max); falling below them fires a CDI `StockBelowMinimum`
event handled by a new `inbound-event` module, which requests from the DC or orders from the
supplier. Three phases plus phase 4 items (supplier lead time done; direct store delivery dropped as not
needed for the demo; in-transit transfers done). Plan, decisions and progress are tracked in
[`docs/architecture/split-inventory_wip.md`](docs/architecture/split-inventory_wip.md).

## randomize-fill-only: Randomize (dev) buttons only fill the inputs, the user submits (DONE)

Change the *Randomize (dev)* buttons on `/admin` and `/shop` so that they **only fill the input
fields** with random values and never submit anything themselves. Submitting stays a deliberate
user action (the existing per-form **Order** buttons on `/admin`, **Checkout** on `/shop`).

Current state:
- `/admin` (`shells/admin.html`): fills every order form (default product name + quantity 80–600)
  and then calls `htmx.trigger(form, 'submit')` on all 7 forms, i.e. it orders immediately.
  This is the part that has to change.
- `/shop` (`shells/shop.html`): already only fills 2–4 random `.qty-input`s (≤ 10 and ≤ the row's
  available amount); it doesn't submit. Keep that behavior.
- Both scripts are inline `<script>` blocks in the shell HTML files, written as delegated click
  handlers because the button is rendered into `#app` later by the hono templates.

Option to slim down the shells: let the server generate the random values instead of inline
JavaScript, e.g. the button does `hx-get="/admin/randomize"` / `hx-get="/shop/randomize"` and gets
back the usual `{ route, vm }` envelope with the VM's input values pre-filled, rendered by the same
hono template. That removes both inline scripts from the shells, and the server-side shop variant
can take the current stock into account directly. Only worth it if it really is simpler than moving
the JS; decide while planning.

Decided: `/admin` gets an additional **Submit all** button next to *Randomize (dev)* that submits
all 7 order forms (what Randomize used to do in one click); the per-form **Order** buttons stay.
So restocking everything is now Randomize → (optionally edit) → Submit all.

Playwright: `admin.spec.ts` `randomize button fills every order form and submits all 7 orders…`
must be split: Randomize fills the fields and submits nothing; Submit all then sends all 7 orders
without a page reload.

Done (client-side variant, server-generated values rejected as not worth it):
- The inline `<script>` blocks are gone from `shells/admin.html` and `shells/shop.html`; the
  delegated click handlers now live next to the templates in `admin.ts` / `shop.ts`, bundled into
  `hx-hono.js` by esbuild. Since both pages load that one bundle, the button IDs are page-specific
  (`admin-randomize-btn`, `admin-submit-all-btn`, `shop-randomize-btn`).
- Submit all calls `form.requestSubmit()` per order form, i.e. exactly what clicking its **Order**
  button does, including the browser's `required` check (an empty form isn't sent).
- `admin.spec.ts`: "randomize button only fills every order form, it submits nothing" (no POST to
  `/admin/order-*`) and "submit all button sends all 7 filled order forms via htmx without a reload".

## shop-product-set-refresh: `/shop` picks up newly stocked products (DONE)

Problem: `/shop` didn't show a product that came into stock while the page was open (only after a
manual reload). The 3 s poll answered with one `<hx-partial id="avail-<name>">` per product, which
only updated the "Available" cell of rows that already existed. An empty shop didn't poll at all,
and a sold-out product kept its row (showing 0).

Done with htmx 4's built-in morph swap, simpler than the originally planned set comparison:
- `ShopPage` always renders `<div id="shop-products" hx-get="/shop/inventory-fragment"
  hx-trigger="every 3s" hx-swap="innerMorph">`, also in the empty state.
- `GET /shop/inventory-fragment` returns route `ShopProducts` (was `ShopAvailability`;
  `ShopProductsVM`, was `ShopAvailabilityVM`) with the in-stock products only. The browser renders
  the whole products section (empty-state message or cart form) and morphs it in. No set comparison
  on the server, no `hx-include`.
- Rows are keyed `id="row-<name>-<type>"` (the table is unique on name+type; this also fixes the old
  `avail-<name>` collision). New rows get inserted, sold-out rows get removed, and rows that stay are
  patched in place.
- The quantity `<input>` has **no `value` attribute**. htmx's morph (`htmx.js` `#copyAttributes`)
  sets `input.value` only when the new markup's `value` attribute differs, so the old `value=""` would
  have reset every unfocused typed quantity. Without it, typed and randomized values survive. A
  focused input is never overwritten or moved.
- Covered by: `ShopReceiverTest.inventory_fragment_returns_only_products_in_stock`, and
  `shop.spec.ts` "an open shop page picks up a newly stocked product without a reload and keeps
  typed quantities" (types a quantity, stocks a new product through `/admin` in a second tab, expects
  the new row without a reload while the typed value stays).

## hx-live-ui: client-side reactive UI with htmx 4's `hx-live` (DONE)

**First task (DONE 2026-10-02): replace the unused Alpine.js dark/light theme.** Alpine and
`js/main.js` were vendored but loaded by neither shell, so dark mode was dead code.

Decided: **CSS + toggle, no `hx-live`.** Without a saved choice Bulma 1.x follows the OS
(`prefers-color-scheme`). A toggle button in both shells (outside `#app`, so swaps never replace
it) flips `<html data-theme="dark|light">`, which Bulma reads, and stores the choice in
`localStorage`. `js/theme.js` is loaded synchronously in `<head>`, so a saved choice is applied
before the first paint; the button's ☾/☀ icon is pure CSS (`css/theme.css`). `hx-live` didn't fit:
it runs after load (flash) and the state lives outside the DOM. `main.js` and `js/alpinejs/` are
deleted, which also frees `hx-live`'s short `:<target>` syntax. Playwright: `shop.spec.ts`
`theme toggle switches dark/light and remembers the choice across reloads`.

Split off from `live-updates` (2026-10-01): live updates come from an SSE event that makes the page
re-fetch the products fragment (morph swap), so `hx-live` is **not** a transport or data store.
It is used for UI state derived **in the browser** from what's on the page, written as inline
expressions next to the elements they affect.

How `hx-live` works (4.0.0, vendored as `js/htmx.org/4.0.0/ext/hx-live.js`, loaded by both shells):
- Bindings are attributes `hx-live:<target>="<expr>"` or the short form `:<target>="<expr>"`
  (available because Alpine.js is gone). Targets: `text`, attributes like `disabled`, classes like
  `.is-danger`. Inside an expression `this` is the element; `q('.sel')` queries the page and
  supports array methods (`some`, `every`, `filter`, `reduce`, …).
- Every expression re-runs after DOM mutations (also after a morph swap of `#shop-products`) and
  after `input`/`change` events, batched into one microtask, deferred during htmx swaps.
- Setting `input.value` from code fires no event: the Randomize handlers therefore dispatch an
  `input` event on `document` so the bindings recompute.

**Second task (DONE 2026-10-02): derived UI.**
- `/shop` (`shop.ts`):
  - Quantity input `:.is-danger="this.valueAsNumber > +this.max"`. `max` is the server-rendered
    stock; when stock drops while the customer is typing, the SSE-triggered morph lowers `max` and the
    flag reacts without a reload. No extra ids needed (the earlier `#qty-…`/`#avail-…` idea).
  - *Purchase* `:disabled` while no quantity > 0 is entered or any input is over its `max`.
  - Cart summary `#shop-cart-summary` (`:text`, "N products, M items") next to the buttons.
- `/admin` (`admin.ts`):
  - Quantity inputs get `max="2000"` (mirrors `@Min(1) @Max(2000)` on the `*Order` records).
  - Each *Order* button `:disabled="!this.form.checkValidity()"`; *Submit all* is disabled until
    every order form is valid.
- Playwright: `shop.spec.ts` "the cart flags quantities above stock, disables Purchase, and reacts
  when stock drops under the customer" (a second tab buys stock away, no reload);
  `admin.spec.ts` "order buttons stay disabled until their form is valid; submit all until every
  form is".

Decided against:
- `/admin` inventory low-stock highlight or total: the server knows the numbers; if wanted, render
  it there.
- Randomize / *Submit all* as `hx-live` effects: they are one-shot actions, not derived state, so
  they stay plain event listeners in `admin.ts`/`shop.ts`.
- `/admin` audit panel client-side filter (2026-10-02): skipped, the panel stays as it is. It would
  only have searched the 100 entries shown, and needed the input outside the 3 s `outerHTML` poll.

Ground rules:
- Client-side checks are UX only; server validation stays authoritative
  (`docs/architecture/validation.md`). The race between "button enabled" and "checkout committed"
  is still decided by the server (409 on insufficient stock).
- Prefer native HTML constraints (`required`, `min`, `max`; htmx calls `reportValidity()` before
  sending), then `hx-live` bindings for what HTML can't express, then hand-written JS.
- Keep expressions short (hx-live warns above 16 ms per recompute) and let them read values the
  server already renders (e.g. `max`) instead of duplicating data.

## admin-live-inventory: Reactive inventory panel with per-row restock on `/admin` (DONE)

Give `/admin` a current-inventory panel like the one on `/shop`, placed above the existing
*Restock Inventory* panel. It is reactive, and every row has its own restock action.

Current state: `/admin` already shows a *Current Inventory* table above *Restock Inventory*
(`AdminInventory` in `admin.ts`). It is a `<tbody id="inventory-body">` that polls
`/admin/inventory-fragment` every 3 s and is replaced with `outerHTML`. It has no inputs, which was
why `live-updates` left `/admin` on polling. Per-row inputs change that: a 3 s `outerHTML`
replacement would wipe typed quantities.

Observed (2026-10-02): a newly ordered product shows up in that table only after a manual reload, so
it isn't reactive today, despite the poll. Suspected causes, check while implementing: the empty
state (`No products in inventory yet.`) renders no polling element at all (the same bug `/shop` had
before `shop-product-set-refresh`); and/or the `<tbody>` fragment doesn't survive the `outerHTML`
swap. Either way the SSE + morph approach replaces the poll.

Intended shape (to be confirmed while planning):
- The new panel replaces the polled table rather than sitting next to it, so `/admin` keeps a
  single inventory view.
- Reactive like `/shop`: listen to the existing `inventoryChanged` SSE event (an SSE connect element
  in `shells/admin.html`, outside `#app`) and re-fetch the fragment with `innerMorph`. Rows are keyed
  `row-<name>-<type>` (as in `shop-product-set-refresh`), and the quantity input has no `value`
  attribute, so typed quantities and focus survive a refresh.
- Per row: a quantity input and a *Restock* button that orders more of that product (same name)
  through the supplier for its `ProductType`: FRUIT/VEGETABLE/DAIRY → REST, BEVERAGE/MEAT/BAKERY →
  SOAP, NON_FOOD → Kafka. That reuses the existing `/admin/order-*` endpoints and Handlers, so no
  new core code. Client-side validation as in `hx-live-ui`: `min="1" max="2000"` and the button
  disabled via `hx-live` while the row's form is invalid.

Decided:
- Per-row errors (e.g. a 400 from the server) are shown in an extra column at the very right of the
  table.
- *Restock Inventory* (the 7 order forms, Randomize, Submit all) stays: it is needed for products
  that aren't in stock yet.

Postponed until after `split-inventory`: whether every stock change (also cashpoint sales) reaches
the panel as an SSE event. Orders reach the inventory asynchronously (supplier → Kafka delivery →
`InventoryHandler`), which already publishes to `InventoryChangesHandler`.

Done (2026-10-02):
- One SSE endpoint for both pages: `GET /inventory/events` in the new `InventoryEventsReceiver`
  (moved out of `ShopReceiver`, was `GET /shop/events`). Both shells connect to it outside `#app`;
  `shells/admin.html` now loads `hx-sse.js` (after `hx-hono.js`).
- `admin.ts`: `<div id="admin-inventory" hx-get="/admin/inventory-fragment" hx-trigger="inventoryChanged
  from:body" hx-sync="this:replace" hx-swap="innerMorph">`; the `AdminInventory` route renders the whole
  table (or the empty-state text), so the 3 s `<tbody>` poll is gone, and with it the "only after a
  reload" bug. Columns: Name | Type | Available | Restock | (error). Rows sorted by name
  (case-insensitive, then type) like `/shop`, in `AdminReceiver.products()`.
- Restock form inside the cell: hidden `productName`, quantity `min="1" max="2000" required` without a
  `value` attribute (kept after a restock), button `:disabled="!this.form.checkValidity()"`; posts to
  the type's `/admin/order-*` endpoint (`RESTOCK_ACTIONS` map in `admin.ts`), `hx-target="next
  .restock-error"`. Known trade-off: the next inventory refresh clears a row's error message.
- Tests: `InventoryEventsReceiverTest` (the SSE test moved from `ShopReceiverTest`); `admin.spec.ts`
  "restocking from an inventory row raises its amount live and keeps quantities typed into other rows",
  "the restock button of a row is disabled while its quantity is outside 1-2000"; the existing
  "ordering … adds it to the inventory table" tests now wait for the row without reloading.

## two-pods: Run in two pods without downtime (ANALYSIS ONLY, no code)

The demo is developed as if it ran in Kubernetes with two pods. Started as the question whether the CDI `@ObservesAsync`
events should go through a Kafka topic the app sends to itself (former item `kafka-internal-events`). The answer: Kafka
for the cross-pod SSE fan-out, but not for the work-triggering events (that needs a transactional outbox, so catch up at
the period close instead). Two pods also need a single-instance period close, idempotent Kafka consumers, schema
migrations instead of `drop-and-create`, health probes and the stubs as separate deployments. The user decided not to
implement it for now (2026-10-04; confirmed 2026-10-05 - keep the analysis up to date as features are added). Analysis and suggested order:
[`docs/architecture/two-pods_wip.md`](docs/architecture/two-pods_wip.md).

## audit-log-page: The audit log on a page of its own (DONE)

Done 2026-10-05 at the user's request. The audit panel left `/admin` (it polled `GET /admin/audit-fragment` every
3 s, 100 entries). New `AuditLogReceiver`: `GET /audit-log` (static shell `shells/audit-log.html` without hx-sse,
with a *Refresh* button that reloads `#app`) and `GET /audit-log/page` → `UiRoute.AuditLogPage`,
`AuditLogPageVM(auditEntries, limit)` with the latest 300 entries, newest first (`audit-log.ts`). Removed:
`GET /admin/audit-fragment`, `AuditPanelVM`, `UiRoute.AuditPanel`, `auditEntries` in `AdminPageVM`. The landing page
links `/audit-log` as a fourth entry point. Tests: `AuditLogReceiverTest` (incl. the 300 cap), `audit-log.spec.ts`.

## store-capacity: Store sales driven by customers in the store, not a fixed timer (DONE)

Added 2026-10-04 at the user's request. Today the cashpoint traffic of the physical stores comes from one timer:
`CashpointStub` (`external-inbound-kafka`, `@Scheduled(every = "10s")`) picks a random store each tick and sells from its
stock, so every store sells at the same average rate, whatever its size.

### Decisions (elaborated 2026-10-05)

- **The tills are the bottleneck.** Each store has a capacity (customers inside at the same time) and a number of
  tills. Only so many customers per time can pay; while they queue at the tills the store stays full, and a customer
  who arrives at a full store is turned away (a lost customer, who buys nothing). **One checkout per customer who
  pays** - no thinning out, no aggregation.
- **Why not realistic numbers everywhere:** at 1 day = 1 min (`inventory.demand-period`) a store with hundreds of
  customers and a realistic stay produces thousands of checkouts per demo minute (≈ 32 per customer inside), far
  beyond what the replenishment (order caps of 2000, lead/transit time) and the live UIs handle. Rejected for that:
  smaller capacities alone, 1 day = 10 min, sending only every Nth checkout, aggregated checkouts with an initial fill
  and higher caps. The **till time is the one deliberate exception** to the time scale: it is set in demo time (15 s),
  which caps the purchase rate. Everything else follows 1 day = 1 min.
- **Stores** (the capacity column was dropped after the dev run, see Result):

  | Store | Capacity | Tills | Max checkouts per demo minute (15 s per customer) |
  |---|---|---|---|
  | Zurich | ~~60~~ | 4 | 16 |
  | Basel | ~~40~~ | 2 | 8 |
  | Bern | ~~20~~ | 1 | 4 |

  ≈ 28 checkouts/min for the chain (today ≈ 6). Numbers get tuned in the dev app.
- **Time in the store:** 30-60 real minutes → 1.25-2.5 s at 1 day = 1 min (uniform, i.e. jittered).
- **Arrivals** follow a rush-hour curve over the demo day, relative to the store's till throughput (from ≈ 0.3× to
  ≈ 1.5×), so the store fills up and turns customers away at the peak and empties again afterwards.
- **Only stub configuration.** Capacity and tills are properties of the external checkout systems; core's `Store` and
  the app don't change (same `cashpoint-purchases` topic, same `CashpointReceiver`). The learned reorder levels differ
  per store by themselves, since demand differs.
- **No occupancy in the UI** in this item: the app would need a new inbound (door counters). The stub logs occupancy,
  till queue, served and lost customers. Follow-up item `store-occupancy` (TO ELABORATE).
- **Two pods:** the simulation state is the external system's own state (in the stub, in memory) - fine. That the stub
  runs in every pod is the existing open point "stubs as separate deployments" in
  [`two-pods_wip.md`](docs/architecture/two-pods_wip.md); this item doesn't make it worse.

### Plan (APPROVED 2026-10-05)

1. **Simulation model** (`external-inbound-kafka`, package `cashpoint`, plain Java, no Quarkus):
   - `StoreConfig(String storeId, int capacity, int tills)`.
   - `StoreSimulation` - the state of one store: shoppers (each with the time it finishes shopping), the till queue
     (FIFO), each till's busy-until time, counters for served and lost customers. One method
     `int tick(Instant now, Duration dt)` advances the store and returns the number of customers who paid in this
     tick (= checkouts to send):
     1. arrivals: Poisson-distributed count with mean `arrivalRate(now) × dt`; each enters if occupancy < capacity,
        else is counted as lost;
     2. shoppers whose shopping time is over join the till queue;
     3. every free till takes the next customer from the queue for one till time; a customer whose till time is over
        has paid and leaves (frees a place).
     Occupancy = shoppers + till queue + customers at a till.
   - `arrivalRate(now)` = till throughput (`tills / till time`) × rush factor; the rush factor is a sine over the
     demo day between 0.3 and 1.5 (constants in the class).
   - Randomness through an injected `RandomGenerator`, durations through a `SimulationTiming` record (`day`,
     `tillTime`); stay = `day × uniform(30, 60) / 1440`, till time = `tillTime ± 20 %` (like the supplier lead time
     and the carrier transit time).
2. **`CashpointStub`** keeps its job (read stock via `ProductsApiClient`, build a basket, send a `PurchaseRequest`),
   but is driven by the simulations:
   - `@Scheduled(every = "${cashpoint-stub.tick}", delayed = "30s", concurrentExecution = SKIP)`; each tick calls
     `tick()` on the three `StoreSimulation`s and sends one checkout per paying customer (today's basket logic:
     2-4 in-stock products, 1-3 units each; nothing in stock → the customer leaves without a purchase, as today).
   - Every 10 s it logs per store: occupancy / capacity, till queue, served and lost since the last log line.
   - Store configs come from the config below (`@ConfigMapping(prefix = "cashpoint-stub")`); `STORE_IDS` goes.
3. **Config** (`app-server/application.properties`, new section "Cashpoint stub", like the other stubs):
   ```
   cashpoint-stub.tick=100ms
   cashpoint-stub.day=1m
   cashpoint-stub.till-time=15s
   cashpoint-stub.stores.zurich.capacity=60
   cashpoint-stub.stores.zurich.tills=4
   cashpoint-stub.stores.basel.capacity=40
   cashpoint-stub.stores.basel.tills=2
   cashpoint-stub.stores.bern.capacity=20
   cashpoint-stub.stores.bern.tills=1
   %test.cashpoint-stub.tick=off
   ```
   plus `-Dcashpoint-stub.tick=off` in `e2e-playwright/playwright.config.ts`. Today the stub starts selling after
   30 s in tests and e2e, too, where only the tests should move stock. (`tick=off` like `inventory.demand-period=off`,
   instead of the separate `enabled` switch mentioned during elaboration - one property fewer.) `cashpoint-stub.day`
   is its own property, since `inventory.demand-period` is `off` in tests.
4. **Tests** (new `external-inbound-kafka/src/test`, JUnit 5 + AssertJ from the parent POM): `StoreSimulationTest`
   with a seeded `RandomGenerator` and a hand-moved clock:
   - a customer who entered pays exactly once, after shopping time + till time;
   - occupancy never exceeds capacity; arrivals at a full store count as lost;
   - with 1 till, paying customers per minute ≤ 60 s / till time (with jitter: a tolerance);
   - more tills → more paying customers under the same arrivals.
   The existing `CashpointViaKafkaFlowTest` stays as it is (it publishes its own purchases).
5. **Docs** (update-architecture-docs skill): `concepts.md` (cashpoint stub section), `README.md` (simulated
   checkouts), `architecture-module-participants.md` (`CashpointStub`, `StoreSimulation`),
   `architecture-flow-kafka-reference.md` (producer line), `two-pods_wip.md` (`@Scheduled` every 10 s → tick);
   `docs/ai/session-notes.md` baseline. New PLAN item `store-occupancy` (TO ELABORATE).
6. **Verification**: `external-inbound-kafka` unit tests, full app-server suite, e2e (`--retries=0`); then the dev
   app: watch the stub's log lines over a few demo days (full stores at the peak, lost customers) and check that the
   learned reorder levels differ per store; tune capacities/tills/till time if the volume is off.

Result 2026-10-05: implemented as planned (staged). `StoreSimulationTest` 6/6, app-server 151, e2e 26/26 (first run).
Deviations: the snapshot also counts *entered* customers (the test checks entered = paid + still inside); while at it,
`order_fruits_returns_200_with_empty_body` and the new audit-log order test wait for the Banana delivery at the DC -
it could land in the next test's freshly reset inventory (seen once).

Dev run (≈ 2 min): the purchase rate is as planned (Zurich ≈ 16/min at its 4-till cap, Basel ≈ 6, Bern ≈ 4; ≈ 26
for the chain), but **the capacity never binds**: 5-11 customers in Zurich, none turned away. With a stay of only
1.25-2.5 s almost everyone inside is at the tills, and the queue grows only while arrivals exceed the till rate - for
≈ 20 s of the 1-min day at 1.5×, i.e. ≈ 3 extra customers in Zurich. Decided (user): **drop the capacity** - only the
tills drive the purchases; nobody is turned away. Removed from `StoreSimulation`, `CashpointStubConfig`, the config
and the docs; the "never more than its capacity" test went. `StoreSimulationTest` 5, app-server 151; dev run as before
(Zurich 10-11 inside, 6 at the tills). Side note: at 15 s per customer one till serves only 4 customers per demo day,
so the rush-hour curve is hardly visible against the random arrivals. The per-store reorder levels were not checked
yet (needs a longer dev run).

**Capacity reinstated** (2026-10-05, with `store-occupancy`): without it nobody is turned away, so opening a till
could not raise sales. Now with a rush peak of 2.5× (was 1.5×) and capacities that fit the compressed time scale
(Zurich 16, Basel 10, Bern 6) - see `store-occupancy`.

## dc-seed: The DC starts with stock instead of empty (DONE)

Added 2026-10-05 at the user's request. Today the DC is empty at startup and after the admin reset: the Flyway
migrations only create the schema, nothing inserts stock, and a product's stock row only appears with its first
supplier delivery. The automatic stages build on existing rows only (`AutoPurchasingReceiver` re-checks the products
the DC already carries; the stores request what the DC carries), so after a fresh start or a reset nothing happens
until someone orders each product by hand - and the store simulation's customers find nothing to buy.

Proposal: seed the DC with every product of the catalog at its cold-start level, so the whole chain runs on its own.

Decided 2026-10-05:
- **How it enters: as supplier orders** - the seed places one order per product through the commodity Handlers, like
  the admin order forms; the stock arrives as ordinary supplier deliveries (lead time, audit trail, open supplier
  orders on `/admin`).
- **Amount: one fixed number for every product**: 500. When it arrives, the stores and the online FC pull their
  cold-start max at once (3 × 47 + 68 ≈ 210 per product), which leaves ≈ 290 at the DC - above its cold-start reorder
  point of 136, so it doesn't reorder right away; and well below the 2000 cap per supplier order.
- **Catalog in core** (`cross.products.Catalog`); the admin order forms are rendered from it (one list, not two).
- **When:** after startup and after the admin reset, through one core Handler.
- **Two pods:** "DC has no stock rows and no open supplier orders", checked and recorded in one transaction under a
  Postgres advisory lock.
- **Switch** `inventory.dc-seed.enabled`, off in `%test` and e2e.
- **Origin `SEED`** next to `MANUAL` and `AUTOMATIC`, visible on `/admin` and in the audit log.

Consequences of going through the suppliers:
- **Startup timing.** The REST/SOAP supplier stubs run in the same app; placing orders in a `StartupEvent` observer
  may call them before the HTTP server listens. The startup seed has to run a little later (e.g. a one-off
  `@Scheduled(delayed = ...)`, like the cashpoint stub's 30 s).
- **Idempotency gets harder** (two pods, or a restart while seed orders are still open): the check becomes "the DC
  has no stock rows *and* no open supplier orders", taken under a lock so that two pods can't both pass it.

### Plan (APPROVED 2026-10-05)

1. **Catalog** (core, `cross.products`): `record CatalogProduct(String name, ProductType type)` and
   `Catalog.PRODUCTS` - the 28 products of today's order forms, in their order (4 per type, 7 types). Only a list:
   orders of other names stay allowed (the e2e tests order unique product names through the JSON API).
2. **Origin `SEED`** (`SupplierOrderOrigin`, javadoc "the DC was seeded: it was empty after a start or a reset").
   Migration **`V3__seed_origin.sql`**: the `supplier_order.origin` check constraint gets `'SEED'` (drop and re-add;
   V1/V2 stay untouched). `replenishment_request.origin` is not affected.
3. **SPI** `SupplierOrderRepositorySPI.openSeed(List<CatalogProduct> products, int quantity)` → `List<SupplierOrder>`:
   in one transaction, `pg_advisory_xact_lock(<constant>)` (there is no row to lock yet), then - only if the DC has
   no stock row and there is no open supplier order - one `SEED` order per product; else an empty list. Implemented
   in outbound-postgres (`SupplierOrderService` + a `StockTable`/`SupplierOrderTable` count query each).
4. **Core**: `PurchasingHandler.seedDc(int quantity)` - `openSeed(Catalog.PRODUCTS, quantity)`, then audit
   `DC_SEEDED` ("28 products × 500") and `place(order)` for each, the same switch over `ProductType` as the automatic
   orders. A supplier that is down cancels its own orders (as today); the seed doesn't retry them - the next check
   finds open orders of the others and does nothing, and those products then come in only by hand. (Acceptable for a
   demo; noted in the javadoc.)
5. **Trigger** (inbound-event, new `DcSeedReceiver`, switch `inventory.dc-seed.enabled` + quantity
   `inventory.dc-seed.quantity=500`), following the user's preference for events over Handler → Handler calls:
   - `@ObservesAsync InventoryReset` → `seedDc` - right after the admin reset;
   - `@ObservesAsync LevelsRecalculated` → `seedDc` - covers the startup without a timer of its own: the first period
     close comes 1 min after the start, when the supplier stubs in the same app are reachable. The check is cheap and
     idempotent, so running it at every period close is harmless (it seeds only an empty DC).
   - Failures are audit-logged (`DC_SEED_FAILED`), like the other receivers.
   Result in dev: seed orders ≈ 1 min after start (right away after a reset), DC stocked ≈ 30 s later (lead time),
   stores and online FC pull at the next period close and receive it after the carrier's 20 s.
6. **Admin forms from the catalog**: `AdminPageVM` gets `catalog` (`List<CatalogProductVM>` name + type);
   `admin.ts` keeps the supplier tabs and form actions but takes each form's products from the catalog by type
   (`SUPPLIER_BOXES` loses its hard-coded product lists).
7. **Config**: `inventory.dc-seed.enabled=true`, `inventory.dc-seed.quantity=500`, `%test....enabled=false`;
   `-Dinventory.dc-seed.enabled=false` in `playwright.config.ts`. (In `%test` and e2e the period close is off anyway,
   but the reset would seed.)
8. **Tests**: `SeedFlowTest` (switch on via a test profile or by calling `PurchasingHandler.seedDc` directly, like the
   other flow tests call the Handlers): an empty DC gets 28 `SEED` orders and, after the deliveries, 500 of each
   product; a second call orders nothing; a DC with stock or an open order is not seeded. A concurrency test: two
   parallel `seedDc` calls → 28 orders, not 56. `AdminReceiverTest`: the page view carries the catalog. e2e unchanged
   (forms show the same products).
9. **Docs**: `architecture-flow.md` (event section: `DcSeedReceiver`, reset tree), `architecture-module-participants.md`
   (`Catalog`, `DcSeedReceiver`, `PurchasingHandler.seedDc`, `openSeed`), `architecture-flow-kafka-reference.md`,
   `two-pods_wip.md` (the advisory lock), new `flows/dc-seed.puml` + `flows/README.md`, `README.md` (the demo starts by
   itself), session-notes baseline.
10. **Verification**: app-server suite, e2e (`--retries=0`); dev app after a reset: seed orders on `/admin`, then DC
    and store stock, and the store simulation selling.

Result 2026-10-05: done (staged). Core 161, external-inbound-kafka 5, app-server 158 (`DcSeedFlowTest` 7), e2e 26/26
(second run; the first after the rebuild failed 14, the known double live reload).
The dev check found a wrong assumption in the plan: `DemandPeriodReceiver` fired right at the start (no `delayed`),
so the seed ran before the HTTP server listened - the REST/SOAP orders were refused and cancelled, the 4 Kafka ones
went through and then blocked every later seed ("no open order at all"). Two fixes, approved by the user:
- **Seeding per product** instead of all-or-nothing: `openSeed` orders every catalog product the DC has no stock row
  and no open order *of*, so a cancelled seed order is ordered again at the next period close (also closes the
  "supplier down → not retried" gap of plan step 4). Tests: `a_product_the_dc_carries_is_not_seeded`,
  `a_product_on_order_is_not_seeded`, `a_cancelled_order_is_seeded_again`.
- **The first period close one period after the start** (`DemandPeriodReceiver`: `delayed =
  "${inventory.first-period-close-delay}"`, 1m - a property of its own, since `delayed` rejects the `off` of tests/e2e):
  no supplier call before the HTTP server listens, and no zero-length first period that learned a demand of 0 (an
  existing distortion).
Dev run after the fixes (fresh database): no seed at the start, `DC_SEEDED` at t+60 s without `DC_SEED_FAILED`, all
28 products at 500 in the DC by t+105 s. (That the stores then pull at the next close was not watched in the dev app; the flow tests cover it.)
- **Startup seed after 5 s** (follow-up, 2026-10-05): the DC stayed at 0 for ~1.5 min after a start, which looked
  broken. `DcSeedReceiver.onStart` (`StartupEvent` → one-off Vert.x timer, `inventory.dc-seed.startup-delay=5s`, the
  seed on a worker thread) seeds once the HTTP server listens; the period close keeps its 1 min delay.

## store-occupancy: Show the stores' occupancy in the UI, add/remove tills (DONE)

Added 2026-10-05 as the follow-up of `store-capacity`. The store simulation (capacity, till queue, lost customers)
lives in the cashpoint stub, so the app doesn't know it. Showing it would need the external system to report it, e.g.
door counters publishing a `store-occupancy` Kafka topic, plus a receiver, an event and a section on `/locations`.
To elaborate: whether it is worth it for the demo, message shape and rate, where it is shown. Next item: to be started in
a new session (decided 2026-10-05).

Elaborated 2026-10-05. Worth it mainly for what it teaches: every Kafka inbound so far is an *event* (process once);
occupancy is a *state snapshot* (only the latest counts). Keyed by store, it suits a compacted topic, and storing it is
idempotent (newer overwrites, stale is ignored), so it needs no inbox, not even with two pods. It is also the first data
the app shows without acting on it, and it makes the till bottleneck of `store-capacity` visible. The user added:
**+/- buttons per store to open or close a till**, to watch the effect on the queue.

Decisions: compaction only mentioned in the docs (no topic config); shown on `/locations` only; current values only, no
history; the till change goes through the app (option A: UI → core → outbound port → checkout system), not from the
browser straight to the stub.

### Plan (APPROVED 2026-10-05)

1. **Message** (topic `store-occupancy`, Kafka key = storeId): `{storeId, measuredAt, inside, queuing, tills,
   tillsBusy}` - current values only, so a redelivered or reordered message is harmless. The stub sends one per store
   every 5 s, and one right after a till change.
2. **Stub** (`external-inbound-kafka`):
   - `StoreSimulation.setTills(n)`: opening adds a free till; closing removes a free till, or - if all are busy - the
     next one that becomes free (the customer at it finishes paying). The arrival rate stays tied to the *configured*
     tills, otherwise opening a till would also bring more customers and the queue would not shrink.
   - `CashpointStub`: `occupancy-out` channel (key = storeId); a till change is queued (concurrent map) and applied by
     the next tick, since the simulation is not thread-safe.
   - `CashpointTillsStub`: `PUT /cashpoint-stub/stores/{id}/tills` `{"tills": n}` → 204; unknown store 404; n outside
     1..8 → 400.
3. **Core** (`cross.occupancy`):
   - `StoreOccupancy(Store, measuredAt, inside, queuing, tills, tillsBusy)` with `parse()` / sealed
     `ParsedStoreOccupancy` (counts ≥ 0, tills 1..`TillCount.MAX_TILLS`).
   - `TillCount(Store, tills)` with `parse()` / `ParsedTillCount` (1..8).
   - `OccupancyHandler`: `record(StoreOccupancy)` (fires `OccupancyChanged(store)` if it was newer), `current()`,
     `setTills(TillCount)` → `boolean` (false + audit log if the checkout system refused or was unreachable).
   - `OccupancyRepositorySPI` (`saveIfNewer`, `findAll`), `CheckoutSystemSPI` (`setTills`).
4. **Outbound**: `outbound-postgres` `StoreOccupancyTable` + `OccupancyService`, migration `V4__store_occupancy.sql`
   (one row per store; upsert `on conflict … do update … where excluded.measuredAt > store_occupancy.measuredAt`).
   `outbound-httpclient` `CheckoutSystemClient` + `CheckoutSystemService` (rest client `checkout-system`). The
   admin reset does not touch the occupancy: it is the external system's state.
5. **Inbound**: `inbound-kafka` `StoreOccupancyReceiver` + deserializer: same dead-letter handling as
   `CashpointReceiver`; no audit entry per message (36 per minute), only invalid ones.
6. **UI** (`/locations`): per store card a line "N inside · **N queuing for a till** · tills busy/total" with − / +
   buttons (`POST /locations/{id}/tills`, form field `tills`); "No occupancy data" without a snapshot, greyed out when the
   snapshot is older than 30 s. Refreshed on a per-store SSE event `occupancyChanged-{storeId}` on the existing
   `/inventory/events` stream; the inventory fragment is not re-rendered.
7. **Tests**: `StoreSimulationTest` (open/close a till, closing a busy till), flow test via Kafka (valid, stale ignored,
   invalid, unknown store), `LocationReceiverTest`-style tests for the fragment and the till POST (app → REST → stub),
   e2e: "No occupancy data" on `/locations`.
8. **Docs**: update-architecture-docs (topic, receiver, SPIs, Services, endpoints), compaction mentioned in
   `architecture-flow-kafka-reference.md`, `two-pods_wip.md` (snapshot consumer needs no inbox; the till REST call
   reaches one pod's stub), `concepts.md`, `README.md`, `docs/ai/session-notes.md`.

Implemented as planned (staged): `StoreSimulationTest` 10, app-server 167, e2e 27/27. With the capacity follow-up: `StoreSimulationTest` 14, app-server 167, e2e 27/27 (second run; the first after the change mass-failed, the known double live reload). Not yet watched in the dev app. Deviations: the occupancy
message channel is `store-occupancy-out`; the flow test first waits until the receiver consumes (a probe report,
harmless since only the latest counts) - right after the start the consumer is not yet assigned and skips what is
published before (`auto.offset.reset=latest`).

### Follow-up: capacity back, so that tills matter (APPROVED 2026-10-05)

The user expected more tills to bring more sales. They didn't: without a capacity nobody is turned away, every customer
who enters pays sooner or later, so over a demo day the sales equal the arrivals and more tills only shorten the queue.
Decided (user): reinstate the store capacity - a full store turns new customers away (lost sales), and opening tills is
the only means against it. The old capacities (60/40/20 at a peak of 1.5×) never bound; a simulation of the model
(20 demo days) chose a peak of **2.5×** and capacities **Zurich 16, Basel 10, Bern 6** (small, since a stay is only
1.25-2.5 s - most customers inside are queuing or paying):

| Store (tills) | Capacity | Configured tills: paid / turned away per demo minute | +1 till | +2 tills |
|---|---|---|---|---|
| Zurich (4) | 16 | 15.4 / 7.3 | 19.4 / 3.5 | 21.4 / 0.8 |
| Basel (2) | 10 | 7.7 / 3.9 | 11.2 / 0.5 | 11.7 / 0.1 |
| Bern (1) | 6 | 3.8 / 1.5 | 5.5 / 0.1 | 5.5 / 0.1 |

The arrivals stay tied to the configured tills (the store's demand). The report gets `capacity` and `turnedAway`
(customers turned away in the last demo day - a current value, not a delta, so the snapshot stays idempotent), via
`V5__store_occupancy_capacity.sql` (V4 is already applied in the dev database). The line on `/locations`: "14 / 16
inside" (+ "full") · queuing · tills busy/open · − / + · "N turned away (last minute)".

## plain-sql: Replace JPA (Hibernate/Panache) with plain SQL in outbound-postgres (DONE)

Added 2026-10-04 at the user's request. The change stays inside `outbound-postgres` (~725 lines: 4 entities, 3 Services)
plus the test helper `TestInventoryHelper`; core and the SPIs don't change - the hexagon at work. Flyway stays and
owns the schema either way.

Assessment (2026-10-04) - no real disadvantage for this demo, a few costs:
- **More code for writes.** Today the Services change entity fields (`dcStock.availableAmount -= quantity`) and
  Hibernate's dirty checking writes them on commit. With SQL every change is an explicit `UPDATE`. That is more lines,
  but also clearer: what is written, and when, is visible in the code.
- **Row mapping by hand** (`ResultSet` → record) for 4 tables. Small, and it can map straight to core's records
  (`LocationStock`, `ReplenishmentRequest`, `Shipment`, `SupplierOrder`), so the entity → `toDomain()` step goes away.
- **SQL in strings is not checked at build time.** A typo shows up at runtime; the flow tests cover every query, so
  it would show up in the build, not in production. Today's JPQL strings are no better checked.
- **No schema check at startup**: Hibernate's `database.generation=validate` goes away. The flow tests against the
  Flyway schema take that role.
- **Ids**: Panache's pooled sequences (`*_SEQ`, step 50) become `bigint generated always as identity` with
  `INSERT … RETURNING id` (a new migration).

Gains: locking becomes explicit (`SELECT … FOR UPDATE`, possibly `SKIP LOCKED`), the Hibernate workarounds go away
(e.g. `productNameOf` "without loading, so it can be locked afterwards", first-level cache surprises), and the demo
shows one more persistence style. `@Transactional` keeps working with the Agroal datasource.

Decided 2026-10-05: plain JDBC with a small helper.

### Plan (APPROVED and done 2026-10-05)

1. **Dependencies** (`outbound-postgres/pom.xml`): drop `quarkus-hibernate-orm-panache`; add `quarkus-agroal` and
   `quarkus-narayana-jta` explicitly (today both come in through Hibernate; `@Transactional` and
   `QuarkusTransaction` need the latter). Agroal enlists its connections in the JTA transaction, so all statements
   of one `@Transactional` method share one connection and commit together - nothing changes for the callers.
2. **`Db` helper** (`cross.jdbc.Db`, `@ApplicationScoped`, injects the `AgroalDataSource`, ~50 lines):
   `query(sql, mapper, params...)` → `List<T>`, `queryOne(...)` → `Optional<T>`, `update(sql, params...)` → row
   count, `insert(sql, params...)` → id (`INSERT … RETURNING id`). Parameter binding turns enums into `name()` and
   `Instant` into `OffsetDateTime`; `SQLException` is wrapped in an unchecked exception. One connection per call
   (inside a transaction it is the transaction's connection).
3. **Migration `V2__identity_ids.sql`**: every `id` becomes `generated always as identity`, starting above the old
   sequence's last value + 50 (the pooled optimizer may have handed out ids up to there, and Kafka messages in flight
   may still refer to them), then the four `*_SEQ` sequences are dropped. A reset still never reuses ids.
4. **The `*Entity` classes are replaced, one table per step** (flow tests after each step):
   - `ReplenishmentRequestEntity` and `SupplierOrderEntity` → `ReplenishmentRequestTable` and `SupplierOrderTable`
     (beans holding the SQL of their table), rows mapped straight to core's `ReplenishmentRequest` /
     `SupplierOrder` records.
   - `ShipmentEntity` → `ShipmentTable`; core's `Shipment` has no product `type`, which `receiveShipment` needs, so
     it maps to a small package-private `ShipmentRow` record (`toDomain()`).
   - `StockEntity` → `StockTable` + `StockRow` record (id, demand and level columns are adapter internals, not in
     core's `Product`/`LocationStock`); `levels()`, `estimate()`, `toDomain()`, `toLocationStock()` move to the row.
   - Writes become explicit, relative where possible (`UPDATE stock SET availableAmount = availableAmount + ? WHERE
     id = ?`), so no in-memory copy can go stale. Where a loop needs the running value (`allocate` sharing the DC
     stock), the Service keeps it in a local variable.
   - Locking: `SELECT … FOR UPDATE` in exactly today's order (DC row, then requests/orders oldest first, then the
     target row). `productNameOf` stays (the lock order needs the product before the lock) but loses its Hibernate
     cache comment.
   - `ResetService`: four `DELETE`s via `Db`.
5. **Tests**: `TestInventoryHelper` uses `Db` instead of the `EntityManager`; no other test touches JPA (the
   `TestAuditLogHelper` is Mongo Panache and stays).
6. **Config/docs**: `quarkus.hibernate-orm.database.generation=validate` and its comment go (the flow tests against
   the Flyway schema take over that check); the V1 header comment notes that Hibernate is gone; README tech table,
   `architecture-module-participants.md`, `architecture-flow-kafka-reference.md`, `architecture-flow.md`,
   `two-pods_wip.md` (schema section) get the new class names and "plain JDBC"; `docs/ai/session-notes.md` baseline.
7. **Verification**: full `app-server` test suite and e2e (`--retries=0`); then the dev app (data from before V2
   survives the migration).

Result: 150 app-server tests green, e2e 25/25 (second run; the first after the rebuild failed 14, the known double
live reload). Deviations: plain absolute writes on locked rows (`shipped`, `status`, `delivered`) instead of relative
ones - the row lock already rules out a stale value; only the stock amount is changed relatively (`addAvailable`), so
the DC row snapshot inside one allocation needs no refresh. `request()` reads the new request again at the end, since
the allocation may ship to it (Hibernate returned the same managed instance). V1 is untouched: editing even its
comments changes Flyway's checksum and fails existing databases.

## admin-reset: Admin "Reset demo data" button (DONE)

Done 2026-10-05. Since Flyway, the dev data survives restarts, so `/admin` got a *Reset demo data* button (shell
header, `hx-confirm`) → `POST /admin/reset` → core `ResetHandler.reset()`: `ResetRepositorySPI.deleteAll()` (new
`ResetService` in outbound-postgres deletes stock, replenishment_request, shipment and supplier_order in one
transaction; the sequences stay, so ids remain unique), `AuditLogSPI.clear()` (the audit log is cleared, too), audit
`INVENTORY_RESET`, then the new `InventoryReset` event refreshes every page via SSE. Messages in flight are harmless: a
late supplier delivery adds to the DC, a late shipment arrival is ignored. Tests: `AdminReceiverTest` case; the e2e
test intercepts the POST (a real reset would wipe the data of the spec files running in parallel).

## faster-tests: Shorten the test runs (levers 1, 2, 3, 5 DONE; lever 4 DEFERRED)

Lever 4 (parallelism) deferred on 2026-10-06 at the user's request: come back to it when the tests become a bottleneck
again.

Added 2026-10-05 at the user's request: the test runs take too long. Measured on 2026-10-05 (`store-occupancy`):
- **app-server: 3:48 min** for 167 tests (+ build). The 7 slowest classes are exactly the 7 with a `@TestProfile`
  (`KafkaTransientFailureTest` 32 s, `KafkaMalformedMessageTest` 21 s, `SupplierLeadTimeFlowTest` 21 s,
  `AutoReplenishmentFlowTest` 20 s, `DcSeedFlowTest` 18 s, `AutoPurchasingFlowTest` 18 s, `ShipmentTransitFlowTest`
  17 s) - each profile restarts Quarkus (Kafka/Postgres/Mongo dev services, Flyway clean). Together ≈ 2.5 min of the
  run; the other 26 classes share one app.
- **e2e: ≈ 50 s** for 27 tests, plus the dev-server start; the first run after a code change can mass-fail (double live
  reload, see memory) and costs a second run.
- Many flow tests wait on Kafka round trips with `await().atMost(10, SECONDS)`.

To elaborate - candidate levers, cheapest first:
1. **Fewer Quarkus restarts:** merge profiles that only differ in config values that could be switched at runtime
   (e.g. the period timer / lead time / transit time via a test-only setter or a config the test reads), or group the
   profiled classes so ones with the same profile share an app.
2. **Run only what a change touches** during development (`-Dtest=…`, a fast "unit + affected flow tests" set) and the
   full suite before staging; the stub's plain unit tests already run in < 1 s.
3. **Shorter waits:** Awaitility poll interval / Kafka consumer `fetch.max.wait.ms` and `auto.commit` settings in
   `%test`, consumer group rebalance delay (`group.initial.rebalance.delay.ms` of the dev-services broker).
4. **Parallelism:** surefire forks per profile, or e2e workers - limited by the shared databases.
5. **e2e:** avoid the double live reload (start the e2e dev server after the build has settled, or run e2e against a
   packaged jar instead of `quarkus:dev`).

### Lever 1: fewer Quarkus restarts (APPROVED and DONE 2026-10-06)

What the 7 profiles override, and when the app reads it:

| Test class | Override | Read |
|---|---|---|
| `AutoPurchasingFlowTest` | `inventory.auto-purchasing.enabled=true` | per event |
| `AutoReplenishmentFlowTest` | `inventory.auto-replenishment.enabled=true` | per event |
| `DcSeedFlowTest` | `inventory.dc-seed.enabled=true`, `.quantity=500` | per event (the startup seed stays off) |
| `SupplierLeadTimeFlowTest` | `supplier-stub.lead-time=2s` | per delivery (`LeadTime`, 3 copies) |
| `ShipmentTransitFlowTest` | `carrier-stub.transit-time=2s` | per shipment (`CarrierStub`) |
| `KafkaMalformedMessageTest` | 4 channels remapped to `probe-*` topics | at startup |
| `KafkaTransientFailureTest` | 2 channels remapped to `transient-*`, stops channels for the rest of the instance | at startup |

The first five also set `quarkus.scheduler.enabled=false`, which is redundant: `%test` already has
`cashpoint-stub.tick=off` and `inventory.demand-period=off`, and the 26 unprofiled classes run with the scheduler on.

Decisions:
- **The five runtime-read settings become runtime-switchable** via MicroProfile Config's dynamic lookup: the main code
  injects `@ConfigProperty(...) Supplier<T>` instead of `T` (`AutoPurchasingReceiver`, `AutoReplenishmentReceiver`,
  `DcSeedReceiver` enabled + quantity, the 3 `LeadTime` copies, `CarrierStub`). A standard config idiom, not a
  test-only setter; production behaves the same. Fallback if Quarkus doesn't re-resolve per `get()`: one small
  switches bean in main code.
- **Test side (app-server only):** a `TestConfigOverrides` `ConfigSource` with a static mutable map and an ordinal
  above `application.properties`, registered via `src/test/resources/META-INF/services`. The 5 classes drop
  `@TestProfile` and set their overrides in `@BeforeEach` / clear them in `@AfterEach`, so all other tests keep the
  `%test` defaults.
- **The two Kafka profiles stay** (topic bindings are startup-time). Merging them into one profile would save one
  restart but needs a fixed class order, because the transient test stops `fruit-`/`vegetables-deliveries` for the
  rest of the instance - fragile; possible later step.
- Risk: async events left over from a previous test arriving while a switch is on. The existing `setUp()`s already
  wait until the reset went through; the full suite is run twice to check for flakiness.

Steps:
1. Spike with `AutoPurchasingFlowTest`: prove that the `Supplier` re-resolves from the runtime-mutated source. DONE
   2026-10-06: passes (5/5) sharing one instance with `SupplierOrderFlowTest`; without the override 2 tests fail, so
   the switch is what takes effect.
2. Convert the other 4 classes, drop the redundant `scheduler.enabled=false` overrides. DONE.
3. Full app-server suite twice; compare against 3:48. DONE: 167/167 green both times, app-server **2:12 / 2:09 min**
   (was 3:48). The slowest classes are now the two Kafka probe profiles (33 s + 22 s); the converted ones take 4-6 s.
4. Update this item with the measurements; docs/`concepts.md` where they mention the profiles. DONE: nothing to
   change - only the historical `split-inventory_wip.md` mentions the old profiles.
5. Stage, don't commit.

### Lever 2: run only what a change touches (APPROVED and DONE 2026-10-06)

Measured: full app-server suite 1:33-1:42; the two Kafka probe classes (own Quarkus instance each) ≈ 37 s of it; one
class (`-Dtest=LandingPageTest`, incl. reactor build + one Quarkus start) 25 s; `mvn test -pl core` 2 s.

Decisions:
- `KafkaMalformedMessageTest` and `KafkaTransientFailureTest` tagged `@Tag("slow")`; the quick suite is
  `-DexcludedGroups=slow` (surefire's own user property, no Maven profile).
- README "Running tests": the four tiers (core / single classes / quick / full) with times, and a "change in → tests"
  table. The full suite still runs before staging.
- Mentioned only: Quarkus continuous testing (`quarkus:test`) for interactive use.
- Rejected: deriving the affected tests from a diff (a module → test mapping script) - too much machinery for 28
  classes.

Measured after: quick suite **161 tests, 66 s**; full suite 167 tests, 102 s (green, the tagged classes still run);
`-Dtest='ShopReceiverTest,Cashpoint*'` 22 tests, 27 s.

### Lever 3: shorter waits (APPROVED and DONE 2026-10-06)

Where the waiting goes (app-server ≈ 2:10 after lever 1, from the surefire reports):

| Cause | Cost |
|---|---|
| Awaitility's default poll delay (100 ms before the first check): 79 `await()`s, 25 of them in `@BeforeEach`. E.g. `ProductApiReceiverTest`: 51 tests in 6.2 s ≈ the `setUp()` await | est. 15-25 s |
| Negative waits (`await().during`): 5 s in the persistent-failure test, 4 × 1 s in `AutoReplenishment`/`AutoPurchasing` | 9 s |
| `countRecords()` on an empty DLQ: `poll(3s)` always waits the full 3 s, called twice | 6 s |
| `@Retry` delay 1 s (+ jitter): 1 retry in the transient test, 3 in the persistent one | ≈ 4 s |
| Lead/transit time 2 s in the 3 timing tests | ≈ 6 s, by design |
| Startup of the two Kafka profile classes | ≈ 27 s, lever 1 territory |

**Kafka is not the bottleneck:** an order → Kafka → delivery round trip takes 0.25-0.4 s per test. The consumer/broker
settings (`fetch.max.wait.ms`, rebalance delay) are therefore dropped from this lever.

Decisions:
- **A. Awaitility defaults:** poll delay 0, poll interval 50 ms, set once for the app-server test JVM. Open: where -
  a JUnit extension might set it in another classloader than the one Quarkus loads the tests with. Spike first,
  measured on `ProductApiReceiverTest`; fallback a `TestAwait` helper (touches the 25 `@BeforeEach` awaits).
- **B. `@Retry` delay in `%test` only:** 100 ms, jitter 0 (`quarkus.fault-tolerance.global.retry.*`, names to verify).
  Production keeps 1 s.
- **C. `countRecords()` without polling:** the DLQ's end offset via `AdminClient` (0 if the topic doesn't exist) -
  instant, and the same check.
- **D. Persistent-failure test:** `during(5s)` → `during(2s)` (a message is normally consumed in ≈ 0.3 s). The 1 s
  negative waits stay.
- Rejected: lead/transit time 1 s - `SupplierLeadTimeFlowTest` asserts the order call returns in < 1 s and nothing
  arrived yet; with 1 s ± 20 % that gets flaky.

Expected: ≈ 15-20 s from B-D plus whatever A shows; measured, not promised.

Steps:
1. Spike A, measure. DONE 2026-10-06: `FastAwaitility`, a `QuarkusTestBeforeClassCallback` (META-INF/services) that
   sets the defaults per `@QuarkusTest` class, so they land in Quarkus' classloader. `ProductApiReceiverTest`: 51 tests
   6.8 s → 1.4 s (median 126 → 19 ms); `AutoReplenishmentFlowTest` 7.5 → 7.1 s (dominated by its `during` waits).
2. B, C, D. DONE: `%test.quarkus.fault-tolerance.global.retry.delay=100` (+ `delay-unit=millis`, `jitter=0`);
   `countRecords()` reads the end offset via `AdminClient`; `during(2s)`. Persistent-failure test 13.7 → 3.8 s,
   transient 5.8 → 1.2 s.
3. Full suite twice; compare against 2:10. DONE: the first two runs (1:38 / 1:32) failed - the faster polling exposed
   two existing bugs (fixed, approved 2026-10-06):
   - `StoreOccupancyFlowTest` (test bug): `getInt("vm.report.inside")` inside `untilAsserted` threw a
     `NullPointerException` while no report was there yet, and Awaitility only retries on `AssertionError`s; it only
     passed because the first check used to come 100 ms late. Now `.<Integer>get(…)`, a failing assertion instead.
   - `DcSeedFlowTest.concurrent_seeds_order_once` (production race, `SupplierOrderService.openSeed`): the "DC carries
     it" and "an order is open" checks are separate statements under READ COMMITTED; a delivery committing between
     them (stock first missing, then the order already delivered) made the seed order the product again. Fix: check
     the open order first, then the stock - every interleaving sees one of the two.
   After the fixes: 167/167 green twice, app-server **1:33 / 1:34 min** (was 2:10, before lever 1 3:48);
   `DcSeedFlowTest` + `StoreOccupancyFlowTest` green 5 more times in a row.
4. Update this item; stage, don't commit. DONE.

### Lever 5: e2e without the live reload (APPROVED and DONE 2026-10-06)

Cause: Playwright starts the `webServer` (`quarkus:dev`) *before* `globalSetup`, whose `mvn install` then replaced the
classes under the running server - a ≈ 10 s live reload on the first request, absorbed by a warm-up loop. Right after
a code change two reloads could overlap (`ClassCastException`, mass timeouts, a second run).

Decisions:
- **Build first, inside the `webServer` command:** `mvn install -DskipTests -q && mvn -pl app-server quarkus:dev …`
  (same `-D` flags), `timeout` 120 → 240 s. The build is gone from `global-setup.ts` (only a warm-up stays, see below).
- `retries: 1` → `0`: it only absorbed the reload window; a retry now would hide flaky tests.
- Rejected: e2e against the packaged jar - Dev Services only exist in dev/test mode, it would need its own
  docker-compose.

Measured (27 tests, total wall time incl. build and server start, no server on :8080):
- Before: 57 s (with `--retries=0`).
- After, first run right after a source change (whitespace in `ShopReceiver`): **39 s**, 27/27 green; second run
  **34 s**, 27/27 green.
- **Reused dev server** (`reuseExistingServer`, started by hand, source changed under it): 4/27 failed with
  `ERR_EMPTY_RESPONSE` / request timeouts - the first test request triggers the dev server's own live reload (13 s).
  The deleted warm-up used to absorb that.

Reused-server case, decided 2026-10-06 (option a): `global-setup.ts` is back, **warm-up only, no build**. It polls
`/admin` every 250 ms until it has answered OK for an unbroken 2.5 s. A plain "3 OKs in a row" at 250 ms was not
enough (3 failures again): Quarkus scans for changes at most every 2 s (`HOT_REPLACEMENT_INTERVAL` in
`VertxHttpHotReplacementSetup`), so all three OKs could come before the scan that starts the reload. Measured:
reused server with a changed source **27/27, 33 s** (one reload, absorbed); fresh run **27/27, 39 s** (the warm-up costs
≈ 2.5 s there).

## virtual-threads: Replace Mutiny with virtual threads? (DONE 2026-10-06)

Added 2026-10-06 at the user's request: elaborate whether replacing Mutiny with virtual threads simplifies the code,
and whether it is a good idea or not. Analysis first, no code until a plan is approved.

**Direction (user, 2026-10-06):** the demo's programming model must conform to a modern Quarkus app: not Mutiny for
everything, and no blocked platform threads, even in the demo. Background, migration guidance for large Mutiny code
bases, and this demo: `docs/architecture/virtual-threads-vs-mutiny.md`, `virtual-threads-migrating-from-mutiny.md`,
`virtual-threads-in-this-project.md`.
This supersedes option A below: next step is a conversion plan (`@RunOnVirtualThread` on REST/`@Scheduled`, Kafka
receivers with max concurrency 1, SSE/`DeadLetterOrFailStop`/`LeadTime` unchanged) to be approved before code.
Precondition done 2026-10-06: Java 25 (`maven.compiler.release` 25, `.sdkmanrc`; Quarkus 3.33 can't build Java 27).

### Findings (2026-10-06)

**The code is already imperative.** No Handler, SPI or Service returns `Uni`/`Multi`; every Kafka `@Incoming` receiver
and stub is `@Blocking` (worker thread, one message at a time, in order); the REST/SSE receivers with plain return types
already run on Quarkus' worker pool; JDBC (`outbound-postgres`), MongoDB Panache (classic, blocking) and CXF are all
blocking. So there is no reactive pipeline that virtual threads could turn back into straight-line code. Mutiny can't
leave the classpath either: `quarkus-rest` and `quarkus-messaging` are built on it.

What is left of Mutiny in our code, use by use:

| Where | What Mutiny does | Without Mutiny | Verdict |
|---|---|---|---|
| `InventoryEventsReceiver` (`GET /inventory/events`) | merges 3 `Flow.Publisher`s + a heartbeat into one SSE `Multi`; holds no thread while idle | `SseEventSink` + a loop on a virtual thread: own subscriber/queue, heartbeat timer, close/cleanup on disconnect | keep - `Multi` is the idiomatic Quarkus SSE type and shorter |
| `DeadLetterOrFailStop` | `handle(...)` returns `Uni<Void>` | impossible - the signature is SmallRye's `KafkaFailureHandler` SPI; we only pass the delegates' `Uni` through | keep (not ours to change) |
| `LeadTime` (3 copies) | `Infrastructure.getDefaultWorkerPool().schedule(...)` - "Mutiny" only by name, it's Quarkus' worker pool on Vert.x timers | `Thread.startVirtualThread(() -> { sleep(delay); action.run(); })` - also drops the 1 ms Vert.x workaround | possible, but pending deliveries would then survive an app stop / dev live reload (the worker pool's timers die with Vert.x), firing into closed emitters - would need own tracking + shutdown. Not simpler overall |

**Virtual threads where there's no Mutiny today** (the actual "switch"):
- Kafka receivers: `@RunOnVirtualThread` on `@Incoming` processes messages **concurrently and unordered** (default max
  concurrency 1024 per method, see the Quarkus "Virtual Thread support with Reactive Messaging" guide). That breaks what
  the receivers rely on: in-order processing per channel, the fail-stop of `DeadLetterOrFailStop` (offset not committed,
  next messages not processed), and ordered occupancy reports. Capping max-concurrency to 1 brings order back but then
  gains nothing over `@Blocking`. **Clear no.**
- REST receivers: `@RunOnVirtualThread` would work (same code, other thread type), but simplifies nothing. Benefit only
  under many concurrent blocking requests - not this demo's bottleneck (that's tills/stock, see the flow view).
- Pinning: our main code has no `synchronized`; Postgres driver 42.7.x uses locks. The JVM fix for `synchronized`
  pinning (JEP 491) needs a Java 24+ runtime: local JDK is 25, but `maven.compiler.release` is 21 - only relevant if
  ever adopted.
- Tests: unordered Kafka processing would make the flow tests (and `KafkaTransientFailureTest`'s fail-stop
  assertions) nondeterministic.

### Conclusion

Replacing Mutiny with virtual threads **does not simplify** this code base (Mutiny is in 3 small spots, two of them
mandated by Quarkus/SmallRye APIs) and is **not a good idea** for the Kafka side (loses ordering and fail-stop). Virtual
threads would only pay off as a throughput measure under high concurrent blocking load, which the demo doesn't have.

### Options (user to decide)

- **A (recommended): close as "not worth it"**, no code change. Optionally fix `LeadTime`'s javadoc ("Mutiny's worker
  pool" → "Quarkus' worker pool") so the code doesn't suggest a Mutiny dependency that isn't really there.
- **B: showcase only** - `@RunOnVirtualThread` on one REST receiver as a demo point, documented as "no functional
  change". Small, but adds a second threading model to explain.
- **C: `LeadTime` on virtual threads** - rejected above (shutdown/reload handling makes it longer, not shorter).

### Conversion plan (APPROVED 2026-10-06)

Goal: no blocking I/O on a platform thread in the app; Mutiny only for streams and framework interfaces; existing
libraries (JDBC, classic Mongo Panache, CXF, REST client, Kafka) unchanged.

Entry points that run blocking code today, and their change:

| # | Entry point | Today | Change |
|---|---|---|---|
| 1 | Kafka `@Incoming` (10 in `inbound-kafka`, `CarrierStub`, `NonFoodSupplierStub`) | `@Blocking`: worker thread, ordered | `@RunOnVirtualThread` instead of `@Blocking`, plus one global `smallrye.messaging.worker.<virtual-thread>.max-concurrency=1` (applies per method) to keep one-at-a-time processing and fail-stop |
| 2 | REST receivers (`AdminReceiver`, `ShopReceiver`, `LocationReceiver`, `AuditLogReceiver`, `ProductApiReceiver`, `LocationApiReceiver`; stubs `Fruit/Vegetables/DairySupplierStub`, `CashpointTillsStub`) | worker thread | `@RunOnVirtualThread` on the class |
| 3 | `@Scheduled` (`DemandPeriodReceiver`, `CashpointStub`) | worker thread | `@RunOnVirtualThread` on the method |
| 4 | `@ObservesAsync` in `inbound-event` (`DeliveryEventReceiver`, `AutoReplenishmentReceiver`, `AutoPurchasingReceiver`, `ShipmentCatchUpReceiver`, `DcSeedReceiver`) | CDI async executor = worker thread, calls Handlers (JDBC, supplier calls) | the observer hands the work to an injected `@VirtualThreads ExecutorService` (Quarkus); the existing try/catch + audit log moves into the task unchanged |
| 5 | `DcSeedReceiver.onStart` (Vert.x timer + `executeBlocking`) | worker thread | timer callback submits to the same virtual-thread executor |
| 6 | SOAP stubs (`external-outbound-soap`, CXF endpoints) | CXF worker thread | spike: check whether quarkus-cxf can run service methods on virtual threads; if not, leave them (simulated external system) and document the exception |

Unchanged on purpose: `InventoryEventsReceiver` (SSE `Multi`, no thread held), `InventoryEventBroadcaster` (only
`offer`s, non-blocking), `DeadLetterOrFailStop` (SmallRye `Uni` SPI), `LeadTime` (timer, no thread held while
waiting; only its javadoc "Mutiny's worker pool" → "Quarkus' worker pool").

Rejected for #4: `fireAsync(event, NotificationOptions.ofExecutor(...))` in core - it would put a threading concern into
the hexagon's core. The adapter (`inbound-event`) is the right place.

Steps:
1. **Spike Kafka** (decides #1): convert one receiver, confirm with `KafkaTransientFailureTest` /
   `KafkaMalformedMessageTest` that retry, fail-stop and dead-lettering behave as with `@Blocking`, and with a
   temporary log line that messages run one at a time on virtual threads. Same spike: quarkus-cxf support (#6).
2. Convert #1 (all), #2, #3, #4, #5 (#6 per spike).
3. **ArchUnit rule** in the existing `ArchitectureTest`: no `@Blocking` in our modules; REST resource methods
   (except `Uni`/`Multi` returns), `@Incoming` and `@Scheduled` methods carry `@RunOnVirtualThread` (method or class).
   Keeps new code from silently falling back to platform threads.
4. **Pinning check, once:** run the full suite with JFR and look for `jdk.VirtualThreadPinned` events
   (JDBC, Mongo driver, CXF, Kafka client); report, fix only what is ours.
5. Docs: split `virtual-threads-vs-mutiny.md` into three (user, 2026-10-06; essentially just splitting): general
   background, this project (mark done, add the `@ObservesAsync` row it is missing), and migrating a code base that
   uses Mutiny heavily today. Also
   `architecture-module-participants.md` / `architecture-flow.md` / `flows/dc-seed.puml` (worker thread → virtual
   thread), `LeadTime` wording.
6. Full app-server suite + e2e, then stage.

**Progress (2026-10-06):**
- Step 1 spike DONE: without the cap, 10 fruit messages ran concurrently and finished out of order; with
  `max-concurrency=1` one at a time, in order, on virtual threads; retry, fail-stop and DLQ tests green. Kept as
  `KafkaTransientFailureTest.messages_are_processed_one_at_a_time_in_order` (verified to fail without the cap).
  Fixed a latent race in the fail-stop test it exposed (it "recovered" between attempt 4's audit entry and its failure).
  quarkus-cxf 3.33.2 has no virtual-thread support for service endpoints; the SOAP stubs don't block (they only
  schedule the delivery), so #6 stays as is.
- #1 (12 Kafka consumers), #2 (10 REST classes), #3 (2 `@Scheduled`) DONE; ArchUnit rules
  `entry_points_run_on_virtual_threads` (verified to fail on a missing annotation) and
  `nothing_runs_on_platform_worker_threads` DONE; full suite 168/168 green. Staged.
- **#4 BLOCKED, decision needed:** ArC notifies all async observers of one event serially in ONE task
  (`EventImpl.fireAsync`: "async observers are notified serially") on the platform worker pool. A per-observer hand-off
  to virtual threads would run e.g. DcSeed, AutoPurchasing, AutoReplenishment and ShipmentCatchUp on
  `LevelsRecalculated` in parallel (risk: duplicate supplier orders). Options: (A) core fires with
  `NotificationOptions.ofExecutor(executor)`, the `Executor` injected via a core qualifier and produced by an adapter
  as Quarkus' `@VirtualThreads` executor - same serial semantics, ~30 call sites in core; (B) one single-threaded
  virtual-thread executor in `inbound-event` that all observers hand off to - inbound-event only, but serializes ALL
  event reactions globally; (C) leave observers on platform threads, documented exception.
- #4 DONE with option A (user, 2026-10-06; a Kafka-based variant was considered and rejected: separate consumers
  would run the reactions in parallel just the same): core `cross.events.AsyncEvents` + qualifier `@EventExecutor`,
  13 handlers use it instead of `Event<…>`; `inbound-event` `EventExecutorProducer` produces Quarkus' `@VirtualThreads`
  executor. Guards: ArchUnit `async_events_are_fired_only_through_async_events`, `AsyncEventsTest`. #5 DONE
  (`DcSeedReceiver.onStart` timer → `@VirtualThreads` executor).
- Step 4 DONE: full suite under JFR, `jdk.VirtualThreadPinned` threshold 0 ms: ~1,700 virtual-thread events, 0 pinned.
- Step 5 DONE: doc split into `virtual-threads-vs-mutiny.md` (general), `virtual-threads-migrating-from-mutiny.md`
  (Mutiny-heavy code bases; plus 3 lessons from this conversion) and `virtual-threads-in-this-project.md`; module
  participants, flow doc, 2 diagrams, `LeadTime` javadoc, docs index, session notes updated.
- Step 6 DONE: app-server 172/172, e2e 27/27. Staged.

Risks: ordering with max-concurrency 1 is to be verified, not assumed (step 1); the Agroal pool (default 20) becomes
the concurrency limit for HTTP - irrelevant at demo load, noted in the doc.

## auto-tills: Open and close tills automatically (DONE 2026-10-07)

Added 2026-10-07 at the user's request. Today a till only opens or closes when someone clicks − / + on `/locations`.
The app already receives everything it needs to decide this itself (the `store-occupancy` snapshots) and already has the
way to act (`OccupancyHandler.setTills` → `CheckoutSystemSPI`). This item adds the decision: the first time the app
*acts* on the occupancy instead of only showing it.

### Plan (APPROVED 2026-10-07, with the − / + buttons removed)

1. **Policy in core** (`cross.occupancy`): `TillPolicy`, a pure function `decide(StoreOccupancy) → Optional<TillCount>`,
   with hysteresis so it doesn't flap:
   - **open** one till when the store is full (`inside >= capacity`) or more than one customer per open till is
     queuing (`queuing > tills`);
   - **close** one till when nobody is queuing and at least two tills are free (`queuing == 0 && tillsBusy <= tills - 2`):
     a till costs staff, otherwise "open all 8" would always win;
   - bounds: at least 1, at most `TillCount.MAX_TILLS` (8); one step per decision.
2. **Cooldown:** after a change, no new decision for that store until a report *measured after the change plus 10 s*
   (= 2 reports) arrives, so the till has an effect before the next judgement. Last change per store kept in memory in
   `AutoTillsHandler` (core).
3. **Trigger:** `AutoTillsReceiver` in `inbound-event`, `@ObservesAsync OccupancyChanged` → `AutoTillsHandler`
   (looks up the current snapshot, asks `TillPolicy`, calls `CheckoutSystemSPI.setTills`). Same shape as
   `AutoReplenishmentReceiver`: config `inventory.auto-tills.enabled` (dev `true`, `%test` `false`), read per event
   via `Supplier<Boolean>` so a flow test can switch it on without its own profile. Audit: `AutoTillsHandler:
   TILLS_OPENED` / `TILLS_CLOSED` with the reason (e.g. `zurich: 4→5, queuing 6, inside 16/16`), or
   `TILLS_CHANGE_FAILED` (replaces `OccupancyHandler: TILLS_CHANGED`).
4. **The − / + buttons on `/locations` are removed** (user, 2026-10-07), with `POST /locations/{id}/tills`,
   `TillCount.parse()` / `ParsedTillCount` and `OccupancyHandler.setTills`: the tills are only changed by
   `AutoTillsHandler`, which calls `CheckoutSystemSPI` itself. `/locations` shows an "auto" tag per store when the
   switch is on.
5. **Two pods:** `OccupancyChanged` fires only in the pod that consumes the store's partition, so only one pod decides
   per store; the in-memory cooldown is lost on a rebalance (harmless: at worst one extra step). Noted in
   `two-pods_wip.md`.
6. **Tests:** `TillPolicyTest` (plain unit test: open on full, open on queue, close on idle, no change in between,
   bounds 1 and 8); flow test via `TestOccupancyPublisher` with the switch on: a full-store report → stub receives
   `tills+1` + audit entry; a second report within the cooldown → no further change. e2e unchanged.
7. **Docs:** update-architecture-docs (new receiver/handler), `concepts.md`, `README.md`, `two-pods_wip.md`,
   `docs/ai/session-notes.md`.

Decided: the switch is config only (no runtime toggle on `/locations`). Thresholds get tuned in the dev app.

Implemented as planned (staged): core 2 new unit test classes (`TillPolicyTest`, `AutoTillsHandlerTest` - the
cooldown is tested there, with fake SPIs, not via Kafka), `StoreOccupancyFlowTest` (3 till-endpoint tests replaced by
one auto-tills test), core + app-server 171, e2e 27/27 (`-Dinventory.auto-tills.enabled=false` added). Not yet watched
in the dev app (thresholds untuned).

## store-metrics: Queue, throughput and occupancy over time (DONE 2026-10-07)

Merges the former items `till-metrics` (per store over time: queue, checkouts per demo minute, customers turned away)
and `occupancy-metrics` (customers inside vs. capacity over time, time spent full), both added 2026-10-07 to come after
`auto-tills`: the effect of the tills becomes visible as a trend, not only as the current snapshot. In flow terms: WIP
(queue), throughput (paid) and lost demand (turned away) side by side.

### Plan (APPROVED 2026-10-07, all recommendations taken)

1. **Throughput from the report:** the occupancy report gets `paid` = customers who paid at a till in the last demo
   minute, computed like `turnedAway` (stub: deque of payment times). The report stays a snapshot (idempotent). Message,
   `StoreOccupancy` (+ `parse()`), receiver, `store_occupancy` table (`V6__store_occupancy_history.sql`). Not counted in
   the app: purchases are not persisted, and with two pods each pod sees only its partitions.
2. **History in Postgres:** table `store_occupancy_history` (same columns, PK `(storeId, measuredAt)`), written by
   `OccupancyHandler.record` for every report that was newer (`on conflict do nothing`, so idempotent); rows older than
   30 min (`OccupancyHandler.RETENTION`) of the store are deleted on each append (3 stores × 12/min ≈ 1,100 rows). Not in
   memory: lost on restart, and with two pods each pod would only have its partitions' stores. Not touched by the admin
   reset (external system's state, like `store_occupancy`). SPI: `OccupancyRepositorySPI.appendToHistory(occupancy,
   keepSince)`, `history(store, since)`; `OccupancyHandler.history(store)` (last 10 min, `OccupancyHandler.WINDOW`).
3. **Window:** the last 10 real minutes (= 10 demo days, several rush hours), the raw 5 s points (~120 per store); no
   aggregation needed - `paid` and `turnedAway` already are per demo minute.
4. **UI on `/locations`:** under each store's occupancy line, in the same fragment (refreshed on
   `occupancyChanged-{storeId}`), two small inline-SVG charts, no chart library:
   - *Occupancy:* inside (line), capacity (dashed), full periods shaded; header "full N % of the last 10 min".
   - *Tills:* queuing and paid / min (lines), turned away / min (red), open tills (step line, own scale); header
     "Ø paid / min · Ø turned away / min".
   The VM carries the points and the summary values (computed in Java, `StoreMetricsVM`); the template only draws.
5. **Two pods:** the history is written by the pod consuming the store's partition, read by every pod via Postgres -
   one line in `two-pods_wip.md`.
6. **Tests:** `StoreSimulationTest` (`paid` counts the last demo minute); `StoreMetricsVMTest` (full %, averages);
   `StoreOccupancyFlowTest`: reports end up in the history, a redelivered one adds no row, the fragment carries the
   metrics; e2e unchanged ("No occupancy reported yet" without the stub).
7. **Docs:** update-architecture-docs (V6, history table, SPI methods), `concepts.md`, `two-pods_wip.md`, `README.md`,
   `docs/ai/session-notes.md`.

Implemented as planned (staged): `StoreSimulationTest` +1, `StoreMetricsVMTest` 3, `StoreOccupancyFlowTest` +2
(metrics on the fragment, retention), app-server 173, e2e 27/27. Deviations: a full report shades at most 10 s (so a
stub that stopped reporting isn't shown as full until now); the charts leave a 4 % margin above the maximum and below 0.
Not yet watched in the dev app (the charts need a few minutes of stub reports).

## store-purchases: Purchases table on the store pages (DONE 2026-10-08)

Added 2026-10-07 at the user's request. On the store pages (`location.ts`), above the Requests table, a Purchases table
with one row per purchase: number of products and timestamp - enough to see the sales flow next to the restocking it
triggers. To elaborate: purchases are not persisted today (no Postgres table; `PurchaseHandler` only changes stock), so
a source is needed (new table via Flyway, or the MongoDB audit log); how many rows (latest N?); whether "number of
products" means items or total quantity; whether the online dark store page gets it too; live update via the existing
inventoryChanged re-fetch.

### Plan (APPROVED 2026-10-08, all recommendations taken)

1. **Source: a Postgres table**, not the audit log (free text in MongoDB, shared with every other event, so a limit
   would cut the purchases arbitrarily). `V7__purchase.sql`: `purchase (id identity, locationId, products, units,
   purchasedAt)`. SPI `PurchaseRepositorySPI` (`append(location, purchase, at, keepSince)`, `findRecent(location,
   limit)`), `PurchaseService` + `PurchaseTable` in outbound-postgres. `PurchaseHandler` appends it after the deduction
   and the demand, in a write of its own (like `recordDemand`), before it fires `StockDeducted`, so the re-fetch sees it.
2. **Only completed purchases:** every store sale (also one with a stock discrepancy); a rejected online checkout is not
   recorded (it stays in the audit log).
3. **Columns:** *Time*, *Products* (distinct products), *Units* (total quantity). No item list.
4. **Rows:** the latest 10 (changed from 20 after the review, 2026-10-08; the Requests, too); on each append the location's rows older than 30 min
   (`PurchaseHandler.RETENTION`) are deleted. The admin reset deletes them, too (app data, like the requests).
5. **Online dark store too** - the same code path, so the shop's checkouts show up there.
6. **Live update:** in the inventory fragment, right column above the Requests, re-fetched on `inventoryChanged`. A
   purchase of products only the location has no row for fires no event; it shows with the next re-fetch.
7. **Two pods:** one line in `two-pods_wip.md` - a redelivered cashpoint message adds a second row (like
   `recordStoreSale` is not idempotent).
8. **Tests:** `CashpointFlowTest` (a sale leaves a row with products and units), `ShopReceiverTest` (a checkout leaves
   a row, a rejected one none), retention, reset deletes them, the inventory fragment carries the purchases; e2e: a
   shop purchase shows up on `/locations` for the online FC.
9. **Docs:** update-architecture-docs (V7, SPI, table), `concepts.md`, `two-pods_wip.md`, `README.md`,
   `docs/ai/session-notes.md`.

Implemented as planned (staged): `PurchaseTest` +1, `CashpointViaKafkaFlowTest` +1 (store sale incl. discrepancy and a
repeated product), `CashpointFlowTest` +1 (retention), `ShopReceiverTest` and `AdminReceiverTest` extended, e2e +1
(`location.spec.ts`); app-server 175, e2e 28/28. Time column shows `HH:mm:ss` only. Not yet watched in the dev app.

## manual-restock-tab: Manual restocking out of the way (DONE 2026-10-08)

Added 2026-10-08 at the user's request, to save screen space: the automatic replenishment covers the daily work, so
manual restocking is only for the exceptions it doesn't foresee (Christmas, say). Committed in b2f8493.

- **`/admin` in two tabs:** *Inventory* - the read-only product × location matrix, the pending requests and the open
  supplier orders (both kept there, the user's choice). *Manual restock* - the supplier order forms (REST / SOAP /
  Kafka) on the left, the DC's inventory with *Restock DC* quantity buttons on the right.
- **New fragment `GET /admin/dc-inventory-fragment`** (`UiRoute.AdminDcInventory`): same data as the inventory
  fragment, only the DC column rendered; re-fetched on every `inventoryChanged`, also while its tab is hidden.
- **`/locations` stock table slimmed:** the Avg / Min / Max / DC columns are gone (the levels are in the *Available*
  cell's title), `dcAvailableAmount` dropped from `LocationProductRowVM`, a single *100* request button per row.
  `QuantityButtons` moved into `admin.ts`.
- **Tests:** `AdminReceiverTest` (the DC fragment), `ReplenishmentFlowTest` adjusted; e2e `admin.spec.ts` opens the
  *Manual restock* tab first (`openTab` helper), `location.spec.ts` adjusted.
- **Docs:** `README.md`, `architecture-flow.md`, `architecture-flow-kafka-reference.md`,
  `architecture-module-participants.md`, `docs/ai/session-notes.md`.

## validation-tutorial: Mini tutorial: from no validation to parse, don't validate (DONE 2026-10-10)

Added 2026-10-09 at the user's request. A short tutorial retelling what we learned about validation in this app,
from receivers that passed raw input straight into the core (August 2026) to today's shape. Several small Markdown
files, each building on the previous one: first the Kafka receivers, then the HTTP receivers.

**Form** (decided 2026-10-09)
- **Location:** `docs/tutorial/validation/`, files `NN-<slug>.md` plus a `README.md` as index. English, like the rest
  of `docs/`.
- **Audience:** a Java developer who knows records and a bit of Quarkus, but not this project.
- **One running example:** fruit deliveries (Kafka) and fruit orders (HTTP); the other six commodities and the purchase
  are mentioned only where they add something new.
- **Each step has the same structure:** *Where we are* (the code from the previous step) → *The problem* (a concrete
  input that goes wrong) → *The change* (a small before/after snippet) → *What we gained* → *What is still wrong*
  (leads into the next step). Each file is meant to be read in about 5 minutes.
- **Snippets, no runnable code:** no example project, no Git tag per step. The snippets are meant to be copied and
  adapted by a developer building a similar app, so they are self-contained (imports that matter shown, unrelated code
  left out) and free of this project's incidentals where those don't help (supermarket names may stay as the example).
  The commits named in the steps below are sources for writing the step, not references in the tutorial text.
- **Detours:** rejected alternatives get a short "Detour" box in the step where we tried them, saying why we dropped
  them. The tutorial tells the story and `docs/architecture/validation.md` stays the reference: steps link to its
  Part 2 sections instead of repeating them.

**Steps** (15, decided 2026-10-09)

`README.md`: what the tutorial covers, the running example, the layers the reader will meet (transport → structure →
domain constraints → business rules), and the step list.

*Part 1: Kafka receivers*
1. `01-no-validation` - the starting point: `FruitDeliveryReceiver` passes `productName` and `quantity` straight to
   `InventoryAPI.updateFruitAmount(String, int)`. Problem: a quantity of `-5` or a blank name reaches the database.
2. `02-throwing-constructor` - a `FruitDelivery` record whose compact constructor throws. Gained: no
   invalid `FruitDelivery` can exist, so the core can take it as its type. Problem: an exception in a Kafka consumer
   is not a way to report bad data.
3. `03-optional-parse` - `parse()` returns `Optional<FruitDelivery>`, constructor `@Deprecated`. Problem: the reason
   is lost and the message is dropped silently; `@Deprecated` is only a hint. In the history, steps 2 and 3 arrived
   together (`d853c21` to `a3debd9`); the tutorial splits them so each step has one idea. Detour: an interface with a
   hidden `FruitDeliveryImpl`, replaced by the plain record in `a3debd9`.
4. `04-sealed-parse-result` - parse, don't validate: `FruitDelivery implements ParsedFruitDelivery`, a sealed interface
   with an `Invalid` that carries the reasons; the receiver `switch`es exhaustively, logs `Invalid` and carries on
   (`036eced`, `52f4501`). Detours: a generic `Parsed<T>` and a `Valid` wrapper (the record itself is the proof);
   why `ParsedXxx` has to be a separate file (cyclic inheritance).
5. `05-bean-validation` - the hand-written range check is replaced by `@NotBlank` / `@Min` / `@Max`, first with
   `validateValue` per property, then with `validateConstructorParameters` so that the annotations and the check
   can't drift apart (`7771fbc`); the shared `ConstructorValidation`. Detour: why Quarkus's `@Valid` doesn't work on
   `@Incoming`.
6. `06-enforcing-parse` - `@Deprecated` is replaced by an ArchUnit rule: inbound adapters may create domain values only
   via `parse()` (`14a2087`, `7cf2318`). The rule of thumb: untrusted input → `parse()`, trusted data → constructor.
7. `07-broken-messages` - a message that can't even be read (invalid JSON, a wrong field type, a tombstone) stopped
   the whole channel. Fix: a dead-letter topic, `UnprocessableMessageException`. Three kinds of bad message, three
   reactions: invalid → log and skip, unprocessable → DLQ, ...
8. `08-transient-failures` - ... and a failing database → `@Retry`, then fail-stop (`DeadLetterOrFailStop`,
   `40890b5`). Why not DLQ here: the next message would fail too. Closes Part 1 with a table of the three cases.

*Part 2: HTTP receivers*
9. `09-http-declarative-valid` - the obvious first attempt: `@Valid` on the request DTO, Quarkus answers `400`
   automatically. Problem: the constraints now exist twice, on the DTO and on the domain record `FruitOrder`.
10. `10-http-same-parse` - the same `parse()` / sealed `ParsedFruitOrder` as for Kafka; only the `Invalid` branch
    differs: it builds the `400` itself, with no exception mapper (`d57fb38`, `47754af`). The guarantee runs through
    the API and the SPI; the outbound adapter unpacks it only for its own wire format. Detour: deserializing the JSON
    directly into `FruitOrder` (it ends in a `500`).
11. `11-json-structure-errors` - a layer below the domain: a missing body, a missing field, `"quantity": "abc"`.
    `Integer` in the DTO, `StrictJsonReader`, `structureErrors()` that collects all errors, two resource-local
    mappers. Structure errors first, then the domain `parse()`.
12. `12-html-form-text` - the admin forms send the quantity as text: `parse(String, String)` validates against a
    private, never-called constructor (`@Pattern` "must be a number"), then delegates to `parse(String, int)`; the
    errors appear next to the form (htmx swaps the `400`).
13. `13-multi-item-purchase` - a purchase with several items: the `Purchase` aggregate, all-or-nothing, `Invalid`
    keyed by item index; empty cart rows filtered before parsing. Bonus: the bug where a negative quantity added
    stock.
14. `14-business-rules` - where validation ends: "not enough stock" is not invalid input but a business rule. Online
    checkout → `409` (row locks), cashpoint → sell, cap at 0 and log the discrepancy.
15. `15-recap` - the final picture in one table: layers × boundaries (Kafka / HTTP) and what each failure does; the
    rejected alternatives in one list, including `Validated<T>` for HTTP receivers (`2026-09-30`); links to
    `validation.md` and `kafka-unprocessable-messages.md`.

**Decisions (2026-10-09)**
- 15 steps, as listed.
- Snippets only, for copying and adapting; no runnable examples.
- `README.md` and `docs/README.md` each get one line linking to the tutorial; the tutorial does not link back to them
  (links to `docs/architecture/validation.md` and `kafka-unprocessable-messages.md` stay).

**Done 2026-10-10.** All 16 files written in `docs/tutorial/validation/`; README.md and docs/README.md link to
it. Two small deviations from the step list: the core API is called `InventoryHandler` throughout (the `*API`
interfaces of the time are an unrelated detail); and step 7 throws a plain `IllegalArgumentException` with
SmallRye's `dead-letter-queue` strategy, as it really happened (`5a4578a`), so that step 8 can show why that
sends transient failures to the DLQ and introduce `UnprocessableMessageException` there.

**2026-10-10:** moved to `docs/tutorial/validation-history/`. A short sibling guide for the current state,
`docs/tutorial/validation-new-feature/README.md` (what to do about validation when adding a feature, with a
checklist), sits next to it; both are linked from README.md and docs/README.md.
- To be continued in a new session: write `README.md` of the tutorial first, then the steps in order.

## avro-bakery-deliveries: Avro + schema registry on one delivery channel (DONE 2026-10-11)

Added 2026-10-11 at the user's request, after an elaboration. A pilot on **one channel, `bakery-deliveries`**
(producer: the SOAP bakery supplier stub in `external-outbound-soap`): delivery topics fit because the external
supplier owns their schema. All other channels stay JSON, so the docs can show both side by side. Bakery isn't used
by `KafkaMalformedMessageTest` / `KafkaTransientFailureTest`, so those stay as they are.

### Decisions (elaborated 2026-10-11)

- **Avro changes the wire format, not the validation mechanism.** It covers structure (fields present, types,
  nullability); `@NotBlank` / `@Min` / `@Max`, `parse()`, `ParsedBakeryDelivery`, the ArchUnit rule and core stay
  unchanged. A schema-conforming supplier can still send `quantity = -5`.
- **No trust in the producer.** The broker accepts any bytes and the deserializer trusts whatever schema id a message
  carries; broker-side schema-id validation exists only in Confluent Server / Redpanda, and even that doesn't check the
  payload. The consumer's guarantee comes from its own deserialization (writer schema → reader schema resolution):
  a message that doesn't decode → DLQ, as today.
- **Registry: Apicurio via Dev Services** (`quarkus-apicurio-registry-avro`), like Kafka: no manual setup in dev/test.
  Rejected: `mock://` (one JVM only, Confluent serdes) and registry-less single-object encoding (no central contract,
  no compatibility check; fallback if the test-time cost turns out too high).
- **The one design consequence: deserialization errors aren't all permanent any more.** An unreachable registry shows
  up as a deserialization failure too; `DeadLetterOrFailStop` would send every message to the DLQ during an outage.
  Registry I/O failures → fail-stop (transient); unknown schema id, garbage payload → DLQ (permanent).
- **The schema lives with the supplier** (`external-outbound-soap/src/main/avro/BakeryDelivery.avsc`, supplier
  namespace, e.g. `com.acmebakery.delivery`), **no schema module**. The consumer gets a copy at build time
  (`maven-resources-plugin` `copy-resources` in `inbound-kafka`, phase `generate-sources`, from
  `../external-outbound-soap/src/main/avro` into `target/avro`), and `avro-maven-plugin` generates the class from that
  copy (`stringType=String`; Quarkus's own Avro codegen only runs in modules with the Quarkus build plugin). The copy
  is not committed: the supplier's file is the single source, as a registry download would be in real life. No Maven
  dependency between the two modules; the reactor order stays as it is, since only a file path is shared.
- **Only the consumer generates classes; the supplier stub sends a `GenericRecord`** built from its `.avsc`. Both
  sides generating from the same schema would put two classes with the same full name into the one app JVM
  (`banDuplicateClasses` in `app-server` fails the build), and renaming the consumer's copy breaks the specific
  reader, which looks the class up by the writer schema's name. In real life the supplier is a separate JVM and this
  question doesn't arise; the stub is a stand-in, so a `GenericRecord` there is fine.

### Spike results (2026-10-11)

Spike code is the real code for steps 1-3 (kept, not yet staged); the two throwaway probe tests are deleted.

- **Versions:** the Quarkus 3.33.2.1 BOM brings Apicurio serdes 3.1.7 and Avro 1.12.1 (`avro.version` in the root
  POM for `avro-maven-plugin`). Dev Services starts `quay.io/apicurio/apicurio-registry:3.1.7` next to Kafka in dev
  and `@QuarkusTest`, container start ≈ 1.7 s (one-time image pull ≈ 40 s, 393 MB).
- **Wire format:** magic byte `00` + 4-byte content id + Avro binary (Confluent-compatible); no headers. Pinned
  explicitly (`headers.enabled=false`, `Default4ByteIdHandler`).
- **Copy + codegen in one module's `generate-sources` works** (declaration order). `mvn install` passes, including
  `banDuplicateClasses`. Dev mode (`mvn install` then `quarkus:dev`, as e2e does) works: SOAP order → Avro → DC +7.
  Dev mode from a cleaned module fails, but that is the same for every module ("has not been compiled yet").
- **The schema file lives in `src/main/resources/avro/`** of the supplier, not `src/main/avro`: the stub loads it
  from the classpath for its `GenericRecord`, and Quarkus's own Avro codegen (which scans `src/main/avro`) can't
  generate a second class from it.
- **Record name `DeliveryNotification`**, not `BakeryDelivery`: that is core's domain record, and the receiver needs
  both.
- **`use-specific-avro-reader` doesn't work under `@QuarkusTest`:** it finds the class by the writer schema's name
  through the thread's context class loader, which on the Kafka consumer thread is the JVM's `app` loader →
  `DeliveryNotification cannot be cast to SpecificRecord` → every message in the DLQ. Fix: our own
  `feature.bakery.DeliveryMessageDeserializer` (the name the other channels use) extends `AvroKafkaDeserializer` and
  pins the reader schema: `SpecificDatumReader(writerSchema, DeliveryNotification.getClassSchema(), SpecificData of
  the class's own loader)`. Arguably clearer anyway: the reader schema is our copy, explicitly.
- **Failure shapes** (what `DeadLetterOrFailStop` receives is always a `RecordDeserializationException` with only the
  message; the cause is lost - SmallRye keeps it only as strings in `deserialization-failure-*` headers):
  - no magic byte (e.g. JSON): `artifact reference cannot be null` → DLQ, original bytes;
  - unknown schema id: `ProblemDetails` (Kiota `ApiException`, status 404) → DLQ, original bytes;
  - tombstone: `UnprocessableMessageException` → DLQ, now a real tombstone (Avro DLQ serializer passes `null`);
  - **registry unreachable: `ConnectException` (in a `RuntimeException`/`ExecutionException` chain) → DLQ - the
    predicted bug, confirmed: a valid message dead-lettered.**
- **Fix for the outage (changes step 3):** not in `DeadLetterOrFailStop` (it can only match strings), but a SmallRye
  `DeserializationFailureHandler` bean, `cross.kafka.SchemaRegistryFailureHandler`
  (`value-deserialization-failure-handler`), which sees the real exception: registry unavailable (`IOException` in
  the chain, or `ApiException` ≥ 500) → retried 3× with 500 ms backoff, then thrown on → SmallRye reports it as
  fatal (`SRMSG18241`), the channel stops, nothing in the DLQ, offset uncommitted (fail-stop). Anything else →
  failure headers + `null`, i.e. the DLQ path as without a handler. `DeadLetterOrFailStop` stays unchanged.
- **Test time:** baseline before any change: full suite 1:44 (177 tests), quick suite 1:06. After the spike (Avro
  wired in, no new tests yet): full suite 1:47, 177/177 green. Final measurement in step 6.

### Plan

0. **Spike (DONE 2026-10-11, results above):** add the extension; check that the Apicurio Dev Service
   starts next to Kafka in dev and `@QuarkusTest`, which Avro / Apicurio serde versions the Quarkus 3.33 BOM brings
   (`avro-maven-plugin` must match), where the schema id travels (payload prefix vs. headers - pin it explicitly),
   what exception the deserializer throws for (a) registry unreachable and (b) unknown id, wrapped in SmallRye's
   `RecordDeserializationException`, what the DLQ does with the original bytes and headers, and that the
   copy-then-generate order works in one module's `generate-sources` (also from IntelliJ).
1. **Supplier side (`external-outbound-soap`, DONE in the spike):** `src/main/resources/avro/DeliveryNotification.avsc`
   (`productName: string`, `quantity: int`, namespace `com.acmebakery.delivery`); `BakerySupplierStub` sends a
   `GenericRecord` instead of `DeliveryMessage` (deleted); `bakery-deliveries-out` gets `AvroKafkaSerializer` with
   auto-register on (the supplier registers its own schema).
2. **Consumer side (`inbound-kafka`, DONE in the spike):** copy + codegen; `BakeryDeliveryReceiver` receives the
   generated `DeliveryNotification`; `RawBakeryDelivery` deleted; `DeliveryMessageDeserializer` now the Avro one with
   the pinned reader schema; DLQ value serializer = Avro serializer. The tombstone check stays. `parse()` unchanged.
3. **Registry outage (DONE, changed after the spike):** `SchemaRegistryFailureHandler` as above instead of a change
   to `DeadLetterOrFailStop` (Javadoc pointer added); retries configurable (`schema-registry-failure-handler.retries`
   = 3, `.backoff` = 500 ms, `%test` 100 ms, like the receivers' `@Retry`); comment block in `application.properties`.
4. **ArchUnit: dropped.** Core has no Avro/Apicurio on its classpath (checked with `dependency:tree`), so using it
   there is a compile error already; `ArchitectureTest` deliberately doesn't add rules the module graph enforces.
5. **Tests (DONE)**, in the two existing probe classes (no extra Quarkus restart):
   - `BakeryOrderDeliveryFlowTest` unchanged - proves the Avro path end to end (SOAP order → Avro delivery).
   - `KafkaMalformedMessageTest` +2: plain JSON, unknown schema id and a tombstone on the Avro topic → DLQ (the
     tombstone stays a tombstone), the next valid message is processed; schema-conforming `quantity = -5` →
     `INVALID`, skipped.
   - `KafkaTransientFailureTest` +1: bakery consumer pointed at a dead registry URL; a valid message → the handler
     gives up once, nothing received, nothing in the DLQ, offset 0. Checked that it fails without the handler (the
     message is dead-lettered).
   - `SchemaRegistryFailureHandlerTest` (unit, new in `inbound-kafka`): connect error / timeout / 5xx transient,
     404 / undecodable permanent. Helper `TestAvroProducer` (app-server tests).
6. **Test time (DONE):** full suite 1:44 → 1:47 (179 tests, all green), quick suite 1:06 → 1:06, e2e 29/29 in
   39.5 s (before: 34-39 s). No fallback needed.
7. **Docs (DONE):** `validation.md` (Part 1 "One channel with Avro: `bakery-deliveries`", Part 2 "Why an Avro schema
   doesn't replace `parse()`", references), `kafka-unprocessable-messages.md` (registry outages, project-independent),
   `architecture-flow-kafka-reference.md`, `architecture-module-participants.md`, `architecture-flow.md`,
   `two-pods_wip.md` (sections 4-6), `validation-new-feature/README.md`, `README.md`, `docs/ai/session-notes.md`.
   Follow-up at the user's request (2026-10-11): the validation-history tutorial got a Part 3 - step 15
   `15-avro-schema.md` (schema with the supplier, copy + codegen, own deserializer, no producer trust, `parse()`
   stays) and step 16 `16-registry-outage.md` (`SchemaRegistryFailureHandler`); the recap moved to `17-recap.md`
   (new table rows, five rejected alternatives); step 14 and the tutorial README lead into Part 3.

Out of scope: a schema-evolution demo (v2 with a defaulted field, a rejected incompatible change) - possible follow-up.

## cart-reservations: Stock is reserved as it goes into the cart (DONE 2026-10-11, committed 8585b13 + 3f4381e)

Added 2026-10-11 at the user's request, after an elaboration. Today a shortage is found only at checkout: online the
whole purchase is rejected (409, `OnShortage.REJECT`); in a store the sale is recorded anyway, stock capped at 0 and
a `STOCK_DISCREPANCY` logged (`OnShortage.CAP_AT_ZERO`). In the simulation the discrepancy comes from a race: the
cashpoint stub reads the stock over REST, the sale arrives later over Kafka. Instead, stock is **reserved when a
customer puts it into the cart**, in both channels, and the checkout sells the cart.

### Decisions (elaborated 2026-10-11)

- **Domain term "reservation"**, not "lock" (that word stays for the `SELECT … FOR UPDATE` row locks).
- **One mechanism for both channels:** a server-side cart (`Cart`, lines with reserved quantities). *Pick* = "this
  cart wants N of product P" → reserves `min(N, available)`, under the stock row's lock. That is the physical shelf:
  only one person at a time can pick apples, whoever comes first gets them, the next one gets what's left. A pick is
  never rejected, it is capped. *Checkout* = sell what the cart holds; it cannot fail on stock.
- **Pick sets, it doesn't add:** "cart wants 5" replaces the previous quantity (5 → 2 gives 3 back). Idempotent, so a
  redelivered Kafka message or a double blur in the browser changes nothing.
- **Reserving lowers `available_amount` directly**; the cart lines hold the reserved quantities (on hand = available +
  reserved, only computed for the "in carts" display). So `available_amount` *is* available-to-promise, and everything
  that reads it today already sees reserved stock as gone: the reorder trigger (`AutoReplenishmentReceiver` on
  `StockDeducted`), the pages, the stub's REST read. Rejected: a separate `reserved_amount` / computed ATP, which every
  reader would have to subtract.
- **Demand is recorded at pick time with the *wanted* quantity** (`recordDemand` moves from the checkout to the pick):
  "wanted 5, got 3" is exactly the lost demand the reorder levels should learn from. A pick that only changes a line
  records the difference when it goes up, nothing when it goes down. Ends today's double counting of a retried
  rejected cart.
- **Store carts don't expire** (user, 2026-10-11): what is picked is assumed to be bought at the checkout. So the
  store checkout always sells exactly the cart, and `OnShortage.CAP_AT_ZERO`, `recordStoreSale` and
  `STOCK_DISCREPANCY` go away (they'd only come back with simulated theft/damage).
- **Online reservations expire 15 min after the cart's last activity** (`expires_at`): a pick, or typing in a
  quantity field (user, 2026-10-11: typing must restart the timer too). Typing sends a *touch* that only renews
  `expires_at`, at most once a minute; the quantity is still reserved only when the field is left. Rejected: picking
  while typing (`input changed delay:500ms`) - it would reserve half-typed values (typing "12" briefly reserves 1)
  and blur the demand (12 → 1 → 15 would count 15). Expiry cancels the reservation: the reserved amounts go back into stock (`StockDeducted` fired;
  the event then means "available changed", renamed to `StockChanged` in step 1) and the cart is deleted. The
  **shop form is cleared**: the shop renders its quantities from the server-side cart (cookie), so the re-fetch the
  `StockChanged` event already triggers shows empty fields, plus the note "Your reservation expired - the products
  are back in stock". A checkout with an expired cart therefore has nothing to sell: the same note, no 409.
- **The JSON API checkout (`ProductApiReceiver`) stays one-shot all-or-nothing**, without a cart: a machine client has
  no "field left" moment. It is the only remaining user of the reject-on-shortage path, so `OnShortage` (one value
  left) is deleted and `deductAll` always rejects.
- **Store first**, then online: the store gets the new WIP number for the flow view ("in carts": goods between shelf
  and till, which pile up when the tills are the bottleneck).

### Plan

1. **Core + Postgres:** `V8__cart.sql`: `cart (id uuid, locationId, expiresAt nullable - null for store carts)`,
   `cart_line (cartId, productName, reserved, wanted)`. `CartHandler` (`pick(location, cartId, product, wanted)`,
   `touch(cartId)` - renews `expiresAt` of an online cart, no-op for an unknown one, `checkout(location, cartId)`,
   `expire()`), `CartRepositorySPI`, `CartService` + `CartTable`. `pick` locks the stock
   row, then the cart line (always this order, so no deadlock with a checkout). `checkout` writes the `purchase` row
   (actual quantities) and deletes the cart; an unknown cart (already checked out, or expired online) → no-op + audit
   log `CART_UNKNOWN`. `PurchaseHandler` keeps only the JSON API's one-shot `checkout`; `recordStoreSale` and
   `OnShortage` deleted. `StockDeducted` → `StockChanged`. Audit log: `ITEM_RESERVED` (with wanted/reserved),
   `CART_CHECKED_OUT`, `RESERVATION_EXPIRED`.
2. **Online expiry:** `@Scheduled` every 30 s: online carts with `expiresAt < now`, `FOR UPDATE SKIP LOCKED`, each in a
   transaction of its own (safe with two pods, both run it): lines back into stock, cart deleted, one `StockChanged`
   for the online FC. TTL configurable (`cart.online.ttl=15m`, `%test` short). Admin reset deletes all carts.
3. **Store over Kafka:** new topic `cashpoint-cart-events`, keyed by cart id (per-cart order: the picks before the
   checkout), one message type with a discriminator: `ItemPicked(storeId, cartId, productName, wanted)`,
   `CartCheckedOut(storeId, cartId)`. Both `parse()`d like the other channels (sealed `ParsedXxx`), DLQ / fail-stop as
   today. Replaces `cashpoint-purchases` (topic, `PurchaseRequest`, receiver, DLQ config removed).
4. **Simulator (`StoreSimulation` / `CashpointStub`):** a customer who enters gets a cart id and a `Basket` (still
   from the REST stock read, so they go for products that exist), but the quantities are what they *want*, no longer
   capped at the stock (the server caps). The picks are spread over the shopping time; paying at the till sends
   `CartCheckedOut`. A customer turned away picks nothing.
5. **`/locations`:** per store "in carts: N units in M carts" next to the occupancy line, and an *In carts* column in
   the stock table. Re-fetched on `StockChanged` as today.
6. **Online shop (`/shop`):** cart id in a cookie (`HttpOnly`, created on the first pick). Each quantity field:
   `hx-post` to `/shop/cart/{product}` on `change`; the response re-renders the row with the reserved quantity and,
   when capped, "only 3 available". **Touch while typing:** an element wrapping the quantity fields (not
   `#shop-products`, which has its own `hx-get`, and not the checkout form) gets `hx-post="/shop/cart/touch"
   hx-trigger="input throttle:60s" hx-swap="none"`; the fields' `input` events bubble up to it. `204`, no body; no
   cookie yet (nothing picked) → no-op. The page and `/shop/inventory-fragment` render the quantities from the cart, so
   the existing live re-fetch keeps them right, and clears them after expiry. A cookie whose cart no longer exists →
   the "reservation expired" note (once; the cookie is then dropped). Checkout → `CartHandler.checkout(ONLINE,
   cartId)`; no 409 any more on `/shop`. *Randomize (dev)* fills the inputs, so it must fire `change` on each filled
   field. **Morph and the inputs** (`#shop-products` already uses `hx-swap="innerMorph"`; checked in `htmx.js` 4.0.0,
   `#copyAttributes`): the focused input's `value` is never touched, so a field the user is typing in keeps its input
   during a re-fetch. Other inputs get their `value` set only when the server's `value` *attribute* differs; a removed
   attribute leaves the typed value in place (morph can't reset forms). So the fragment **always renders an explicit
   `value`** - the reserved quantity, `value=""` when nothing is reserved - which makes the capped quantity and the
   cleared form after an expiry show up. A field being typed in during an expiry keeps its input; leaving it then
   picks into a new cart. e2e: capped value shown, form cleared after expiry (short `%test` TTL).
7. **Two pods:** one paragraph in `two-pods_wip.md`. A redelivered pick or checkout is now idempotent, so a duplicate
   `purchase` row no longer happens (today's note in the `store-purchases` item no longer applies). The expiry job runs
   on both pods, safe with `SKIP LOCKED`.
8. **Tests:** `CartHandler` unit (cap, set-not-add, demand difference, expiry renewed by a pick and by a touch,
   touch of an unknown cart is a no-op); flow tests:
   concurrent picks of the last units (exactly one gets them), redelivered pick/checkout, store cart never expires,
   expired online cart → stock back + `StockChanged`, reset deletes carts; `StoreSimulationTest` (picks spread,
   checkout at the till); `ShopReceiverTest` (blur → reserved, capped hint, touch renews the reservation, checkout
   from cart, expired cart → empty form + note, checkout of an expired cart sells nothing); e2e: shop field shows the capped quantity, `/locations`
   shows in-cart units. `CashpointViaKafkaFlowTest` rewritten for the new topic (the discrepancy tests go).
9. **Docs:** update-architecture-docs (topic, SPI, Handler, receiver, V8), `concepts.md`, `two-pods_wip.md`,
   `README.md`, `docs/ai/session-notes.md`.

Risks / to watch:
- **SSE traffic:** every pick fires `StockChanged`, roughly 9× the events of today's one-per-basket. Measure in the
  dev app; if the pages flicker or lag, coalesce the re-fetch (e.g. at most once per second per location).
- **Test time:** a new topic + the expiry job; keep the expiry `%test`-configurable and off by default like the stub
  tick.

Out of scope: partial fulfilment / backorders online beyond the capped hint; a countdown of the reservation time in
the shop; simulating theft or damage (which would bring store discrepancies, and an expiry/fallback, back).

### Store phase (APPROVED 2026-10-11, DONE, committed 8585b13)

Steps 1, 3, 4, 5, the store parts of 7-9. Deviations and details:
- **Lock order cart → stock row** (the plan said stock → cart): the later online expiry goes cart → stock, so a
  pick has to as well, or the two could deadlock.
- **A checked-out cart is kept** (status `CHECKED_OUT`, without its lines, 30 min like the purchases) instead of
  deleted: otherwise a redelivered pick after the checkout would open the cart again and its reservation would never
  be sold (store carts don't expire), and a redelivered checkout couldn't be told from an unknown cart. So
  `V8__cart.sql` has `status` and `updatedAt`; `expiresAt` comes with the online phase.
- `cart` / `cart_line` keyed by `(locationId, cartId)`: the cart id is the checkout system's, a string (≤ 64), not a
  UUID. `Pick(cartId, productName, wanted 0-50)`; 0 takes the product out of the cart.
- New `InventoryEvent` `CartCheckedOut(location)`: a checkout changes no stock, but the Purchases table and the
  carts on `/locations` must re-fetch. `PurchaseHandler.record(location, purchase)` stores a cart's purchase;
  `checkout` (online) unchanged in behaviour.
- One topic `cashpoint-cart-events` with a Jackson `type` property (`ITEM_PICKED`, `CART_CHECKED_OUT`); no / an
  unknown type, a missing `storeId` / `cartId` / `wanted` → DLQ.
- Stub: `StoreSimulation.tick` returns who entered (cart id, end of shopping) and which carts were paid;
  `PickSchedule` spreads the basket's picks over the shopping time; the basket's quantities are no longer capped at
  the stock; a cart nothing went into is not checked out.
- `/locations`: "N units in M carts" next to the Stock heading, an *In carts* column.
- e2e: nothing added - the e2e server runs without the cashpoint stub and e2e has no Kafka producer; the in-carts
  display is covered by `CashpointViaKafkaFlowTest` (fragment JSON). It gets its e2e test with the online phase,
  whose picks are HTTP.
- Tests: `PickTest` (core), `PickScheduleTest`, `StoreSimulationTest` +1, `BasketTest` (uncapped),
  `CashpointViaKafkaFlowTest` rewritten (9: reserve + checkout, first come first served, concurrent picks of the last
  units, set-not-add + demand, redelivered checkout / late pick, multi-product cart, unknown product / cart, invalid
  pick, non-store), `KafkaMalformedMessageTest` (cart events), `AutoReplenishmentFlowTest` sells via carts,
  `AdminReceiverTest` (reset deletes carts).

### Online phase (APPROVED 2026-10-11, DONE, committed 3f4381e)

Steps 2, 6 and the online parts of 7-9, with the deviations approved before the code:
- **No `expiresAt` column (no V9):** a cart's `updatedAt` is its last activity (every pick, every touch); the timer
  `CartExpiryReceiver` (inbound-event, `cart.online.expiry-check=30s`, off in `%test`) expires the online carts last
  active more than `cart.online.reservation-time=15m` ago - adapter configuration like `inventory.demand-period`;
  core decides what expiring means (`CartHandler.expireInactiveSince`, online FC only): per cart one transaction,
  `FOR UPDATE SKIP LOCKED`, stock back, status `EXPIRED` (kept 30 min like `CHECKED_OUT`, for the note).
- **No `<form>` in the shop:** htmx 4 posts the whole enclosing form with every non-GET request of an input in it.
  Each field: `hx-post="/shop/cart/pick"` on `change`, the product in `hx-vals`, `hx-swap="none"`; the response
  (204) triggers `inventoryChanged`, so `#shop-products` re-fetches after the pick's commit (its own
  `hx-sync="this:replace"` drops an older re-fetch still in flight - no stale values). Picks and Purchase share the
  queue `#shop-cart` (`queue all`): a pick sent as the field loses focus to the Purchase button runs first.
- The cookie `shop-cart` (HttpOnly, SameSite=Lax, path `/shop`) is handed out by the shell `GET /shop`, so
  Randomize's simultaneous picks share one cart; a pick into a closed cart (checked out, expired) opens a new one.
- A product stays listed while it is in my cart, even if nothing is left in stock; *Available* and `max` = left +
  what my cart holds. Hint per row: "only N available" / "not available any more".
- `ShopCart`, `ShopCartTest`, the shop's 400/409 gone; `Pick.parse(cartId, productName, String)` (text overload).
- Tests: `ShopReceiverTest` rewritten (10), `PickTest` +3, `CashpointViaKafkaFlowTest` +1 (a store cart never
  expires); e2e +2 (leaving a field reserves, also on `/locations`; a cart left alone expires and its fields are
  emptied - e2e server `cart.online.reservation-time=6s`, `expiry-check=1s`), the "another customer" test now uses
  its own browser context (shared context = shared cart cookie) and ends with the capped pick. e2e 31/31.
- `InventoryEventsReceiverTest` posted the old checkout form, failed - and hung the whole suite instead of failing:
  `HttpClient.close()` waits for the endless SSE stream. Now a pick; and at the user's request the test fails fast:
  an `EventStream` helper closes with `shutdownNow()` (checked with a broken assertion: fails within ~5 s).

### Follow-ups (2026-10-11, after watching `/locations` and `/admin` in the dev app)

- **Readable tags** (in 8585b13): the carts summary next to *Stock* and "n queuing for a till" were light text on a
  light tag in the dark theme (a plain `is-light` tag stays light). Now Bulma's theme-aware pairs `is-info is-light` /
  `is-warning is-light`, the numbers bold text in the tag's colour instead of `<strong>`.
- **Admin matrix low cells** (bc758e3): a store / online FC cell below its min was orange (`has-text-warning-dark`,
  dark in both themes); `has-text-warning-bold` was worse. Now every low cell is red (`has-text-danger`), like the
  *Available* column on `/locations` - the DC's red / the stores' orange distinction is gone, the cell title still
  shows the levels.
- Full suite (1:57) and e2e 31/31 green after both; session-notes baseline moved to bc758e3.
- Still to watch in the dev app: the shop (reserve on leaving a field, the expiry note) and the SSE traffic risk
  above.

## Open questions

- Authentication/authorization is out of scope for this POC, but the separate routes (`/admin`, `/shop`) make it easy to add later.
