package org.svenehrke.triptychdemo.external.inbound.kafka.cashpoint;

import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.kafka.api.OutgoingKafkaRecordMetadata;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Message;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * The checkout systems of the physical stores: one {@link StoreSimulation} per store. A customer who comes in picks
 * a {@link Basket}, one product after the other while shopping ({@link PickSchedule}) - each pick an
 * {@link CartEvent.ItemPicked} - and paying at a till is the cart's {@link CartEvent.CartCheckedOut}. Keyed by cart, so
 * a cart's events stay in order. Every {@value #REPORT_EVERY_SECONDS} s each store's occupancy (door counters, tills).
 */
@ApplicationScoped
public class CashpointStub {

    private static final Duration LOG_EVERY = Duration.ofSeconds(10);
    static final int REPORT_EVERY_SECONDS = 5;
    private static final Duration REPORT_EVERY = Duration.ofSeconds(REPORT_EVERY_SECONDS);
    /** What a store's checkout system accepts; core has the same limit ({@code TillCount.MAX_TILLS}). */
    static final int MAX_TILLS = 8;

    @Inject
    CashpointStubConfig config;

    @Inject
    @RestClient
    ProductsApiClient productsApiClient;

    @Inject
    @Channel("cashpoint-cart-events-out")
    Emitter<CartEvent> emitter;

    @Inject
    @Channel("store-occupancy-out")
    Emitter<OccupancyMessage> occupancyEmitter;

    private List<StoreSimulation> stores;
    private final PickSchedule picks = new PickSchedule();
    /** Till changes from {@link CashpointTillsStub} (another thread), applied by the next tick. */
    private final Map<String, Integer> requestedTills = new ConcurrentHashMap<>();
    private Instant lastTick;
    private Instant lastLog;
    private Instant lastReport;

    @PostConstruct
    void init() {
        var timing = new SimulationTiming(config.day(), config.tillTime());
        var dayStart = Instant.now();
        stores = config.stores().entrySet().stream()
            .map(e -> new StoreSimulation(e.getKey(), e.getValue().capacity(), e.getValue().tills(), timing,
                RandomGenerator.getDefault(), dayStart))
            .toList();
    }

    /** False if there is no such store; the change takes effect with the next tick. */
    boolean requestTills(String storeId, int tills) {
        if (!config.stores().containsKey(storeId)) return false;
        requestedTills.put(storeId, tills);
        return true;
    }

    @RunOnVirtualThread
    @Scheduled(every = "${cashpoint-stub.tick}", delayed = "30s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        var now = Instant.now();
        var elapsed = lastTick == null ? Duration.ZERO : Duration.between(lastTick, now);
        lastTick = now;
        boolean report = lastReport == null || !now.isBefore(lastReport.plus(REPORT_EVERY));
        var random = ThreadLocalRandom.current();
        for (var store : stores) {
            var tills = requestedTills.remove(store.storeId());
            if (tills != null) store.setTills(tills);
            var tick = store.tick(now, elapsed);
            if (!tick.entered().isEmpty()) planPicks(store.storeId(), tick.entered(), now, random);
            picks.due(now).forEach(this::send);
            tick.paid().forEach(cartId -> checkout(store.storeId(), cartId));
            // right after a till change, too: the page shows its effect at once
            if (report || tills != null) reportOccupancy(store.report(now));
        }
        if (report) lastReport = now;
        if (lastLog == null || !now.isBefore(lastLog.plus(LOG_EVERY))) {
            lastLog = now;
            stores.stream().map(StoreSimulation::snapshot).forEach(s -> Log.infof(
                "Store %s: %d customers inside, %d queuing for a till; last %ds: %d entered, %d paid, %d turned away",
                s.storeId(), s.occupancy(), s.queued(), LOG_EVERY.toSeconds(), s.entered(), s.paid(), s.turnedAway()));
        }
    }

    /** Keyed by store: on a compacted topic, the latest report per store would be kept. */
    private void reportOccupancy(StoreSimulation.Occupancy occupancy) {
        occupancyEmitter.send(Message.of(OccupancyMessage.of(occupancy))
            .addMetadata(OutgoingKafkaRecordMetadata.<String>builder().withKey(occupancy.storeId()).build()));
    }

    /**
     * A {@link Basket} per customer who came in, from the products the store has in stock (one read for all of them);
     * the stock unreadable or empty → they pick nothing.
     */
    private void planPicks(String storeId, List<StoreSimulation.Entered> entered, Instant now, RandomGenerator random) {
        List<ProductInfo> available;
        try {
            available = productsApiClient.listProducts(storeId).stream()
                .filter(p -> p.availableAmount() > 0)
                .toList();
        } catch (Exception e) {
            return;
        }
        for (var customer : entered) {
            picks.plan(storeId, customer.cartId(), Basket.pick(available, random), now, customer.doneShopping(), random);
        }
    }

    /** The cart's last picks first (if any are still planned); a cart nothing went into is no purchase. */
    private void checkout(String storeId, String cartId) {
        var checkout = picks.checkout(cartId);
        checkout.remaining().forEach(this::send);
        if (checkout.hadPicks()) send(new CartEvent.CartCheckedOut(storeId, cartId));
    }

    private void send(PickSchedule.Planned pick) {
        send(new CartEvent.ItemPicked(pick.storeId(), pick.cartId(), pick.item().productName(), pick.item().quantity()));
    }

    private void send(CartEvent event) {
        emitter.send(Message.of(event)
            .addMetadata(OutgoingKafkaRecordMetadata.<String>builder().withKey(event.cartId()).build()));
    }
}
