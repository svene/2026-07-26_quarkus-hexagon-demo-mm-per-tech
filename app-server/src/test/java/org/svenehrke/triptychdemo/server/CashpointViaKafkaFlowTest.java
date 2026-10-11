package org.svenehrke.triptychdemo.server;

import org.svenehrke.triptychdemo.cross.cart.CartHandler;
import org.svenehrke.triptychdemo.cross.cart.Pick;
import org.svenehrke.triptychdemo.cross.cart.PickResult;
import org.svenehrke.triptychdemo.cross.inventory.InventoryRepositorySPI;
import org.svenehrke.triptychdemo.cross.location.Locations;
import org.svenehrke.triptychdemo.cross.products.ProductType;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.restassured.RestAssured.given;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The stores' carts over Kafka: a pick reserves the stock, the checkout at a till sells the cart. */
@QuarkusTest
class CashpointViaKafkaFlowTest {

    @Inject TestInventoryHelper inventoryHelper;
    @Inject TestAuditLogHelper auditHelper;
    @Inject TestCashpointPublisher cashpoint;
    @Inject InventoryRepositorySPI inventory;
    @Inject CartHandler cartHandler;

    @BeforeEach
    void setUp() {
        await().atMost(5, SECONDS).until(() -> {
            inventoryHelper.resetInventory();
            auditHelper.clearAuditLog();
            return given().get("/api/locations/bern/products").asString().equals("[]")
                && auditHelper.isEmpty();
        });
    }

