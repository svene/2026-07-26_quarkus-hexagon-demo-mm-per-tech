package org.svenehrke.triptychdemo.server;

import org.svenehrke.triptychdemo.cross.cart.CartHandler;
import org.svenehrke.triptychdemo.cross.inventory.InventoryRepositorySPI;

import org.svenehrke.triptychdemo.cross.location.Locations;
import org.svenehrke.triptychdemo.cross.products.ProductType;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.restassured.RestAssured.given;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The online shop: each field reserves as it is left, the cart lives on the server (cookie {@code shop-cart}). */
@QuarkusTest
class ShopReceiverTest {

    private static final String CART = "shop-cart";

    @Inject TestInventoryHelper inventoryHelper;
    @Inject TestAuditLogHelper auditLogHelper;
    @Inject InventoryRepositorySPI inventory;
    @Inject CartHandler cartHandler;

    @BeforeEach
    void setUp() {
        await().atMost(5, SECONDS).until(() -> {
            inventoryHelper.resetInventory();
            return given().get("/api/products").asString().equals("[]");
        });
        await().atMost(5, SECONDS).until(() -> {
            auditLogHelper.clearAuditLog();
            return auditLogHelper.isEmpty();
        });
    }

    @Test
    void get_shop_serves_the_page_shell_and_hands_out_a_cart_id() {
        var response = given().get("/shop");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).contains("text/html");
        assertThat(response.asString())
            .contains("<script src=\"/js/hono/hx-hono.js\">")
            .contains("hx-get=\"/shop/page\"")
            .doesNotContain("location-nav");
        assertThat(response.getDetailedCookie(CART).getValue()).isNotBlank();
        assertThat(response.getDetailedCookie(CART).isHttpOnly()).isTrue();
        // a customer who has one keeps it
        assertThat(given().cookie(CART, "c1").get("/shop").getCookie(CART)).isNull();
    }

    @Test
    void page_view_with_empty_inventory_has_no_products() {
        var response = given().get("/shop/page");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).contains("application/json");
        assertThat(response.jsonPath().getString("route")).isEqualTo("ShopPage");
        assertThat(response.jsonPath().getList("vm.shop.products")).isEmpty();
        assertThat(response.jsonPath().getBoolean("vm.shop.expired")).isFalse();
    }

    @Test
    void page_view_lists_only_products_in_stock_ordered_by_name() {
        inventory.addAmount(Locations.ONLINE, "milk", ProductType.DAIRY, 6);
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        inventory.addAmount(Locations.ONLINE, "Bread", ProductType.BAKERY, 0);

        var json = given().get("/shop/page").jsonPath();

        assertThat(json.getList("vm.shop.products.name")).containsExactly("Apple", "milk");
        assertThat(json.getString("vm.shop.products.find { it.name == 'milk' }.type")).isEqualTo("DAIRY");
        assertThat(given().get("/shop/inventory-fragment").jsonPath().getList("vm.products.name"))
            .containsExactly("Apple", "milk");
    }

    @Test
    void leaving_a_field_reserves_the_quantity_in_the_customers_cart() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);

        var response = pick("c1", "Apple", "3");

        // nothing to swap: the products are re-fetched on the triggered event
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.getHeader("HX-Trigger")).isEqualTo("inventoryChanged");
        assertThat(available("Apple")).isEqualTo(7);
        var mine = row(fragment("c1"), "Apple");
        assertThat(mine.getInt("quantity")).isEqualTo(3);
        assertThat(mine.getInt("availableAmount")).as("left plus what my cart holds").isEqualTo(10);
        assertThat(mine.getString("hint")).isNull();
        var someoneElses = row(fragment("c2"), "Apple");
        assertThat(someoneElses.getString("quantity")).isNull();
        assertThat(someoneElses.getInt("availableAmount")).isEqualTo(7);
        assertThat(given().get("/locations/online/inventory-fragment").jsonPath().getInt("vm.cartUnits")).isEqualTo(3);
    }

    @Test
    void a_pick_gets_at_most_what_is_there_and_says_so() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 3);

        pick("c1", "Apple", "5");
        pick("c2", "Apple", "1");

        assertThat(row(fragment("c1"), "Apple").getInt("quantity")).isEqualTo(3);
        assertThat(row(fragment("c1"), "Apple").getString("hint")).isEqualTo("only 3 available");
        // nothing left for the second customer, but the product stays on their page with the reason
        var second = row(fragment("c2"), "Apple");
        assertThat(second.getInt("quantity")).isZero();
        assertThat(second.getInt("availableAmount")).isZero();
        assertThat(second.getString("hint")).isEqualTo("not available any more");
        assertThat(fragment("c3").getList("vm.products")).as("in nobody's view who hasn't picked it").isEmpty();
    }

    @Test
    void a_blank_field_takes_the_product_out_of_the_cart_and_invalid_text_reserves_nothing() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        pick("c1", "Apple", "4");

        assertThat(pick("c1", "Apple", "abc").statusCode()).isEqualTo(400);
        assertThat(available("Apple")).isEqualTo(6);
        assertThat(auditLogHelper.findEventDetails("ShopReceiver: INVALID")).containsExactly("Apple qty=abc: wanted: must be a number");

        pick("c1", "Apple", "");

        assertThat(available("Apple")).isEqualTo(10);
        assertThat(row(fragment("c1"), "Apple").getString("quantity")).isNull();
    }

    @Test
    void checkout_sells_the_cart_and_hands_out_a_new_one() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        inventory.addAmount(Locations.ONLINE, "Milk", ProductType.DAIRY, 6);
        pick("c1", "Apple", "3");
        pick("c1", "Milk", "2");

        var response = given().cookie(CART, "c1").post("/shop/checkout");

        // the fresh page, rendered into #app in place of the old one
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.jsonPath().getString("route")).isEqualTo("ShopPage");
        assertThat(response.jsonPath().getList("vm.shop.products.quantity")).containsOnlyNulls();
        assertThat(response.getCookie(CART)).isNotBlank().isNotEqualTo("c1");
        assertThat(auditLogHelper.findEventDetails("CartHandler: CART_CHECKED_OUT"))
            .containsExactly("online cart c1: Apple qty=3, Milk qty=2");
        assertThat(available("Apple")).isEqualTo(7);
        assertThat(available("Milk")).isEqualTo(4);
        // the online FC's Purchases table on /locations
        var location = given().get("/locations/online/inventory-fragment").jsonPath();
        assertThat(location.getList("vm.purchases.products")).containsExactly(2);
        assertThat(location.getList("vm.purchases.units")).containsExactly(5);
        assertThat(location.getInt("vm.openCarts")).isZero();
    }

    @Test
    void a_pick_into_a_checked_out_cart_goes_into_a_new_one() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        pick("c1", "Apple", "3");
        given().cookie(CART, "c1").post("/shop/checkout");

        // e.g. a second tab still on the old cart
        var response = pick("c1", "Apple", "2");

        var newCart = response.getCookie(CART);
        assertThat(newCart).isNotBlank().isNotEqualTo("c1");
        assertThat(row(fragment(newCart), "Apple").getInt("quantity")).isEqualTo(2);
        assertThat(available("Apple")).isEqualTo(5);
    }

    @Test
    void a_cart_left_alone_expires_its_reservations_go_back_and_the_fields_are_empty_again() {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        pick("c1", "Apple", "4");

        assertThat(cartHandler.expireInactiveSince(Instant.now().plusSeconds(1))).hasSize(1);

        assertThat(available("Apple")).isEqualTo(10);
        var json = fragment("c1");
        assertThat(json.getBoolean("vm.expired")).isTrue();
        assertThat(row(json, "Apple").getString("quantity")).isNull();
        assertThat(auditLogHelper.findEventDetails("CartHandler: RESERVATION_EXPIRED")).containsExactly("online cart c1: Apple +4");
        // a checkout has nothing to sell, and says why
        var checkout = given().cookie(CART, "c1").post("/shop/checkout");
        assertThat(checkout.statusCode()).isEqualTo(200);
        assertThat(checkout.jsonPath().getBoolean("vm.shop.expired")).isTrue();
        assertThat(given().get("/locations/online/inventory-fragment").jsonPath().getList("vm.purchases")).isEmpty();
        // the next pick starts a new cart, without the note
        var newCart = pick("c1", "Apple", "1").getCookie(CART);
        assertThat(fragment(newCart).getBoolean("vm.expired")).isFalse();
    }

    @Test
    void typing_keeps_the_cart_from_expiring() throws Exception {
        inventory.addAmount(Locations.ONLINE, "Apple", ProductType.FRUIT, 10);
        pick("c1", "Apple", "4");
        Thread.sleep(20);
        var beforeTheTouch = Instant.now();

        assertThat(given().cookie(CART, "c1").post("/shop/cart/touch").statusCode()).isEqualTo(204);

        assertThat(cartHandler.expireInactiveSince(beforeTheTouch)).isEmpty();
        assertThat(available("Apple")).isEqualTo(6);
        assertThat(given().post("/shop/cart/touch").statusCode()).as("no cart yet").isEqualTo(204);
    }

    private static Response pick(String cartId, String productName, String quantity) {
        return given().cookie(CART, cartId)
            .contentType("application/x-www-form-urlencoded")
            .formParam("productName", productName)
            .formParam("quantity", quantity)
            .post("/shop/cart/pick");
    }

    private static JsonPath fragment(String cartId) {
        return given().cookie(CART, cartId).get("/shop/inventory-fragment").jsonPath();
    }

    private static JsonPath row(JsonPath fragment, String productName) {
        return fragment.setRootPath("vm.products.find { it.name == '" + productName + "' }");
    }

    private static int available(String productName) {
        Integer amount = given().get("/api/products").jsonPath()
            .get("find { it.name == '" + productName + "' }.availableAmount");
        return amount == null ? 0 : amount;
    }
}
