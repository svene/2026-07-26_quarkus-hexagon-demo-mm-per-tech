package org.svenehrke.triptychdemo.cross.cart;

import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * Every {@code cart.online.expiry-check}: expires the online carts left alone longer than
 * {@code cart.online.reservation-time} (no pick, no typing), so their reservations are available again. Off with
 * {@code cart.online.expiry-check=off} (tests); tests then call the Handler directly. With two pods both run it, which
 * is harmless: a cart is expired by whichever locks it first.
 */
@ApplicationScoped
public class CartExpiryReceiver {

    @Inject
    CartHandler cartHandler;
    @ConfigProperty(name = "cart.online.reservation-time")
    Supplier<Duration> reservationTime;

    /** SKIP: a run still going (a slow database) is not overtaken by the next one. */
    @RunOnVirtualThread
    @Scheduled(every = "${cart.online.expiry-check}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void expire() {
        cartHandler.expireInactiveSince(Instant.now().minus(reservationTime.get()));
    }
}