    @Test
    void a_pick_reserves_the_stores_stock_only_and_the_checkout_sells_the_cart() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 10);
        inventory.addAmount(Locations.ZURICH, "Orange", ProductType.FRUIT, 10);

        cashpoint.pick("bern", "c1", "Orange", 4);

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED"))
                .containsExactly("bern cart c1: Orange wanted=4 reserved=4 available=6"));
        assertThat(auditHelper.findEventDetails("CashpointReceiver: ITEM_PICKED_RECEIVED"))
            .containsExactly("bern cart c1: Orange wanted=4");
        // reserved = no longer available, before anybody paid
        assertThat(available("bern", "Orange")).isEqualTo(6);
        assertThat(available("zurich", "Orange")).isEqualTo(10);
        var bern = fragment("bern");
        assertThat(bern.getInt("vm.cartUnits")).isEqualTo(4);
        assertThat(bern.getInt("vm.openCarts")).isEqualTo(1);
        assertThat(bern.getList("vm.products.inCarts")).containsExactly(4);
        assertThat(bern.getList("vm.purchases")).isEmpty();

        cashpoint.checkout("bern", "c1");

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: CART_CHECKED_OUT"))
                .containsExactly("bern cart c1: Orange qty=4"));
        assertThat(available("bern", "Orange")).as("sold with the pick already").isEqualTo(6);
        bern = fragment("bern");
        assertThat(bern.getInt("vm.cartUnits")).isZero();
        assertThat(bern.getInt("vm.openCarts")).isZero();
        assertThat(bern.getList("vm.purchases.products")).containsExactly(1);
        assertThat(bern.getList("vm.purchases.units")).containsExactly(4);
        assertThat(fragment("zurich").getList("vm.purchases")).isEmpty();
    }

    @Test
    void whoever_picks_first_gets_it_the_next_customer_gets_what_is_left() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 3);

        cashpoint.pick("bern", "c1", "Orange", 2);
        // another cart: another key, maybe another partition - so only once the first pick is through
        await().atMost(10, SECONDS).until(() -> !auditHelper.findEventDetails("CartHandler: ITEM_RESERVED").isEmpty());
        cashpoint.pick("bern", "c2", "Orange", 5);

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED")).containsExactly(
                "bern cart c1: Orange wanted=2 reserved=2 available=1",
                "bern cart c2: Orange wanted=5 reserved=1 available=0"));
        assertThat(available("bern", "Orange")).isZero();
        // what they wanted is the demand, also what they didn't get
        assertThat(inventoryHelper.periodDemand("bern", "Orange")).isEqualTo(7);
    }

    @Test
    void concurrent_picks_of_the_last_units_never_reserve_more_than_there_is() throws Exception {
        int stock = 5;
        int customers = 20;
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, stock);

        // all customers are released at once, so their picks really overlap
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<PickResult>>();
        try (var executor = Executors.newFixedThreadPool(customers)) {
            for (int i = 0; i < customers; i++) {
                var pick = new Pick("c" + i, "Orange", 1);
                results.add(executor.submit(() -> {
                    start.await();
                    return cartHandler.pick(Locations.BERN, pick);
                }));
            }
            start.countDown();
        }

        int reserved = 0;
        for (var result : results) reserved += ((PickResult.Reserved) result.get()).after().reserved();
        assertThat(reserved).isEqualTo(stock);
        assertThat(available("bern", "Orange")).isZero();
        assertThat(fragment("bern").getInt("vm.cartUnits")).isEqualTo(stock);
    }

    @Test
    void a_pick_sets_the_carts_quantity_so_repeating_it_changes_nothing() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 10);

        cashpoint.pick("bern", "c1", "Orange", 5);
        cashpoint.pick("bern", "c1", "Orange", 5); // e.g. redelivered
        cashpoint.pick("bern", "c1", "Orange", 2); // puts 3 back
        cashpoint.pick("bern", "c1", "Orange", 0); // puts the rest back

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED")).containsExactly(
                "bern cart c1: Orange wanted=5 reserved=5 available=5",
                "bern cart c1: Orange wanted=5 reserved=5 available=5",
                "bern cart c1: Orange wanted=2 reserved=2 available=8",
                "bern cart c1: Orange wanted=0 reserved=0 available=10"));
        assertThat(available("bern", "Orange")).isEqualTo(10);
        assertThat(inventoryHelper.periodDemand("bern", "Orange")).as("only a raised quantity adds demand").isEqualTo(5);

        cashpoint.checkout("bern", "c1");

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: CART_CHECKED_OUT"))
                .containsExactly("bern cart c1: nothing reserved"));
        assertThat(fragment("bern").getList("vm.purchases")).as("an empty cart is no purchase").isEmpty();
    }

    @Test
    void a_repeated_checkout_sells_once_and_a_pick_after_it_is_ignored() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 10);

        cashpoint.pick("bern", "c1", "Orange", 3);
        cashpoint.checkout("bern", "c1");
        cashpoint.checkout("bern", "c1");
        cashpoint.pick("bern", "c1", "Orange", 3);

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: CART_CLOSED")).containsExactly(
                "bern cart c1: already checked out",
                "bern cart c1: Orange qty=3 ignored, already checked out"));
        assertThat(auditHelper.findEventDetails("CartHandler: CART_CHECKED_OUT")).hasSize(1);
        assertThat(fragment("bern").getList("vm.purchases.units")).containsExactly(3);
        assertThat(available("bern", "Orange")).isEqualTo(7);
        assertThat(fragment("bern").getInt("vm.openCarts")).isZero();
    }

    @Test
    void a_store_cart_never_expires_what_is_picked_is_bought() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 10);
        cashpoint.pick("bern", "c1", "Orange", 3);
        await().atMost(10, SECONDS).until(() -> !auditHelper.findEventDetails("CartHandler: ITEM_RESERVED").isEmpty());

        assertThat(cartHandler.expireInactiveSince(Instant.now().plusSeconds(60))).isEmpty();

        assertThat(available("bern", "Orange")).isEqualTo(7);
        assertThat(fragment("bern").getInt("vm.openCarts")).isEqualTo(1);
    }

    @Test
    void a_cart_with_several_products_is_one_purchase() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 3);
        inventory.addAmount(Locations.BERN, "Apple", ProductType.FRUIT, 10);

        cashpoint.pick("bern", "c1", "Orange", 5); // only 3 there
        cashpoint.pick("bern", "c1", "Apple", 2);
        cashpoint.checkout("bern", "c1");

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: CART_CHECKED_OUT"))
                .containsExactly("bern cart c1: Apple qty=2, Orange qty=3"));
        var bern = fragment("bern");
        assertThat(bern.getList("vm.purchases.products")).containsExactly(2);
        assertThat(bern.getList("vm.purchases.units")).containsExactly(5);
    }

    @Test
    void a_product_the_store_has_no_stock_of_is_not_reserved_and_an_unknown_cart_sells_nothing() {
        cashpoint.pick("bern", "c1", "Ghost", 1);
        cashpoint.checkout("bern", "c1");
        cashpoint.checkout("bern", "never-picked");

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CartHandler: CART_UNKNOWN"))
                .containsExactly("bern cart never-picked: nothing to check out"));
        assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED"))
            .containsExactly("bern cart c1: Ghost wanted=1 reserved=0 available=0");
        assertThat(auditHelper.findEventDetails("CartHandler: CART_CHECKED_OUT"))
            .containsExactly("bern cart c1: nothing reserved");
        assertThat(given().get("/api/locations/bern/products").asString()).isEqualTo("[]");
    }

    @Test
    void an_invalid_pick_is_logged_and_reserves_nothing() {
        inventory.addAmount(Locations.BERN, "Orange", ProductType.FRUIT, 10);

        cashpoint.pick("bern", "c1", "Orange", 51);

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CashpointReceiver: INVALID"))
                .containsExactly("cart c1: Orange wanted=51: wanted: must be less than or equal to 50"));
        assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED")).isEmpty();
        assertThat(available("bern", "Orange")).isEqualTo(10);
    }

    @Test
    void cart_events_of_an_unknown_or_non_store_location_are_logged_and_change_nothing() {
        inventory.addAmount(Locations.ONLINE, "Orange", ProductType.FRUIT, 10);

        cashpoint.pick("paris", "c1", "Orange", 1);
        cashpoint.pick("online", "c2", "Orange", 1);
        cashpoint.checkout("online", "c2");

        await().atMost(10, SECONDS).untilAsserted(() ->
            assertThat(auditHelper.findEventDetails("CashpointReceiver: INVALID")).containsExactlyInAnyOrder(
                "cart c1: storeId 'paris' is not a store",
                "cart c2: storeId 'online' is not a store",
                "cart c2: storeId 'online' is not a store"));
        assertThat(auditHelper.findEventDetails("CartHandler: ITEM_RESERVED")).isEmpty();
        assertThat(given().get("/api/products").asString()).contains("\"availableAmount\":10");
    }

    private static int available(String locationId, String productName) {
        Integer amount = given().get("/api/locations/" + locationId + "/products").jsonPath()
            .get("find { it.name == '" + productName + "' }.availableAmount");
        return amount == null ? 0 : amount;
    }

    private static JsonPath fragment(String locationId) {
        return given().get("/locations/" + locationId + "/inventory-fragment").jsonPath();
    }
}
