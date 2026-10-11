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
 * The SQL of the {@code cart} and {@code cart_line} tables. {@link #lockOrCreate}, {@link #lock} and
 * {@link #lockIfInactive} lock the cart row until the transaction ends; its lines are only changed under that lock.
 * {@code updatedAt}: the cart's last activity while open, when it was closed after that.
 */
@ApplicationScoped
public class CartTable {

    @Inject
    Db db;

    /** The cart's status, locked; an open cart is created if there is none yet. */
    CartStatus lockOrCreate(Replenished location, String cartId, Instant now) {
        db.update("insert into cart (locationId, cartId, status, updatedAt) values (?, ?, ?, ?)"
            + " on conflict (locationId, cartId) do nothing", location.id(), cartId, CartStatus.OPEN, now);
        return lock(location, cartId).orElseThrow();
    }

    /** The cart's status, locked; empty if there is no such cart. */
    Optional<CartStatus> lock(Replenished location, String cartId) {
        return db.queryOne("select status from cart where locationId = ? and cartId = ? for update",
            CartTable::mapStatus, location.id(), cartId);
    }

    /** Without a lock. */
    Optional<CartStatus> status(Replenished location, String cartId) {
        return db.queryOne("select status from cart where locationId = ? and cartId = ?",
            CartTable::mapStatus, location.id(), cartId);
    }

    /** Only an open cart; false if there is none. */
    boolean touch(Replenished location, String cartId, Instant now) {
        return db.update("update cart set updatedAt = ? where locationId = ? and cartId = ? and status = ?",
            now, location.id(), cartId, CartStatus.OPEN) > 0;
    }

    /** The open carts last active before {@code cutoff}, without a lock. */
    List<String> inactiveSince(Replenished location, Instant cutoff) {
        return db.query("select cartId from cart where locationId = ? and status = ? and updatedAt < ? order by updatedAt",
            rs -> rs.getString("cartId"), location.id(), CartStatus.OPEN, cutoff);
    }

    /**
     * Locks the cart if it is still open and inactive; false if not - or if another transaction holds it (a pick
     * right now), which is not waited for.
     */
    boolean lockIfInactive(Replenished location, String cartId, Instant cutoff) {
        return db.queryOne("select cartId from cart where locationId = ? and cartId = ? and status = ? and updatedAt < ?"
                + " for update skip locked", rs -> rs.getString("cartId"), location.id(), cartId, CartStatus.OPEN, cutoff)
            .isPresent();
    }

    /** Closes the cart with {@code status} (checked out or expired) and drops its lines. */
    void close(Replenished location, String cartId, CartStatus status, Instant now) {
        db.update("delete from cart_line where locationId = ? and cartId = ?", location.id(), cartId);
        db.update("update cart set status = ?, updatedAt = ? where locationId = ? and cartId = ?",
            status, now, location.id(), cartId);
    }

    void deleteClosedBefore(Instant before) {
        db.update("delete from cart where status <> ? and updatedAt < ?", CartStatus.OPEN, before);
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
        return db.queryInt("select count(*) from cart where locationId = ? and status = ?", location.id(), CartStatus.OPEN);
    }

    public void deleteAll() {
        db.update("delete from cart");
    }

    private static CartStatus mapStatus(ResultSet rs) throws SQLException {
        return CartStatus.valueOf(rs.getString("status"));
    }

    private static CartLine mapLine(ResultSet rs) throws SQLException {
        return new CartLine(rs.getString("productName"), rs.getInt("wanted"), rs.getInt("reserved"));
    }
}
