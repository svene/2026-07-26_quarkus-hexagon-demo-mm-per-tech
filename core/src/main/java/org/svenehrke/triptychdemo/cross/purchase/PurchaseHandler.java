package org.svenehrke.triptychdemo.cross.purchase;

import org.svenehrke.triptychdemo.cross.auditlog.AuditLogSPI;
import org.svenehrke.triptychdemo.cross.inventory.InventoryRepositorySPI;
import org.svenehrke.triptychdemo.cross.inventory.Shortage;
import org.svenehrke.triptychdemo.cross.inventory.StockChanged;
import org.svenehrke.triptychdemo.cross.inventory.StockDeduction;
import org.svenehrke.triptychdemo.cross.location.Locations;
import org.svenehrke.triptychdemo.cross.location.Replenished;
import org.svenehrke.triptychdemo.cross.products.Product;
import org.svenehrke.triptychdemo.cross.events.AsyncEvents;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The completed purchases of every location, kept for {@link #RETENTION} for the Purchases table on {@code /locations}:
 * an online checkout here, a store's cart checked out at a till via {@code CartHandler}. An online checkout records
 * what the customer asked for as demand, which the reorder levels are learned from ({@code ReorderPolicyHandler}).
 */
@ApplicationScoped
public class PurchaseHandler {

    /** How long a completed purchase is kept: far more than the latest purchases a page shows. */
    static final Duration RETENTION = Duration.ofMinutes(30);

    @Inject
    InventoryRepositorySPI inventoryRepository;
    @Inject
    PurchaseRepositorySPI purchaseRepository;
    @Inject
    AuditLogSPI auditLog;
    @Inject
    AsyncEvents inventoryEvents;

    /**
     * Online purchase (shop, JSON API), from the online FC's stock: all-or-nothing, rejected if any item is not
     * in stock - also when several customers buy concurrently.
     */
    public PurchaseOutcome checkout(Purchase purchase) {
        var location = Locations.ONLINE;
        auditLog.log("PurchaseHandler: PURCHASE_PROCESSING", location.id() + ": " +
            purchase.items().stream().map(i -> i.productName() + " qty=" + i.quantity()).collect(Collectors.joining(", ")));
        var quantitiesByName = quantitiesByName(purchase);
        var deduction = inventoryRepository.deductAll(location, quantitiesByName);
        inventoryRepository.recordDemand(location, quantitiesByName);
        if (!deduction.shortages().isEmpty()) {
            auditLog.log("PurchaseHandler: PURCHASE_REJECTED", location.id() + ": " +
                deduction.shortages().stream().map(Shortage::message).collect(Collectors.joining(", ")));
            return new PurchaseOutcome.Rejected(deduction.shortages());
        }
        record(location, purchase);
        fireAndLog(location, deduction, quantitiesByName);
        return new PurchaseOutcome.Completed();
    }

    /**
     * Stores a completed purchase for the Purchases table, before the event that makes the pages re-fetch is fired,
     * so they show it.
     */
    public void record(Replenished location, Purchase purchase) {
        var now = Instant.now();
        purchaseRepository.append(location, purchase, now, now.minus(RETENTION));
    }

    /** The most recent completed purchases of {@code location}, newest first. */
    public List<RecordedPurchase> listRecent(Replenished location, int limit) {
        return purchaseRepository.findRecent(location, limit);
    }

    private void fireAndLog(Replenished location, StockDeduction deduction, SortedMap<String, Integer> quantitiesByName) {
        inventoryEvents.fire(new StockChanged(location,
            deduction.updated().stream().map(Product::name).collect(Collectors.toSet())));
        auditLog.log("PurchaseHandler: INVENTORY_DEDUCTED", location.id() + ": " + deduction.updated().stream()
            .map(p -> p.name() + " -" + quantitiesByName.get(p.name()) + " total=" + p.availableAmount())
            .collect(Collectors.joining(", ")));
    }

    /**
     * Sums repeated products, so each is checked against its total; sorted by name, so concurrent
     * purchases always lock the same products in the same order and cannot deadlock.
     */
    private static SortedMap<String, Integer> quantitiesByName(Purchase purchase) {
        return purchase.items().stream()
            .collect(Collectors.toMap(PurchaseItem::productName, PurchaseItem::quantity, Integer::sum, TreeMap::new));
    }
}
