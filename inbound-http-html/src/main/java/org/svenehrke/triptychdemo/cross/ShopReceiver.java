package org.svenehrke.triptychdemo.cross;

import org.svenehrke.triptychdemo.cross.auditlog.AuditLogHandler;
import org.svenehrke.triptychdemo.cross.cart.Cart;
import org.svenehrke.triptychdemo.cross.cart.CartHandler;
import org.svenehrke.triptychdemo.cross.cart.CartLine;
import org.svenehrke.triptychdemo.cross.cart.CartStatus;
import org.svenehrke.triptychdemo.cross.cart.CheckoutResult;
import org.svenehrke.triptychdemo.cross.cart.ParsedPick;
import org.svenehrke.triptychdemo.cross.cart.Pick;
import org.svenehrke.triptychdemo.cross.cart.PickResult;
import org.svenehrke.triptychdemo.cross.location.Locations;
import org.svenehrke.triptychdemo.cross.products.ProductsHandler;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The online shop: sells from the online FC's stock. Each quantity field reserves as the customer leaves it
 * ({@code POST /shop/cart/pick}, {@link CartHandler}): the customer gets at most what is there, at once. The cart lives
 * on the server; the browser only keeps its id in the {@value #CART_COOKIE} cookie. Typing keeps the cart alive
 * ({@code POST /shop/cart/touch}); a cart left alone too long expires ({@code CartExpiryReceiver}) and the page shows
 * the fields empty again. Purchase sells the cart.
 */
@RunOnVirtualThread
@Path("/shop")
public class ShopReceiver {

    static final String CART_COOKIE = "shop-cart";

    @Inject
    ProductsHandler productsHandler;
    @Inject
    CartHandler cartHandler;
    @Inject
    AuditLogHandler auditLog;

    /**
     * The static page shell; its {@code #app} element loads {@link #page} and renders it in the browser. Hands out the
     * cart id right away, so the first picks (e.g. several at once from the Randomize button) all go into one cart.
     */
    @GET
    @Produces(MediaType.TEXT_HTML)
    public Response shell(@CookieParam(CART_COOKIE) String cartId) {
        var response = Response.ok(PageShell.render("/shells/shop.html", Map.of()), MediaType.TEXT_HTML);
        if (cartId == null) response.cookie(cartCookie(newCartId()));
        return response.build();
    }

    @GET
    @Path("/page")
    @Produces(MediaType.APPLICATION_JSON)
    public UiResponse page(@CookieParam(CART_COOKIE) String cartId) {
        return UiResponse.of(UiRoute.ShopPage, new ShopPageVM(shop(cartId)));
    }

    /** Re-fetched on every {@code inventoryChanged}, incl. the one each pick's response triggers. */
    @GET
    @Path("/inventory-fragment")
    @Produces(MediaType.APPLICATION_JSON)
    public UiResponse inventoryFragment(@CookieParam(CART_COOKIE) String cartId) {
        return UiResponse.of(UiRoute.ShopProducts, shop(cartId));
    }

    /**
     * A blank field is not in the cart (0). Nothing to swap: the response triggers {@code inventoryChanged}, so the
     * products are re-fetched with what was reserved - after this pick, never overtaken by an older re-fetch. A closed
     * cart (checked out, or expired while the customer was typing) is replaced by a new one.
     */
    @POST
    @Path("/cart/pick")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response pick(@CookieParam(CART_COOKIE) String cartId,
                         @FormParam("productName") String productName,
                         @FormParam("quantity") String quantity) {
        auditLog.log("ShopReceiver: PICK_RECEIVED", productName + " qty=" + quantity);
        var wanted = quantity == null || quantity.isBlank() ? "0" : quantity;
        var id = cartId != null ? cartId : newCartId();
        var parsed = Pick.parse(id, productName, wanted);
        if (parsed instanceof ParsedPick.Invalid invalid) {
            auditLog.log("ShopReceiver: INVALID", productName + " qty=" + quantity + ": " + String.join(", ", invalid.messages()));
            // the field is flagged in the browser already (:invalid); keep the cart as it is
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
        if (cartHandler.pick(Locations.ONLINE, (Pick) parsed) instanceof PickResult.CartClosed) {
            id = newCartId();
            cartHandler.pick(Locations.ONLINE, (Pick) Pick.parse(id, productName, wanted));
        }
        var response = Response.noContent().header("HX-Trigger", "inventoryChanged");
        if (!id.equals(cartId)) response.cookie(cartCookie(id));
        return response.build();
    }

    /** The customer is typing: the cart is still in use. */
    @POST
    @Path("/cart/touch")
    public Response touch(@CookieParam(CART_COOKIE) String cartId) {
        if (cartId != null) cartHandler.touch(Locations.ONLINE, cartId);
        return Response.noContent().build();
    }

    /**
     * Sells what the cart holds - it cannot fail on stock, the picks reserved it. A fresh page and a new cart
     * afterwards; an expired cart sells nothing, the page says so.
     */
    @POST
    @Path("/checkout")
    public Response checkout(@CookieParam(CART_COOKIE) String cartId) {
        auditLog.log("ShopReceiver: CHECKOUT_RECEIVED", "cart " + cartId);
        if (cartId == null) return shopPage(newCartId());
        if (cartHandler.checkout(Locations.ONLINE, cartId) instanceof CheckoutResult.Expired) {
            return Response.ok(UiResponse.of(UiRoute.ShopPage, new ShopPageVM(shop(cartId))), MediaType.APPLICATION_JSON)
                .build();
        }
        return shopPage(newCartId());
    }

    private Response shopPage(String newCartId) {
        return Response.ok(UiResponse.of(UiRoute.ShopPage, new ShopPageVM(shop(newCartId))), MediaType.APPLICATION_JSON)
            .cookie(cartCookie(newCartId))
            .build();
    }

    /** Every product the customer can get: in stock, or in their cart (whose units are no longer "in stock"). */
    private ShopProductsVM shop(String cartId) {
        Optional<Cart> cart = cartId == null ? Optional.empty() : cartHandler.cart(Locations.ONLINE, cartId);
        var products = productsHandler.listAll(Locations.ONLINE).stream()
            .map(p -> {
                var line = cart.flatMap(c -> c.line(p.name()));
                return new ProductRowVM(p.name(), p.type().name(), p.availableAmount() + line.map(CartLine::reserved).orElse(0),
                    line.map(CartLine::reserved).orElse(null), line.map(ShopReceiver::hint).orElse(null));
            })
            .filter(r -> r.availableAmount() > 0 || r.quantity() != null)
            .sorted(Comparator.comparing(ProductRowVM::name, String.CASE_INSENSITIVE_ORDER).thenComparing(ProductRowVM::type))
            .toList();
        return new ShopProductsVM(products, cart.map(c -> c.status() == CartStatus.EXPIRED).orElse(false));
    }

    /** Why the customer got less than they wanted; null if they got it all. */
    private static String hint(CartLine line) {
        if (line.reserved() >= line.wanted()) return null;
        return line.reserved() == 0 ? "not available any more" : "only " + line.reserved() + " available";
    }

    private static String newCartId() {
        return UUID.randomUUID().toString();
    }

    /** A session cookie: the cart is gone after the reservation time anyway. */
    private static NewCookie cartCookie(String cartId) {
        return new NewCookie.Builder(CART_COOKIE).value(Objects.requireNonNull(cartId)).path("/shop").httpOnly(true)
            .sameSite(NewCookie.SameSite.LAX).build();
    }
}
