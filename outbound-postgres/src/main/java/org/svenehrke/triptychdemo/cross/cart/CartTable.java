package org.svenehrke.triptychdemo.cross.cart;

import org.svenehrke.triptychdemo.cross.jdbc.Db;
import org.svenehrke.triptychdemo.cross.location.Replenished;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The SQL of the {@code cart} and {@code cart_line} tables. {@link #lockOrCreate} locks the cart row until the
 * transaction ends; its lines are only changed under that lock.
 */
@ApplicationScoped
public class CartTable {

    enum Status { OPEN, CHECKED_OUT }

    @Inject
    Db db;

    /** The cart's status, locked; an open cart is created if there is none yet. */
    Status lockOrCreate(Replenished location, String cartId, Instant now) {
        db.update("insert into cart (locationId, cartId, status, updatedAt) values (?, ?, ?, ?)"
            + " on conflict (locationId, cartId) do nothing", location.id(), cartId, Status.OPEN, now);
        return lock(location, cartId).orElseThrow();
    }

    /** The cart's status, locked; empty if there is no such cart. */
    Optional<Status> lock(Replenished location, String cartId) {
        return db.queryOne("select status from cart where locationId = ? and cartId = ? for update",
            rs -> Status.valueOf(rs.getString("status")), location.id(), cartId);
    }

    void touch(Replenished location, String cartId, Instant now) {
        db.update("update cart set updatedAt = ? where locationId = ? and cartId = ?", now, location.id(), cartId);
    }

    /** Marks the cart checked out and drops its lines. */
    void close(Replenished location, String cartId, Instant now) {
        db.update("delete from cart_line where locationId = ? and cartId = ?", location.id(), cartId);
        db.update("update cart set status = ?, updatedAt = ? where locationId = ? and cartId = ?",
            Status.CHECKED_OUT, now, location.id(), cartId);
    }

    void deleteCheckedOutBefore(Instant before) {
        db.update("delete from cart where status = ? and updatedAt < ?", Status.CHECKED_OUT, before);
    }

    /** 0/0 if the cart has no line for the product. */
    CartLine line(Replenished location, String cartId, String productName) {
        return db.queryOne("select productName, wanted, reserved from cart_line where locationId = ? and cartId = ? and productName = ?",
                CartTable::mapLine, location.id(), cartId, productName)
            .orElse(new CartLine(productName, 0, 0));
    }

    List<CartLine> lines(Replenished location, String cartId) {
        return db.query("select productName, wanted, reserved from cart_line where locationId = ? and cartId = ? order by productName",
            CartTable::mapLine, location.id(), cartId);
    }

    /** {@code wanted} 0 deletes the line: the product is out of the cart again. */
    void setLine(Replenished location, String cartId, CartLine line) {
        if (line.wanted() == 0) {
            db.update("delete from cart_line where locationId = ? and cartId = ? and productName = ?",
                location.id(), cartId, line.productName());
            return;
        }
        db.update("insert into cart_line (locationId, cartId, productName, wanted, reserved) values (?, ?, ?, ?, ?)"
                + " on conflict (locationId, cartId, productName) do update set wanted = excluded.wanted, reserved = excluded.reserved",
            location.id(), cartId, line.productName(), line.wanted(), line.reserved());
    }

    /** Units reserved per product in the location's open carts (checked-out carts have no lines). */
    Map<String, Integer> reservedByProduct(Replenished location) {
        return db.query("select productName, sum(reserved) as reserved from cart_line where locationId = ? group by productName",
                rs -> Map.entry(rs.getString("productName"), rs.getInt("reserved")), location.id())
            .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    int openCarts(Replenished location) {
        return db.queryInt("select count(*) from cart where locationId = ? and status = ?", location.id(), Status.OPEN);
    }

    public void deleteAll() {
        db.update("delete from cart");
    }

    private static CartLine mapLine(ResultSet rs) throws SQLException {
        return new CartLine(rs.getString("productName"), rs.getInt("wanted"), rs.getInt("reserved"));
    }
}
