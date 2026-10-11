import {html} from "hono/html";
import type {ProductRowVM, ShopPageVM, ShopProductsVM} from "./generated/vm-types";
import type {HtmlResult} from "./route-types";

// Checkout re-renders the whole page into #app (fresh after a purchase). #shop-cart is the request queue every pick
// and the checkout wait in (hx-sync "queue all"): a pick sent as the field loses focus to the Purchase button is
// processed before the checkout. It is outside #shop-products, whose own re-fetches replace each other.
export const ShopPage = (vm: ShopPageVM): HtmlResult => html`
	<div id="shop-cart">
		<div id="shop-products" hx-get="/shop/inventory-fragment" hx-trigger="inventoryChanged from:body" hx-sync="this:replace" hx-swap="innerMorph">
			${ShopProducts(vm.shop)}
		</div>
	</div>
`;

// Re-fetched on every inventoryChanged event - pushed by the shell's SSE stream (/inventory/events), and triggered by
// each pick's response - and morphed into #shop-products: rows are matched by id, so new products appear, sold-out
// ones disappear. The quantities come from the cart on the server, so an expired cart shows empty fields again.
// No <form>: htmx would post every field of an enclosing form with each pick.
export const ShopProducts = (vm: ShopProductsVM): HtmlResult => html`
	${vm.expired ? html`
		<div class="notification is-warning is-light" id="cart-expired">
			Your reservation expired - the products are back in stock.
		</div>` : ''}
	${vm.products.length === 0
		? html`<p class="has-text-grey"><em>No products available to purchase right now.</em></p>`
		: html`
			<!-- Typing keeps the cart alive (at most one touch a minute); the quantity is reserved when the field is left. -->
			<table class="table is-fullwidth is-striped" id="shop-table" hx-post="/shop/cart/touch" hx-trigger="input throttle:60s" hx-swap="none">
				<thead>
				<tr><th>Name</th><th>Type</th><th title="What you can get: left in stock plus what is in your cart">Available</th><th>Qty to buy</th></tr>
				</thead>
				<tbody>
				${vm.products.map(CartRow)}
				</tbody>
			</table>
			<div class="field is-grouped">
				<div class="control"><button class="button is-link" type="button" id="shop-purchase-btn"
					hx-post="/shop/checkout" hx-target="#app" hx-swap="innerHTML" hx-sync="#shop-cart:queue all"
					hx-live="this.disabled = q('.qty-input').some(i => !i.matches(':valid')) || !q('.qty-input').some(i => i.valueAsNumber > 0)">Purchase</button></div>
				<!-- Randomize fills 2-4 random rows with a quantity up to 10 (or what the row has), each reserved like a typed
				     one (the change event); the customer still clicks Purchase. Setting .value is invisible to hx-live,
				     hence the refresh. -->
				<div class="control"><button class="button is-light" type="button" id="shop-randomize-btn"
					hx-on:click="q('.qty-input').arr().sort(() => Math.random() - 0.5).slice(0, 2 + Math.floor(Math.random() * 3))
							.forEach(i => { i.value = 1 + Math.floor(Math.random() * Math.min(+i.max, 10)); i.dispatchEvent(new Event('change', {bubbles: true})); });
						htmx.live.refresh()">Randomize (dev)</button></div>
				<div class="control"><span class="button is-static" id="shop-cart-summary"
					hx-live="this.textContent = q('.qty-input').filter(i => i.valueAsNumber > 0).length + ' products, ' + q('.qty-input').reduce((n, i) => n + (i.valueAsNumber || 0), 0) + ' items'"></span></div>
			</div>`}
`;

// Name+type is the product key. The input always has a value attribute - what the cart holds, "" if nothing: a morph
// sets the value of an input only when that attribute changed, and never of the focused one, so a field being typed
// in keeps its input, while the others show what was reserved (or nothing, after an expiry). Leaving the field picks:
// the server reserves at most what is there. `max` is what this customer can get; hx-live flags the input via :valid
// (also catches negatives and fractions). UX only - the server re-checks.
const CartRow = (p: ProductRowVM): HtmlResult => html`
	<tr id="row-${p.name}-${p.type}">
		<td>${p.name}</td>
		<td>${p.type}</td>
		<td>${p.availableAmount}</td>
		<td>
			<input type="number" name="quantity" class="input qty-input" min="0" max="${p.availableAmount}" style="width:100px"
				value="${p.quantity ?? ''}" hx-post="/shop/cart/pick" hx-vals='${JSON.stringify({productName: p.name})}'
				hx-swap="none" hx-sync="#shop-cart:queue all"
				hx-live="class.toggle('is-danger', !this.matches(':valid'))">
			${p.hint ? html`<p class="help is-danger cart-hint">${p.hint}</p>` : ''}
		</td>
	</tr>
`;
