package org.svenehrke.triptychdemo.server;

import org.svenehrke.triptychdemo.cross.jdbc.Db;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

@ApplicationScoped
public class TestInventoryHelper {

    @Inject Db db;

    /** The stock of every location, every replenishment request, shipment, supplier order, purchase and cart. */
    @Transactional
    public void resetInventory() {
        db.update("DELETE FROM stock");
        db.update("DELETE FROM replenishment_request");
        db.update("DELETE FROM shipment");
        db.update("DELETE FROM supplier_order");
        db.update("DELETE FROM purchase");
        db.update("DELETE FROM cart");
    }

    /** The demand recorded in the current period, 0 if the location has no row for the product. */
    public int periodDemand(String locationId, String productName) {
        return db.queryOne("SELECT periodDemand FROM stock WHERE locationId = ? AND name = ?",
            rs -> rs.getInt(1), locationId, productName).orElse(0);
    }
}
